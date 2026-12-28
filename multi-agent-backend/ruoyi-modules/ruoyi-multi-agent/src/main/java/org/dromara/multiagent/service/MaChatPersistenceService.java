package org.dromara.multiagent.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.vo.MaChatTurn;
import org.dromara.multiagent.mapper.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.List;

/** 对话轮次的事务边界：占用和消息落库一起提交，终态消息和释放一起提交。 */
@RequiredArgsConstructor
@Service
public class MaChatPersistenceService {
    private final IMaSessionService sessionService;
    private final MaSessionMapper sessionMapper;
    private final MaMessageMapper messageMapper;
    @Autowired(required = false)
    private MaExecutionTraceMapper traceMapper;

    /** 在请求线程验证本人会话、原子占用并保存用户消息与助手占位记录。 */
    @Transactional(rollbackFor = Exception.class)
    public MaChatTurn start(Long sessionId, String prompt, String traceId) {
        MaSession session = sessionService.requireOwned(sessionId);
        return startTurn(session, prompt, traceId, "CHAT");
    }

    /** 开放调用已在服务端按执行账号和 Agent 校验会话。 */
    @Transactional(rollbackFor = Exception.class)
    public MaChatTurn startTurn(MaSession session, String prompt, String traceId, String usageType) {
        Long sessionId = session.getId();
        int locked = sessionMapper.update(null, new LambdaUpdateWrapper<MaSession>()
            .eq(MaSession::getId, sessionId).eq(MaSession::getUserId, session.getUserId())
            .ne(MaSession::getSandboxStatus, "RUNNING").ne(MaSession::getSandboxStatus, "DELETING")
            .set(MaSession::getSandboxStatus, "RUNNING").set(MaSession::getLastActiveTime, LocalDateTime.now())
            .set(MaSession::getUpdateBy, session.getUserId()).set(MaSession::getUpdateTime, LocalDateTime.now()));
        if (locked == 0) {
            throw new ServiceException("会话正在执行，请等待当前轮次完成");
        }
        for (String role : new String[]{"USER", "ASSISTANT"}) {
            MaMessage message = new MaMessage();
            message.setSessionId(sessionId);
            message.setUserId(session.getUserId());
            message.setRole(role);
            message.setTraceId(traceId);
            message.setContent("USER".equals(role) ? prompt : "");
            message.setStatus("USER".equals(role) ? "DONE" : "RUNNING");
            message.setCreateBy(session.getUserId());
            message.setUpdateBy(session.getUserId());
            message.setCreateDept(session.getDeptId());
            messageMapper.insert(message);
            if ("ASSISTANT".equals(role)) {
                return new MaChatTurn(session, message, traceId, usageType);
            }
        }
        throw new IllegalStateException("助手消息未创建");
    }

    /** 立即保存本人会话的压缩检查点，迟到事件不能回退已保存的消息边界。 */
    @Transactional(rollbackFor = Exception.class)
    public void saveCompaction(Long sessionId, Long userId, String summary, Long compactedUntilMessageId) {
        if (sessionId == null || userId == null || summary == null || summary.isBlank() || summary.length() > 200_000
            || compactedUntilMessageId == null || compactedUntilMessageId <= 0) {
            throw new ServiceException("无效的上下文压缩检查点");
        }
        sessionMapper.update(null, new LambdaUpdateWrapper<MaSession>()
            .eq(MaSession::getId, sessionId).eq(MaSession::getUserId, userId)
            .and(query -> query.isNull(MaSession::getCompactedUntilMessageId)
                .or().le(MaSession::getCompactedUntilMessageId, compactedUntilMessageId))
            .set(MaSession::getCompactedSummary, summary)
            .set(MaSession::getCompactedUntilMessageId, compactedUntilMessageId)
            .set(MaSession::getUpdateBy, userId).set(MaSession::getUpdateTime, LocalDateTime.now()));
    }

    /** 使用请求线程已验证的归属快照落终态；异步线程不读取 Sa-Token ThreadLocal。 */
    @Transactional(rollbackFor = Exception.class)
    public void finish(MaChatTurn turn) {
        MaMessage message = turn.assistant();
        MaSession session = turn.session();
        int updated = messageMapper.update(null, new LambdaUpdateWrapper<MaMessage>()
            .eq(MaMessage::getId, message.getId()).eq(MaMessage::getSessionId, session.getId())
            .eq(MaMessage::getUserId, session.getUserId()).eq(MaMessage::getStatus, "RUNNING")
            .set(MaMessage::getContent, message.getContent()).set(MaMessage::getThinking, message.getThinking())
            .set(MaMessage::getStatus, message.getStatus()).set(MaMessage::getErrorMsg, message.getErrorMsg())
            .set(MaMessage::getPromptTokens, message.getPromptTokens() == null ? 0 : message.getPromptTokens())
            .set(MaMessage::getCompletionTokens, message.getCompletionTokens() == null ? 0 : message.getCompletionTokens())
            .set(MaMessage::getStepCount, message.getStepCount() == null ? 0 : message.getStepCount())
            .set(MaMessage::getTtftMs, message.getTtftMs() == null ? 0 : message.getTtftMs())
            .set(MaMessage::getLlmMs, message.getLlmMs() == null ? 0 : message.getLlmMs())
            .set(MaMessage::getToolMs, message.getToolMs() == null ? 0 : message.getToolMs())
            .set(MaMessage::getCacheReadTokens, message.getCacheReadTokens() == null ? 0 : message.getCacheReadTokens())
            .set(MaMessage::getContextWindow, message.getContextWindow() == null ? 0 : message.getContextWindow())
            .set(MaMessage::getCostMs, message.getCostMs() == null ? 0 : message.getCostMs())
            .set(MaMessage::getUpdateBy, session.getUserId()).set(MaMessage::getUpdateTime, LocalDateTime.now()));
        if (updated != 1) {
            throw new ServiceException("对话消息状态已变更，无法保存结果");
        }
        sessionMapper.update(null, new LambdaUpdateWrapper<MaSession>()
            .eq(MaSession::getId, session.getId()).eq(MaSession::getUserId, session.getUserId())
            .eq(MaSession::getSandboxStatus, "RUNNING").set(MaSession::getSandboxStatus, "IDLE")
            .set(MaSession::getLastActiveTime, LocalDateTime.now()).set(MaSession::getUpdateBy, session.getUserId())
            .set(MaSession::getUpdateTime, LocalDateTime.now()));
    }

    /** 服务启动自愈：将上次异常中断遗留的 RUNNING 会话、消息与执行轨迹收口，避免永久锁死。 */
    @Transactional(rollbackFor = Exception.class)
    public int recoverStaleRuns(String reason) {
        LocalDateTime now = LocalDateTime.now();
        String safeReason = reason == null || reason.isBlank() ? "服务重启导致本轮任务中断，请重新发起" : reason;
        if (traceMapper != null) {
            traceMapper.update(null, new LambdaUpdateWrapper<MaExecutionTrace>()
                .eq(MaExecutionTrace::getStatus, "RUNNING")
                .set(MaExecutionTrace::getStatus, "FAILED"));
        }
        messageMapper.update(null, new LambdaUpdateWrapper<MaMessage>()
            .eq(MaMessage::getStatus, "RUNNING")
            .set(MaMessage::getStatus, "FAILED")
            .set(MaMessage::getErrorMsg, safeReason)
            .set(MaMessage::getUpdateTime, now));
        return sessionMapper.update(null, new LambdaUpdateWrapper<MaSession>()
            .eq(MaSession::getSandboxStatus, "RUNNING")
            .set(MaSession::getSandboxStatus, "IDLE")
            .set(MaSession::getUpdateTime, now));
    }

    /** 查询超过指定阈值仍处于 RUNNING 的会话，供定时巡检回收孤儿锁。 */
    public List<MaSession> listStaleRunningSessions(LocalDateTime activeBefore) {
        return sessionMapper.selectList(QueryBuilder.lambda(MaSession.class)
            .select(MaSession::getId, MaSession::getUserId, MaSession::getSessionKey, MaSession::getLastActiveTime)
            .eq(MaSession::getSandboxStatus, "RUNNING")
            .lt(MaSession::getLastActiveTime, activeBefore)
            .build());
    }

    /** 释放单个孤儿 RUNNING 会话锁并收口其运行中消息与轨迹。 */
    @Transactional(rollbackFor = Exception.class)
    public int forceUnlockSession(Long sessionId, Long userId, String messageStatus, String reason) {
        LocalDateTime now = LocalDateTime.now();
        String finalStatus = "CANCELLED".equals(messageStatus) ? "CANCELLED" : "FAILED";
        String safeReason = reason == null || reason.isBlank() ? "任务异常中断，已自动释放会话锁" : reason;
        if (traceMapper != null) {
            traceMapper.update(null, new LambdaUpdateWrapper<MaExecutionTrace>()
                .eq(MaExecutionTrace::getSessionId, sessionId)
                .eq(MaExecutionTrace::getUserId, userId)
                .eq(MaExecutionTrace::getStatus, "RUNNING")
                .set(MaExecutionTrace::getStatus, finalStatus));
        }
        messageMapper.update(null, new LambdaUpdateWrapper<MaMessage>()
            .eq(MaMessage::getSessionId, sessionId)
            .eq(MaMessage::getUserId, userId)
            .eq(MaMessage::getStatus, "RUNNING")
            .set(MaMessage::getStatus, finalStatus)
            .set(MaMessage::getErrorMsg, safeReason)
            .set(MaMessage::getUpdateBy, userId)
            .set(MaMessage::getUpdateTime, now));
        return sessionMapper.update(null, new LambdaUpdateWrapper<MaSession>()
            .eq(MaSession::getId, sessionId)
            .eq(MaSession::getUserId, userId)
            .eq(MaSession::getSandboxStatus, "RUNNING")
            .set(MaSession::getSandboxStatus, "IDLE")
            .set(MaSession::getLastActiveTime, now)
            .set(MaSession::getUpdateBy, userId)
            .set(MaSession::getUpdateTime, now));
    }
}
