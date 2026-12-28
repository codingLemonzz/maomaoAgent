package org.dromara.multiagent.service;

import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.multiagent.domain.bo.MaAgentBo;
import org.dromara.multiagent.domain.vo.MaAgentVo;
import java.util.Collection;
import java.util.List;

/** Agent 注册治理。 */
public interface IMaAgentService {
    /** 查询注册详情。 */
    MaAgentVo queryById(Long id);
    /** 按条件分页查询。 */
    PageResult<MaAgentVo> queryPageList(MaAgentBo bo, PageQuery pageQuery);
    /** 查询资源列表。 */
    List<MaAgentVo> queryList(MaAgentBo bo);
    /** 新增注册并回填主键。 */
    Boolean insertByBo(MaAgentBo bo);
    /** 更新已有注册。 */
    Boolean updateByBo(MaAgentBo bo);
    /** 校验引用后删除注册及授权。 */
    Boolean deleteWithValidByIds(Collection<Long> ids, Boolean isValid);
}
