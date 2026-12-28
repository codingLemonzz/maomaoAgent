package org.dromara.multiagent.service;

import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.multiagent.domain.MaSession;
import org.dromara.multiagent.domain.bo.MaSessionBo;
import org.dromara.multiagent.domain.bo.MaSessionForkBo;
import org.dromara.multiagent.domain.vo.MaSessionVo;

/** 员工个人会话边界，任何详情操作先校验当前登录用户归属。 */
public interface IMaSessionService {
    /** 校验本人归属；不存在和无权限使用同一错误。 */
    MaSession requireOwned(Long sessionId);
    /** 查询本人会话详情。 */
    MaSessionVo queryById(Long sessionId);
    /** 分页列出本人会话。 */
    PageResult<MaSessionVo> queryPageList(MaSessionBo bo, PageQuery pageQuery);
    /** 创建本人会话，忽略客户端指定的主键和归属字段。 */
    MaSessionVo insertByBo(MaSessionBo bo);
    /** 单独或组合更新本人会话标题、分组与置顶状态。 */
    Boolean updateByBo(MaSessionBo bo);
    /** 删除本人会话及关联消息、轨迹、文件记录。 */
    Boolean deleteById(Long sessionId);
    /** 从指定消息位置分支出新会话，克隆消息、轨迹及有效压缩检查点。 */
    MaSessionVo fork(Long sessionId, MaSessionForkBo bo);
    /** 从指定消息起截断后续轮次（空闲会话用于重新生成或编辑重发）。 */
    int truncateFrom(Long sessionId, Long fromMessageId);
}
