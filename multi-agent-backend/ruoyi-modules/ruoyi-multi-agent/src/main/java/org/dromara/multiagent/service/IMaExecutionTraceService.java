package org.dromara.multiagent.service;

import org.dromara.multiagent.domain.vo.MaExecutionTraceVo;
import java.util.List;

/** 个人会话执行轨迹查询。 */
public interface IMaExecutionTraceService {
    /** 校验本人会话后查询，子表同时限定 userId。 */
    List<MaExecutionTraceVo> queryBySession(Long sessionId);
}
