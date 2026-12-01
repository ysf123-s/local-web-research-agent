package com.dataresearch.agent.service;

import com.dataresearch.agent.mapper.VectorDocumentMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class VectorDocumentServiceTest {

    private static final String MARKDOWN = """
            # Title One
            first paragraph

            ## Section Two
            second paragraph
            """;

    private final VectorStore vectorStore = mock(VectorStore.class);
    private final VectorDocumentMapper documents = mock(VectorDocumentMapper.class);
    private final VectorDocumentService service =
            new VectorDocumentService(vectorStore, documents);

    @Test
    void multiLineMarkdownIsSplitByHeadings() {
        service.index("doc.md", "LOCAL", MARKDOWN);

        List<Document> documents = addedDocuments();
        assertEquals(2, documents.size());
        assertEquals("Title One", documents.get(0).getMetadata().get("parentTitle"));
        assertEquals("Section Two", documents.get(1).getMetadata().get("parentTitle"));
    }

    @Test
    void hashOnItsOwnLineIsNotAHeading() {
        service.index("doc.md", "LOCAL", "#\nplain text\n\nmore text");

        assertEquals("段落 0", addedDocuments().get(0).getMetadata().get("parentTitle"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"```", "~~~"})
    void fencedCodeCommentsStayInTheirActualSection(String fence) {
        String section = "# Deployment guide\n\nRestart using this script:\n"
                + fence + "bash\n# Restart database\nsystemctl restart postgresql\n" + fence
                + "\n\nCheck the service after running it.";
        service.index("doc.md", "LOCAL", section + "\n\n## Troubleshooting\nInspect the log.");

        List<Document> documents = addedDocuments();
        assertEquals(List.of("Deployment guide", "Troubleshooting"), parentTitles(documents));
        assertEquals(section, documents.get(0).getMetadata().get("parentText"));
        assertEquals(section, documents.get(0).getText());
    }

    @Test
    void shorterFenceDoesNotCloseCodeButLongerMatchingFenceDoes() {
        String content = "# Real section\n````bash\n# In code\n```\n# Still in code\n"
                + "`````  \t\n## Next section\ntext";
        service.index("doc.md", "LOCAL", content);

        List<Document> documents = addedDocuments();
        assertEquals(List.of("Real section", "Next section"), parentTitles(documents));
        assertTrue(documents.get(0).getText().contains("# Still in code"));
    }

    @Test
    void differentFenceKindDoesNotCloseCode() {
        service.index("doc.md", "LOCAL",
                "# Real section\n~~~bash\n```\n# Still in code\n~~~\n## Next section\ntext");

        List<Document> documents = addedDocuments();
        assertEquals(List.of("Real section", "Next section"), parentTitles(documents));
        assertTrue(documents.get(0).getText().contains("# Still in code"));
    }

    @Test
    void fenceWithTrailingTextDoesNotCloseCode() {
        service.index("doc.md", "LOCAL",
                "# Real section\n```bash\n```not a closing fence\n# Still in code\n```\n## Next section\ntext");

        List<Document> documents = addedDocuments();
        assertEquals(List.of("Real section", "Next section"), parentTitles(documents));
        assertTrue(documents.get(0).getText().contains("# Still in code"));
    }

    @Test
    void recognizesFencesIndentedByThreeSpaces() {
        service.index("doc.md", "LOCAL",
                "# Real section\n   ```bash\n# In code\n   ```  \t\n## Next section\ntext");

        assertEquals(List.of("Real section", "Next section"), parentTitles(addedDocuments()));
    }

    @Test
    void headingLikeCommentsAloneDoNotSwitchToHeadingSplitting() {
        String code = "```bash\n# Script comment\necho done\n```";
        service.index("doc.md", "LOCAL", code + "\n\nplain paragraph");

        List<Document> documents = addedDocuments();
        assertEquals(List.of("段落 0", "段落 1"), parentTitles(documents));
        assertEquals(code, documents.get(0).getText());
    }

    @Test
    void unclosedFenceKeepsRemainingHeadingLikeLinesInCode() {
        String content = "# Real section\n```bash\n# In code\n## Still in code";
        service.index("doc.md", "LOCAL", content);

        List<Document> documents = addedDocuments();
        assertEquals(List.of("Real section"), parentTitles(documents));
        assertEquals(content, documents.get(0).getMetadata().get("parentText"));
    }

    @Test
    void codeBeforeFirstRealHeadingStaysInThePreface() {
        String preface = "```bash\n# Script comment\necho done\n```";
        service.index("doc.md", "LOCAL", preface + "\n\n# Real section\ntext");

        List<Document> documents = addedDocuments();
        assertEquals(List.of("前言", "Real section"), parentTitles(documents));
        assertEquals(preface, documents.get(0).getText());
    }

    @Test
    void indentedCodeCommentsAreNotHeadings() {
        String section = "# Real section\n\n    # Script comment\n    echo done";
        service.index("doc.md", "LOCAL", section + "\n\n## Next section\ntext");

        List<Document> documents = addedDocuments();
        assertEquals(List.of("Real section", "Next section"), parentTitles(documents));
        assertEquals(section, documents.get(0).getMetadata().get("parentText"));
    }

    @Test
    void backticksInInfoStringDoNotStartAFence() {
        service.index("doc.md", "LOCAL",
                "# Real section\n```invalid`info\n## Next section\ntext");

        assertEquals(List.of("Real section", "Next section"), parentTitles(addedDocuments()));
    }

    @Test
    void storageIdIsStableUuidAndReadableIdStaysInMetadata() {
        service.index("doc.md", "LOCAL", MARKDOWN);
        String first = addedDocuments().get(0).getId();

        Document document = addedDocuments().get(0);
        assertEquals(first, UUID.fromString(first).toString());
        assertEquals("doc.md:parent:0:child:0", document.getMetadata().get("chunkId"));
        assertEquals(VectorDocumentService.storageId("doc.md:parent:0:child:0"), first);
    }

    @Test
    void reindexDeletesOnlyChunksNoLongerProducedAfterWriting() {
        String kept = VectorDocumentService.storageId("doc.md:parent:0:child:0");
        String stale = VectorDocumentService.storageId("doc.md:parent:5:child:0");
        when(documents.sourceChunkIds("doc.md"))
                .thenReturn(List.of(kept, stale));

        service.index("doc.md", "LOCAL", MARKDOWN);

        InOrder order = inOrder(vectorStore);
        order.verify(vectorStore).add(anyList());
        order.verify(vectorStore).delete(List.of(stale));
    }

    @Test
    void nothingIsDeletedWhenNoChunkIsStale() {
        when(documents.sourceChunkIds("doc.md"))
                .thenReturn(List.of(VectorDocumentService.storageId("doc.md:parent:0:child:0")));

        service.index("doc.md", "LOCAL", MARKDOWN);

        verify(vectorStore, never()).delete(anyList());
    }

    @Test
    void failedWriteKeepsPreviousChunks() {
        doThrow(new IllegalStateException("embedding down")).when(vectorStore).add(anyList());

        assertThrows(IllegalStateException.class, () -> service.index("doc.md", "LOCAL", MARKDOWN));

        verify(vectorStore, never()).delete(anyList());
    }

    @Test
    void searchReturnsReadableChunkId() {
        String chunkId = "doc.md:parent:0:child:0";
        Document stored = Document.builder()
                .id(VectorDocumentService.storageId(chunkId))
                .text("first paragraph")
                .metadata(Map.of("chunkId", chunkId, "parentId", "doc.md:parent:0",
                        "parentTitle", "Title One", "parentText", "first paragraph"))
                .build();
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(stored));

        VectorDocumentService.SearchHit hit = service.search("first", 1).get(0);

        assertEquals(chunkId, hit.id());
        assertFalse(hit.metadata().containsKey("chunkId"));
    }

    /** 回归：真实 PgVectorStore 会把主键转成 UUID，旧的可读编号在这里直接报错。 */
    @Test
    void pgVectorStoreAcceptsGeneratedIds() throws Exception {
        JdbcTemplate pgJdbc = mock(JdbcTemplate.class);
        EmbeddingModel embeddingModel = mock(EmbeddingModel.class);
        when(embeddingModel.embed(anyList(), any(), any())).thenAnswer(invocation -> {
            List<float[]> embeddings = new ArrayList<>();
            for (Object ignored : invocation.getArgument(0, List.class)) {
                embeddings.add(new float[] {0.1f, 0.2f, 0.3f});
            }
            return embeddings;
        });
        PreparedStatement statement = mock(PreparedStatement.class);
        when(pgJdbc.batchUpdate(anyString(), any(BatchPreparedStatementSetter.class))).thenAnswer(invocation -> {
            BatchPreparedStatementSetter setter = invocation.getArgument(1);
            for (int i = 0; i < setter.getBatchSize(); i++) {
                setter.setValues(statement, i);
            }
            return new int[setter.getBatchSize()];
        });
        PgVectorStore pgVectorStore = PgVectorStore.builder(pgJdbc, embeddingModel).dimensions(3).build();
        VectorDocumentService pgService =
                new VectorDocumentService(pgVectorStore, documents);

        assertEquals(2, pgService.index("doc.md", "LOCAL", MARKDOWN));

        verify(pgJdbc).batchUpdate(anyString(), any(BatchPreparedStatementSetter.class));
    }

    @Test
    void childrenAreSmallAndOverlapWithinAParent() {
        String body = "a".repeat(1000);
        service.index("doc.md", "LOCAL", "# Long\n" + body);

        List<Document> documents = addedDocuments();
        String parent = String.valueOf(documents.get(0).getMetadata().get("parentText"));
        assertTrue(documents.size() > 1);
        for (int i = 0; i < documents.size(); i++) {
            Document document = documents.get(i);
            assertTrue(document.getText().length() <= VectorDocumentService.CHILD_SIZE);
            assertEquals(parent, document.getMetadata().get("parentText"));
            if (i > 0) {
                int start = (int) document.getMetadata().get("startOffset");
                int previousEnd = (int) documents.get(i - 1).getMetadata().get("endOffset");
                assertEquals(VectorDocumentService.CHILD_OVERLAP, previousEnd - start);
            }
        }
    }

    @Test
    void longSectionIsSplitIntoBoundedParentsAtBlankLines() {
        String paragraph = "p".repeat(1200);
        String content = "# Big\n" + paragraph + "\n\n" + paragraph + "\n\n" + paragraph;
        service.index("doc.md", "LOCAL", content);

        List<Document> documents = addedDocuments();
        Map<Object, Document> parents = firstChildPerParent(documents);
        assertEquals(3, parents.size());
        List<Document> firsts = List.copyOf(parents.values());
        assertTrue(text(firsts.get(0)).startsWith("# Big"));
        assertEquals(paragraph, text(firsts.get(1)));
        assertEquals(paragraph, text(firsts.get(2)));
        assertEquals(List.of("Big", "Big（第 2 部分）", "Big（第 3 部分）"),
                firsts.stream().map(document -> document.getMetadata().get("parentTitle")).toList());
        int offset = (int) firsts.get(1).getMetadata().get("startOffset");
        assertEquals(paragraph, content.substring(offset, offset + paragraph.length()));
    }

    @Test
    void paragraphWithoutBreaksIsCutAtSentenceEnds() {
        String sentence = "这是一句完整的话。";
        service.index("doc.md", "LOCAL", sentence.repeat(400));

        Map<Object, Document> parents = firstChildPerParent(addedDocuments());
        assertTrue(parents.size() > 1);
        for (Document document : parents.values()) {
            String parent = text(document);
            assertTrue(parent.length() <= VectorDocumentService.PARENT_MAX);
            assertTrue(parent.startsWith("这是") && parent.endsWith("。"), parent);
        }
    }

    @Test
    void blankLinesInsideCodeBlocksAreNotCutPoints() {
        String code = "```bash\n" + "echo step\n\n".repeat(60) + "```\n";
        String content = "# Guide\n" + "a".repeat(1500) + "\n\n" + code + "\n" + "b".repeat(500);
        service.index("doc.md", "LOCAL", content);

        Map<Object, Document> parents = firstChildPerParent(addedDocuments());
        assertTrue(parents.size() > 1);
        assertTrue(parents.values().stream().anyMatch(document -> text(document).contains(code.strip())));
        parents.values().forEach(document ->
                assertTrue(text(document).length() <= VectorDocumentService.PARENT_MAX));
    }

    @Test
    void oversizedCodeBlockIsCutBetweenLines() {
        StringBuilder code = new StringBuilder("```\n");
        for (int i = 0; i < 300; i++) {
            code.append(String.format("line-%04d\n", i));
        }
        service.index("doc.md", "LOCAL", "# Code\n" + code + "```");

        Map<Object, Document> parents = firstChildPerParent(addedDocuments());
        assertTrue(parents.size() >= 2);
        for (Document document : parents.values()) {
            assertTrue(text(document).length() <= VectorDocumentService.PARENT_MAX);
            for (String line : text(document).split("\n")) {
                assertTrue(line.matches("line-\\d{4}|```|# Code"), line);
            }
        }
    }

    @Test
    void paragraphLongerThanTheParentLimitIsHardSplit() {
        service.index("doc.md", "LOCAL", "x".repeat(7000));

        List<Integer> lengths = firstChildPerParent(addedDocuments()).values().stream()
                .map(document -> text(document).length()).toList();
        assertEquals(List.of(2000, 2000, 2000, 1000), lengths);
    }

    private Map<Object, Document> firstChildPerParent(List<Document> documents) {
        Map<Object, Document> parents = new java.util.LinkedHashMap<>();
        documents.forEach(document -> parents.putIfAbsent(document.getMetadata().get("parentId"), document));
        return parents;
    }

    private String text(Document document) {
        return String.valueOf(document.getMetadata().get("parentText"));
    }

    @Test
    void cutsNeverSplitASurrogatePair() {
        String emoji = "\uD83D\uDE00";
        service.index("doc.md", "LOCAL", "x".repeat(399) + emoji.repeat(300));

        for (Document document : addedDocuments()) {
            String text = document.getText();
            assertFalse(Character.isLowSurrogate(text.charAt(0)));
            assertFalse(Character.isHighSurrogate(text.charAt(text.length() - 1)));
        }
    }

    private List<String> parentTitles(List<Document> documents) {
        return documents.stream().map(document -> String.valueOf(document.getMetadata().get("parentTitle")))
                .toList();
    }

    private List<Document> addedDocuments() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Document>> captor = ArgumentCaptor.forClass(List.class);
        verify(vectorStore, org.mockito.Mockito.atLeastOnce()).add(captor.capture());
        return captor.getValue();
    }
}
