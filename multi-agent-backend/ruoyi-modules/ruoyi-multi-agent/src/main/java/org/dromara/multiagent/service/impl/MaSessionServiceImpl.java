package org.dromara.multiagent.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.bo.MaSessionBo;
import org.dromara.multiagent.domain.bo.MaSessionForkBo;
import org.dromara.multiagent.domain.vo.MaSessionVo;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.IMaSessionService;
import org.dromara.multiagent.service.ResourceAuthFilterService;
import org.dromara.system.api.model.LoginUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.*;

/** 个人会话隔离及生命周期；管理账号也不能访问其他员工会话。 */
@RequiredArgsConstructor
@Service
public class MaSessionServiceImpl implements IMaSessionService {
    private final MaSessionMapper sessionMapper;
    private final MaMessageMapper messageMapper;
    private final MaExecutionTraceMapper traceMapper;
    private final MaSessionFileMapper fileMapper;
    private final ResourceAuthFilterService authFilterService;

    @Override
    public MaSession requireOwned(Long sessionId) {
        Long userId = LoginHelper.getUserId();
        if (sessionId == null || userId == null) {
            throw new ServiceException("会话不存在或无权访问");
        }
        MaSession session = sessionMapper.selectById(sessionId);
        if (session == null || MaSession.OPEN_GROUP.equals(session.getGroupName()) || !userId.equals(session.getUserId())) {
            throw new ServiceException("会话不存在或无权访问");
        }
        return session;
    }

    @Override
    public MaSessionVo queryById(Long sessionId) {
        return MapstructUtils.convert(requireOwned(sessionId), MaSessionVo.class);
    }

    @Override
    public PageResult<MaSessionVo> queryPageList(MaSessionBo bo, PageQuery pageQuery) {
        Long userId = LoginHelper.getUserId();
        if (userId == null) {
            throw new ServiceException("请先登录");
        }
        Page<MaSession> requestPage = pageQuery.build();
        // 工作台固定按置顶、活跃时间排序，通用列表排序参数不能覆盖此顺序。
        requestPage.orders().clear();
        Page<MaSessionVo> page = sessionMapper.selectVoPage(requestPage, QueryBuilder.lambda(MaSession.class)
            .eq(MaSession::getUserId, userId).likeIfText(MaSession::getTitle, bo.getTitle())
            .eqIfPresent(MaSession::getGroupName, bo.getGroupName())
            .orderByDesc(MaSession::getPinned).orderByDesc(MaSession::getLastActiveTime).orderByDesc(MaSession::getId).build()
            .and(q -> q.isNull(MaSession::getGroupName).or().ne(MaSession::getGroupName, MaSession.OPEN_GROUP))
            .select(MaSession.class, field -> !"compactedSummary".equals(field.getProperty())));
        return PageResult.build(page.getRecords(), page.getTotal());
    }

    @Override
    public MaSessionVo insertByBo(MaSessionBo bo) {
        Long userId = LoginHelper.getUserId();
        LoginUser user = LoginHelper.getLoginUser();
        if (userId == null || user == null || bo.getMainAgentId() == null) {
            throw new ServiceException("登录用户或主脑不能为空");
        }
        if (authFilterService.availableMain().stream().noneMatch(a -> bo.getMainAgentId().equals(a.getId()))) {
            throw new ServiceException("主脑不可用或未授权");
        }
        MaSession session = new MaSession();
        session.setSessionKey(UUID.randomUUID().toString());
        session.setUserId(userId);
        session.setDeptId(user.getDeptId());
        session.setCreateBy(userId);
        session.setCreateDept(user.getDeptId());
        session.setMainAgentId(bo.getMainAgentId());
        session.setTitle(bo.getTitle() == null || bo.getTitle().isBlank() ? "新对话" : bo.getTitle());
        if (bo.getGroupName() != null && (bo.getGroupName().length() > 64 || MaSession.OPEN_GROUP.equalsIgnoreCase(bo.getGroupName().strip()))
            || bo.getPinned() != null && !Set.of("0", "1").contains(bo.getPinned())) {
            throw new ServiceException("分组名称过长或置顶状态非法");
        }
        session.setGroupName(bo.getGroupName() == null ? "" : bo.getGroupName());
        session.setPinned(bo.getPinned() == null ? "0" : bo.getPinned());
        if (bo.getIncognito() != null && !Set.of("0", "1").contains(bo.getIncognito())) {
            throw new ServiceException("无痕状态非法");
        }
        session.setIncognito(bo.getIncognito() == null ? "0" : bo.getIncognito());
        session.setSandboxMode("LOCAL_ISOLATED");
        session.setSandboxStatus("IDLE");
        session.setLastActiveTime(LocalDateTime.now());
        sessionMapper.insert(session);
        bo.setId(session.getId());
        return MapstructUtils.convert(session, MaSessionVo.class);
    }

    @Override
    public Boolean updateByBo(MaSessionBo bo) {
        MaSession session = requireOwned(bo.getId());
        if (bo.getTitle() == null && bo.getGroupName() == null && bo.getPinned() == null && bo.getIncognito() == null) {
            throw new ServiceException("请提供标题、分组、置顶或无痕状态");
        }
        if (bo.getTitle() != null && (bo.getTitle().isBlank() || bo.getTitle().length() > 255)) {
            throw new ServiceException("会话标题不能为空且不能超过 255 字符");
        }
        if (bo.getGroupName() != null && (bo.getGroupName().length() > 64 || MaSession.OPEN_GROUP.equalsIgnoreCase(bo.getGroupName().strip()))
            || bo.getPinned() != null && !Set.of("0", "1").contains(bo.getPinned())) {
            throw new ServiceException("分组名称过长或置顶状态非法");
        }
        if (bo.getIncognito() != null && !Set.of("0", "1").contains(bo.getIncognito())) {
            throw new ServiceException("无痕状态非法");
        }
        if (bo.getIncognito() != null && ("RUNNING".equals(session.getSandboxStatus()) || "DELETING".equals(session.getSandboxStatus()))) {
            throw new ServiceException("会话正在执行，请等待结束后再修改无痕状态");
        }
        return sessionMapper.update(null, new LambdaUpdateWrapper<MaSession>()
            .eq(MaSession::getId, session.getId()).eq(MaSession::getUserId, session.getUserId())
            .ne(bo.getIncognito() != null, MaSession::getSandboxStatus, "RUNNING")
            .ne(bo.getIncognito() != null, MaSession::getSandboxStatus, "DELETING")
            .set(bo.getTitle() != null, MaSession::getTitle, bo.getTitle())
            .set(bo.getGroupName() != null, MaSession::getGroupName, bo.getGroupName())
            .set(bo.getPinned() != null, MaSession::getPinned, bo.getPinned())
            .set(bo.getIncognito() != null, MaSession::getIncognito, bo.getIncognito())
            .set(MaSession::getUpdateBy, session.getUserId())
            .set(MaSession::getUpdateTime, LocalDateTime.now())) > 0;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean deleteById(Long sessionId) {
        MaSession session = requireOwned(sessionId);
        // 原子占用会话再删关联记录，防止删除与发起聊天互相穿插。
        int locked = sessionMapper.update(null, new LambdaUpdateWrapper<MaSession>()
            .eq(MaSession::getId, sessionId).eq(MaSession::getUserId, session.getUserId())
            .ne(MaSession::getSandboxStatus, "RUNNING").ne(MaSession::getSandboxStatus, "DELETING")
            .set(MaSession::getSandboxStatus, "DELETING"));
        if (locked == 0) {
            throw new ServiceException("会话正在执行，请先取消并等待结束");
        }
        messageMapper.delete(QueryBuilder.lambda(MaMessage.class)
            .eq(MaMessage::getSessionId, sessionId).eq(MaMessage::getUserId, session.getUserId()).build());
        traceMapper.delete(QueryBuilder.lambda(MaExecutionTrace.class)
            .eq(MaExecutionTrace::getSessionId, sessionId).eq(MaExecutionTrace::getUserId, session.getUserId()).build());
        fileMapper.delete(QueryBuilder.lambda(MaSessionFile.class)
            .eq(MaSessionFile::getSessionId, sessionId).eq(MaSessionFile::getUserId, session.getUserId()).build());
        return sessionMapper.delete(QueryBuilder.lambda(MaSession.class)
            .eq(MaSession::getId, sessionId).eq(MaSession::getUserId, session.getUserId()).build()) > 0;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MaSessionVo fork(Long sessionId, MaSessionForkBo bo) {
        MaSession source = requireOwned(sessionId);
        LoginUser user = LoginHelper.getLoginUser();
        if (user == null || !source.getUserId().equals(LoginHelper.getUserId())) {
            throw new ServiceException("请先登录");
        }
        Long upToMessageId = bo == null ? null : bo.getUpToMessageId();
        List<MaMessage> sourceMessages = messageMapper.selectList(QueryBuilder.lambda(MaMessage.class)
            .eq(MaMessage::getSessionId, sessionId).eq(MaMessage::getUserId, source.getUserId())
            .orderByAsc(MaMessage::getId).build());
        if (upToMessageId != null && sourceMessages.stream().noneMatch(m -> upToMessageId.equals(m.getId()))) {
            throw new ServiceException("指定的分支消息不存在");
        }
        List<MaMessage> included = sourceMessages.stream()
            .filter(m -> !"RUNNING".equals(m.getStatus()))
            .filter(m -> upToMessageId == null || m.getId() <= upToMessageId)
            .toList();

        MaSession forked = new MaSession();
        forked.setSessionKey(UUID.randomUUID().toString());
        forked.setUserId(source.getUserId());
        forked.setDeptId(source.getDeptId());
        forked.setCreateBy(source.getUserId());
        forked.setCreateDept(source.getDeptId());
        forked.setMainAgentId(source.getMainAgentId());
        String customTitle = bo == null ? null : bo.getTitle();
        String baseTitle = source.getTitle() == null || source.getTitle().isBlank() ? "新对话" : source.getTitle();
        String title = customTitle != null && !customTitle.isBlank() ? customTitle.strip() : baseTitle + " (分支)";
        if (title.length() > 255) { title = title.substring(0, 255); }
        forked.setTitle(title);
        forked.setGroupName(source.getGroupName() == null ? "" : source.getGroupName());
        forked.setPinned("0");
        forked.setIncognito(source.getIncognito() == null ? "0" : source.getIncognito());
        forked.setSandboxMode(source.getSandboxMode() == null ? "LOCAL_ISOLATED" : source.getSandboxMode());
        forked.setSandboxStatus("IDLE");
        forked.setLastActiveTime(LocalDateTime.now());
        sessionMapper.insert(forked);

        Map<Long, Long> messageIdMap = new LinkedHashMap<>();
        Long mappedCompactedUntil = null;
        Long sourceCompactedUntil = source.getCompactedUntilMessageId();
        boolean preserveCompaction = source.getCompactedSummary() != null && !source.getCompactedSummary().isBlank()
            && sourceCompactedUntil != null && (upToMessageId == null || upToMessageId >= sourceCompactedUntil);
        for (MaMessage orig : included) {
            MaMessage copy = new MaMessage();
            copy.setSessionId(forked.getId());
            copy.setUserId(source.getUserId());
            copy.setRole(orig.getRole());
            copy.setContent(orig.getContent());
            copy.setThinking(orig.getThinking());
            copy.setTraceId(orig.getTraceId());
            copy.setStatus(orig.getStatus());
            copy.setErrorMsg(orig.getErrorMsg());
            copy.setPromptTokens(orig.getPromptTokens());
            copy.setCompletionTokens(orig.getCompletionTokens());
            copy.setStepCount(orig.getStepCount());
            copy.setTtftMs(orig.getTtftMs());
            copy.setLlmMs(orig.getLlmMs());
            copy.setToolMs(orig.getToolMs());
            copy.setCacheReadTokens(orig.getCacheReadTokens());
            copy.setContextWindow(orig.getContextWindow());
            copy.setCostMs(orig.getCostMs());
            copy.setCreateBy(source.getUserId());
            copy.setUpdateBy(source.getUserId());
            copy.setCreateDept(source.getDeptId());
            messageMapper.insert(copy);
            messageIdMap.put(orig.getId(), copy.getId());
            if (preserveCompaction && orig.getId() <= sourceCompactedUntil) {
                mappedCompactedUntil = copy.getId();
            }
        }
        if (preserveCompaction && mappedCompactedUntil != null) {
            sessionMapper.update(null, new LambdaUpdateWrapper<MaSession>()
                .eq(MaSession::getId, forked.getId()).eq(MaSession::getUserId, source.getUserId())
                .set(MaSession::getCompactedSummary, source.getCompactedSummary())
                .set(MaSession::getCompactedUntilMessageId, mappedCompactedUntil));
            forked.setCompactedSummary(source.getCompactedSummary());
            forked.setCompactedUntilMessageId(mappedCompactedUntil);
        }
        if (!messageIdMap.isEmpty()) {
            List<MaExecutionTrace> traces = traceMapper.selectList(QueryBuilder.lambda(MaExecutionTrace.class)
                .eq(MaExecutionTrace::getSessionId, sessionId).eq(MaExecutionTrace::getUserId, source.getUserId())
                .orderByAsc(MaExecutionTrace::getId).build());
            for (MaExecutionTrace origTrace : traces) {
                Long mappedMsgId = origTrace.getMessageId() == null ? null : messageIdMap.get(origTrace.getMessageId());
                if (mappedMsgId == null) { continue; }
                MaExecutionTrace copy = new MaExecutionTrace();
                copy.setSessionId(forked.getId());
                copy.setMessageId(mappedMsgId);
                copy.setUserId(source.getUserId());
                copy.setTraceId(origTrace.getTraceId());
                copy.setSpanId(origTrace.getSpanId());
                copy.setParentSpanId(origTrace.getParentSpanId());
                copy.setSpanType(origTrace.getSpanType());
                copy.setTargetName(origTrace.getTargetName());
                copy.setInputJson(origTrace.getInputJson());
                copy.setOutputSummary(origTrace.getOutputSummary());
                copy.setMetaJson(origTrace.getMetaJson());
                copy.setStartedAtMs(origTrace.getStartedAtMs());
                copy.setDurationMs(origTrace.getDurationMs());
                copy.setStatus(origTrace.getStatus());
                copy.setCreateTime(origTrace.getCreateTime());
                traceMapper.insert(copy);
            }
        }
        return MapstructUtils.convert(forked, MaSessionVo.class);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int truncateFrom(Long sessionId, Long fromMessageId) {
        MaSession session = requireOwned(sessionId);
        if (fromMessageId == null || fromMessageId <= 0) {
            throw new ServiceException("请提供有效的消息 ID");
        }
        if ("RUNNING".equals(session.getSandboxStatus()) || "DELETING".equals(session.getSandboxStatus())) {
            throw new ServiceException("会话正在执行，请等待结束后再操作");
        }
        List<MaMessage> targets = messageMapper.selectList(QueryBuilder.lambda(MaMessage.class)
            .eq(MaMessage::getSessionId, sessionId).eq(MaMessage::getUserId, session.getUserId())
            .ge(MaMessage::getId, fromMessageId).build());
        if (targets.isEmpty()) {
            throw new ServiceException("未找到需要回退的消息");
        }
        List<Long> targetIds = targets.stream().map(MaMessage::getId).toList();
        traceMapper.delete(QueryBuilder.lambda(MaExecutionTrace.class)
            .eq(MaExecutionTrace::getSessionId, sessionId).eq(MaExecutionTrace::getUserId, session.getUserId())
            .in(MaExecutionTrace::getMessageId, targetIds).build());
        int deleted = messageMapper.delete(QueryBuilder.lambda(MaMessage.class)
            .eq(MaMessage::getSessionId, sessionId).eq(MaMessage::getUserId, session.getUserId())
            .ge(MaMessage::getId, fromMessageId).build());
        if (session.getCompactedUntilMessageId() != null && session.getCompactedUntilMessageId() >= fromMessageId) {
            sessionMapper.update(null, new LambdaUpdateWrapper<MaSession>()
                .eq(MaSession::getId, sessionId).eq(MaSession::getUserId, session.getUserId())
                .set(MaSession::getCompactedSummary, null)
                .set(MaSession::getCompactedUntilMessageId, null)
                .set(MaSession::getUpdateBy, session.getUserId())
                .set(MaSession::getUpdateTime, LocalDateTime.now()));
        }
        return deleted;
    }
}
