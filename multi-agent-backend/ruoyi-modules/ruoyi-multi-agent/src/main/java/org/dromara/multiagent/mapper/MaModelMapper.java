package org.dromara.multiagent.mapper;

import org.apache.ibatis.annotations.Select;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.multiagent.domain.MaModel;
import org.dromara.multiagent.domain.vo.MaModelVo;

/** ma_model 数据访问。 */
public interface MaModelMapper extends BaseMapperPlus<MaModel, MaModelVo> {

    /** 唯一索引覆盖逻辑删除记录，判重时也需包含这些编码。 */
    @Select("SELECT id FROM ma_model WHERE model_code = #{modelCode}")
    Long selectIdByCodeIncludingDeleted(String modelCode);
}
