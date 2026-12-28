package org.dromara.multiagent.service;

import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.multiagent.domain.bo.MaModelBo;
import org.dromara.multiagent.domain.vo.MaModelOptionVo;
import org.dromara.multiagent.domain.vo.MaModelVo;

import java.util.Collection;
import java.util.List;

/** 模型管理。 */
public interface IMaModelService {
    /** 查询模型详情。 */
    MaModelVo queryById(Long id);
    /** 按条件分页查询。 */
    PageResult<MaModelVo> queryPageList(MaModelBo bo, PageQuery pageQuery);
    /** 新增模型并回填主键。 */
    Boolean insertByBo(MaModelBo bo);
    /** 编辑模型，未指定密钥时保留原值。 */
    Boolean updateByBo(MaModelBo bo);
    /** 逻辑删除模型并清理关联授权。 */
    Boolean deleteWithValidByIds(Collection<Long> ids, Boolean isValid);
    /** 查询供 Agent 管理表单选择的全部启用模型。 */
    List<MaModelOptionVo> listOptions();
}
