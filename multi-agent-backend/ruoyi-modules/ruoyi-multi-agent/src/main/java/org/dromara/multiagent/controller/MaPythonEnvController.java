package org.dromara.multiagent.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.web.core.BaseController;
import org.dromara.multiagent.domain.bo.MaPythonInstallBo;
import org.dromara.multiagent.domain.bo.MaPythonUninstallBo;
import org.dromara.multiagent.service.MaPythonEnvService;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

/** 沙箱 Python 依赖管理，独立功能权限控制。 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/multiAgent/skill/python")
@SaCheckPermission("multiAgent:skill:deps")
public class MaPythonEnvController extends BaseController {
    private final MaPythonEnvService service;

    /** 查看已安装的 Python 包。 */
    @GetMapping("/packages")
    public R<JsonNode> packages() { return R.ok(service.packages()); }

    /** 安装校验通过的 Python 依赖。 */
    @Log(title = "Skill Python依赖安装", businessType = BusinessType.UPDATE)
    @PostMapping("/install")
    public R<JsonNode> install(@Valid @RequestBody MaPythonInstallBo bo) { return R.ok(service.install(bo)); }

    /** 卸载非基础 Python 包。 */
    @Log(title = "Skill Python依赖卸载", businessType = BusinessType.DELETE)
    @PostMapping("/uninstall")
    public R<JsonNode> uninstall(@Valid @RequestBody MaPythonUninstallBo bo) { return R.ok(service.uninstall(bo)); }
}
