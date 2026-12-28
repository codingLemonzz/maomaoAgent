package org.dromara.multiagent.service;

import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.multiagent.domain.bo.MaSkillBo;
import org.dromara.multiagent.domain.vo.MaSkillVo;
import java.util.Collection;
import java.util.List;

/** Skill 注册治理。 */
public interface IMaSkillService {
    /** 查询注册详情。 */
    MaSkillVo queryById(Long id);
    /** 按条件分页查询。 */
    PageResult<MaSkillVo> queryPageList(MaSkillBo bo, PageQuery pageQuery);
    /** 查询资源列表。 */
    List<MaSkillVo> queryList(MaSkillBo bo);
    /** 新增注册并回填主键。 */
    Boolean insertByBo(MaSkillBo bo);
    /** 更新已有注册。 */
    Boolean updateByBo(MaSkillBo bo);
    /** 校验引用后删除注册及授权。 */
    Boolean deleteWithValidByIds(Collection<Long> ids, Boolean isValid);
}
