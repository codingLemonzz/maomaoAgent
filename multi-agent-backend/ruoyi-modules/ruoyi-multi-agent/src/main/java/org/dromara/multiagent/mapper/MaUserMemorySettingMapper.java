package org.dromara.multiagent.mapper;

import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.multiagent.domain.MaUserMemorySetting;
import org.dromara.multiagent.domain.vo.MaUserMemorySettingVo;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

/** 个人记忆数据访问。 */
public interface MaUserMemorySettingMapper extends BaseMapperPlus<MaUserMemorySetting, MaUserMemorySettingVo> {
    /** 并发首次写入时安全建立默认设置，随后通过行锁串行化该用户的记忆变更。 */
    @Insert("INSERT INTO ma_user_memory_setting (user_id) VALUES (#{userId}) ON DUPLICATE KEY UPDATE user_id = #{userId}")
    int insertDefault(@Param("userId") Long userId);
}
