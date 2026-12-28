package org.dromara.multiagent.mapper;

import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.multiagent.domain.MaDefaultMainAgent;
import org.dromara.multiagent.domain.vo.MaDefaultMainAgentVo;

/** ma_default_main_agent 数据访问。 */
public interface MaDefaultMainAgentMapper extends BaseMapperPlus<MaDefaultMainAgent, MaDefaultMainAgentVo> {
    @org.apache.ibatis.annotations.Select("""
        SELECT ur.role_id FROM sys_user_role ur JOIN sys_role r ON r.role_id = ur.role_id
        WHERE ur.user_id = #{userId} AND r.status = '0' AND r.del_flag = '0'
        """)
    java.util.List<Long> activeRoleIds(Long userId);
}
