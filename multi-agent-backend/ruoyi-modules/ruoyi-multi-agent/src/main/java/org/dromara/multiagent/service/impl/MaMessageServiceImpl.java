package org.dromara.multiagent.service.impl;

import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.multiagent.domain.MaMessage;
import org.dromara.multiagent.domain.MaSession;
import org.dromara.multiagent.domain.vo.MaMessageVo;
import org.dromara.multiagent.mapper.MaMessageMapper;
import org.dromara.multiagent.service.IMaMessageService;
import org.dromara.multiagent.service.IMaSessionService;
import org.springframework.stereotype.Service;
import java.util.List;

/** 本人会话与子表归属双重过滤。 */
@RequiredArgsConstructor
@Service
public class MaMessageServiceImpl implements IMaMessageService {
    private final MaMessageMapper messageMapper;
    private final IMaSessionService sessionService;

    @Override
    public List<MaMessageVo> queryBySession(Long sessionId) {
        MaSession session = sessionService.requireOwned(sessionId);
        return messageMapper.selectVoList(QueryBuilder.lambda(MaMessage.class)
            .eq(MaMessage::getSessionId, sessionId).eq(MaMessage::getUserId, session.getUserId())
            .orderByAsc(MaMessage::getCreateTime).orderByAsc(MaMessage::getId).build());
    }
}
