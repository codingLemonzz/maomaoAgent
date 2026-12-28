package org.dromara.multiagent.mapper;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.multiagent.domain.MaSession;
import org.dromara.multiagent.domain.vo.MaSessionVo;

import java.util.List;

/** ma_session 数据访问。 */
public interface MaSessionMapper extends BaseMapperPlus<MaSession, MaSessionVo> {

    /** 按账号或昵称模糊查找用户ID，供管理员历史会话搜索使用。 */
    @Select("SELECT user_id FROM sys_user WHERE del_flag = '0' AND (user_name LIKE CONCAT('%', #{keyword}, '%') OR nick_name LIKE CONCAT('%', #{keyword}, '%')) LIMIT 200")
    List<Long> selectUserIdsByKeyword(@Param("keyword") String keyword);

    /** 按消息内容模糊查找会话ID，供管理员历史会话全文搜索使用。 */
    @Select("SELECT DISTINCT session_id FROM ma_message WHERE content LIKE CONCAT('%', #{keyword}, '%') LIMIT 500")
    List<Long> selectSessionIdsByMessageKeyword(@Param("keyword") String keyword);
}
