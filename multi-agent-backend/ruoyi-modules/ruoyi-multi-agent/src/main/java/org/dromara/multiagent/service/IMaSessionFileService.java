package org.dromara.multiagent.service;

import org.dromara.multiagent.domain.vo.MaSessionFileVo;
import org.dromara.multiagent.domain.vo.InternalUserClaims;
import org.dromara.multiagent.domain.bo.MaFileOutputBo;
import org.dromara.multiagent.domain.MaSession;
import org.dromara.multiagent.domain.MaAgent;
import org.springframework.web.multipart.MultipartFile;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Collection;
import java.util.Map;
import java.util.List;

/** 个人会话文件记录查询。 */
public interface IMaSessionFileService {
    /** 校验本人会话后查询，子表同时限定 userId。 */
    List<MaSessionFileVo> queryBySession(Long sessionId);
    /** 上传本人会话附件并返回文件记录。 */
    MaSessionFileVo upload(Long sessionId, MultipartFile file);
    MaSessionFileVo uploadForExternal(MaSession session, MultipartFile file);
    MaSessionFileVo uploadBytesForExternal(MaSession session, String fileName, String contentType, byte[] bytes);
    void downloadForExternal(Long fileId, MaAgent agent, HttpServletResponse response);
    /** 鉴权后下载本人会话文件。 */
    void download(Long fileId, HttpServletResponse response);
    /** 鉴权后将本人 Office 会话文件转为高保真 PDF 预览流。 */
    default void previewPdf(Long fileId, HttpServletResponse response) {
        throw new UnsupportedOperationException("previewPdf not implemented");
    }
    /** 管理员只读审计下载任意用户的会话文件或产物（调用方需已校验管理员权限）。 */
    void downloadForAdmin(Long fileId, HttpServletResponse response);
    /** 管理员只读审计高保真 PDF 预览任意用户的 Office 会话文件或产物。 */
    default void previewPdfForAdmin(Long fileId, HttpServletResponse response) {
        throw new UnsupportedOperationException("previewPdfForAdmin not implemented");
    }
    /** 企业内只读分享校验文件归属指定会话后下载。 */
    default void downloadForShare(Long fileId, Long expectedSessionId, HttpServletResponse response) {
        downloadForAdmin(fileId, response);
    }
    /** 企业内只读分享校验文件归属指定会话后返回高保真 PDF 预览流。 */
    default void previewPdfForShare(Long fileId, Long expectedSessionId, HttpServletResponse response) {
        previewPdfForAdmin(fileId, response);
    }
    /** 按已验签的网关身份与会话下载文件。 */
    void downloadInternal(Long fileId, InternalUserClaims claims, HttpServletResponse response);
    /** 按已验签的网关身份为本人会话中的单个 OSS 文件签发短期下载链接。 */
    Map<String, Object> presignInternal(Long fileId, InternalUserClaims claims, Integer ttlSeconds);
    /** 验证网关 JSON 回调并保存沙箱产物（保留向后兼容）。 */
    MaSessionFileVo saveOutput(MaFileOutputBo bo, InternalUserClaims claims);
    /** 验证网关流式 Multipart 回调并保存沙箱产物（零整文件 Base64 内存放大）。 */
    default MaSessionFileVo saveOutputStream(String sessionId, Long userId, String traceId, String fileName,
        String sandboxPath, String contentType, Long size, String sha256, MultipartFile file, InternalUserClaims claims) {
        throw new UnsupportedOperationException("saveOutputStream not implemented");
    }
    /** 校验指定文件均属当前会话，返回安全的网关注入描述。 */
    List<Map<String, Object>> prepareInputFiles(MaSession session, List<Long> fileIds, String internalBaseUrl);
    /** 准备历史轮次已入库的文件清单，供跨容器重建后按需恢复沙箱工作区。 */
    default List<Map<String, Object>> prepareWorkspaceRestoreFiles(MaSession session, Collection<Long> excludeFileIds, String internalBaseUrl) {
        return List.of();
    }
}
