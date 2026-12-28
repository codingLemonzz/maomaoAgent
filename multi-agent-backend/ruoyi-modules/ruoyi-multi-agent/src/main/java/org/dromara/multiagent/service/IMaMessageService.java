package org.dromara.multiagent.service;

import org.dromara.multiagent.domain.vo.MaMessageVo;
import java.util.List;

/** 个人会话消息查询。 */
public interface IMaMessageService {
    /** 校验本人会话后查询，子表同时限定 userId。 */
    List<MaMessageVo> queryBySession(Long sessionId);
}
