package org.dromara.multiagent.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.web.core.BaseController;
import org.dromara.multiagent.domain.vo.MaSessionFileVo;
import org.dromara.multiagent.service.IMaSessionFileService;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** 员工本人会话文件的上传与鉴权下载。 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/multiAgent/file")
@SaCheckPermission("multiAgent:session:use")
public class MaSessionFileController extends BaseController {
    private final IMaSessionFileService fileService;

    /** 上传最大 100MB 的本人会话附件。 */
    @PostMapping("/upload")
    public R<MaSessionFileVo> upload(@RequestParam Long sessionId, @RequestParam MultipartFile file) {
        return R.ok(fileService.upload(sessionId, file));
    }

    /** 仅允许本人下载，返回附件响应。 */
    @GetMapping("/download/{fileId}")
    public void download(@PathVariable Long fileId, HttpServletResponse response) {
        fileService.download(fileId, response);
    }

    /** 仅允许本人高保真 PDF 预览 Office 文件（PPT / Word / Excel）。 */
    @GetMapping("/preview-pdf/{fileId}")
    public void previewPdf(@PathVariable Long fileId, HttpServletResponse response) {
        fileService.previewPdf(fileId, response);
    }
}
