package org.dromara.multiagent.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.web.core.BaseController;
import org.dromara.multiagent.domain.bo.MaUsageQueryBo;
import org.dromara.multiagent.domain.vo.MaDeptUsageVo;
import org.dromara.multiagent.domain.vo.MaUsageDetailVo;
import org.dromara.multiagent.domain.vo.MaUsageSummaryVo;
import org.dromara.multiagent.domain.vo.MaUserUsageVo;
import org.dromara.multiagent.service.IMaUsageStatsService;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;

/** 管理员 Token 消耗与成本统计接口。 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/multiAgent/usage")
public class MaUsageStatsController extends BaseController {

    private final IMaUsageStatsService usageStatsService;

    /** 查询汇总 KPI、趋势及模型分布。 */
    @SaCheckPermission(value = {"multiAgent:usage:list", "multiAgent:usage:query"}, mode = SaMode.OR)
    @GetMapping("/summary")
    public R<MaUsageSummaryVo> summary(MaUsageQueryBo query) {
        return R.ok(usageStatsService.querySummary(query));
    }

    /** 分页查询按部门维度的 Token 消耗与成本统计。 */
    @SaCheckPermission(value = {"multiAgent:usage:list", "multiAgent:usage:query"}, mode = SaMode.OR)
    @GetMapping("/dept/list")
    public R<PageResult<MaDeptUsageVo>> deptList(MaUsageQueryBo query, PageQuery pageQuery) {
        return R.ok(usageStatsService.queryDeptPage(query, pageQuery));
    }

    /** 分页查询按用户维度的 Token 消耗与成本统计。 */
    @SaCheckPermission(value = {"multiAgent:usage:list", "multiAgent:usage:query"}, mode = SaMode.OR)
    @GetMapping("/user/list")
    public R<PageResult<MaUserUsageVo>> userList(MaUsageQueryBo query, PageQuery pageQuery) {
        return R.ok(usageStatsService.queryUserPage(query, pageQuery));
    }

    /** 分页查询单轮调用消耗明细。 */
    @SaCheckPermission(value = {"multiAgent:usage:list", "multiAgent:usage:query"}, mode = SaMode.OR)
    @GetMapping("/detail/list")
    public R<PageResult<MaUsageDetailVo>> detailList(MaUsageQueryBo query, PageQuery pageQuery) {
        return R.ok(usageStatsService.queryDetailPage(query, pageQuery));
    }

    /** 按最新模型单价重算指定范围估算成本。 */
    @SaCheckPermission("multiAgent:usage:list")
    @Log(title = "重算Token估算成本", businessType = BusinessType.UPDATE)
    @PostMapping("/recalculate-cost")
    public R<Map<String, Object>> recalculateCost(@RequestBody(required = false) MaUsageQueryBo query) {
        int updated = usageStatsService.recalculateCost(query);
        return R.ok(Map.of("updatedCount", updated));
    }

    /** 导出 Token 消耗统计 CSV。 */
    @SaCheckPermission(value = {"multiAgent:usage:export", "multiAgent:usage:list"}, mode = SaMode.OR)
    @Log(title = "导出Token消耗统计", businessType = BusinessType.EXPORT)
    @GetMapping("/export")
    public void export(@RequestParam(defaultValue = "dept") String dimension,
                       MaUsageQueryBo query,
                       HttpServletResponse response) throws IOException {
        byte[] bytes = usageStatsService.exportCsv(dimension, query);
        String fileName = "token-usage-" + dimension + "-" + LocalDate.now() + ".csv";
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("text/csv;charset=UTF-8");
        response.setHeader("Content-Disposition",
            "attachment;filename*=UTF-8''" + URLEncoder.encode(fileName, StandardCharsets.UTF_8));
        response.setContentLength(bytes.length);
        response.getOutputStream().write(bytes);
        response.getOutputStream().flush();
    }
}
