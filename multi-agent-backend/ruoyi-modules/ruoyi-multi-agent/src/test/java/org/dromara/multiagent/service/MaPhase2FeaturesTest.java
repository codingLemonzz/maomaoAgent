package org.dromara.multiagent.service;

import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.bo.MaFeedbackHandleBo;
import org.dromara.multiagent.domain.bo.MaFeedbackSubmitBo;
import org.dromara.multiagent.domain.bo.MaSessionShareCreateBo;
import org.dromara.multiagent.domain.vo.*;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.impl.MaFeedbackServiceImpl;
import org.dromara.multiagent.service.impl.MaResourceVersionServiceImpl;
import org.dromara.multiagent.service.impl.MaSessionFileServiceImpl;
import org.dromara.multiagent.service.impl.MaSessionShareServiceImpl;
import org.dromara.system.api.DeptService;
import org.dromara.system.api.UserService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class MaPhase2FeaturesTest {

    @Test
    void prepareWorkspaceRestoreFilesShouldDeduplicateAndExcludeCurrentFiles() {
        MaSessionFileMapper fileMapper = mock(MaSessionFileMapper.class);
        IMaSessionService sessionService = mock(IMaSessionService.class);
        MaSessionMapper sessionMapper = mock(MaSessionMapper.class);
        MaMessageMapper messageMapper = mock(MaMessageMapper.class);
        MaSessionFileServiceImpl service = new MaSessionFileServiceImpl(fileMapper, sessionService, sessionMapper, messageMapper);

        MaSession session = new MaSession();
        session.setId(50L);
        session.setUserId(7L);

        MaSessionFile newestOutput = new MaSessionFile();
        newestOutput.setId(103L);
        newestOutput.setSessionId(50L);
        newestOutput.setUserId(7L);
        newestOutput.setFileName("report.xlsx");
        newestOutput.setFileSize(2048L);
        newestOutput.setDirection("OUTPUT");
        newestOutput.setSandboxPath("/workspace/outputs/report.xlsx");
        newestOutput.setStoragePath("oss://minio/multi-agent/u7/s50/output/u_report.xlsx");

        MaSessionFile olderSameOutput = new MaSessionFile();
        olderSameOutput.setId(102L);
        olderSameOutput.setSessionId(50L);
        olderSameOutput.setUserId(7L);
        olderSameOutput.setFileName("report.xlsx");
        olderSameOutput.setFileSize(1024L);
        olderSameOutput.setDirection("OUTPUT");
        olderSameOutput.setSandboxPath("/workspace/outputs/report.xlsx");
        olderSameOutput.setStoragePath("oss://minio/multi-agent/u7/s50/output/old_report.xlsx");

        MaSessionFile currentTurnUpload = new MaSessionFile();
        currentTurnUpload.setId(104L);
        currentTurnUpload.setSessionId(50L);
        currentTurnUpload.setUserId(7L);
        currentTurnUpload.setFileName("new.csv");
        currentTurnUpload.setFileSize(512L);
        currentTurnUpload.setDirection("INPUT");
        currentTurnUpload.setSandboxPath("/workspace/uploads/new.csv");
        currentTurnUpload.setStoragePath("oss://minio/multi-agent/u7/s50/input/u_new.csv");

        MaSessionFile priorUpload = new MaSessionFile();
        priorUpload.setId(101L);
        priorUpload.setSessionId(50L);
        priorUpload.setUserId(7L);
        priorUpload.setFileName("raw.csv");
        priorUpload.setFileSize(1000L);
        priorUpload.setDirection("INPUT");
        priorUpload.setSandboxPath("/workspace/uploads/raw.csv");
        priorUpload.setStoragePath("oss://minio/multi-agent/u7/s50/input/u_raw.csv");

        when(fileMapper.selectList(any())).thenReturn(List.of(currentTurnUpload, newestOutput, olderSameOutput, priorUpload));

        List<Map<String, Object>> restored = service.prepareWorkspaceRestoreFiles(session, List.of(104L), "http://127.0.0.1:8080");
        assertEquals(2, restored.size());
        assertEquals("103", restored.get(0).get("fileId"));
        assertEquals("/workspace/outputs/report.xlsx", restored.get(0).get("targetPath"));
        assertEquals("101", restored.get(1).get("fileId"));
        assertEquals("/workspace/uploads/raw.csv", restored.get(1).get("targetPath"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void shareLifecycleShouldCreateViewAndRejectRevoked() {
        MaSessionShareMapper shareMapper = mock(MaSessionShareMapper.class);
        IMaSessionService sessionService = mock(IMaSessionService.class);
        MaSessionMapper sessionMapper = mock(MaSessionMapper.class);
        MaMessageMapper messageMapper = mock(MaMessageMapper.class);
        MaSessionFileMapper fileMapper = mock(MaSessionFileMapper.class);
        MaAgentMapper agentMapper = mock(MaAgentMapper.class);
        IMaSessionFileService fileService = mock(IMaSessionFileService.class);
        ObjectProvider<UserService> userProvider = mock(ObjectProvider.class);

        MaSessionShareServiceImpl service = new MaSessionShareServiceImpl(
            shareMapper, sessionService, sessionMapper, messageMapper, fileMapper, agentMapper, fileService, userProvider);

        MaSession session = new MaSession();
        session.setId(99L);
        session.setUserId(1L);
        session.setMainAgentId(10L);
        session.setTitle("季度经营分析");

        when(sessionService.requireOwned(99L)).thenReturn(session);
        when(shareMapper.insert(any(MaSessionShare.class))).thenAnswer(inv -> {
            MaSessionShare s = inv.getArgument(0);
            s.setId(500L);
            return 1;
        });

        MaSessionShareCreateBo createBo = new MaSessionShareCreateBo();
        createBo.setExpireDays(7);
        MaSessionShareVo created = service.createShare(99L, createBo);
        assertEquals("500", created.getId());
        assertEquals("季度经营分析", created.getTitle());
        assertNotNull(created.getShareToken());
        assertFalse(created.isRevoked());
        assertFalse(created.isExpired());

        MaSessionShare stored = new MaSessionShare();
        stored.setId(500L);
        stored.setShareToken(created.getShareToken());
        stored.setSessionId(99L);
        stored.setOwnerUserId(1L);
        stored.setTitle("季度经营分析");
        stored.setRevoked("0");
        stored.setViewCount(0);
        stored.setExpireTime(LocalDateTime.now().plusDays(7));
        stored.setCreateTime(LocalDateTime.now());

        when(shareMapper.selectOne(any())).thenReturn(stored);
        when(sessionMapper.selectById(99L)).thenReturn(session);
        when(shareMapper.update(isNull(), any())).thenReturn(1);
        when(messageMapper.selectVoList(any())).thenReturn(List.of());
        when(fileMapper.selectVoList(any())).thenReturn(List.of());

        MaSessionShareDetailVo detail = service.viewShare(created.getShareToken());
        assertEquals(1, detail.getShare().getViewCount());
        assertEquals("企业智能主脑", detail.getAgentName());

        stored.setRevoked("1");
        ServiceException ex = assertThrows(ServiceException.class, () -> service.viewShare(created.getShareToken()));
        assertTrue(ex.getMessage().contains("撤销"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void feedbackShouldSubmitCalculateStatsAndHandle() {
        MaMessageFeedbackMapper feedbackMapper = mock(MaMessageFeedbackMapper.class);
        MaMessageMapper messageMapper = mock(MaMessageMapper.class);
        MaSessionMapper sessionMapper = mock(MaSessionMapper.class);
        IMaSessionService sessionService = mock(IMaSessionService.class);
        ObjectProvider<UserService> userProvider = mock(ObjectProvider.class);
        ObjectProvider<DeptService> deptProvider = mock(ObjectProvider.class);

        MaFeedbackServiceImpl service = new MaFeedbackServiceImpl(
            feedbackMapper, messageMapper, sessionMapper, sessionService, userProvider, deptProvider);

        MaMessage msg = new MaMessage();
        msg.setId(801L);
        msg.setSessionId(88L);
        msg.setUserId(1L);
        msg.setRole("ASSISTANT");
        msg.setContent("回答内容");

        MaSession session = new MaSession();
        session.setId(88L);
        session.setUserId(1L);
        session.setDeptId(100L);
        session.setTitle("测试会话");

        when(messageMapper.selectById(801L)).thenReturn(msg);
        when(sessionService.requireOwned(88L)).thenReturn(session);
        when(feedbackMapper.selectOne(any())).thenReturn(null);
        when(feedbackMapper.insert(any(MaMessageFeedback.class))).thenAnswer(inv -> {
            MaMessageFeedback f = inv.getArgument(0);
            f.setId(9001L);
            return 1;
        });

        try (MockedStatic<LoginHelper> mocked = mockStatic(LoginHelper.class)) {
            mocked.when(LoginHelper::getUserId).thenReturn(1L);
            MaFeedbackSubmitBo bo = new MaFeedbackSubmitBo();
            bo.setMessageId(801L);
            bo.setRating("DOWN");
            bo.setReasonTags(List.of("事实错误", "格式问题"));
            bo.setComment("数据口径不对");

            MaFeedbackVo vo = service.submit(bo);
            assertEquals("DOWN", vo.getRating());
            assertEquals("OPEN", vo.getStatus());
            assertEquals(List.of("事实错误", "格式问题"), vo.getReasonTags());

            MaMessageFeedback up = new MaMessageFeedback();
            up.setId(9002L);
            up.setRating("UP");
            up.setStatus("RESOLVED");
            MaMessageFeedback down = new MaMessageFeedback();
            down.setId(9001L);
            down.setSessionId(88L);
            down.setMessageId(801L);
            down.setUserId(1L);
            down.setRating("DOWN");
            down.setReasonTags("事实错误,格式问题");
            down.setStatus("OPEN");

            when(feedbackMapper.selectList(any())).thenReturn(List.of(up, down));
            MaFeedbackStatsVo stats = service.queryStats(null);
            assertEquals(2, stats.getTotalCount());
            assertEquals(1, stats.getTotalUp());
            assertEquals(1, stats.getTotalDown());
            assertEquals(1, stats.getOpenBadcase());
            assertEquals(50.0, stats.getSatisfactionRate());

            when(feedbackMapper.selectById(9001L)).thenReturn(down);
            when(sessionMapper.selectList(any())).thenReturn(List.of(session));
            when(messageMapper.selectList(any())).thenReturn(List.of(msg));
            MaFeedbackHandleBo handleBo = new MaFeedbackHandleBo();
            handleBo.setStatus("RESOLVED");
            handleBo.setHandleNote("已修正提示词");
            MaFeedbackVo handled = service.handle(9001L, handleBo);
            assertEquals("RESOLVED", handled.getStatus());
            assertEquals("已修正提示词", handled.getHandleNote());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void versionServiceShouldDeduplicateAndRollbackAgentPrompt() {
        MaResourceVersionMapper versionMapper = mock(MaResourceVersionMapper.class);
        MaAgentMapper agentMapper = mock(MaAgentMapper.class);
        MaSkillMapper skillMapper = mock(MaSkillMapper.class);
        SkillPackageService packageService = mock(SkillPackageService.class);
        ObjectProvider<UserService> userProvider = mock(ObjectProvider.class);

        MaResourceVersionServiceImpl service = new MaResourceVersionServiceImpl(
            versionMapper, agentMapper, skillMapper, packageService, JsonMapper.builder().build(), userProvider);

        MaAgent agent = new MaAgent();
        agent.setId(10L);
        agent.setAgentCode("main-brain");
        agent.setAgentName("企业智能主脑");
        agent.setSystemPrompt("你是第一版提示词");
        agent.setStatus("0");

        List<MaResourceVersion> saved = new ArrayList<>();
        when(versionMapper.selectOne(any())).thenAnswer(inv -> saved.isEmpty() ? null : saved.getLast());
        when(versionMapper.insert(any(MaResourceVersion.class))).thenAnswer(inv -> {
            MaResourceVersion v = inv.getArgument(0);
            v.setId((long) (saved.size() + 1));
            saved.add(v);
            return 1;
        });

        try (MockedStatic<LoginHelper> mocked = mockStatic(LoginHelper.class)) {
            mocked.when(LoginHelper::getUserId).thenReturn(1L);
            service.recordAgentSnapshot(agent, "初始创建");
            assertEquals(1, saved.size());
            assertEquals(1, saved.getFirst().getVersionNo());

            // 相同内容不重复生成快照
            service.recordAgentSnapshot(agent, "未改动保存");
            assertEquals(1, saved.size());

            // 修改提示词后生成 v2
            agent.setSystemPrompt("你是第二版提示词");
            service.recordAgentSnapshot(agent, "优化提示词");
            assertEquals(2, saved.size());
            assertEquals(2, saved.get(1).getVersionNo());

            // 回滚到 v1
            when(versionMapper.selectById(1L)).thenReturn(saved.getFirst());
            when(agentMapper.selectById(10L)).thenReturn(agent);
            MaResourceVersionVo rolled = service.rollback("AGENT", 10L, 1L);
            assertEquals(3, rolled.getVersionNo());
            assertEquals("回滚至 v1", rolled.getChangeSummary());
            ArgumentCaptor<MaAgent> captor = ArgumentCaptor.forClass(MaAgent.class);
            verify(agentMapper).updateById(captor.capture());
            assertEquals("你是第一版提示词", captor.getValue().getSystemPrompt());
        }
    }
}
