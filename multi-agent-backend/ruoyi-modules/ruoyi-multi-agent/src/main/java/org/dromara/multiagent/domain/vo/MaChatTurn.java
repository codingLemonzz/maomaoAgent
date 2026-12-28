package org.dromara.multiagent.domain.vo;

import org.dromara.multiagent.domain.MaMessage;
import org.dromara.multiagent.domain.MaSession;

/** 已占用会话并落库的单轮对话状态，仅在控制面内部使用。 */
public record MaChatTurn(MaSession session, MaMessage assistant, String traceId, String usageType) {
    public MaChatTurn(MaSession session, MaMessage assistant, String traceId) {
        this(session, assistant, traceId, "CHAT");
    }
}
