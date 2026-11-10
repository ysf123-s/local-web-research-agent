package com.dataresearch.agent.service;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * 优先调用主供应商；遇到超时、额度不足、认证失败、5xx 或空结果等供应商故障时，
 * 使用同一查询调用后备供应商。输入无效时不重试。
 * 主供应商失败后，在 cooldown-millis 指定的冷却期内跳过它，避免每次搜索都增加同样的超时等待。
 * 每个结果都会记录实际提供服务的供应商。
 */
public final class FallbackAiSearchService implements AiSearchService {

    private static final int MAX_REASON_CHARS = 300;
    /** 当前没有冷却期。 */
    private static final long CLOSED = Long.MIN_VALUE;

    private final String primaryName;
    private final AiSearchService primary;
    private final String fallbackName;
    private final AiSearchService fallback;
    private final long cooldownMillis;
    private final LongSupplier clock;
    /** 跳过主供应商的截止时刻，单位为纳秒；CLOSED 表示应重新尝试主供应商。 */
    private final AtomicLong skipPrimaryUntil = new AtomicLong(CLOSED);
    private volatile String lastPrimaryFailure = "";

    /** fallback 可以为 null；此时主供应商的异常原样向上传递。 */
    public FallbackAiSearchService(String primaryName, AiSearchService primary,
            String fallbackName, AiSearchService fallback) {
        this(primaryName, primary, fallbackName, fallback, 0, System::nanoTime);
    }

    public FallbackAiSearchService(String primaryName, AiSearchService primary,
            String fallbackName, AiSearchService fallback, long cooldownMillis) {
        this(primaryName, primary, fallbackName, fallback, cooldownMillis, System::nanoTime);
    }

    /** 供测试替换时钟：与 System.nanoTime() 一样，返回纳秒数。 */
    FallbackAiSearchService(String primaryName, AiSearchService primary,
            String fallbackName, AiSearchService fallback, long cooldownMillis, LongSupplier clock) {
        if (primary == null) {
            throw new IllegalArgumentException("主搜索服务不能为空");
        }
        this.primaryName = primaryName;
        this.primary = primary;
        this.fallbackName = fallback == null ? "" : fallbackName;
        this.fallback = fallback;
        this.cooldownMillis = Math.max(0, cooldownMillis);
        this.clock = clock;
    }

    @Override
    public AiSearchResult search(String query) {
        if (fallback != null && primaryCoolingDown()) {
            // 主供应商刚失败过,冷却期内直接用备用,不再先等它超时。
            String reason = primaryName + " 冷却中（上次失败: " + lastPrimaryFailure + "）";
            return searchFallback(query, reason, null);
        }
        try {
            AiSearchResult result = primary.search(query).servedBy(primaryName, "");
            skipPrimaryUntil.set(CLOSED);
            return result;
        }
        catch (IllegalArgumentException invalidInput) {
            // 空 query 之类的输入错误换供应商也一样会失败,不切换,也不触发冷却。
            throw invalidInput;
        }
        catch (RuntimeException primaryError) {
            if (fallback == null) {
                throw primaryError;
            }
            lastPrimaryFailure = message(primaryError);
            if (cooldownMillis > 0) {
                skipPrimaryUntil.set(clock.getAsLong() + TimeUnit.MILLISECONDS.toNanos(cooldownMillis));
            }
            return searchFallback(query, primaryName + " 失败: " + lastPrimaryFailure, primaryError);
        }
    }

    // Exa备用方案
    private AiSearchResult searchFallback(String query, String reason, RuntimeException primaryError) {
        try {
            return fallback.search(query).servedBy(fallbackName, reason);
        }
        catch (IllegalArgumentException invalidInput) {
            throw invalidInput;
        }
        catch (RuntimeException fallbackError) {
            IllegalStateException combined = new IllegalStateException(
                    reason + "; " + fallbackName + " 也失败: " + message(fallbackError),
                    primaryError == null ? fallbackError : primaryError);
            if (primaryError != null) {
                combined.addSuppressed(fallbackError);
            }
            throw combined;
        }
    }

    private boolean primaryCoolingDown() {
        // 冷却的截止时间
        long until = skipPrimaryUntil.get();
        if (until == CLOSED) {
            return false;
        }
        // 当前时间-截止时间
        if (clock.getAsLong() - until < 0) {
            // 表示处在冷却中
            return true;
        }
        // 冷却结束：下一次搜索重新试主供应商。
        skipPrimaryUntil.compareAndSet(until, CLOSED);
        return false;
    }

    public String primaryName() {
        return primaryName;
    }

    public String fallbackName() {
        return fallbackName;
    }

    long cooldownMillis() {
        return cooldownMillis;
    }

    AiSearchService primary() {
        return primary;
    }

    AiSearchService fallback() {
        return fallback;
    }

    private static String message(RuntimeException exception) {
        String message = exception.getMessage() == null
                ? exception.getClass().getSimpleName() : exception.getMessage();
        return message.length() <= MAX_REASON_CHARS ? message : message.substring(0, MAX_REASON_CHARS);
    }
}
