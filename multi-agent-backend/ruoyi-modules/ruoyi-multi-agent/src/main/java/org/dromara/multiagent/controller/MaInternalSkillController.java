package org.dromara.multiagent.controller;

import cn.dev33.satoken.annotation.SaIgnore;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.file.FileUtils;
import org.dromara.common.web.core.BaseController;
import org.dromara.multiagent.domain.MaSkill;
import org.dromara.multiagent.domain.vo.InternalUserClaims;
import org.dromara.multiagent.service.*;
import org.springframework.web.bind.annotation.*;
import java.io.IOException;

/** 内部技能包通道；短期 JWT 验签后重新检查当前用户的资源授权。 */
@SaIgnore
@RestController
@RequiredArgsConstructor
@RequestMapping("/multiAgent/internal/skill")
public class MaInternalSkillController extends BaseController {
    private final InternalJwtService jwtService;
    private final ResourceAuthFilterService authService;
    private final SkillPackageService packageService;

    /** 仅允许下载启用、已存储且仍在用户授权范围内的技能包。 */
    @GetMapping("/package/{skillId}")
    public void download(@PathVariable Long skillId,
        @RequestHeader(value = "X-Internal-User-Token", required = false) String token, HttpServletResponse response) throws IOException {
        InternalUserClaims claims;
        try { claims = jwtService.verify(token); }
        catch (ServiceException e) { response.sendError(401, "内部凭证无效或已过期"); return; }
        MaSkill skill;
        try {
            skill = packageService.requireSkill(skillId, false);
            if (!"0".equals(skill.getStatus()) || skill.getPackageStoragePath() == null
                || !authService.resolveVisibleResourceIds("SKILL", claims.userId(), claims.deptId(), claims.roleIds()).contains(skillId)) {
                response.sendError(403, "技能不存在或无权访问"); return;
            }
        } catch (ServiceException e) { response.sendError(403, "技能不存在或无权访问"); return; }
        byte[] bytes = packageService.exportPackage(skill);
        response.setContentType("application/zip");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setContentLengthLong(bytes.length);
        FileUtils.setAttachmentResponseHeader(response, skill.getSkillKey() + "-" + skill.getVersion() + ".zip");
        response.getOutputStream().write(bytes);
    }
}
