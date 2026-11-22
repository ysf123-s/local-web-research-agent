package com.dataresearch.agent.service;

import org.jsoup.Connection;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 在大小限制内抓取公开 HTML 网页，并选取原文段落作为证据。 */
@Service
public final class WebPageFetcher {

    // 版本号（如 4.0、3.0.6）单独作为查询词，否则会因为每段都不足三个字符被忽略。
    private static final Pattern QUERY_TERM = Pattern.compile("[\\p{IsHan}]+|\\d+(?:\\.\\d+)+|[a-zA-Z0-9]{3,}");
    // 紧跟产品名的版本号（如 PostgreSQL 13、PG13、Java 17）也作为查询词；单个数字太常见，不加入。
    private static final Pattern NAMED_NUMBER = Pattern.compile("[a-z][a-z+#-]*\\s?(\\d{1,3}(?:\\.\\d+)*)(?![\\d.])");
    private static final Pattern NUMERIC = Pattern.compile("\\d+(?:\\.\\d+)*");
    private static final Pattern MARKDOWN_SEPARATOR = Pattern.compile("\\s*\\|?\\s*:?-{3,}:?\\s*(\\|\\s*:?-{3,}:?\\s*)*\\|?\\s*");
    private static final int MAX_PASSAGES = 3;
    static final int MAX_PASSAGE_CHARS = 700;
    static final int MAX_REDIRECTS = 3;

    private final int timeoutMillis;
    private final int maxBodyBytes;
    private final UrlGuard urlGuard;

    @Autowired
    public WebPageFetcher(
            @Value("${research.web-search.page-timeout-millis:5000}") int timeoutMillis,
            @Value("${research.web-search.page-max-bytes:262144}") int maxBodyBytes) {
        this(timeoutMillis, maxBodyBytes, WebPageFetcher::validatePublicUrl);
    }

    /** 供测试替换校验逻辑：允许本地模拟服务器通过，同时继续检查其他每次跳转。 */
    WebPageFetcher(int timeoutMillis, int maxBodyBytes, UrlGuard urlGuard) {
        if (timeoutMillis < 1 || maxBodyBytes < 1024) {
            throw new IllegalArgumentException("网页抓取超时和正文大小必须为正数");
        }
        this.timeoutMillis = timeoutMillis;
        this.maxBodyBytes = maxBodyBytes;
        this.urlGuard = urlGuard;
    }

    @FunctionalInterface
    interface UrlGuard {
        void check(String url) throws Exception;
    }

    /** 检查 URL 是否通过与每次抓取跳转前相同的公开地址校验。 */
    public boolean allowsUrl(String url) {
        try {
            urlGuard.check(url);
            return true;
        }
        catch (Exception exception) {
            return false;
        }
    }

    public AiSearchService.WebSource fetch(AiSearchService.WebSource candidate, String query) {
        return fetch(candidate, query, timeoutMillis);
    }

    /**
     * timeLimitMillis 限制直接抓取的总时长，包含全部重定向跳转；
     * 无论调用方给出多大的时限，都不能超过 page-timeout-millis。
     */
    public AiSearchService.WebSource fetch(AiSearchService.WebSource candidate, String query,
            long timeLimitMillis) {
        try {
            long limit = Math.min(timeoutMillis, Math.max(0, timeLimitMillis));
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(limit);
            Connection.Response response = followRedirects(candidate.url(), deadline);
            String contentType = response.contentType();
            if (response.statusCode() < 200 || response.statusCode() >= 300
                    || contentType == null || !contentType.toLowerCase(Locale.ROOT).startsWith("text/html")) {
                return candidate.failed("网页不是可读取的 HTML 正文（HTTP " + response.statusCode() + "）");
            }
            Document page = response.parse();
            String passage = extractEvidence(page, query);
            if (passage.isBlank()) {
                return candidate.failed("网页正文为空或没有可提取的段落");
            }
            String title = candidate.title().isBlank() ? page.title() : candidate.title();
            return AiSearchService.WebSource.verified(
                    title, candidate.url(), candidate.snippet(), candidate.publishedAt(), passage, "jsoup");
        }
        catch (Exception exception) {
            // 抓页失败时保留搜索片段，但不能将片段标记为已成功抓取的网页原文。
            String detail = exception.getMessage() == null ? exception.getClass().getSimpleName()
                    : exception.getMessage();
            return candidate.failed(detail.length() > 200 ? detail.substring(0, 200) : detail);
        }
    }

    /**
     * 手动跟随重定向，最多跳转 MAX_REDIRECTS 次。关闭 Jsoup 自带的重定向跟随，
     * 避免它在首次请求之后跳过每一跳的公开地址校验。
     * 全部跳转共用同一截止时间，避免多次缓慢重定向成倍增加等待。
     */
    private Connection.Response followRedirects(String startUrl, long deadline) throws Exception {
        String url = startUrl;
        for (int hop = 0; ; hop++) {
            urlGuard.check(url);
            long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            if (remaining < 1) {
                throw new IllegalStateException("网页直连抓取超过时间上限");
            }
            Connection.Response response = Jsoup.connect(url)
                    .userAgent("LocalWebResearchAgent/1.0 (evidence fetch)")
                    .timeout((int) remaining)
                    .maxBodySize(maxBodyBytes)
                    .followRedirects(false)
                    .ignoreHttpErrors(true)
                    .ignoreContentType(true)
                    .execute();
            int status = response.statusCode();
            if (status < 300 || status >= 400 || status == 304) {
                return response;
            }
            String location = response.header("Location");
            if (location == null || location.isBlank()) {
                throw new IllegalStateException("网页重定向缺少 Location（HTTP " + status + "）");
            }
            if (hop >= MAX_REDIRECTS) {
                throw new IllegalStateException("网页重定向超过 " + MAX_REDIRECTS + " 次");
            }
            url = URI.create(url).resolve(location.strip()).toString();
        }
    }

    static void validatePublicUrl(String rawUrl) throws Exception {
        URI uri = URI.create(rawUrl == null ? "" : rawUrl);
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || host == null || uri.getRawUserInfo() != null
                || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            throw new IllegalArgumentException("只允许没有账号信息的 HTTP(S) 网页地址");
        }
        int port = uri.getPort();
        if (port != -1 && port != (scheme.equalsIgnoreCase("https") ? 443 : 80)) {
            throw new IllegalArgumentException("网页地址包含非标准端口");
        }
        String normalizedHost = host.toLowerCase(Locale.ROOT);
        if (normalizedHost.equals("localhost") || normalizedHost.endsWith(".localhost")
                || normalizedHost.endsWith(".local")) {
            throw new IllegalArgumentException("不允许访问本地网页地址");
        }
        InetAddress[] addresses = InetAddress.getAllByName(host);
        if (addresses.length == 0) {
            throw new IllegalArgumentException("网页域名未解析到地址");
        }
        for (InetAddress address : addresses) {
            if (!isPublicAddress(address)) {
                throw new IllegalArgumentException("网页域名解析到非公网地址");
            }
        }
    }

    private static boolean isPublicAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return false;
        }
        if (address instanceof Inet6Address) {
            return (address.getAddress()[0] & 0xE0) == 0x20; // 全球单播地址范围 2000::/3。
        }
        if (!(address instanceof Inet4Address)) {
            return false;
        }
        byte[] raw = address.getAddress();
        int a = raw[0] & 255;
        int b = raw[1] & 255;
        int c = raw[2] & 255;
        return a > 0 && a < 224 && a != 127
                && !(a == 100 && b >= 64 && b <= 127)
                && !(a == 169 && b == 254)
                && !(a == 172 && b >= 16 && b <= 31)
                && !(a == 192 && (b == 0 || b == 168 || (b == 88 && c == 99)))
                && !(a == 198 && (b == 18 || b == 19 || (b == 51 && c == 100)))
                && !(a == 203 && b == 0 && c == 113);
    }

    static String extractEvidence(Document page, String query) {
        page.select("script, style, nav, header, footer, aside, form, noscript, svg").remove();
        Element main = page.selectFirst("main, article, body");
        if (main == null) {
            return "";
        }
        List<TextBlock> blocks = new ArrayList<>();
        // 表格按行取：单元格单独成块时，版本号、日期这类短单元格会被长度规则丢掉，留下的单元格也失去所在行的含义。
        for (Element element : main.select("p, li, h1, h2, h3, tr")) {
            // 单元格里的段落、列表和嵌套表格已经包含在所在行里。
            if (element.closest("td, th") != null) continue;
            String tag = element.normalName();
            blocks.add(tag.equals("tr") ? tableRow(element) : new TextBlock(element.text(),
                    tag.equals("h1") || tag.equals("h2") || tag.equals("h3"), false));
        }
        String passage = rankPassages(blocks, query);
        if (!passage.isBlank()) {
            return passage;
        }
        String body = main.text().strip().replaceAll("\\s+", " ");
        return selectPassage(body, queryTerms(query));
    }

    /**
     * 对已提取的纯文本（例如 Tavily Extract 的输出）使用与 {@link #extractEvidence} 相同的选择规则：
     * 按空行或换行拆分，并保留原文段落。
     */
    static String extractEvidenceFromText(String text, String query) {
        if (text == null || text.isBlank()) {
            return "";
        }
        List<TextBlock> blocks = new ArrayList<>();
        String[] lines = text.split("\\R");
        List<String> headers = List.of();
        for (int i = 0; i < lines.length; i++) {
            if (MARKDOWN_SEPARATOR.matcher(lines[i]).matches()) continue;
            List<String> cells = markdownCells(lines[i]);
            if (cells.isEmpty()) {
                headers = List.of();
                blocks.add(new TextBlock(lines[i], false, false));
            }
            else if (i + 1 < lines.length && MARKDOWN_SEPARATOR.matcher(lines[i + 1]).matches()) {
                headers = cells;
            }
            else {
                blocks.add(row(headers, cells));
            }
        }
        String passage = rankPassages(blocks, query);
        if (!passage.isBlank()) {
            return passage;
        }
        String body = text.strip().replaceAll("\\s+", " ");
        return selectPassage(body, queryTerms(query));
    }

    /** 保留较长正文块及相关的短 HTML 标题；选出 MAX_PASSAGES 个段落，按网页原始顺序排列。 */
    private static String rankPassages(List<TextBlock> blocks, String query) {
        List<Passage> passages = new ArrayList<>();
        Set<String> terms = queryTerms(query);
        int index = 0;
        for (TextBlock block : blocks) {
            String value = block.text().strip().replaceAll("\\s+", " ");
            if (value.length() >= 30 || block.tableRow() || (block.heading() && score(value, terms) > 0)) {
                passages.add(new Passage(index++, selectPassage(value, terms), block.tableRow()));
            }
        }
        if (passages.isEmpty()) {
            return "";
        }
        // 逐个挑选：先看能补上多少尚未命中的查询词，再看命中的不同词数和出现次数，同分取靠前的段落。
        // 只按总命中数排序时，几段重复产品名的标题和介绍会挤掉含其他关键条件的段落（例如表格行）。
        // 不含任何查询词的表格行不拿来凑数：它们脱离问题后只会误导（例如问 13 版却给出第一行的 19 版）。
        List<Passage> remaining = new ArrayList<>(passages.stream()
                .filter(p -> !p.tableRow() || score(p.text(), terms) > 0).toList());
        List<Passage> chosen = new ArrayList<>();
        Set<String> covered = new HashSet<>();
        while (chosen.size() < MAX_PASSAGES && !remaining.isEmpty()) {
            Passage best = remaining.stream().max(Comparator
                    .<Passage>comparingInt(p -> score(p.text(), terms) - score(p.text(), covered))
                    .thenComparingInt(p -> score(p.text(), terms))
                    .thenComparingInt(p -> occurrences(p.text(), terms))
                    .thenComparing(Comparator.comparingInt(Passage::index).reversed())).orElseThrow();
            remaining.remove(best);
            chosen.add(best);
            String lower = best.text().toLowerCase(Locale.ROOT);
            terms.stream().filter(term -> matches(lower, term) > 0).forEach(covered::add);
        }
        return chosen.stream()
                .sorted(Comparator.comparingInt(Passage::index))
                .map(Passage::text)
                .collect(java.util.stream.Collectors.joining("\n"));
    }

    /** 先在完整文本块中选择内容，再限制长度；每个候选片段都保持为连续的原文。 */
    private static String selectPassage(String text, Set<String> terms) {
        if (text.length() <= MAX_PASSAGE_CHARS || score(text, terms) == 0) {
            return text.substring(0, Math.min(text.length(), MAX_PASSAGE_CHARS));
        }
        BreakIterator sentences = BreakIterator.getSentenceInstance(Locale.ROOT);
        sentences.setText(text);
        String best = "";
        int bestScore = -1;
        int bestSentenceScore = -1;
        for (int start = 0; start < text.length();) {
            int next = sentences.following(start);
            int sentenceScore = score(text.substring(start, next), terms);
            String candidate;
            if (next - start > MAX_PASSAGE_CHARS) {
                candidate = selectLongSentenceWindow(text.substring(start, next), terms);
            }
            else {
                int contextStart = Math.max(0, start - (MAX_PASSAGE_CHARS - (next - start)) / 2);
                int windowStart = contextStart == 0 ? 0 : sentences.following(contextStart - 1);
                int limit = Math.min(text.length(), windowStart + MAX_PASSAGE_CHARS);
                int end = limit == text.length() ? limit : sentences.preceding(limit + 1);
                candidate = text.substring(windowStart, end).strip();
            }
            int candidateScore = score(candidate, terms);
            if (candidateScore > bestScore
                    || (candidateScore == bestScore && sentenceScore > bestSentenceScore)) {
                best = candidate;
                bestScore = candidateScore;
                bestSentenceScore = sentenceScore;
            }
            start = next;
        }
        return best;
    }

    /** 单句过长、无法完整保留时，保留命中查询词左右的上下文。 */
    private static String selectLongSentenceWindow(String text, Set<String> terms) {
        Set<Integer> starts = new TreeSet<>();
        for (String term : terms) {
            Matcher matches = Pattern.compile(Pattern.quote(term),
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(text);
            while (matches.find()) {
                starts.add(Math.max(0, Math.min(text.length() - MAX_PASSAGE_CHARS,
                        matches.start() - MAX_PASSAGE_CHARS / 2)));
            }
        }
        String best = text.substring(0, MAX_PASSAGE_CHARS);
        int bestScore = -1;
        for (int start : starts) {
            String candidate = text.substring(start, start + MAX_PASSAGE_CHARS).strip();
            int candidateScore = score(candidate, terms);
            if (candidateScore > bestScore) {
                best = candidate;
                bestScore = candidateScore;
            }
        }
        return best;
    }

    /**
     * 统计文本中命中的不同查询词数量。0 表示段落与查询无关，
     * 例如正文在 page-max-bytes 处被截断后，只剩下导航文字。
     */
    static int relevance(String text, String query) {
        return score(text == null ? "" : text, queryTerms(query));
    }

    private static Set<String> queryTerms(String query) {
        Set<String> terms = new HashSet<>();
        String lower = query == null ? "" : query.toLowerCase(Locale.ROOT);
        Matcher named = NAMED_NUMBER.matcher(lower);
        while (named.find()) {
            if (named.group(1).length() >= 2) terms.add(named.group(1));
        }
        Matcher matcher = QUERY_TERM.matcher(lower);
        while (matcher.find()) {
            String token = matcher.group();
            if (Character.UnicodeScript.of(token.codePointAt(0)) == Character.UnicodeScript.HAN) {
                for (int i = 0; i < token.length() - 1; i++) {
                    terms.add(token.substring(i, i + 2));
                }
            }
            else {
                terms.add(token);
            }
        }
        return terms;
    }

    private static int score(String passage, Set<String> terms) {
        String lower = passage.toLowerCase(Locale.ROOT);
        int score = 0;
        for (String term : terms) {
            if (matches(lower, term) > 0) score++;
        }
        return score;
    }

    private static int occurrences(String passage, Set<String> terms) {
        String lower = passage.toLowerCase(Locale.ROOT);
        return terms.stream().mapToInt(term -> matches(lower, term)).sum();
    }

    /** 词在文本中出现的次数。数字和版本号按完整数字计：13 不算 2013、130 里的，但算 13.23（13 的小版本）里的。 */
    private static int matches(String lower, String term) {
        boolean numeric = NUMERIC.matcher(term).matches();
        int count = 0;
        for (int i = lower.indexOf(term); i >= 0; i = lower.indexOf(term, i + 1)) {
            int end = i + term.length();
            if (!numeric || ((i == 0 || !(Character.isDigit(lower.charAt(i - 1)) || lower.charAt(i - 1) == '.'))
                    && (end == lower.length() || !Character.isDigit(lower.charAt(end))))) {
                count++;
            }
        }
        return count;
    }

    /** 一行表格合成一个块：首行全是表头单元格时写成“表头: 值”，用 | 分隔；表头行本身不单独成块。 */
    private static TextBlock tableRow(Element row) {
        Element table = row.closest("table");
        Element first = table == null ? null : table.getElementsByTag("tr").stream()
                .filter(tr -> tr.closest("table") == table).findFirst().orElse(null);
        List<Element> cells = cells(row);
        boolean headerRow = first != null && cells(first).stream().allMatch(cell -> cell.normalName().equals("th"));
        if (headerRow && first == row) return new TextBlock("", false, false);
        List<String> headers = headerRow ? cells(first).stream().map(cell -> cell.text()).toList() : List.of();
        return row(headers, cells.stream().map(cell -> cell.text()).toList());
    }

    private static List<Element> cells(Element row) {
        return row.children().stream()
                .filter(cell -> cell.normalName().equals("td") || cell.normalName().equals("th")).toList();
    }

    /** 两个以上非空单元格的行即使很短也保留；只有一个单元格时（例如用表格排版的正文）按普通段落处理。 */
    private static TextBlock row(List<String> headers, List<String> cells) {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < cells.size(); i++) {
            String value = cells.get(i).strip().replaceAll("\\s+", " ");
            if (value.isEmpty()) continue;
            String header = headers.size() == cells.size() ? headers.get(i).strip().replaceAll("\\s+", " ") : "";
            parts.add(header.isEmpty() || header.equals(value) ? value : header + ": " + value);
        }
        return new TextBlock(String.join(" | ", parts), false, parts.size() >= 2);
    }

    /** Markdown 表格行（以 | 开头）拆成单元格；不是表格行时返回空列表。 */
    private static List<String> markdownCells(String line) {
        String value = line.strip();
        if (!value.startsWith("|")) return List.of();
        value = value.substring(1);
        if (value.endsWith("|")) value = value.substring(0, value.length() - 1);
        List<String> cells = java.util.Arrays.stream(value.split("\\|", -1)).map(String::strip).toList();
        return cells.size() >= 2 ? cells : List.of();
    }

    private record TextBlock(String text, boolean heading, boolean tableRow) {
    }

    private record Passage(int index, String text, boolean tableRow) {
    }
}
