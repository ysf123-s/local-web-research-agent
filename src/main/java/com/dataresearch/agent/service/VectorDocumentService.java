package com.dataresearch.agent.service;

import com.dataresearch.agent.mapper.VectorDocumentMapper;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class VectorDocumentService {
    // 子片段只用于比对，切小让每块意思集中；命中后返回所属父章节。
    static final int CHILD_SIZE = 400;
    // 相邻子片段重叠 80 个字符，避免跨切口的句子在两块里都只剩半句。
    static final int CHILD_OVERLAP = 80;
    // 父章节上限（参考 QAnything、Dify、LlamaIndex 的父块约 1000~3000 中文字取中间值）。
    static final int PARENT_MAX = 2000;
    // 超长父章节按优先级逐级找切口：空行 → 换行 → 句末标点 → 逗号；都切不开才在代码块内换行或硬切。
    private static final List<Pattern> PARENT_CUTS = List.of(
            Pattern.compile("\\R[ \\t]*\\R"),
            Pattern.compile("\\R"),
            Pattern.compile("[。！？!?；;]|\\.(?=\\s)"),
            Pattern.compile("[，,、]"));
    private static final Pattern NEWLINE = Pattern.compile("\\R");
    // Markdown 标题最多三个前导空格；四空格或 Tab 缩进的代码不作为标题。
    private static final Pattern MARKDOWN_HEADING =
            Pattern.compile("(?m)^ {0,3}#{1,6}[ \\t]+(\\S.*?)[ \\t]*\\r?$");
    private static final Pattern MARKDOWN_FENCE =
            Pattern.compile("^ {0,3}(`{3,}|~{3,})(.*)$");
    // 用来逐行读取文本
    private static final Pattern LINE = Pattern.compile("(?m)^.*(?:\\R|$)");
    // spring AI 代表向量数据库统一操作接口，
    private final VectorStore vectorStore;
    private final VectorDocumentMapper documents;

    public VectorDocumentService(VectorStore vectorStore, VectorDocumentMapper documents) {
        this.vectorStore = vectorStore;
        this.documents = documents;
    }

    /** 把原文拆成资料片段写入向量库，返回片段数量。 */
    public int index(String sourceId, String sourceType, String content) {
        if (sourceId == null || sourceId.isBlank()) {
            throw new IllegalArgumentException("sourceId 不能为空");
        }
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("content 不能为空");
        }

        List<Document> documents = splitIntoDocuments(sourceId, sourceType, content);
        // 先写新切片再删旧切片：写入失败时旧资料仍可检索；编号固定，重复入库会覆盖同一行。
        // 由 Spring AI 的 PgVectorStore 生成向量，并把片段与元数据写入 PostgreSQL。
        vectorStore.add(documents);
        Set<String> currentIds = new HashSet<>();
        documents.forEach(document -> currentIds.add(document.getId()));
        List<String> staleIds = this.documents.sourceChunkIds(sourceId).stream()
                .filter(id -> !currentIds.contains(id))
                .toList();
        if (!staleIds.isEmpty()) {
            vectorStore.delete(staleIds);
        }
        return documents.size();
    }

    public List<SearchHit> search(String query, int topK) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("query 不能为空");
        }
        if (topK < 1 || topK > 20) {
            throw new IllegalArgumentException("topK 必须在 1 到 20 之间");
        }

        return vectorStore.similaritySearch(SearchRequest.builder()
                        .query(query)
                        .topK(topK)
                        .build())
                .stream()
                .map(document -> {
                    Map<String, Object> metadata = new HashMap<>(document.getMetadata());
                    // 对外和引用都用可读切片编号，数据库主键 UUID 只在存储层使用
                    String chunkId = readableId(metadata, document.getId());
                    // 父文档ID
                    String parentId = String.valueOf(metadata.remove("parentId"));
                    // 父文档标题
                    String parentTitle = String.valueOf(metadata.remove("parentTitle"));
                    // 父文档完整内容
                    String parentText = String.valueOf(metadata.remove("parentText"));
                    return new SearchHit(
                            chunkId,
                            document.getText(),
                            parentId,
                            parentTitle,
                            parentText,
                            metadata,
                            document.getScore());
                })
                .toList();
    }

    /** 先分父章节，再切重叠子片段；子片段带上父章节原文，便于检索后回读上下文。 */
    private List<Document> splitIntoDocuments(
            String sourceId,
            String sourceType,
            String content) {
        List<Document> documents = new ArrayList<>();
        List<ParentSection> parents = splitIntoParents(content);

        for (int parentIndex = 0; parentIndex < parents.size(); parentIndex++) {
            ParentSection parent = parents.get(parentIndex);
            String parentId = sourceId + ":parent:" + parentIndex;
            int childIndex = 0;
            int start = 0;

            while (start < parent.text().length()) {
                int end = cut(parent.text(), Math.min(start + CHILD_SIZE, parent.text().length()));
                String childText = parent.text().substring(start, end);

                Map<String, Object> metadata = new HashMap<>();
                // 原始数据的唯一 ID
                metadata.put("sourceId", sourceId);
                // 原数据来源类型
                metadata.put("sourceType", sourceType == null ? "UNKNOWN" : sourceType);
                // 当前子文档所属父文档的 ID
                metadata.put("parentId", parentId);
                // 父文档标题
                metadata.put("parentTitle", parent.title());
                // 父文档完整内容
                metadata.put("parentText", parent.text());
                // 父文档在当前原文中的顺序，从 0 开始
                metadata.put("parentIndex", parentIndex);
                // 子文档在当前父文档中的顺序
                metadata.put("childIndex", childIndex);
                // 子文档在原始文本中的起始字符位置
                metadata.put("startOffset", parent.startOffset() + start);
                // 子文档在原始文本中的结束字符位置
                metadata.put("endOffset", parent.startOffset() + end);

                // PgVectorStore 主键是 UUID；由可读编号固定推导，重复入库同一切片得到同一主键
                String chunkId = parentId + ":child:" + childIndex;
                metadata.put("chunkId", chunkId);
                documents.add(new Document(storageId(chunkId), childText, metadata));

                if (end == parent.text().length()) {
                    break;
                }
                start = end - CHILD_OVERLAP;
                if (Character.isLowSurrogate(parent.text().charAt(start))) {
                    start--;
                }
                childIndex++;
            }
        }
        return documents;
    }

    private List<ParentSection> splitIntoParents(String content) {
        List<ParentSection> parents = splitByHeadings(content);
        List<ParentSection> limited = new ArrayList<>();
        for (ParentSection parent : parents.isEmpty() ? splitByParagraphs(content) : parents) {
            limitParent(parent, limited);
        }
        return limited;
    }

    /** 超过上限的父章节逐级找切口装箱成多段；代码块中间不作为切口，除非代码块本身超限。 */
    private void limitParent(ParentSection parent, List<ParentSection> out) {
        String text = parent.text();
        if (text.length() <= PARENT_MAX) {
            out.add(parent);
            return;
        }
        List<int[]> fences = fenceRanges(text);
        List<int[]> pieces = new ArrayList<>();
        splitRange(text, 0, text.length(), 0, fences, pieces);
        int part = 0;
        for (int[] piece : pieces) {
            String raw = text.substring(piece[0], piece[1]);
            if (raw.isBlank()) {
                continue;
            }
            int leading = raw.length() - raw.stripLeading().length();
            String title = part == 0 ? parent.title() : parent.title() + "（第 " + (part + 1) + " 部分）";
            out.add(new ParentSection(title, raw.strip(), parent.startOffset() + piece[0] + leading));
            part++;
        }
    }

    /**
     * 用第 level 级切口把 [from, to) 切成段，再按顺序装箱到不超过 PARENT_MAX；
     * 单段仍超限时用下一级切口继续切。
     */
    private void splitRange(String text, int from, int to, int level, List<int[]> fences, List<int[]> out) {
        if (to - from <= PARENT_MAX) {
            out.add(new int[] {from, to});
            return;
        }
        List<Integer> cuts = cutPoints(text, from, to, level, fences);
        if (cuts == null) {
            // 所有切口都用完：按字数硬切，切口不落在代理对中间。
            for (int start = from; start < to;) {
                int end = cut(text, Math.min(start + PARENT_MAX, to));
                out.add(new int[] {start, end});
                start = end;
            }
            return;
        }
        int pieceStart = from;
        int segmentStart = from;
        cuts.add(to);
        for (int segmentEnd : cuts) {
            if (segmentEnd - segmentStart > PARENT_MAX) {
                List<int[]> sub = new ArrayList<>();
                splitRange(text, segmentStart, segmentEnd, level + 1, fences, sub);
                // 前面攒着的短段能并进第一小段就并进去，避免切出只有一行标题的父章节。
                if (segmentStart > pieceStart) {
                    if (sub.get(0)[1] - pieceStart <= PARENT_MAX) {
                        sub.get(0)[0] = pieceStart;
                    }
                    else {
                        out.add(new int[] {pieceStart, segmentStart});
                    }
                }
                // 最后一小段留着继续装后面的段。
                int[] last = sub.remove(sub.size() - 1);
                out.addAll(sub);
                pieceStart = last[0];
            }
            else if (segmentEnd - pieceStart > PARENT_MAX) {
                out.add(new int[] {pieceStart, segmentStart});
                pieceStart = segmentStart;
            }
            segmentStart = segmentEnd;
        }
        if (to > pieceStart) {
            out.add(new int[] {pieceStart, to});
        }
    }

    /** 第 level 级切口位置（切在分隔符之后）；超出所有级别时返回 null 表示只能硬切。 */
    private List<Integer> cutPoints(String text, int from, int to, int level, List<int[]> fences) {
        if (level > PARENT_CUTS.size()) {
            return null;
        }
        // 最后一档：代码块本身超限时，退到在代码块内按换行切。
        boolean insideFencesAllowed = level == PARENT_CUTS.size();
        Pattern pattern = insideFencesAllowed ? NEWLINE : PARENT_CUTS.get(level);
        List<Integer> cuts = new ArrayList<>();
        Matcher matcher = pattern.matcher(text).region(from, to);
        while (matcher.find()) {
            int position = matcher.end();
            if (position > from && position < to && (insideFencesAllowed || !insideFence(position, fences))) {
                cuts.add(position);
            }
        }
        return cuts;
    }

    private boolean insideFence(int position, List<int[]> fences) {
        for (int[] fence : fences) {
            if (position > fence[0] && position < fence[1]) {
                return true;
            }
        }
        return false;
    }

    /** 找出代码围栏覆盖的字符范围（从开围栏行首到闭围栏行尾）；规则与按标题切分时一致。 */
    private List<int[]> fenceRanges(String text) {
        List<int[]> ranges = new ArrayList<>();
        Matcher lineMatcher = LINE.matcher(text);
        char codeFence = 0;
        int codeFenceLength = 0;
        int fenceStart = 0;
        while (lineMatcher.find()) {
            if (lineMatcher.group().isEmpty()) {
                break;
            }
            Matcher fenceMatcher = MARKDOWN_FENCE.matcher(lineMatcher.group().replaceFirst("\\R$", ""));
            if (!fenceMatcher.matches()) {
                continue;
            }
            String fence = fenceMatcher.group(1);
            String suffix = fenceMatcher.group(2);
            if (codeFence == 0 && (fence.charAt(0) != '`' || !suffix.contains("`"))) {
                codeFence = fence.charAt(0);
                codeFenceLength = fence.length();
                fenceStart = lineMatcher.start();
            }
            else if (codeFence != 0 && fence.charAt(0) == codeFence
                    && fence.length() >= codeFenceLength && suffix.isBlank()) {
                codeFence = 0;
                ranges.add(new int[] {fenceStart, lineMatcher.end()});
            }
        }
        if (codeFence != 0) {
            ranges.add(new int[] {fenceStart, text.length()});
        }
        return ranges;
    }

    /** 切口不落在代理对中间，避免把一个字符劈成两半。 */
    private static int cut(String text, int end) {
        return end < text.length() && Character.isHighSurrogate(text.charAt(end - 1)) ? end - 1 : end;
    }

    // 匹配到标题的情况
    private List<ParentSection> splitByHeadings(String content) {
        List<ParentSection> parents = new ArrayList<>();
        Matcher lineMatcher = LINE.matcher(content);
        StringBuilder currentText = new StringBuilder();
        String currentTitle = "前言";
        int currentStart = 0;
        boolean hasHeading = false;
        char codeFence = 0;
        int codeFenceLength = 0;

        while (lineMatcher.find()) {
            String rawLine = lineMatcher.group();
            String line = rawLine.replaceFirst("\\R$", "");
            Matcher fenceMatcher = MARKDOWN_FENCE.matcher(line);
            if (fenceMatcher.matches()) {
                String fence = fenceMatcher.group(1);
                String suffix = fenceMatcher.group(2);
                if (codeFence == 0 && (fence.charAt(0) != '`' || !suffix.contains("`"))) {
                    codeFence = fence.charAt(0);
                    codeFenceLength = fence.length();
                }
                else if (codeFence != 0 && fence.charAt(0) == codeFence
                        && fence.length() >= codeFenceLength && suffix.isBlank()) {
                    codeFence = 0;
                }
                currentText.append(rawLine);
                continue;
            }
            // 只有代码围栏外的行才能开启章节；未闭合围栏持续到文本末尾。
            Matcher headingMatcher = MARKDOWN_HEADING.matcher(line);

            if (codeFence == 0 && headingMatcher.matches()) {
                hasHeading = true;
                // 如果是就说明前面的内容结束了，把前面的包装成ParentSection
                addParent(parents, currentTitle, currentText.toString(), currentStart);
                // 清空上一章节的缓存，开始收集新章节。
                currentText.setLength(0);
                // 读取这父文档的名称
                currentTitle = headingMatcher.group(1).trim();
                // 记录这个父文档开始的地方
                currentStart = lineMatcher.start();
            }
            currentText.append(rawLine);
        }
        // 没有真实标题时回退到原段落切分，代码注释不会改变切分模式。
        if (hasHeading) {
            addParent(parents, currentTitle, currentText.toString(), currentStart);
        }
        return parents;
    }

    // 没有匹配到标题的情况
    private List<ParentSection> splitByParagraphs(String content) {
        List<ParentSection> parents = new ArrayList<>();
        Matcher paragraphMatcher = Pattern
                .compile("(?s)\\S.*?(?=\\R\\s*\\R|\\z)")
                .matcher(content);

        while (paragraphMatcher.find()) {
            addParent(
                    parents,
                    "段落 " + parents.size(),
                    paragraphMatcher.group(),
                    paragraphMatcher.start());
        }
        return parents;
    }

    private void addParent(
            List<ParentSection> parents,
            String title,
            String text,
            int startOffset) {
        if (!text.isBlank()) {
            parents.add(new ParentSection(title, text.strip(), startOffset));
        }
    }

    static String storageId(String chunkId) {
        return UUID.nameUUIDFromBytes(chunkId.getBytes(StandardCharsets.UTF_8)).toString();
    }

    /** 取出 metadata 里的可读切片编号；旧数据没有该字段时退回存储主键。 */
    static String readableId(Map<String, Object> metadata, String storageId) {
        Object chunkId = metadata.remove("chunkId");
        return chunkId == null || String.valueOf(chunkId).isBlank()
                ? storageId : Objects.toString(chunkId);
    }


    private record ParentSection(String title, String text, int startOffset) {
    }

    public record SearchHit(
            String id,
            String text,
            String parentId,
            String parentTitle,
            String parentText,
            Map<String, Object> metadata,
            Double score) {
    }

}
