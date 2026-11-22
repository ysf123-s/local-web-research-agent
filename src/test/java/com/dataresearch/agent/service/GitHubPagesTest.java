package com.dataresearch.agent.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GitHubPagesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 21);

    @Test
    void mapsReleaseTagAndBlobPagesToFeedsAndRawFiles() {
        var releases = GitHubPages.target("https://github.com/spring-projects/spring-boot/releases/").orElseThrow();
        assertEquals("https://github.com/spring-projects/spring-boot/releases.atom", releases.sourceUrl());
        assertEquals("github-atom", releases.fetchedBy());

        var release = GitHubPages.target("https://github.com/milvus-io/milvus/releases/tag/pkg%2Fv3.0.6").orElseThrow();
        assertEquals(GitHubPages.Kind.RELEASE, release.kind());
        assertEquals("pkg/v3.0.6", release.tag());
        assertEquals("https://github.com/milvus-io/milvus/releases.atom", release.sourceUrl());

        assertEquals("https://github.com/pgvector/pgvector/tags.atom",
                GitHubPages.target("https://www.github.com/pgvector/pgvector/tags?after=v0.8.0").orElseThrow().sourceUrl());

        var blob = GitHubPages.target("https://github.com/pgvector/pgvector/blob/master/docs/CHANGE%20LOG.md").orElseThrow();
        assertEquals("https://raw.githubusercontent.com/pgvector/pgvector/master/docs/CHANGE%20LOG.md", blob.sourceUrl());
        assertEquals("github-raw", blob.fetchedBy());

        for (String other : List.of("https://github.com/pgvector/pgvector", "https://github.com/o/r/issues/1",
                "https://gitlab.com/o/r/releases", "https://github.com/o/r/blob/master/../secret",
                "https://github.com/o/r/releases/latest", "not a url")) {
            assertTrue(GitHubPages.target(other).isEmpty(), other);
        }
    }

    @Test
    void releaseFeedReportsTheHighestStableVersionNotTheNewestEntry() {
        // 2026-11-19 Spring Boot 同时发布 4.2.0、4.1.3、4.0.10，4.1.3 晚一分钟，按条目时间会误认 4.1.3 为最新。
        String feed = feed(
                entry("v4.1.3", "v4.1.3", "2026-11-19T22:01:00Z"),
                entry("v4.0.10", "v4.0.10", "2026-11-19T22:00:34Z"),
                entry("v4.2.0", "v4.2.0", "2026-11-19T22:00:24Z"),
                entry("v4.2.0-RC2", "v4.2.0-RC2", "2026-11-05T13:53:44Z"),
                entry("v4.1.2", "v4.1.2", "2026-10-22T21:33:12Z"));

        String evidence = GitHubPages.target("https://github.com/spring-projects/spring-boot/releases").orElseThrow()
                .evidence(feed, "Spring Boot 最新正式版本", "", TODAY);

        assertTrue(evidence.contains("读取于 2026-11-21 UTC"), evidence);
        assertTrue(evidence.contains("其中版本号最高的正式版本：v4.2.0（2026-11-19 22:00 UTC）"), evidence);
        assertTrue(evidence.contains("正式版本（按版本号从高到低）：v4.2.0（2026-11-19）；v4.1.3（2026-11-19）；v4.1.2（2026-10-22）；v4.0.10"),
                evidence);
        assertTrue(evidence.contains("预发布（标签含 RC、M、beta 等）：v4.2.0-RC2（2026-11-05）"), evidence);
    }

    @Test
    void submoduleTagsDoNotCountAsProjectVersions() {
        String feed = feed(
                entry("v3.0.6", "milvus-3.0.6", "2026-11-11T08:06:25Z"),
                entry("pkg%2Fv3.0.7", "pkg/v3.0.7: fix: load hints", "2026-11-12T08:14:02Z"));

        String evidence = GitHubPages.target("https://github.com/milvus-io/milvus/releases").orElseThrow()
                .evidence(feed, "Milvus latest release", "", TODAY);

        assertTrue(evidence.contains("其中版本号最高的正式版本：v3.0.6（2026-11-11 08:06 UTC）"), evidence);
        assertFalse(evidence.contains("pkg/v3.0.7"), evidence);
    }

    @Test
    void releaseTagPageAddsItsNotesAndFallsBackWhenTheTagIsNotInTheFeed() {
        String feed = feed(entry("v3.0.6", "milvus-3.0.6", "2026-11-11T08:06:25Z",
                "&lt;p&gt;This is a stable release for Milvus 3.0 with bug fixes for the query node.&lt;/p&gt;"));
        var page = GitHubPages.target("https://github.com/milvus-io/milvus/releases/tag/v3.0.6").orElseThrow();

        String evidence = page.evidence(feed, "Milvus 3.0.6 stable release", "", TODAY);

        assertTrue(evidence.startsWith("GitHub 发布 v3.0.6（标题：milvus-3.0.6）：条目时间 2026-11-11 08:06 UTC，按标签命名为正式版本。"),
                evidence);
        assertTrue(evidence.contains("发布说明摘录：This is a stable release for Milvus 3.0"), evidence);
        assertEquals("", GitHubPages.target("https://github.com/milvus-io/milvus/releases/tag/v2.0.0").orElseThrow()
                .evidence(feed, "Milvus", "", TODAY));
        assertEquals("", page.evidence("<html>not a feed</html>", "Milvus", "", TODAY));
    }

    @Test
    void parsesVersionNumbersAndPrereleaseSuffixes() {
        assertEquals(List.of(19, 0), GitHubPages.version("REL_19_0").orElseThrow().numbers());
        assertTrue(GitHubPages.version("REL_19_RC2").orElseThrow().prerelease());
        assertTrue(GitHubPages.version("v2026.1.0-M1").orElseThrow().prerelease());
        assertFalse(GitHubPages.version("v4.2.0.RELEASE").orElseThrow().prerelease());
        assertFalse(GitHubPages.version("milvus-3.0.6").orElseThrow().prerelease());
        assertTrue(GitHubPages.version("nightly").isEmpty());
        assertTrue(GitHubPages.compare(GitHubPages.version("v4.0.10").orElseThrow(),
                GitHubPages.version("v4.2.0").orElseThrow()) < 0);
    }

    private static String feed(String... entries) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><feed xmlns=\"http://www.w3.org/2005/Atom\">"
                + String.join("", entries) + "</feed>";
    }

    private static String entry(String tag, String title, String updated) {
        return entry(tag, title, updated, "");
    }

    private static String entry(String tag, String title, String updated, String content) {
        return "<entry><updated>" + updated + "</updated><link rel=\"alternate\" type=\"text/html\" "
                + "href=\"https://github.com/o/r/releases/tag/" + tag + "\"/><title>" + title + "</title>"
                + "<content type=\"html\">" + content + "</content></entry>";
    }
}