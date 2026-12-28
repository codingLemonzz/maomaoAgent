package org.dromara.multiagent.controller;

import cn.dev33.satoken.annotation.SaIgnore;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.web.core.BaseController;
import org.dromara.multiagent.domain.bo.MaFileOutputBo;
import org.dromara.multiagent.domain.vo.InternalUserClaims;
import org.dromara.multiagent.domain.vo.MaSessionFileVo;
import org.dromara.multiagent.service.IMaSessionFileService;
import org.dromara.multiagent.service.InternalJwtService;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.util.Map;

/** 内部网关文件通道，免浏览器登录，仅信任严格验签的短期 JWT。 */
@SaIgnore
@RestController
@RequiredArgsConstructor
@RequestMapping("/multiAgent/internal/file")
public class MaInternalFileController extends BaseController {
    private final InternalJwtService jwtService;
    private final IMaSessionFileService fileService;

    /** 校验 JWT 用户与会话后供网关下载附件。 */
    @GetMapping("/download/{fileId}")
    public void download(@PathVariable Long fileId,
        @RequestHeader(value = "X-Internal-User-Token", required = false) String token, HttpServletResponse response) throws IOException {
        InternalUserClaims claims;
        try { claims = jwtService.verify(token); }
        catch (ServiceException e) { response.sendError(401, "内部凭证无效或已过期"); return; }
        try { fileService.downloadInternal(fileId, claims, response); }
        catch (ServiceException e) {
            if (!response.isCommitted()) { response.sendError(403, "文件不存在或无权访问"); }
        }
    }

    /** 按需为网关签发单个会话文件的临时下载链接。 */
    @PostMapping("/presign/{fileId}")
    public ResponseEntity<R<Map<String, Object>>> presign(@PathVariable Long fileId,
        @RequestHeader(value = "X-Internal-User-Token", required = false) String token,
        @RequestBody(required = false) Map<String, Object> body) {
        InternalUserClaims claims;
        try { claims = jwtService.verify(token); }
        catch (ServiceException e) { return ResponseEntity.status(401).body(R.fail("内部凭证无效或已过期")); }
        Object requestedTtl = body == null ? null : body.get("ttlSeconds");
        try {
            int ttl = requestedTtl == null ? 300 : Integer.parseInt(requestedTtl.toString());
            Map<String, Object> result = fileService.presignInternal(fileId, claims, ttl);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(R.ok(result));
        } catch (NumberFormatException e) {
            return ResponseEntity.badRequest().body(R.fail("ttlSeconds 必须为整数"));
        } catch (ServiceException e) {
            return ResponseEntity.status(403).body(R.fail(e.getMessage()));
        }
    }

    /** 接收并验证沙箱产物（JSON 兼容入口），返回可供 file.output 事件引用的文件 ID。 */
    @PostMapping(value = "/output", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<R<Map<String, String>>> output(
        @RequestHeader(value = "X-Internal-User-Token", required = false) String token, @Valid @RequestBody MaFileOutputBo bo) {
        InternalUserClaims claims;
        try { claims = jwtService.verify(token); }
        catch (ServiceException e) { return ResponseEntity.status(401).body(R.fail("内部凭证无效或已过期")); }
        try {
            MaSessionFileVo file = fileService.saveOutput(bo, claims);
            return ResponseEntity.ok(R.ok(Map.of("fileId", file.getId().toString())));
        } catch (ServiceException e) { return ResponseEntity.badRequest().body(R.fail(e.getMessage())); }
    }

    /** 接收并流式验证沙箱产物（Multipart 流式入口），避免大文件 Base64 内存放大。 */
    @PostMapping(value = "/output", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<R<Map<String, String>>> outputMultipart(
        @RequestHeader(value = "X-Internal-User-Token", required = false) String token,
        @RequestParam String sessionId,
        @RequestParam Long userId,
        @RequestParam String traceId,
        @RequestParam String fileName,
        @RequestParam String sandboxPath,
        @RequestParam(required = false) String contentType,
        @RequestParam Long size,
        @RequestParam String sha256,
        @RequestPart("file") MultipartFile file) {
        InternalUserClaims claims;
        try { claims = jwtService.verify(token); }
        catch (ServiceException e) { return ResponseEntity.status(401).body(R.fail("内部凭证无效或已过期")); }
        try {
            MaSessionFileVo saved = fileService.saveOutputStream(
                sessionId, userId, traceId, fileName, sandboxPath,
                contentType != null ? contentType : file.getContentType(), size, sha256, file, claims);
            return ResponseEntity.ok(R.ok(Map.of("fileId", saved.getId().toString())));
        } catch (ServiceException e) { return ResponseEntity.badRequest().body(R.fail(e.getMessage())); }
    }
}
