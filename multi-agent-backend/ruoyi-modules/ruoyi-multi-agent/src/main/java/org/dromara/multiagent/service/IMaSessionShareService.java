package org.dromara.multiagent.service;

import jakarta.servlet.http.HttpServletResponse;
import org.dromara.multiagent.domain.bo.MaSessionShareCreateBo;
import org.dromara.multiagent.domain.vo.MaSessionShareDetailVo;
import org.dromara.multiagent.domain.vo.MaSessionShareVo;

import java.util.List;

/** 企业内会话只读分享服务。 */
public interface IMaSessionShareService {

    /** 为本人会话创建企业内只读分享链接。 */
    MaSessionShareVo createShare(Long sessionId, MaSessionShareCreateBo bo);

    /** 查询本人指定会话的历史分享记录。 */
    List<MaSessionShareVo> listBySession(Long sessionId);

    /** 撤销本人创建的分享链接。 */
    boolean revokeShare(Long shareId);

    /** 企业已登录员工只读查看分享详情（自动校验有效性与过期时间并累计访问量）。 */
    MaSessionShareDetailVo viewShare(String token);

    /** 企业已登录员工下载/预览分享会话中的文件。 */
    void downloadSharedFile(String token, Long fileId, HttpServletResponse response);

    /** 企业已登录员工高保真 PDF 预览分享会话中的 Office 文件。 */
    default void previewSharedFilePdf(String token, Long fileId, HttpServletResponse response) {
        throw new UnsupportedOperationException("previewSharedFilePdf not implemented");
    }
}
