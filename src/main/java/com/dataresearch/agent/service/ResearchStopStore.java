package com.dataresearch.agent.service;

import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.dataresearch.agent.mapper.ResearchStopMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** 持久保存每一轮的停止请求，供所有应用实例共同读取。 */
@Component
public final class ResearchStopStore {
    private final ResearchStopMapper stops;
    private final TransactionTemplate transactions;

    public ResearchStopStore(ResearchStopMapper stops, PlatformTransactionManager transactionManager) {
        this.stops = stops;
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 保存停止标记，执行方在下一次停止检查时退出。 */
    public void request(String threadId, String turnId) {
        transactions.executeWithoutResult(status -> {
            lockUserEvents(threadId, turnId);
            stops.request(threadId, turnId);
        });
    }

    /** 在同一条原始用户记录上，串行处理停止请求和完整回答写入。 */
    public <T> T commitAnswer(String threadId, String turnId, long userEventId, Supplier<T> write) {
        return transactions.execute(status -> {
            if (!lockUserEvents(threadId, turnId).contains(userEventId)) {
                throw new IllegalArgumentException("回答对应的原用户事件不存在");
            }
            check(threadId, turnId);
            return write.get();
        });
    }

    // 查数据库中用户提问的那条记录，并给这条记录加锁。防止线程安全问题
    private List<Long> lockUserEvents(String threadId, String turnId) {
        List<Long> users = stops.lockUserEvents(threadId, turnId);
        if (users.isEmpty()) throw new IllegalArgumentException("要停止的轮次没有原用户事件");
        return users;
    }

    public boolean requested(String threadId, String turnId) {
        return stops.requested(threadId, turnId);
    }

    // 查数据库是否有用户点停止的记录，有的话就抛异常
    public void check(String threadId, String turnId) {
        if (requested(threadId, turnId)) throw new Stopped(threadId, turnId);
    }

    /** 对项目的每个图节点包装官方 NodeAction，在进入和退出节点时检查停止状态。 */
    public NodeAction guard(NodeAction action) {
        return state -> {
            String threadId = String.valueOf(state.value("thread_id", ""));
            String turnId = String.valueOf(state.value("turn_id", ""));
            check(threadId, turnId);
            Map<String, Object> updates = action.apply(state);
            check(threadId, turnId);
            return updates;
        };
    }

    public static final class Stopped extends RuntimeException {
        public Stopped(String threadId, String turnId) {
            super("研究已停止: " + threadId + "/" + turnId);
        }
    }
}
