package org.dromara.multiagent.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.web.core.BaseController;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.multiagent.domain.bo.*;
import org.dromara.multiagent.domain.vo.*;
import org.dromara.multiagent.service.IMaUserMemoryService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import java.util.List;

/** 本人个人记忆管理；所有身份只取自登录上下文。 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/multiAgent/memory")
@SaCheckPermission("multiAgent:session:use")
public class MaUserMemoryController extends BaseController {
    private final IMaUserMemoryService memoryService;

    /** 查询本人记忆。 */
    @GetMapping("/list")
    public R<List<MaUserMemoryVo>> list(MaUserMemoryBo bo) {
        return R.ok(memoryService.queryList(LoginHelper.getUserId(), bo));
    }

    /** 手动新增，来源由服务端固定。 */
    @PostMapping
    public R<MaUserMemoryAuditVo> add(@Valid @RequestBody MaUserMemoryBo bo) {
        return R.ok(memoryService.changeMemory("ADD", bo, LoginHelper.getUserId(), LoginHelper.getDeptId(), "MANUAL", null));
    }

    /** 修改本人记忆。 */
    @PutMapping
    public R<MaUserMemoryAuditVo> edit(@Valid @RequestBody MaUserMemoryBo bo) {
        return R.ok(memoryService.changeMemory("UPDATE", bo, LoginHelper.getUserId(), LoginHelper.getDeptId(), "MANUAL", null));
    }

    /** 切换置顶。 */
    @PutMapping("/{id}/pin")
    public R<MaUserMemoryAuditVo> pin(@PathVariable Long id) {
        return R.ok(memoryService.togglePin(id, LoginHelper.getUserId()));
    }

    /** 删除本人记忆。 */
    @Log(title = "个人记忆", businessType = BusinessType.DELETE)
    @DeleteMapping("/{id}")
    public R<MaUserMemoryAuditVo> remove(@PathVariable Long id) {
        MaUserMemoryBo bo = new MaUserMemoryBo();
        bo.setId(id);
        return R.ok(memoryService.changeMemory("DELETE", bo, LoginHelper.getUserId(), null, "MANUAL", null));
    }

    /** 清空本人记忆。 */
    @Log(title = "清空个人记忆", businessType = BusinessType.DELETE)
    @DeleteMapping("/clear")
    public R<Integer> clear() {
        return R.ok(memoryService.clear(LoginHelper.getUserId()));
    }

    /** 获取本人设置。 */
    @GetMapping("/setting")
    public R<MaUserMemorySettingVo> setting() {
        return R.ok(memoryService.getSetting(LoginHelper.getUserId()));
    }

    /** 修改本人设置。 */
    @PutMapping("/setting")
    public R<MaUserMemorySettingVo> setting(@Valid @RequestBody MaUserMemorySettingBo bo) {
        return R.ok(memoryService.updateSetting(LoginHelper.getUserId(), bo));
    }

    /** 查询最近50条本人变更。 */
    @GetMapping("/audits")
    public R<List<MaUserMemoryAuditVo>> audits() {
        return R.ok(memoryService.queryAudits(LoginHelper.getUserId()));
    }

    /** 回滚本人历史变更。 */
    @PostMapping("/audits/{auditId}/rollback")
    public R<MaUserMemoryAuditVo> rollback(@PathVariable Long auditId) {
        return R.ok(memoryService.rollbackAudit(auditId, LoginHelper.getUserId()));
    }
}
