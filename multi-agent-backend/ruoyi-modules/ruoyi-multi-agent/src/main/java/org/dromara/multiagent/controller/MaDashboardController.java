package org.dromara.multiagent.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.web.core.BaseController;
import org.dromara.multiagent.domain.vo.MaDashboardOverviewVo;
import org.dromara.multiagent.service.IMaDashboardService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 管理后台的 AI 工作台运营统计。 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/multiAgent/dashboard")
public class MaDashboardController extends BaseController {

    private final IMaDashboardService dashboardService;

    /** 查询运营概览，仅具有后台管理权限的用户可访问。 */
    @SaCheckPermission(value = {"multiAgent:agent:list", "multiAgent:skill:list", "multiAgent:mcp:list",
        "multiAgent:model:list", "system:user:list"}, mode = SaMode.OR)
    @GetMapping("/overview")
    public R<MaDashboardOverviewVo> overview(@RequestParam(defaultValue = "14") Integer days) {
        return R.ok(dashboardService.overview(days));
    }
}
