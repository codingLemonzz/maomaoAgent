package org.dromara.multiagent.service.impl;

import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.multiagent.domain.MaExecutionTrace;
import org.dromara.multiagent.domain.MaSession;
import org.dromara.multiagent.domain.vo.MaExecutionTraceVo;
import org.dromara.multiagent.mapper.MaExecutionTraceMapper;
import org.dromara.multiagent.service.IMaExecutionTraceService;
import org.dromara.multiagent.service.IMaSessionService;
import org.springframework.stereotype.Service;
import java.util.List;

/** 本人会话与子表归属双重过滤。 */
@RequiredArgsConstructor
@Service
public class MaExecutionTraceServiceImpl implements IMaExecutionTraceService {
    private final MaExecutionTraceMapper traceMapper;
    private final IMaSessionService sessionService;

    @Override
    public List<MaExecutionTraceVo> queryBySession(Long sessionId) {
        MaSession session = sessionService.requireOwned(sessionId);
        return traceMapper.selectVoList(QueryBuilder.lambda(MaExecutionTrace.class)
            .eq(MaExecutionTrace::getSessionId, sessionId).eq(MaExecutionTrace::getUserId, session.getUserId())
            .orderByAsc(MaExecutionTrace::getCreateTime).orderByAsc(MaExecutionTrace::getId).build());
    }
}
