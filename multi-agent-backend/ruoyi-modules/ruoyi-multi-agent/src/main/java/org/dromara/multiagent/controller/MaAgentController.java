package org.dromara.multiagent.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.web.core.BaseController;
import org.dromara.common.redis.annotation.RepeatSubmit;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.multiagent.domain.bo.*;
import org.dromara.multiagent.domain.vo.*;
import org.dromara.multiagent.service.*;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;
import jakarta.servlet.http.HttpServletResponse;

/** Agent 管理接口。 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/multiAgent/agent")
public class MaAgentController extends BaseController {
    private final IMaAgentService agentService;
    private final IMaResourceAuthService authService;
    private final ResourceAuthFilterService authFilterService;
    private final IMaAgentBindingService bindingService;
    private final MaExternalDiscoveryService discoveryService;
    private final MaDefaultMainAgentService defaults;
    private final MaAgentPublishService publications;

    /** 一键探测外部子 Agent 并返回注册建议。 */
    @SaCheckPermission("multiAgent:agent:discover")
    @PostMapping("/discover")
    public R<MaAgentDiscoverVo> discover(@Valid @RequestBody MaAgentDiscoverBo bo) {
        return R.ok(discoveryService.discover(bo));
    }

    /** 刷新已注册外部 Agent 的健康状态。 */
    @SaCheckPermission("multiAgent:agent:query")
    @PostMapping("/{id}/health")
    public R<MaAgentDiscoverVo> health(@PathVariable Long id) {
        return R.ok(discoveryService.probeAgent(id));
    }

    /** 分页查询注册。 */
    @SaCheckPermission("multiAgent:agent:list")
    @GetMapping("/list")
    public R<PageResult<MaAgentVo>> list(MaAgentBo bo, PageQuery pageQuery) {
        return R.ok(agentService.queryPageList(bo, pageQuery));
    }

    /** 查询注册详情。 */
    @SaCheckPermission("multiAgent:agent:query")
    @GetMapping("/{id}")
    public R<MaAgentVo> getInfo(@NotNull @PathVariable Long id) {
        return R.ok(agentService.queryById(id));
    }

    /** 新增注册。 */
    @SaCheckPermission("multiAgent:agent:add")
    @Log(title = "Agent", businessType = BusinessType.INSERT)
    @RepeatSubmit
    @PostMapping
    public R<Void> add(@Validated(AddGroup.class) @RequestBody MaAgentBo bo) {
        return toAjax(agentService.insertByBo(bo));
    }

    /** 更新注册。 */
    @SaCheckPermission("multiAgent:agent:edit")
    @Log(title = "Agent", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PutMapping
    public R<Void> edit(@Validated(EditGroup.class) @RequestBody MaAgentBo bo) {
        return toAjax(agentService.updateByBo(bo));
    }

    /** 删除注册。 */
    @SaCheckPermission("multiAgent:agent:remove")
    @Log(title = "Agent", businessType = BusinessType.DELETE)
    @DeleteMapping("/{ids}")
    public R<Void> remove(@NotEmpty @PathVariable Long[] ids) {
        return toAjax(agentService.deleteWithValidByIds(List.of(ids), true));
    }

    /** 查询当前员工可用的主脑（不要求管理权限）。 */
    @SaCheckPermission("multiAgent:session:use")
    @GetMapping("/available-main")
    public R<List<MaAgentVo>> availableMain() {
        return R.ok(authFilterService.availableMain());
    }

    /** 替换技能、工具及子 Agent 绑定。 */
    @SaCheckPermission("multiAgent:agent:edit")
    @Log(title = "Agent绑定", businessType = BusinessType.UPDATE)
    @PutMapping("/{id}/bindings")
    public R<Void> bindings(@PathVariable Long id, @Valid @RequestBody List<@Valid MaAgentBindingBo> bindings) {
        bindingService.replaceBindings(id, bindings);
        return R.ok();
    }

    /** 读取当前绑定供管理表单回显。 */
    @SaCheckPermission("multiAgent:agent:query")
    @GetMapping("/{id}/bindings")
    public R<List<MaAgentBindingVo>> bindings(@PathVariable Long id) {
        return R.ok(bindingService.queryByAgent(id));
    }

    /** 替换部门、角色及用户授权。 */
    @SaCheckPermission("multiAgent:agent:edit")
    @Log(title = "Agent授权", businessType = BusinessType.UPDATE)
    @PutMapping("/{id}/auth")
    public R<Void> auth(@PathVariable Long id,
                        @RequestParam(required = false) String scopeType,
                        @Valid @RequestBody List<@Valid MaResourceAuthBo> grants) {
        authService.replaceAuth("AGENT", id, scopeType, grants);
        return R.ok();
    }

    /** 读取授权供管理表单回显。 */
    @SaCheckPermission("multiAgent:agent:query")
    @GetMapping("/{id}/auth")
    public R<List<MaResourceAuthVo>> auth(@PathVariable Long id) {
        return R.ok(authService.queryByResource("AGENT", id));
    }

    @SaCheckPermission("multiAgent:agent:query")
    @GetMapping("/default-main/list")
    public R<List<MaDefaultMainAgentVo>> defaultRules(@RequestParam(required = false) String targetType) {
        return R.ok(defaults.listRules(targetType));
    }

    @SaCheckPermission("multiAgent:agent:edit")
    @PostMapping("/default-main")
    public R<Void> saveDefault(@RequestBody MaDefaultMainAgentBo bo) {
        defaults.saveRule(bo);
        return R.ok();
    }

    @SaCheckPermission("multiAgent:agent:edit")
    @DeleteMapping("/default-main/{id}")
    public R<Void> deleteDefault(@PathVariable Long id) {
        defaults.deleteRule(id);
        return R.ok();
    }

    @SaCheckPermission("multiAgent:agent:query")
    @GetMapping("/{id}/publish")
    public R<MaAgentPublishVo> publish(@PathVariable Long id) {
        return R.ok(publications.get(id));
    }

    @SaCheckPermission("multiAgent:agent:edit")
    @PutMapping("/{id}/publish")
    public R<MaAgentPublishVo> savePublish(@PathVariable Long id, @RequestBody MaAgentPublishBo bo, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return R.ok(publications.save(id, bo, false));
    }

    @SaCheckPermission("multiAgent:agent:edit")
    @PostMapping("/{id}/publish/rotate-key")
    public R<MaAgentPublishVo> rotateKey(@PathVariable Long id, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return R.ok(publications.save(id, null, true));
    }

    @SaCheckPermission("multiAgent:agent:edit")
    @GetMapping("/{id}/publish/reveal-key")
    public R<Map<String, String>> revealKey(@PathVariable Long id, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return R.ok(Map.of("apiKey", publications.reveal(id)));
    }
}
