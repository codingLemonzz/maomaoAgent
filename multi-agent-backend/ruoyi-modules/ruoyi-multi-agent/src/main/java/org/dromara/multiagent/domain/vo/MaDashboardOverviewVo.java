package org.dromara.multiagent.domain.vo;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;

/** AI 运营大盘及仅用于此响应的统计分项，所有字段均有零值或空值默认结果。 */
public record MaDashboardOverviewVo(Summary summary, List<DailyTrend> dailyTrend,
                                    List<ModelDistribution> modelDistribution, List<ToolUsage> toolUsageTop,
                                    List<RecentSession> recentSessions,
                                    List<DeptUsageRank> deptUsageTop,
                                    List<UserUsageRank> userUsageTop) implements Serializable {

    public MaDashboardOverviewVo(Summary summary, List<DailyTrend> dailyTrend,
                                 List<ModelDistribution> modelDistribution, List<ToolUsage> toolUsageTop,
                                 List<RecentSession> recentSessions) {
        this(summary, dailyTrend, modelDistribution, toolUsageTop, recentSessions, List.of(), List.of());
    }

    /** 累计及今日指标；缓存命中率为百分比，平均耗时仅统计助手消息。 */
    public record Summary(long totalSessions, long todaySessions, long totalMessages, long todayMessages,
                          long activeUsers7d, long totalPromptTokens, long totalCompletionTokens,
                          long totalCacheReadTokens, double cacheHitRate, long avgCostMs,
                          long agentCount, long skillCount, long mcpCount, long modelCount,
                          long memoryCount, BigDecimal totalEstimatedCost,
                          BigDecimal periodEstimatedCost) implements Serializable {

        public Summary(long totalSessions, long todaySessions, long totalMessages, long todayMessages,
                       long activeUsers7d, long totalPromptTokens, long totalCompletionTokens,
                       long totalCacheReadTokens, double cacheHitRate, long avgCostMs,
                       long agentCount, long skillCount, long mcpCount, long modelCount, long memoryCount) {
            this(totalSessions, todaySessions, totalMessages, todayMessages, activeUsers7d,
                totalPromptTokens, totalCompletionTokens, totalCacheReadTokens, cacheHitRate, avgCostMs,
                agentCount, skillCount, mcpCount, modelCount, memoryCount, BigDecimal.ZERO, BigDecimal.ZERO);
        }
    }

    /** 每日会话、消息和 Token 汇总，日期格式为 yyyy-MM-dd。 */
    public record DailyTrend(String date, long sessions, long messages, long promptTokens,
                             long completionTokens) implements Serializable {
    }

    /** 按模型归并的调用及 Token 统计。 */
    public record ModelDistribution(String modelName, long calls, long promptTokens, long completionTokens,
                                    long totalTokens) implements Serializable {
    }

    /** 按名称和轨迹类型归并的工具统计，成功率为百分比。 */
    public record ToolUsage(String name, String spanType, long calls, double successRate,
                            long avgDurationMs) implements Serializable {
    }

    /** 最近活跃会话；ID 使用字符串保留 Snowflake 精度，时间格式为 yyyy-MM-dd HH:mm:ss。 */
    public record RecentSession(String id, String title, String userId, String nickName, String userName, String sandboxStatus,
                                String lastActiveTime) implements Serializable {
    }

    /** 按部门归并的 Token 消耗与成本排行。 */
    public record DeptUsageRank(String deptId, String deptName, long userCount, long sessionCount,
                                long requestCount, long promptTokens, long completionTokens,
                                long totalTokens, BigDecimal estimatedCost) implements Serializable {
    }

    /** 按用户归并的 Token 消耗与成本排行。 */
    public record UserUsageRank(String userId, String userName, String nickName, String deptId, String deptName,
                                long sessionCount, long requestCount, long promptTokens, long completionTokens,
                                long totalTokens, BigDecimal estimatedCost) implements Serializable {
    }
}
