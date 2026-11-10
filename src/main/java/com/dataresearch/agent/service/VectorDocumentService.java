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
    // 这是每个子文档的最大长度。
    private static final int CHILD_SIZE = 2000;
    // 表示相邻子片段重叠 200 个字符：
    private static final int CHILD_OVERLAP = 200;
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
                int end = Math.min(start + CHILD_SIZE, parent.text().length());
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
                childIndex++;
            }
        }
        return documents;
    }

    private List<ParentSection> splitIntoParents(String content) {
        List<ParentSection> parents = splitByHeadings(content);
        return parents.isEmpty() ? splitByParagraphs(content) : parents;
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
