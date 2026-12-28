package org.dromara.multiagent.controller;

import cn.dev33.satoken.stp.StpUtil;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.web.core.BaseController;
import org.dromara.multiagent.domain.vo.MaResourceVersionVo;
import org.dromara.multiagent.service.IMaResourceVersionService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Locale;

/** Agent 与 Skill 配置版本历史及一键回滚接口。 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/multiAgent/version")
public class MaResourceVersionController extends BaseController {

    private final IMaResourceVersionService versionService;

    /** 查询 Agent 或 Skill 的历史版本快照。 */
    @GetMapping("/{resourceType}/{resourceId}")
    public R<List<MaResourceVersionVo>> list(@PathVariable String resourceType,
                                             @NotNull @PathVariable Long resourceId) {
        String type = checkAndNormalizeType(resourceType, false);
        return R.ok(versionService.listVersions(type, resourceId));
    }

    /** 一键回滚 Agent 或 Skill 至指定历史版本。 */
    @Log(title = "回滚Agent或Skill版本", businessType = BusinessType.UPDATE)
    @PostMapping("/{resourceType}/{resourceId}/rollback/{versionId}")
    public R<MaResourceVersionVo> rollback(@PathVariable String resourceType,
                                           @NotNull @PathVariable Long resourceId,
                                           @NotNull @PathVariable Long versionId) {
        String type = checkAndNormalizeType(resourceType, true);
        return R.ok(versionService.rollback(type, resourceId, versionId));
    }

    private String checkAndNormalizeType(String raw, boolean write) {
        String type = raw == null ? "" : raw.strip().toUpperCase(Locale.ROOT);
        if ("AGENT".equals(type)) {
            if (write) { StpUtil.checkPermission("multiAgent:agent:edit"); }
            else { StpUtil.checkPermissionOr("multiAgent:agent:query", "multiAgent:agent:list"); }
            return type;
        }
        if ("SKILL".equals(type)) {
            if (write) { StpUtil.checkPermission("multiAgent:skill:edit"); }
            else { StpUtil.checkPermissionOr("multiAgent:skill:query", "multiAgent:skill:list"); }
            return type;
        }
        throw new ServiceException("仅支持 AGENT 或 SKILL 版本管理");
    }
}
