package org.dromara.multiagent.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.redis.annotation.RepeatSubmit;
import org.dromara.common.web.core.BaseController;
import org.dromara.multiagent.domain.bo.MaModelBo;
import org.dromara.multiagent.domain.bo.MaResourceAuthBo;
import org.dromara.multiagent.domain.vo.MaModelOptionVo;
import org.dromara.multiagent.domain.vo.MaModelVo;
import org.dromara.multiagent.domain.vo.MaResourceAuthVo;
import org.dromara.multiagent.service.IMaModelService;
import org.dromara.multiagent.service.IMaResourceAuthService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 模型管理接口。 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/multiAgent/model")
public class MaModelController extends BaseController {
    private final IMaModelService modelService;
    private final IMaResourceAuthService authService;

    /** 分页查询模型。 */
    @SaCheckPermission("multiAgent:model:list")
    @GetMapping("/list")
    public R<PageResult<MaModelVo>> list(MaModelBo bo, PageQuery pageQuery) {
        return R.ok(modelService.queryPageList(bo, pageQuery));
    }

    /** 管理表单可选择全部启用模型，工作台另按员工权限过滤。 */
    @SaCheckPermission(value = {"multiAgent:model:list", "multiAgent:agent:query", "multiAgent:agent:add",
        "multiAgent:agent:edit"}, mode = SaMode.OR)
    @GetMapping("/options")
    public R<List<MaModelOptionVo>> options() {
        return R.ok(modelService.listOptions());
    }

    /** 查询模型详情。 */
    @SaCheckPermission("multiAgent:model:query")
    @GetMapping("/{id}")
    public R<MaModelVo> getInfo(@NotNull @PathVariable Long id) {
        return R.ok(modelService.queryById(id));
    }

    /** 新增模型。 */
    @SaCheckPermission("multiAgent:model:add")
    @Log(title = "模型管理", businessType = BusinessType.INSERT, isSaveRequestData = false)
    @RepeatSubmit
    @PostMapping
    public R<Void> add(@Validated(AddGroup.class) @RequestBody MaModelBo bo) {
        return toAjax(modelService.insertByBo(bo));
    }

    /** 编辑模型。 */
    @SaCheckPermission("multiAgent:model:edit")
    @Log(title = "模型管理", businessType = BusinessType.UPDATE, isSaveRequestData = false)
    @RepeatSubmit
    @PutMapping
    public R<Void> edit(@Validated(EditGroup.class) @RequestBody MaModelBo bo) {
        return toAjax(modelService.updateByBo(bo));
    }

    /** 批量删除模型。 */
    @SaCheckPermission("multiAgent:model:remove")
    @Log(title = "模型管理", businessType = BusinessType.DELETE)
    @DeleteMapping("/{ids}")
    public R<Void> remove(@NotEmpty @PathVariable Long[] ids) {
        return toAjax(modelService.deleteWithValidByIds(List.of(ids), true));
    }

    /** 读取模型授权。 */
    @SaCheckPermission("multiAgent:model:query")
    @GetMapping("/{id}/auth")
    public R<List<MaResourceAuthVo>> auth(@PathVariable Long id) {
        return R.ok(authService.queryByResource("MODEL", id));
    }

    /** 替换部门、角色及用户授权。 */
    @SaCheckPermission("multiAgent:model:edit")
    @Log(title = "模型授权", businessType = BusinessType.UPDATE)
    @PutMapping("/{id}/auth")
    public R<Void> auth(@PathVariable Long id,
                        @RequestParam(required = false) String scopeType,
                        @Valid @RequestBody List<@Valid MaResourceAuthBo> grants) {
        authService.replaceAuth("MODEL", id, scopeType, grants);
        return R.ok();
    }
}
