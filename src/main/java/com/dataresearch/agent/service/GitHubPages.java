package com.dataresearch.agent.service;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * GitHub 的发布页、标签页和文件页主要由脚本渲染，直接抓 HTML 只能拿到零散文字
 * （2026-11-21 评测中，Spring Boot 发布页只抽到几条 issue 标题，pgvector 的 CHANGELOG 只剩第一个标题）。
 * 这几类地址改读同一仓库公开的 Atom 订阅或原始文件。不用 REST API：匿名调用每小时只有 60 次，且按出口 IP 共享。
 */
final class GitHubPages {

    private static final Pattern REPO_PART = Pattern.compile("[A-Za-z0-9._-]+");
    private static final Pattern VERSION = Pattern.compile("(\\d+(?:[._]\\d+)*)(.*)");
    private static final Pattern PRERELEASE = Pattern.compile(
            "(?i)^[-._+]?(rc|m\\d|milestone|alpha|beta|pre|preview|snapshot|dev|ea|nightly|canary)");
    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'");
    private static final int MAX_LISTED = 8;
    private static final int MAX_NOTES_CHARS = 1400;

    private GitHubPages() {
    }

    enum Kind { RELEASES, RELEASE, TAGS, BLOB }

    /** tag 为解码后的标签名（只用于 RELEASE）；path 为保持原样编码的“分支/文件路径”（只用于 BLOB）。 */
    record Target(Kind kind, String owner, String repo, String tag, String path) {

        String sourceUrl() {
            String base = "https://github.com/" + owner + "/" + repo;
            return switch (kind) {
                case RELEASES, RELEASE -> base + "/releases.atom";
                case TAGS -> base + "/tags.atom";
                case BLOB -> "https://raw.githubusercontent.com/" + owner + "/" + repo + "/" + path;
            };
        }

        String fetchedBy() {
            return kind == Kind.BLOB ? "github-raw" : "github-atom";
        }

        /** 返回空字符串表示这份内容不能作证据，调用方改按普通网页抓取。 */
        String evidence(String body, String query, String snippet, LocalDate today) {
            if (kind == Kind.BLOB) {
                return WebPageFetcher.extractEvidenceFromText(body, query, snippet);
            }
            List<Entry> entries = entries(body);
            if (entries.isEmpty()) return "";
            String summary = summary(this, entries, today);
            if (kind != Kind.RELEASE) return summary;
            Entry entry = entries.stream().filter(e -> e.tag().equals(tag)).findFirst().orElse(null);
            if (entry == null) return "";
            String notes = entry.contentHtml().isBlank() ? ""
                    : WebPageFetcher.extractEvidence(Jsoup.parse(entry.contentHtml()), query, snippet);
            if (notes.length() > MAX_NOTES_CHARS) notes = notes.substring(0, MAX_NOTES_CHARS) + "…";
            boolean prerelease = version(entry.tag()).map(Version::prerelease).orElse(false);
            return "GitHub 发布 " + entry.tag() + "（标题：" + entry.title() + "）：条目时间 " + minute(entry.updated())
                    + "，按标签命名为" + (prerelease ? "预发布" : "正式版本") + "。\n"
                    + (notes.isBlank() ? "" : "发布说明摘录：" + notes + "\n") + summary;
        }
    }

    record Entry(String tag, String title, String updated, String contentHtml) {
    }

    record Version(List<Integer> numbers, boolean prerelease) {
    }

    static Optional<Target> target(String url) {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url.strip());
        }
        catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (!(host.equals("github.com") || host.equals("www.github.com")) || uri.getRawPath() == null) {
            return Optional.empty();
        }
        String[] parts = uri.getRawPath().replaceAll("^/+|/+$", "").split("/");
        if (parts.length < 3 || !REPO_PART.matcher(parts[0]).matches() || !REPO_PART.matcher(parts[1]).matches()
                || Arrays.stream(parts).anyMatch(part -> part.isEmpty() || part.equals(".") || part.equals(".."))) {
            return Optional.empty();
        }
        String owner = parts[0];
        String repo = parts[1];
        if (parts[2].equals("releases") && parts.length == 3) {
            return Optional.of(new Target(Kind.RELEASES, owner, repo, "", ""));
        }
        if (parts[2].equals("releases") && parts.length == 5 && parts[3].equals("tag")) {
            return Optional.of(new Target(Kind.RELEASE, owner, repo, decode(parts[4]), ""));
        }
        if (parts[2].equals("tags") && parts.length == 3) {
            return Optional.of(new Target(Kind.TAGS, owner, repo, "", ""));
        }
        if (parts[2].equals("blob") && parts.length >= 5) {
            return Optional.of(new Target(Kind.BLOB, owner, repo, "",
                    String.join("/", Arrays.copyOfRange(parts, 3, parts.length))));
        }
        return Optional.empty();
    }

    static List<Entry> entries(String feed) {
        List<Entry> entries = new ArrayList<>();
        if (feed == null || feed.isBlank()) return entries;
        Document xml = Jsoup.parse(feed, "", Parser.xmlParser());
        for (Element entry : xml.select("entry")) {
            String title = text(entry.selectFirst("title"));
            Element link = entry.selectFirst("link[href]");
            String href = link == null ? "" : link.attr("href");
            int marker = href.indexOf("/releases/tag/");
            String tag = marker >= 0 ? decode(href.substring(marker + "/releases/tag/".length())) : title;
            if (!tag.isBlank()) {
                entries.add(new Entry(tag, title, text(entry.selectFirst("updated")), text(entry.selectFirst("content"))));
            }
        }
        return entries;
    }

    /** 按标签解析版本号；带路径的标签（例如 Go 子模块的 pkg/v3.0.6）不是项目版本，不参与比较。 */
    static Optional<Version> version(String tag) {
        if (tag == null || tag.contains("/")) return Optional.empty();
        int start = 0;
        while (start < tag.length() && !Character.isDigit(tag.charAt(start))) start++;
        Matcher matcher = VERSION.matcher(tag.substring(start));
        if (start == tag.length() || !matcher.matches()) return Optional.empty();
        try {
            List<Integer> numbers = Arrays.stream(matcher.group(1).split("[._]")).map(Integer::valueOf).toList();
            return Optional.of(new Version(numbers, PRERELEASE.matcher(matcher.group(2)).find()));
        }
        catch (NumberFormatException exception) {
            return Optional.empty();
        }
    }

    static int compare(Version left, Version right) {
        for (int i = 0; i < Math.max(left.numbers().size(), right.numbers().size()); i++) {
            int a = i < left.numbers().size() ? left.numbers().get(i) : 0;
            int b = i < right.numbers().size() ? right.numbers().get(i) : 0;
            if (a != b) return Integer.compare(a, b);
        }
        return 0;
    }

    /**
     * 最新正式版按版本号最高的正式版本给出，不看 GitHub 的 Latest 标记：标记由维护者设置，可能落后
     * （2026-11-21 Spring Boot 已发布 4.2.0，Latest 仍标在 4.1.2 上）。
     */
    private static String summary(Target target, List<Entry> entries, LocalDate today) {
        List<Entry> stable = new ArrayList<>();
        List<Entry> prerelease = new ArrayList<>();
        for (Entry entry : entries) {
            version(entry.tag()).ifPresent(version -> (version.prerelease() ? prerelease : stable).add(entry));
        }
        stable.sort(Comparator.comparing((Entry entry) -> version(entry.tag()).orElseThrow(), GitHubPages::compare)
                .reversed());
        boolean tags = target.kind() == Kind.TAGS;
        StringBuilder text = new StringBuilder("GitHub ").append(tags ? "标签" : "发布").append("订阅（")
                .append(tags ? "tags.atom" : "releases.atom").append("，读取于 ").append(today).append(" UTC）：")
                .append(target.owner()).append('/').append(target.repo()).append(" 最近 ").append(entries.size())
                .append(" 个条目，条目时间取订阅中的 updated 字段。\n");
        if (stable.isEmpty()) {
            text.append("其中没有按标签命名判断为正式版本的条目。\n");
        }
        else {
            text.append("其中版本号最高的正式版本：").append(stable.get(0).tag()).append("（")
                    .append(minute(stable.get(0).updated())).append("）。\n")
                    .append("正式版本（按版本号从高到低）：").append(list(stable)).append('\n');
        }
        if (!prerelease.isEmpty()) {
            text.append("预发布（标签含 RC、M、beta 等）：").append(list(prerelease)).append('\n');
        }
        return text.toString().strip();
    }

    private static String list(List<Entry> entries) {
        return entries.stream().limit(MAX_LISTED)
                .map(entry -> entry.tag() + "（" + day(entry.updated()) + "）")
                .collect(Collectors.joining("；"));
    }

    private static String minute(String timestamp) {
        try {
            return OffsetDateTime.parse(timestamp).withOffsetSameInstant(ZoneOffset.UTC).format(MINUTE);
        }
        catch (DateTimeParseException exception) {
            return timestamp;
        }
    }

    private static String day(String timestamp) {
        return timestamp.length() >= 10 ? timestamp.substring(0, 10) : timestamp;
    }

    private static String text(Element element) {
        return element == null ? "" : element.text().strip();
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8);
        }
        catch (IllegalArgumentException exception) {
            return value;
        }
    }
}
