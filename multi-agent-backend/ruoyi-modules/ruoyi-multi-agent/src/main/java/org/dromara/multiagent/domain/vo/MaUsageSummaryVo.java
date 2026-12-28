package org.dromara.multiagent.domain.vo;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;

/** Token 消耗与成本总览视图。 */
public record MaUsageSummaryVo(
    long totalTokens,
    long promptTokens,
    long completionTokens,
    long cacheReadTokens,
    double cacheHitRate,
    long requestCount,
    long sessionCount,
    long activeUsers,
    long activeDepts,
    BigDecimal estimatedCost,
    List<DailyUsagePoint> dailyTrend,
    List<ModelUsageItem> modelBreakdown
) implements Serializable {

    public record DailyUsagePoint(
        String date,
        long promptTokens,
        long completionTokens,
        long totalTokens,
        long requestCount,
        BigDecimal estimatedCost
    ) implements Serializable {}

    public record ModelUsageItem(
        String modelCode,
        String modelName,
        long requestCount,
        long promptTokens,
        long completionTokens,
        long totalTokens,
        BigDecimal estimatedCost
    ) implements Serializable {}
}
