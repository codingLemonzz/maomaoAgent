package org.dromara.multiagent.service;

import jakarta.servlet.http.HttpServletResponse;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.multiagent.domain.bo.MaAdminSessionQueryBo;
import org.dromara.multiagent.domain.vo.MaAdminSessionDetailVo;
import org.dromara.multiagent.domain.vo.MaAdminSessionUserGroupVo;
import org.dromara.multiagent.domain.vo.MaAdminSessionVo;

import java.util.Collection;

/** 管理员全员历史会话检索、审计查看与清理服务。 */
public interface IMaAdminSessionService {

    /** 分页检索所有用户的历史会话。 */
    PageResult<MaAdminSessionVo> queryPageList(MaAdminSessionQueryBo bo, PageQuery pageQuery);

    /** 分页聚合有历史会话的用户分组摘要（两级懒加载第一级）。 */
    PageResult<MaAdminSessionUserGroupVo> queryUserGroups(String keyword, PageQuery pageQuery);

    /** 查看指定会话的完整对话、轨迹与文件元数据。 */
    MaAdminSessionDetailVo queryDetail(Long id);

    /** 管理员只读下载/预览任意用户的会话文件或产物。 */
    void downloadFile(Long fileId, HttpServletResponse response);

    /** 管理员只读高保真 PDF 预览任意用户的 Office 会话文件或产物。 */
    default void previewPdfFile(Long fileId, HttpServletResponse response) {
        throw new UnsupportedOperationException("previewPdfFile not implemented");
    }

    /** 软删指定历史会话（运行中的会话拒绝删除）。 */
    int deleteByIds(Collection<Long> ids);
}
