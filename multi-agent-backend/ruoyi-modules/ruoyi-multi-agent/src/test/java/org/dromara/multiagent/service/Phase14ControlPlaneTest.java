package org.dromara.multiagent.service;

import cn.hutool.extra.spring.SpringUtil;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sun.net.httpserver.HttpServer;
import io.github.linpeilie.Converter;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.bo.*;
import org.dromara.multiagent.domain.vo.*;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.impl.MaSessionServiceImpl;
import org.dromara.system.api.model.LoginUser;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.context.support.StaticApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class Phase14ControlPlaneTest {
    private HttpServer server;
    private MockedStatic<LoginHelper> login;
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final MaSession session = new MaSession();
    private final MaMessage assistant = new MaMessage();
    private final IMaSessionService sessions = mock(IMaSessionService.class);
    private final MaChatResourceService resources = mock(MaChatResourceService.class);
    private final MaChatPersistenceService persistence = mock(MaChatPersistenceService.class);
    private final MaChatHistoryService history = mock(MaChatHistoryService.class);
    private final MaExecutionTraceMapper traces = mock(MaExecutionTraceMapper.class);
    private final IMaSessionFileService files = mock(IMaSessionFileService.class);
    private final ResourceAuthFilterService auth = mock(ResourceAuthFilterService.class, CALLS_REAL_METHODS);
    private MaChatService chatService;
    private final IMaUserMemoryService memories = mock(IMaUserMemoryService.class);

    @BeforeAll
    static void jsonContext() {
        StaticApplicationContext context = new StaticApplicationContext();
        context.getBeanFactory().registerSingleton("converter", new Converter());
        context.getBeanFactory().registerSingleton("jsonMapper", JsonMapper.builder().build());
        context.refresh();
        new SpringUtil().setApplicationContext(context);
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, MaSession.class);
        TableInfoHelper.initTableInfo(assistant, MaMessage.class);
        TableInfoHelper.initTableInfo(assistant, MaExecutionTrace.class);
    }

    @BeforeEach
    void setup() throws Exception {
        server = TestHttpTransport.server();
        server.start();
        HarnessGatewayClient gateway = TestHttpTransport.gateway("http://127.0.0.1:" + server.getAddress().getPort(), mapper);
        InternalJwtService jwt = new InternalJwtService("dev-multi-agent-internal-jwt-secret-change-me-32bytes", 300, mapper);
        chatService = new MaChatService(sessions, resources, persistence, jwt, gateway, traces, mapper, files, auth, history, memories);
        when(memories.getSetting(10L)).thenReturn(new org.dromara.multiagent.domain.vo.MaUserMemorySettingVo());
        MaModel defModel = new MaModel();
        defModel.setModelCode("deepseek-chat");
        defModel.setIsDefault("1");
        defModel.setContextWindow(131072);
        doReturn(List.of(defModel)).when(auth).visibleModels(eq(10L), nullable(Long.class), eq(List.of()));

        session.setId(1L);
        session.setSessionKey("session-p14");
        session.setUserId(10L);
        session.setDeptId(100L);
        session.setSandboxStatus("IDLE");
        assistant.setId(20L);
        assistant.setSessionId(1L);
        assistant.setUserId(10L);
        assistant.setStatus("RUNNING");

        when(sessions.requireOwned(1L)).thenReturn(session);
        when(resources.build(eq(session), eq(10L), nullable(Long.class), anyList()))
            .thenReturn(new LinkedHashMap<>(Map.of("mainAgent", new LinkedHashMap<>())));
        when(history.loadHistory(session)).thenReturn(new HistoryPayload(null, List.of(
            Map.of("messageId", "11", "role", "user", "content", "历史问题"),
            Map.of("messageId", "12", "role", "assistant", "content", "历史回答")
        )));
        login = mockStatic(LoginHelper.class);
        LoginUser user = new LoginUser();
        user.setUserId(10L);
        user.setDeptId(100L);
        login.when(LoginHelper::getUserId).thenReturn(10L);
        login.when(LoginHelper::getLoginUser).thenReturn(user);
    }

    @AfterEach
    void tearDown() {
        login.close();
        server.stop(0);
    }

    @Test
    void answerSteerAndCompactRoundTripAndPersistCheckpoint() throws Exception {
        AtomicReference<JsonNode> capturedAnswer = new AtomicReference<>();
        AtomicReference<JsonNode> capturedSteer = new AtomicReference<>();
        AtomicReference<JsonNode> capturedCompact = new AtomicReference<>();

        server.createContext("/internal/v1/sessions/session-p14/answer", ex -> {
            capturedAnswer.set(mapper.readTree(ex.getRequestBody().readAllBytes()));
            byte[] resp = "{\"status\":\"answered\",\"questionId\":\"q-1\"}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, resp.length);
            ex.getResponseBody().write(resp);
            ex.close();
        });
        server.createContext("/internal/v1/sessions/session-p14/steer", ex -> {
            capturedSteer.set(mapper.readTree(ex.getRequestBody().readAllBytes()));
            byte[] resp = "{\"status\":\"queued\",\"pending\":1}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(202, resp.length);
            ex.getResponseBody().write(resp);
            ex.close();
        });
        server.createContext("/internal/v1/sessions/session-p14/compact", ex -> {
            capturedCompact.set(mapper.readTree(ex.getRequestBody().readAllBytes()));
            byte[] resp = """
                {"compacted":true,"summary":"手动压缩摘要","compactedUntilMessageId":"12","originalTokens":3000,"compactedTokens":420,"compactedMessages":2,"retainedMessages":0,"reason":"manual"}
                """.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, resp.length);
            ex.getResponseBody().write(resp);
            ex.close();
        });

        MaChatAnswerBo answerBo = new MaChatAnswerBo();
        answerBo.setSessionId(1L);
        answerBo.setQuestionId("q-1");
        MaChatAnswerBo.AnswerEntry entry = new MaChatAnswerBo.AnswerEntry();
        entry.setId("lang");
        entry.setSelected(List.of("TypeScript"));
        answerBo.setAnswers(List.of(entry));
        Map<String, Object> answerOut = chatService.answer(answerBo);
        assertEquals("answered", answerOut.get("status"));
        assertEquals("q-1", capturedAnswer.get().path("questionId").asString());
        assertEquals("TypeScript", capturedAnswer.get().path("answers").get(0).path("selected").get(0).asString());

        MaChatSteerBo steerBo = new MaChatSteerBo();
        steerBo.setSessionId(1L);
        steerBo.setPrompt("  优先用中文表格  ");
        Map<String, Object> steerOut = chatService.steer(steerBo);
        assertEquals("queued", steerOut.get("status"));
        assertEquals("优先用中文表格", capturedSteer.get().path("prompt").asString());

        MaChatCompactBo compactBo = new MaChatCompactBo();
        compactBo.setSessionId(1L);
        Map<String, Object> compactOut = chatService.compact(compactBo);
        assertEquals(true, compactOut.get("compacted"));
        assertEquals(420, compactOut.get("compactedTokens"));
        assertEquals(2, capturedCompact.get().path("history").size());
        verify(persistence).saveCompaction(1L, 10L, "手动压缩摘要", 12L);

        session.setSandboxStatus("RUNNING");
        assertThrows(ServiceException.class, () -> chatService.compact(compactBo));
    }

    @Test
    void streamPersistsTodoQuestionSteerAndSkipsContextMetricsFromDb() throws Exception {
        CountDownLatch finished = new CountDownLatch(1);
        when(persistence.start(eq(1L), anyString(), anyString()))
            .thenAnswer(call -> new MaChatTurn(session, assistant, call.getArgument(2)));
        doAnswer(call -> { finished.countDown(); return null; }).when(persistence).finish(any());

        String sse = ""
            + "event: context.metrics\ndata: {\"usedTokens\":1200,\"contextWindow\":131072,\"percent\":1}\n\n"
            + "event: todo.updated\ndata: {\"spanId\":\"sp-todo\",\"todos\":[{\"content\":\"步骤A\",\"status\":\"in_progress\"}]}\n\n"
            + "event: user.question\ndata: {\"spanId\":\"sp-q\",\"questionId\":\"q-9\",\"questions\":[{\"id\":\"q1\",\"question\":\"选择？\"}]}\n\n"
            + "event: session.steered\ndata: {\"spanId\":\"sp-st\",\"prompt\":\"加快速度\"}\n\n"
            + "event: assistant.delta\ndata: {\"delta\":\"完成\"}\n\n"
            + "event: session.completed\ndata: {\"status\":\"SUCCESS\"}\n\n";
        server.createContext("/internal/v1/sessions/session-p14/chat", ex -> {
            byte[] bytes = sse.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
            ex.sendResponseHeaders(200, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });

        MaChatBo bo = new MaChatBo();
        bo.setSessionId(1L);
        bo.setPrompt("开始");
        chatService.stream(bo);
        assertTrue(finished.await(10, TimeUnit.SECONDS));

        ArgumentCaptor<MaExecutionTrace> captor = ArgumentCaptor.forClass(MaExecutionTrace.class);
        verify(traces, times(4)).insert(captor.capture());
        List<String> spanTypes = captor.getAllValues().stream().map(MaExecutionTrace::getSpanType).toList();
        assertEquals(List.of("TODO", "QUESTION", "STEER", "CONTEXT"), spanTypes);
    }

    @Test
    void forkAndTruncateRespectOwnershipAndCompactionCheckpoint() {
        MaSessionMapper sessionMapper = mock(MaSessionMapper.class);
        MaMessageMapper messageMapper = mock(MaMessageMapper.class);
        MaExecutionTraceMapper traceMapper = mock(MaExecutionTraceMapper.class);
        MaSessionFileMapper fileMapper = mock(MaSessionFileMapper.class);
        MaSessionServiceImpl sessionService = new MaSessionServiceImpl(sessionMapper, messageMapper, traceMapper, fileMapper, auth);

        MaSession src = new MaSession();
        src.setId(5L);
        src.setUserId(10L);
        src.setDeptId(100L);
        src.setMainAgentId(1L);
        src.setTitle("原始会话");
        src.setSandboxStatus("IDLE");
        src.setCompactedSummary("历史摘要");
        src.setCompactedUntilMessageId(102L);
        when(sessionMapper.selectById(5L)).thenReturn(src);

        MaMessage m1 = new MaMessage(); m1.setId(101L); m1.setRole("USER"); m1.setContent("Q1"); m1.setStatus("DONE");
        MaMessage m2 = new MaMessage(); m2.setId(102L); m2.setRole("ASSISTANT"); m2.setContent("A1"); m2.setStatus("DONE");
        MaMessage m3 = new MaMessage(); m3.setId(103L); m3.setRole("USER"); m3.setContent("Q2"); m3.setStatus("DONE");
        when(messageMapper.selectList(any())).thenReturn(List.of(m1, m2, m3));

        AtomicLong idGen = new AtomicLong(500L);
        doAnswer(inv -> { ((MaSession) inv.getArgument(0)).setId(99L); return 1; }).when(sessionMapper).insert(any(MaSession.class));
        doAnswer(inv -> { ((MaMessage) inv.getArgument(0)).setId(idGen.incrementAndGet()); return 1; }).when(messageMapper).insert(any(MaMessage.class));
        when(traceMapper.selectList(any())).thenReturn(List.of());

        MaSessionForkBo forkBo = new MaSessionForkBo();
        forkBo.setUpToMessageId(102L);
        MaSessionVo forked = sessionService.fork(5L, forkBo);
        assertEquals(99L, forked.getId());
        assertEquals("原始会话 (分支)", forked.getTitle());
        verify(messageMapper, times(2)).insert(any(MaMessage.class));
        // Checkpoint preserved and remapped to cloned m2 (502L)
        verify(sessionMapper, times(1)).update(isNull(), any());

        // Truncate from 102L clears stale checkpoint >= 102L
        when(messageMapper.selectList(any())).thenReturn(List.of(m2, m3));
        when(messageMapper.delete(any())).thenReturn(2);
        int deleted = sessionService.truncateFrom(5L, 102L);
        assertEquals(2, deleted);
        verify(traceMapper, times(1)).delete(any());
        verify(sessionMapper, times(2)).update(isNull(), any());
    }

    @Test
    void clientDisconnectDoesNotCancelBackgroundRunAndSubscribeReplaysState() throws Exception {
        CountDownLatch startedStreaming = new CountDownLatch(1);
        CountDownLatch allowFinish = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<Boolean> gatewayCancelled = new AtomicReference<>(false);

        when(persistence.start(eq(1L), anyString(), anyString()))
            .thenAnswer(call -> new MaChatTurn(session, assistant, call.getArgument(2)));
        doAnswer(call -> { finished.countDown(); return null; }).when(persistence).finish(any());

        server.createContext("/internal/v1/sessions/session-p14/cancel", ex -> {
            gatewayCancelled.set(true);
            ex.sendResponseHeaders(202, -1);
            ex.close();
        });
        server.createContext("/internal/v1/sessions/session-p14/chat", ex -> {
            ex.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
            ex.sendResponseHeaders(200, 0);
            try (var out = ex.getResponseBody()) {
                out.write("event: thinking.delta\ndata: {\"delta\":\"先思考\"}\n\n".getBytes(StandardCharsets.UTF_8));
                out.write("event: assistant.delta\ndata: {\"delta\":\"第一段\"}\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
                startedStreaming.countDown();
                allowFinish.await(5, TimeUnit.SECONDS);
                out.write("event: assistant.delta\ndata: {\"delta\":\"第二段\"}\n\n".getBytes(StandardCharsets.UTF_8));
                out.write("event: session.completed\ndata: {\"status\":\"SUCCESS\"}\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (InterruptedException ignored) { }
            ex.close();
        });

        MaChatBo bo = new MaChatBo();
        bo.setSessionId(1L);
        bo.setPrompt("长任务测试");
        var firstEmitter = chatService.stream(bo);
        assertTrue(startedStreaming.await(5, TimeUnit.SECONDS));

        // Simulate browser refresh disconnecting the original emitter
        firstEmitter.complete();

        // Re-subscribe from refreshed browser while run is still active
        var reconnectedEmitter = chatService.subscribe(1L);
        assertNotNull(reconnectedEmitter);

        allowFinish.countDown();
        assertTrue(finished.await(10, TimeUnit.SECONDS));
        assertFalse(gatewayCancelled.get(), "Browser refresh / SSE disconnect must NOT cancel gateway run");
        assertEquals("DONE", assistant.getStatus());
        assertEquals("第一段第二段", assistant.getContent());
        assertEquals("先思考", assistant.getThinking());
    }
}
