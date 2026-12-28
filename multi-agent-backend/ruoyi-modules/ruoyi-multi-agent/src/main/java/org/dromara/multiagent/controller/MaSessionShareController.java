package org.dromara.multiagent.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.web.core.BaseController;
import org.dromara.multiagent.domain.bo.MaSessionShareCreateBo;
import org.dromara.multiagent.domain.vo.MaSessionShareDetailVo;
import org.dromara.multiagent.domain.vo.MaSessionShareVo;
import org.dromara.multiagent.service.IMaSessionShareService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 企业内会话只读分享接口（所有已登录员工均可只读访问有效链接）。 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/multiAgent")
public class MaSessionShareController extends BaseController {

    private final IMaSessionShareService shareService;

    /** 为本人会话创建企业内只读分享链接。 */
    @SaCheckPermission("multiAgent:session:use")
    @Log(title = "创建会话企业内分享", businessType = BusinessType.INSERT)
    @PostMapping("/session/{sessionId}/share")
    public R<MaSessionShareVo> create(@NotNull @PathVariable Long sessionId,
                                      @Valid @RequestBody(required = false) MaSessionShareCreateBo bo) {
        return R.ok(shareService.createShare(sessionId, bo));
    }

    /** 查询本人指定会话的历史分享列表。 */
    @SaCheckPermission("multiAgent:session:use")
    @GetMapping("/session/{sessionId}/shares")
    public R<List<MaSessionShareVo>> list(@NotNull @PathVariable Long sessionId) {
        return R.ok(shareService.listBySession(sessionId));
    }

    /** 撤销本人创建的分享链接。 */
    @SaCheckPermission("multiAgent:session:use")
    @Log(title = "撤销会话企业内分享", businessType = BusinessType.DELETE)
    @DeleteMapping("/session/share/{shareId}")
    public R<Void> revoke(@NotNull @PathVariable Long shareId) {
        return toAjax(shareService.revokeShare(shareId));
    }

    /** 企业内已登录员工只读查看分享详情。 */
    @SaCheckLogin
    @GetMapping("/share/{token}")
    public R<MaSessionShareDetailVo> view(@PathVariable String token) {
        return R.ok(shareService.viewShare(token));
    }

    /** 企业内已登录员工下载/预览分享会话内的文件。 */
    @SaCheckLogin
    @GetMapping("/share/{token}/file/{fileId}/download")
    public void downloadFile(@PathVariable String token,
                             @NotNull @PathVariable Long fileId,
                             HttpServletResponse response) {
        shareService.downloadSharedFile(token, fileId, response);
    }

    /** 企业内已登录员工高保真 PDF 预览分享会话内的 Office 文件。 */
    @SaCheckLogin
    @GetMapping("/share/{token}/file/{fileId}/preview-pdf")
    public void previewPdfFile(@PathVariable String token,
                               @NotNull @PathVariable Long fileId,
                               HttpServletResponse response) {
        shareService.previewSharedFilePdf(token, fileId, response);
    }
}
