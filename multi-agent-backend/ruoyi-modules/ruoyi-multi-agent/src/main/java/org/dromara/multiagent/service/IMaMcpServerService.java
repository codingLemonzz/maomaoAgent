package org.dromara.multiagent.service;

import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.multiagent.domain.bo.MaMcpServerBo;
import org.dromara.multiagent.domain.vo.MaMcpServerVo;
import java.util.Collection;
import java.util.List;

/** MCP 服务 注册治理。 */
public interface IMaMcpServerService {
    /** 查询注册详情。 */
    MaMcpServerVo queryById(Long id);
    /** 按条件分页查询。 */
    PageResult<MaMcpServerVo> queryPageList(MaMcpServerBo bo, PageQuery pageQuery);
    /** 查询资源列表。 */
    List<MaMcpServerVo> queryList(MaMcpServerBo bo);
    /** 新增注册并回填主键。 */
    Boolean insertByBo(MaMcpServerBo bo);
    /** 更新已有注册。 */
    Boolean updateByBo(MaMcpServerBo bo);
    /** 校验引用后删除注册及授权。 */
    Boolean deleteWithValidByIds(Collection<Long> ids, Boolean isValid);
}
