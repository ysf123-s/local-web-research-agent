package com.dataresearch.agent.context;

import com.dataresearch.agent.prompt.PromptLoader;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.LongFunction;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** 从事件档案恢复历史，在一轮执行期间复用；图状态不保存对话和摘要。 */
@Component
public final class WorkingContext {

    // 摘要的提示词
    private static final String COMPACT_SYSTEM = PromptLoader.load("context-compaction");
    private static final PromptTemplate COMPACT_INPUT =
            new PromptTemplate(PromptLoader.load("context-compaction-input"));
    // 单条事件本身超过压缩预算时的截断标记；原文仍可按事件 ID 从事件档案取回。
    private static final String TRUNCATION_MARK = "…(事件 %d 已截断)";
    // 项目的数据库存储
    private final ConversationEventStore eventStore;
    // 压缩调用的事件记录；压缩本身也是模型调用，同样要能按 turn_id 查到耗时与 Token
    private final LlmCallRecorder llmCalls;
    // spring AI的LLM调用客户端
    private final ChatClient compactClient;
    private final ModelInputBudget inputBudget;
    // 压缩时尽量保留多少轮原始对话，当前配置为 2。
    private final int recentTurns;
    // 图节点可能在工作线程中执行，因此按轮次共享，不使用 ThreadLocal。
    private final ConcurrentMap<RunKey, RunMemory> running = new ConcurrentHashMap<>();

    private record RunKey(String threadId, String turnId, long userEventId) { }
    private record History(String summary, long coveredThroughId,
            List<ConversationEventStore.StoredEvent> events, List<Message> messages, long tokens) { }
    private static final class RunMemory {
        private History history;
    }

    /** 开始一次执行；首次 prepare 才读取历史，关闭后恢复或新一轮会重新读取数据库。 */
    public Run openRun(String threadId, String turnId, long currentUserEventId) {
        if (currentUserEventId <= 0) throw new IllegalArgumentException("当前用户事件 ID 无效");
        RunKey key = new RunKey(threadId, turnId, currentUserEventId);
        RunMemory memory = new RunMemory();
        if (running.putIfAbsent(key, memory) != null) {
            throw new IllegalStateException("本轮上下文已在使用");
        }
        return new Run(key, memory);
    }

    /** 控制器用 try-with-resources 管理，成功、停止或异常返回时均释放内存引用。 */
    public final class Run implements AutoCloseable {
        private final RunKey key;
        private RunMemory memory;

        private Run(RunKey key, RunMemory memory) {
            this.key = key;
            this.memory = memory;
        }

        @Override
        public void close() {
            RunMemory current = memory;
            memory = null;
            if (current != null) running.remove(key, current);
        }
    }

    /** 兼容独立调用；生产环境使用下面注入公共预算器的构造方法。 */
    public WorkingContext(ChatClient.Builder builder, ConversationEventStore eventStore,
            int modelWindowTokens, int firstTierInputTokens, int summaryOutputReserveTokens,
            int autoCompactBufferTokens, int recentTurns) {
        this(builder, eventStore, new ModelInputBudget(modelWindowTokens, firstTierInputTokens,
                summaryOutputReserveTokens, autoCompactBufferTokens), recentTurns);
    }

    @Autowired
    public WorkingContext(ChatClient.Builder builder, ConversationEventStore eventStore,
            ModelInputBudget inputBudget, @Value("${research.context.recent-turns:2}") int recentTurns) {
        if (recentTurns < 0) throw new IllegalArgumentException("最近轮数配置不正确");
        this.compactClient = builder.build();
        this.eventStore = eventStore;
        this.llmCalls = new LlmCallRecorder(eventStore);
        this.inputBudget = inputBudget;
        this.recentTurns = recentTurns;
    }

    public ModelInputBudget inputBudget() { return inputBudget; }

    /** 固定问题不裁剪；与缓存历史相加后统一检查预算。 */
    public Prompt prepare(String threadId, String turnId, long currentUserEventId,
            String systemText, String currentInput) {
        return prepareBounded(threadId, turnId, currentUserEventId, systemText, allowance -> currentInput);
    }

    /** 最终回答按剩余空间生成证据副本；LongFunction 是 JDK 的“预算 → 输入文本”回调。 */
    public Prompt prepareBounded(String threadId, String turnId, long currentUserEventId,
            String systemText, LongFunction<String> currentInput) {
        if (currentUserEventId <= 0) throw new IllegalArgumentException("当前用户事件 ID 无效");
        // 算当前节点的提示词的token
        long systemTokens = inputBudget.estimate(new SystemMessage(systemText));
        // 判断当前token是否超过最大限制
        inputBudget.require(systemTokens, inputBudget.promptTokens(), "当前规则");
        // 查内存中的上下文
        RunMemory memory = running.get(new RunKey(threadId, turnId, currentUserEventId));
        if (memory == null) {
            // 内存中没有的情况
            return prepare(threadId, turnId, currentUserEventId, systemText, systemTokens, currentInput, null);
        }
        synchronized (memory) {
            return prepare(threadId, turnId, currentUserEventId, systemText, systemTokens, currentInput, memory);
        }
    }

    /**
     *
     * @param threadId      当前的对话，聊天窗口
     * @param turnId        当前是第几轮对话，一问一答算一轮
     * @param currentUserEventId    数据库的行号，那个自增的id
     * @param systemText
     * @param systemTokens
     * @param currentInput
     * @param memory
     * @return
     */
    private Prompt prepare(String threadId, String turnId, long currentUserEventId,
            String systemText, long systemTokens, LongFunction<String> currentInput, RunMemory memory) {
        History previous = memory == null ? null : memory.history;
        // 没有之前的上下文时
        if (previous == null) {
            // 这个是取如果有上下文压缩时的那部分摘要。
            ConversationEventStore.Compaction compaction = eventStore
                    .latestCompaction(threadId, turnId, currentUserEventId)
                    .orElse(new ConversationEventStore.Compaction("", 0));

            previous = history(compaction.summary(), compaction.coveredThroughId(),
                    // 这个取的是没有压缩的对话
                    eventStore.history(threadId, compaction.coveredThroughId(), currentUserEventId));
            // 写入内存
            if (memory != null) memory.history = previous;
        }

        // preferred在第一个node里就是问题本身
        String preferred = currentInput.apply(inputBudget.promptTokens() - systemTokens);
        // 算当前问题的token
        long currentTokens = inputBudget.userTokens(preferred);
        // 验证要输入的内容是否超过token的限制
        inputBudget.require(systemTokens + currentTokens, inputBudget.promptTokens(), "当前问题或资料");
        // 判断，上下文中恢复的 + 默认要输入的内容的和是否超过上限
        if (previous.tokens() + systemTokens + currentTokens <= inputBudget.promptTokens()) {
            return assemble(systemText, previous.messages(), preferred);
        }

        // 下面的是需要压缩的情况
        // 拿到未压缩过的那部分对话
        List<ConversationEventStore.StoredEvent> events = previous.events();
        int tailStart = tailStart(events);

        List<ConversationEventStore.StoredEvent> older = events.subList(0, tailStart);
        List<ConversationEventStore.StoredEvent> retained = events.subList(tailStart, events.size());
        // 调用LLM进行压缩
        String summary = summarize(threadId, turnId, previous.summary(), older);
        // 统计被压缩范围截止到的id
        long coveredThroughId = older.isEmpty() ?
                previous.coveredThroughId()
                : older.get(older.size() - 1).id();

        History bounded = history(summary, coveredThroughId, retained);
        // 历史对话 + 系统提示词 + 往前问题
        if (bounded.tokens() + systemTokens + currentTokens > inputBudget.promptTokens() && !retained.isEmpty()) {
            // 不用bounded的原因是同一时刻的认为稀释是非必要的
            summary = summarize(threadId, turnId, previous.summary(), events);
            coveredThroughId = events.get(events.size() - 1).id();
            bounded = history(summary, coveredThroughId, List.of());
        }
        //
        long available = inputBudget.promptTokens() - systemTokens - bounded.tokens();
        String current = currentTokens <= available ? preferred : currentInput.apply(available);
        if (!current.equals(preferred)) currentTokens = inputBudget.userTokens(current);
        inputBudget.require(currentTokens, available, "问题或压缩后的上下文仍");
        Prompt prompt = assemble(systemText, bounded.messages(), current);

        // 这里判断的含义是没有改动就不用写入上下文
        if (coveredThroughId != previous.coveredThroughId() || !summary.equals(previous.summary().trim())) {
            eventStore.appendCompaction(threadId, turnId, summary, coveredThroughId);
            // 先持久化，再更新内存
            if (memory != null) memory.history = bounded;
        }
        return prompt;
    }

    // 将summary压缩的和events未压缩的，算个token，用History封装整合
    private History history(String summary, long coveredThroughId,
            List<ConversationEventStore.StoredEvent> events) {
        List<ConversationEventStore.StoredEvent> saved = List.copyOf(events);
        List<Message> messages = historyMessages(summary, saved);
        long tokens = 0;
        for (Message message : messages) tokens += estimateMessage(message);
        return new History(summary, coveredThroughId, saved, messages, tokens);
    }

    // 按照预设的保留条数，算压缩的临界点
    private int tailStart(List<ConversationEventStore.StoredEvent> events) {
        if (recentTurns == 0) {
            return events.size();
        }
        int turns = 0;
        for (int i = events.size() - 1; i >= 0; i--) {
            if (events.get(i).type() == ConversationEventStore.EventType.USER_MESSAGE
                    && ++turns == recentTurns) {
                return i;
            }
        }
        return 0;
    }

    private Prompt assemble(String systemText, String summary,
            List<ConversationEventStore.StoredEvent> events, String currentInput) {
        return assemble(systemText, historyMessages(summary, events), currentInput);
    }

    // 当前节点的prompt + 上下文 + 用户的问题
    private Prompt assemble(String systemText, List<Message> history, String currentInput) {
        List<Message> messages = new ArrayList<>();
        messages.add(new SystemMessage(systemText));
        messages.addAll(history);
        messages.add(new UserMessage(currentInput));
        // List.copyOf(),作用是做一次快照，生成一个只读防篡改的列表，还会强制非空检查。
        return new Prompt(List.copyOf(messages));
    }

    // 处理数据库中的数据，放到message中返回
    private List<Message> historyMessages(String summary, List<ConversationEventStore.StoredEvent> events) {
        List<Message> messages = new ArrayList<>();
        if (!summary.isBlank()) {
            messages.add(new UserMessage("# 历史摘要（背景资料）\n" + summary.trim()));
        }
        for (ConversationEventStore.StoredEvent event : events) {
            messages.add(switch (event.type()) {
                case USER_MESSAGE -> new UserMessage(messageText(event));
                case ASSISTANT_MESSAGE -> new AssistantMessage(messageText(event));
                // 这些工具由 Java 图节点执行，没有使用模型原生的函数调用。
                case TOOL_CALL, TOOL_RESULT -> new UserMessage(
                        "# 历史工具记录（背景资料）\n" + renderEvent(event));
                case COMPACTION, LLM_CALL, LLM_RESULT ->
                        throw new IllegalStateException("内部事件不应进入原始历史: " + event.type());
            });
        }
        return List.copyOf(messages);
    }

    private long estimate(Prompt prompt) { return inputBudget.estimate(prompt); }

    // 估算token
    private long estimateMessage(Message message) { return inputBudget.estimate(message); }


    // 将数据库中的数据转为字符串
    private String messageText(ConversationEventStore.StoredEvent event) {
        /**
         * path()空指针安全的取JSON中的字段。防御性编程
         * textValue() 如果是字符串，转为Java基础类型
         */
        String text = event.payload().path("text").textValue();
        if (text == null) throw new IllegalStateException("会话事件缺少文本: " + event.id());
        return text;
    }

    /** 单条事件的完整一行；工具事件的类型与 callId 必须留在同一行，压缩后才能按 callId 回溯原文。 */
    private String renderEvent(ConversationEventStore.StoredEvent event) {
        return switch (event.type()) {
            case USER_MESSAGE, ASSISTANT_MESSAGE -> {
                yield (event.type() == ConversationEventStore.EventType.USER_MESSAGE
                        ? "USER: " : "ASSISTANT: ") + messageText(event);
            }
            case TOOL_CALL, TOOL_RESULT -> event.type()
                    + " [callId=" + event.callId() + "]: " + event.payload();
            case COMPACTION -> throw new IllegalStateException("压缩事件不应进入原始历史");
            case LLM_CALL, LLM_RESULT ->
                    throw new IllegalStateException("模型调用事件不应进入原始历史");
        };
    }

    /**
     *  处理压缩上下文
     * @param threadId  会话编号
     * @param turnId    轮次编号
     * @param priorSummary      上一轮的旧摘要
      * @param events   这一轮要压缩的原始事件
     * @return
     */
    private String summarize(String threadId, String turnId, String priorSummary,
            List<ConversationEventStore.StoredEvent> events) {
        String summary = priorSummary.trim();
        StringBuilder batch = new StringBuilder();  
        for (ConversationEventStore.StoredEvent event : events) {
            String line = renderEvent(event);
            /**
             * !!! 这里是进行一次估算，不是身正的加入进去，估算超了就压缩
             */
            if (!batch.isEmpty() && !withinBudget(summary, batch + "\n" + line)) {
                // 注意这里传进去的只有summary 和 batch ，没有line，所以不会超过限制
                summary = compact(threadId, turnId, summary, batch.toString());
                batch.setLength(0);
            }
            if (!batch.isEmpty()) {
                batch.append('\n');
            }
            //依次加入batch
            batch.append(fitSingleEvent(summary, line, event.id()));
        }
        return batch.isEmpty() ? summary : compact(threadId, turnId, summary, batch.toString());
    }

    /**
     * 将一个一个单条对话进行累加,判断是否超过限制
     * 如果有一条消息累加后超过了限制，就直接开始裁剪，直到小于限制
     */
    private String fitSingleEvent(String summary, String line, long eventId) {
        if (withinBudget(summary, line)) {
            return line;
        }
        // 准备了一个标签标识
        String mark = TRUNCATION_MARK.formatted(eventId);
        int low = 0;
        int high = line.length();
        while (low < high) {
            int middle = (low + high + 1) / 2;
            if (withinBudget(summary, line.substring(0, middle) + mark)) {
                low = middle;
            }
            else {
                high = middle - 1;
            }
        }
        if (low == 0) {
            throw new IllegalStateException("压缩输入预算过小，无法容纳单条事件: " + eventId);
        }
        return line.substring(0, low) + mark;
    }

    // 压缩时不能超过compactionTokens（25.2 万 Token）
    private boolean withinBudget(String summary, String history) {
        return estimate(compactPrompt(summary, history)) <= inputBudget.compactionTokens();
    }

    // 调用LLM压缩返回结果
    private String compact(String threadId, String turnId, String summary, String history) {
        Prompt prompt = compactPrompt(summary, history);
        inputBudget.requireCompaction(prompt);
        return llmCalls.record(threadId, turnId, "WorkingContext.compact", 1,
                compactClient.prompt(prompt).call(), next -> {
                    if (next == null || next.isBlank()) {
                        throw new IllegalStateException("压缩模型未返回摘要");
                    }
                    return next.trim();
                });
    }

    // 取提示词，封装到prompt类中
    private Prompt compactPrompt(String summary, String history) {
        return new Prompt(new SystemMessage(COMPACT_SYSTEM), new UserMessage(
                COMPACT_INPUT.render(Map.of("summary", summary, "history", history))));
    }

}
