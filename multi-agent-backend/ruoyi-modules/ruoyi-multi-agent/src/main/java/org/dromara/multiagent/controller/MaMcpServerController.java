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

/** MCP 服务 管理接口。 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/multiAgent/mcp")
public class MaMcpServerController extends BaseController {
    private final IMaMcpServerService mcpService;
    private final IMaResourceAuthService authService;
    private final MaExternalDiscoveryService discoveryService;

    /** 发现 MCP 工具并持久化缓存及健康状态。 */
    @SaCheckPermission("multiAgent:mcp:edit")
    @Log(title = "MCP工具发现", businessType = BusinessType.UPDATE)
    @PostMapping("/{id}/discover")
    public R<MaAgentDiscoverVo> discover(@PathVariable Long id) {
        return R.ok(discoveryService.discoverMcp(id));
    }

    /** 分页查询注册。 */
    @SaCheckPermission("multiAgent:mcp:list")
    @GetMapping("/list")
    public R<PageResult<MaMcpServerVo>> list(MaMcpServerBo bo, PageQuery pageQuery) {
        return R.ok(mcpService.queryPageList(bo, pageQuery));
    }

    /** 查询注册详情。 */
    @SaCheckPermission("multiAgent:mcp:query")
    @GetMapping("/{id}")
    public R<MaMcpServerVo> getInfo(@NotNull @PathVariable Long id) {
        return R.ok(mcpService.queryById(id));
    }

    /** 新增注册。 */
    @SaCheckPermission("multiAgent:mcp:add")
    @Log(title = "MCP 服务", businessType = BusinessType.INSERT)
    @RepeatSubmit
    @PostMapping
    public R<Void> add(@Validated(AddGroup.class) @RequestBody MaMcpServerBo bo) {
        return toAjax(mcpService.insertByBo(bo));
    }

    /** 更新注册。 */
    @SaCheckPermission("multiAgent:mcp:edit")
    @Log(title = "MCP 服务", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PutMapping
    public R<Void> edit(@Validated(EditGroup.class) @RequestBody MaMcpServerBo bo) {
        return toAjax(mcpService.updateByBo(bo));
    }

    /** 删除注册。 */
    @SaCheckPermission("multiAgent:mcp:remove")
    @Log(title = "MCP 服务", businessType = BusinessType.DELETE)
    @DeleteMapping("/{ids}")
    public R<Void> remove(@NotEmpty @PathVariable Long[] ids) {
        return toAjax(mcpService.deleteWithValidByIds(List.of(ids), true));
    }

    /** 替换部门、角色及用户授权。 */
    @SaCheckPermission("multiAgent:mcp:edit")
    @Log(title = "MCP 服务授权", businessType = BusinessType.UPDATE)
    @PutMapping("/{id}/auth")
    public R<Void> auth(@PathVariable Long id,
                        @RequestParam(required = false) String scopeType,
                        @Valid @RequestBody List<@Valid MaResourceAuthBo> grants) {
        authService.replaceAuth("MCP", id, scopeType, grants);
        return R.ok();
    }

    /** 读取授权供管理表单回显。 */
    @SaCheckPermission("multiAgent:mcp:query")
    @GetMapping("/{id}/auth")
    public R<List<MaResourceAuthVo>> auth(@PathVariable Long id) {
        return R.ok(authService.queryByResource("MCP", id));
    }
}
