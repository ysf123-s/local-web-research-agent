package com.dataresearch.agent.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;

/**
 * 仅抓取本次 AI 搜索候选结果中选中的 URL。
 * 先直接使用 Jsoup 抓取；失败后，按顺序通过已启用的提取器读取同一个公开 URL，
 * 先 Tavily Extract，再 Exa Contents，直到获得可用段落。
 * 所有路径都只保留原文段落。
 * 单个 URL 核查的总时长预算为 page-check-budget-millis。
 */
@Service
public final class WebSourceCheckService {

    public static final int MAX_PAGES_PER_ROUND = 2;
    /** SIMPLE 在一轮或两轮来源核查中共用此数量上限；失败的网页也占用数量。 */
    public static final int MAX_SIMPLE_PAGES = 2;
    static final long DEFAULT_CHECK_BUDGET_MILLIS = 10000;
    /** 剩余时间低于此值时，Tavily 往返请求（已观察到耗时 0.6～3 秒）难以完成，因此跳过。 */
    static final long MIN_FALLBACK_MILLIS = 2000;
    /** 并行核查在单页预算之外额外等待的宽限时间，超出后放弃等待该页。 */
    static final long ROUND_GRACE_MILLIS = 2000;

    private static final int MAX_ERROR_CHARS = 400;

    private final WebPageFetcher pageFetcher;
    /** 直接抓取失败后按顺序尝试：先 Tavily Extract，再 Exa Contents。 */
    private final List<PageTextExtractor> extractors;
    private final long checkBudgetMillis;
    private final LongSupplier clock;

    public WebSourceCheckService(WebPageFetcher pageFetcher) {
        this(pageFetcher, List.of(), DEFAULT_CHECK_BUDGET_MILLIS, System::nanoTime);
    }

    public WebSourceCheckService(WebPageFetcher pageFetcher, PageTextExtractor extractor) {
        this(pageFetcher, extractor == null ? List.of() : List.of(extractor),
                DEFAULT_CHECK_BUDGET_MILLIS, System::nanoTime);
    }

    /** Spring 按 @Order 排序后，注入所有 PageTextExtractor 实例。 */
    @Autowired
    public WebSourceCheckService(WebPageFetcher pageFetcher, List<PageTextExtractor> extractors,
            @Value("${research.web-search.page-check-budget-millis:10000}") long checkBudgetMillis) {
        this(pageFetcher, extractors, checkBudgetMillis, System::nanoTime);
    }

    /** 供测试替换时钟：与 System.nanoTime() 一样，返回纳秒数。 */
    WebSourceCheckService(WebPageFetcher pageFetcher, List<PageTextExtractor> extractors,
            long checkBudgetMillis, LongSupplier clock) {
        if (checkBudgetMillis < 1) {
            throw new IllegalArgumentException("page-check-budget-millis 必须大于 0");
        }
        this.pageFetcher = pageFetcher;
        this.extractors = extractors == null ? List.of() : List.copyOf(extractors);
        this.checkBudgetMillis = checkBudgetMillis;
        this.clock = clock;
    }

    // 整理“候选人”url和“需要的名单”URL，从候选人的名单中筛选还没有抓到网页正文的且在需要的名单中的Url
    public List<AiSearchService.WebSource> selectCandidates(
            List<AiSearchService.WebSource> candidates, List<String> requestedUrls) {
        if (candidates == null || requestedUrls == null || requestedUrls.isEmpty()) {
            return List.of();
        }
        Set<String> requested = new LinkedHashSet<>();
        for (String url : requestedUrls) {
            if (url != null && !url.isBlank()) {
                requested.add(UrlKeys.key(url));
            }
            if (requested.size() == MAX_PAGES_PER_ROUND) {
                break;
            }
        }
        List<AiSearchService.WebSource> selected = new ArrayList<>();
        Set<String> added = new LinkedHashSet<>();
        for (AiSearchService.WebSource candidate : candidates) {
            if (candidate == null || candidate.url().isBlank()
                    || candidate.isVerified() || "FAILED".equals(candidate.fetchStatus())) {
                continue;
            }
            String key = UrlKeys.key(candidate.url());
            if (requested.contains(key) && added.add(key)) {
                selected.add(candidate);
                if (selected.size() == MAX_PAGES_PER_ROUND) {
                    break;
                }
            }
        }
        return List.copyOf(selected);
    }

    /**
     * 并行核查选中的候选来源，按输入顺序返回结果。
     * 本轮最多等待 page-check-budget-millis 加上一段短暂的宽限时间；
     * 之后仍未结束的网页标记为 FAILED，例如不受套接字超时限制的 DNS 解析。
     */
    public List<AiSearchService.WebSource> fetchAll(List<AiSearchService.WebSource> candidates, String query) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        ExecutorService executor = Executors.newFixedThreadPool(candidates.size(), runnable -> {
            Thread thread = new Thread(runnable, "web-source-check");
            thread.setDaemon(true);
            return thread;
        });
        try {
            List<Future<AiSearchService.WebSource>> futures = new ArrayList<>();
            for (AiSearchService.WebSource candidate : candidates) {
                futures.add(executor.submit(() -> safeFetch(candidate, query)));
            }
            long deadline = System.nanoTime()
                    + TimeUnit.MILLISECONDS.toNanos(checkBudgetMillis + ROUND_GRACE_MILLIS);
            List<AiSearchService.WebSource> results = new ArrayList<>();
            for (int i = 0; i < candidates.size(); i++) {
                results.add(await(futures.get(i), candidates.get(i), deadline));
            }
            return List.copyOf(results);
        }
        finally {
            executor.shutdownNow();
        }
    }

    private AiSearchService.WebSource await(Future<AiSearchService.WebSource> future,
            AiSearchService.WebSource candidate, long deadline) {
        try {
            return future.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        }
        catch (TimeoutException exception) {
            future.cancel(true);
            return candidate.failed("网页核查超过 " + (checkBudgetMillis + ROUND_GRACE_MILLIS) + " ms");
        }
        catch (ExecutionException exception) {
            return candidate.failed(reason(exception.getCause()));
        }
        catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return candidate.failed("网页核查被中断");
        }
    }

    private AiSearchService.WebSource safeFetch(AiSearchService.WebSource candidate, String query) {
        try {
            return fetch(candidate, query);
        }
        catch (RuntimeException exception) {
            return candidate.failed(reason(exception));
        }
    }

    private static String reason(Throwable throwable) {
        if (throwable == null) {
            return "未知错误";
        }
        return throwable.getMessage() == null ? throwable.getClass().getSimpleName() : throwable.getMessage();
    }

    public AiSearchService.WebSource fetch(AiSearchService.WebSource candidate, String query) {
        long start = clock.getAsLong();
            AiSearchService.WebSource direct = pageFetcher.fetch(candidate, query, checkBudgetMillis);
        // 直连成功且正文至少命中一个查询词才算可用；命中为 0 多半是截断后只剩导航文字。
        // GitHub 订阅和原始文件不是截断后的导航文字，不按这条规则改用第三方提取。
        boolean weak = direct.isVerified() && !direct.fetchedBy().startsWith("github-")
                && WebPageFetcher.relevance(direct.content(), query) == 0;
        List<PageTextExtractor> available = extractors.stream().filter(PageTextExtractor::isAvailable).toList();
        if ((direct.isVerified() && !weak) || available.isEmpty()) {
            return direct;
        }
        // 内网/本地地址不交给第三方抓取：与直连抓取使用同一条公网校验。
        if (!pageFetcher.allowsUrl(candidate.url())) {
            return direct;
        }
        List<String> failures = new ArrayList<>();
        failures.add("直连抓取: " + (weak ? "正文与查询无关" : direct.fetchError()));
        for (int i = 0; i < available.size(); i++) {
            PageTextExtractor extractor = available.get(i);
            // 后备只能用本 URL 预算里剩下的时间；后面还有后备时给它留出最少时间。
            long remaining = checkBudgetMillis - TimeUnit.NANOSECONDS.toMillis(clock.getAsLong() - start);
            if (remaining < MIN_FALLBACK_MILLIS) {
                failures.add(extractor.name() + ": 剩余时间不足（" + Math.max(0, remaining) + " ms），未尝试");
                break;
            }
            boolean laterFallback = i < available.size() - 1;
            long limit = laterFallback
                    ? Math.max(MIN_FALLBACK_MILLIS, remaining - MIN_FALLBACK_MILLIS) : remaining;
            try {
                String text = extractor.extract(candidate.url(), limit);
                String passage = WebPageFetcher.extractEvidenceFromText(text, query, candidate.snippet());
                if (passage.isBlank()) {
                    failures.add(extractor.name() + ": 没有可提取的段落");
                    continue;
                }
                if (weak && WebPageFetcher.relevance(passage, query) == 0) {
                    failures.add(extractor.name() + ": 正文与查询无关");
                    continue;
                }
                return AiSearchService.WebSource.verified(candidate.title(), candidate.url(),
                        candidate.snippet(), candidate.publishedAt(), passage, extractor.name());
            }
            catch (RuntimeException exception) {
                failures.add(extractor.name() + ": " + reason(exception));
            }
        }
        // 直连拿到的内容虽然不相关,仍是网页原文,好过没有。
        return weak ? direct : candidate.failed(truncate(String.join("; ", failures)));
    }

    private static String truncate(String detail) {
        return detail.length() > MAX_ERROR_CHARS ? detail.substring(0, MAX_ERROR_CHARS) : detail;
    }
}
