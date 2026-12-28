package org.dromara.multiagent.mapper;

import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.multiagent.domain.MaUserMemory;
import org.dromara.multiagent.domain.vo.MaUserMemoryVo;
import org.apache.ibatis.annotations.*;
import java.time.LocalDateTime;

/** 个人记忆数据访问。 */
public interface MaUserMemoryMapper extends BaseMapperPlus<MaUserMemory, MaUserMemoryVo> {
    /** 回滚专用读取，包含已软删记录，SQL中仍强制限制员工归属。 */
    @Select("SELECT * FROM ma_user_memory WHERE id = #{id} AND user_id = #{userId}")
    MaUserMemory selectIncludingDeleted(@Param("id") Long id, @Param("userId") Long userId);

    /** 恢复本人已软删记忆；普通更新仍使用MyBatis-Plus逻辑删除条件。 */
    @Update("UPDATE ma_user_memory SET del_flag = '0', content = #{memory.content}, "
        + "category = #{memory.category}, tier = #{memory.tier}, update_by = #{userId}, update_time = #{now} "
        + "WHERE id = #{memory.id} AND user_id = #{userId} AND del_flag = '1'")
    int restore(@Param("memory") MaUserMemory memory, @Param("userId") Long userId, @Param("now") LocalDateTime now);
}
