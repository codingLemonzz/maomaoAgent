package org.dromara.multiagent.service;

import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.multiagent.domain.MaModel;
import org.dromara.multiagent.domain.MaSession;
import org.dromara.multiagent.domain.bo.MaUsageQueryBo;
import org.dromara.multiagent.domain.vo.*;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.List;

/** AI 对话 Token 消耗与成本统计服务。 */
public interface IMaUsageStatsService {

    /** 在单轮对话结束时写入主脑用量流水。 */
    void recordTurnUsage(MaChatTurn turn, MaModel model, Long userDeptId);

    /** 在单轮对话结束时写入主脑及子 Agent / 自动压缩拆分的用量流水。 */
    default void recordTurnUsage(MaChatTurn turn, MaModel model, Long userDeptId, JsonNode usageBreakdown) {
        recordTurnUsage(turn, model, userDeptId);
    }

    /** 记录非主对话轮次的辅助模型调用用量（手动压缩、记忆抽取等）。 */
    default void recordAuxiliaryUsage(MaSession session, Long userDeptId, MaModel model, Long messageId, String traceId,
        String usageType, String sourceCode, String modelCodeOverride, long promptTokens, long completionTokens,
        long cacheReadTokens, int stepCount, long costMs, String status) {
    }

    /** 查询筛选条件下的汇总 KPI、趋势与模型占比。 */
    MaUsageSummaryVo querySummary(MaUsageQueryBo query);

    /** 分页查询按部门统计的 Token 消耗与成本。 */
    PageResult<MaDeptUsageVo> queryDeptPage(MaUsageQueryBo query, PageQuery pageQuery);

    /** 分页查询按用户统计的 Token 消耗与成本。 */
    PageResult<MaUserUsageVo> queryUserPage(MaUsageQueryBo query, PageQuery pageQuery);

    /** 分页查询单轮调用明细。 */
    PageResult<MaUsageDetailVo> queryDetailPage(MaUsageQueryBo query, PageQuery pageQuery);

    /** 查询首页部门排行 Top N。 */
    List<MaDashboardOverviewVo.DeptUsageRank> topDeptUsage(int limit);

    /** 查询首页用户排行 Top N。 */
    List<MaDashboardOverviewVo.UserUsageRank> topUserUsage(int limit);

    /** 查询全量及指定天数内的估算总成本。 */
    BigDecimal[] queryDashboardCosts(int days);

    /** 按模型当前单价重算指定范围（或全部）流水的估算成本，返回更新条数。 */
    int recalculateCost(MaUsageQueryBo query);

    /** 导出筛选结果 CSV 字节（UTF-8 BOM）。 */
    byte[] exportCsv(String dimension, MaUsageQueryBo query);
}
