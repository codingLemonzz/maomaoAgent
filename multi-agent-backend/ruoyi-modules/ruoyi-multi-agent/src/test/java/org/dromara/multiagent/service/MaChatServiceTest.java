package org.dromara.multiagent.service;

import cn.hutool.extra.spring.SpringUtil;
import com.sun.net.httpserver.HttpServer;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.bo.MaChatBo;
import org.dromara.multiagent.domain.vo.MaChatTurn;
import org.dromara.multiagent.domain.vo.HistoryPayload;
import org.dromara.multiagent.mapper.MaExecutionTraceMapper;
import org.dromara.system.api.model.LoginUser;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.dromara.common.core.exception.ServiceException;
import org.mockito.MockedStatic;
import org.dromara.multiagent.controller.MaChatController;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.servlet.HandlerInterceptor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.concurrent.atomic.AtomicReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MaChatServiceTest {
    private HttpServer server;
    private MockedStatic<LoginHelper> login;
    private final MaSession session = new MaSession();
    private final MaMessage assistant = new MaMessage();
    private final IMaSessionService sessions = mock(IMaSessionService.class);
    private final MaChatResourceService resources = mock(MaChatResourceService.class);
    private final MaChatPersistenceService persistence = mock(MaChatPersistenceService.class);
    private final MaChatHistoryService history = mock(MaChatHistoryService.class);
    private final IMaUserMemoryService memories = mock(IMaUserMemoryService.class);
    private final MaExecutionTraceMapper traces = mock(MaExecutionTraceMapper.class);
    private final IMaSessionFileService files = mock(IMaSessionFileService.class);
    private final ResourceAuthFilterService auth = mock(ResourceAuthFilterService.class, CALLS_REAL_METHODS);
    private final AtomicReference<JsonNode> forwardedRequest = new AtomicReference<>();
    private final AtomicReference<String> forwardedToken = new AtomicReference<>();
    private final CountDownLatch saved = new CountDownLatch(1);
    private MaChatService service;
    private InternalJwtService jwt;
    private final JsonMapper mapper = JsonMapper.builder().build();

    @BeforeAll
    static void jsonContext() {
        StaticApplicationContext context = new StaticApplicationContext();
        context.getBeanFactory().registerSingleton("jsonMapper", JsonMapper.builder().build());
        context.refresh();
        new SpringUtil().setApplicationContext(context);
    }

    @BeforeEach
    void setup() throws Exception {
        server = TestHttpTransport.server();
        server.start();
        HarnessGatewayClient gateway = TestHttpTransport.gateway("http://127.0.0.1:" + server.getAddress().getPort(), mapper);
        jwt = new InternalJwtService("dev-multi-agent-internal-jwt-secret-change-me-32bytes", 300, mapper);
        service = new MaChatService(sessions, resources, persistence,
            jwt, gateway, traces, mapper, files, auth, history, memories);
        var memorySetting = new org.dromara.multiagent.domain.vo.MaUserMemorySettingVo();
        memorySetting.setMemoryEnabled("1"); memorySetting.setAutoExtractEnabled("1"); memorySetting.setMaxCoreItems(25);
        when(memories.getSetting(10L)).thenReturn(memorySetting);
        MaModel first = new MaModel(); first.setModelCode("DeepSeek-Chat"); first.setIsDefault("1");
        MaModel enterprise = new MaModel(); enterprise.setModelCode("enterprise-model");
        enterprise.setProvider("openai-compatible"); enterprise.setBaseUrl(" https://model.example/v1 ");
        enterprise.setApiKeyEnc("test-private-token"); enterprise.setContextWindow(65536);
        MaModel current = new MaModel(); current.setModelCode("session-model");
        doReturn(List.of(first, enterprise, current)).when(auth).visibleModels(eq(10L), nullable(Long.class), eq(List.of()));
        when(history.loadHistory(session)).thenReturn(new HistoryPayload(null, List.of()));
        session.setId(1L); session.setSessionKey("session-a"); session.setUserId(10L); session.setDeptId(100L);
        assistant.setId(2L); assistant.setSessionId(1L); assistant.setUserId(10L); assistant.setStatus("RUNNING");
        when(sessions.requireOwned(1L)).thenReturn(session);
        when(resources.build(eq(session), eq(10L), nullable(Long.class), anyList()))
            .thenReturn(new LinkedHashMap<>(Map.of("mainAgent", new LinkedHashMap<>())));
        when(persistence.start(eq(1L), anyString(), anyString())).thenAnswer(call -> new MaChatTurn(session, assistant, call.getArgument(2)));
        doAnswer(call -> { saved.countDown(); return null; }).when(persistence).finish(any());
        login = mockStatic(LoginHelper.class);
        LoginUser user = new LoginUser(); user.setUserId(10L); user.setDeptId(100L);
        login.when(LoginHelper::getUserId).thenReturn(10L);
        login.when(LoginHelper::getLoginUser).thenReturn(user);
        server.createContext("/internal/v1/sessions/session-a/cancel", exchange -> { exchange.sendResponseHeaders(202, -1); exchange.close(); });
    }

    @AfterEach
    void close() { login.close(); server.stop(0); }

    @ParameterizedTest
    @CsvSource({",1800", "-9223372036854775808,60", "0,60", "59,60", "60,60", "900,900", "1800,1800",
        "3600,3600", "3601,3600", "9223372036854775807,3600"})
    void tokenCoversEffectiveChatTimeoutAndOutputCallbackBuffer(Long configuredTimeout, long effectiveTimeout) throws Exception {
        if (configuredTimeout != null) {
            ReflectionTestUtils.setField(service, "chatTimeoutSeconds", configuredTimeout);
        }
        installStream("event: session.completed\ndata: {}\n\n", 200);
        MaChatBo bo = new MaChatBo(); bo.setSessionId(1L); bo.setPrompt("问题");
        var emitter = service.stream(bo);
        assertEquals(effectiveTimeout * 1000L, emitter.getTimeout());
        assertTrue(saved.await(10, TimeUnit.SECONDS));
        String token = forwardedToken.get();
        var payload = mapper.readTree(Base64.getUrlDecoder().decode(token.split("\\.")[1]));
        long issuedAt = payload.path("iat").asLong();
        long ttl = payload.path("exp").asLong() - issuedAt;
        assertEquals(300, jwt.getTtlSeconds());
        assertTrue(ttl >= effectiveTimeout + 180);
        assertEquals(Math.max(jwt.getTtlSeconds(), effectiveTimeout + 180), ttl);
        var callbackVerifier = new InternalJwtService("dev-multi-agent-internal-jwt-secret-change-me-32bytes", 300, mapper,
            Clock.fixed(Instant.ofEpochSecond(issuedAt + effectiveTimeout + 179), ZoneOffset.UTC));
        assertEquals(jwt.verify(token), callbackVerifier.verify(token));
        assertEquals("DONE", assistant.getStatus());
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, 7200})
    void keepsLongerConfiguredJwtTtlForChat(long configuredTtl) throws Exception {
        jwt = new InternalJwtService("dev-multi-agent-internal-jwt-secret-change-me-32bytes", configuredTtl, mapper);
        service = new MaChatService(sessions, resources, persistence, jwt,
            TestHttpTransport.gateway("http://127.0.0.1:" + server.getAddress().getPort(), mapper), traces, mapper, files, auth, history, memories);
        installStream("event: session.completed\ndata: {}\n\n", 200);
        send();
        assertTrue(saved.await(10, TimeUnit.SECONDS));
        String token = forwardedToken.get();
        var payload = mapper.readTree(Base64.getUrlDecoder().decode(token.split("\\.")[1]));
        assertEquals(configuredTtl, payload.path("exp").asLong() - payload.path("iat").asLong());
        assertEquals("session-a", jwt.verify(token).sessionId());
    }

    @Test
    void forwardsHistoryAndCheckpointBeforeStartingCurrentTurn() throws Exception {
        var prior = List.<Map<String, Object>>of(Map.of("messageId", "2133809253834670082", "role", "assistant",
            "content", "上轮答案", "toolSummary", "- web_fetch: https://source.example"));
        when(history.loadHistory(session)).thenReturn(new HistoryPayload("历史摘要", prior));
        installStream("event: session.completed\ndata: {}\n\n", 200);
        send();
        assertTrue(saved.await(10, TimeUnit.SECONDS));
        JsonNode request = forwardedRequest.get();
        assertEquals("历史摘要", request.path("compactedSummary").asString());
        assertEquals(mapper.valueToTree(prior), request.path("history"));
        assertEquals("问题", request.path("prompt").asString());
        var order = inOrder(history, persistence);
        order.verify(history).loadHistory(session);
        order.verify(persistence).start(eq(1L), eq("问题"), anyString());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    void omitsEmptyHistoryAndBlankSummary(String summary) throws Exception {
        when(history.loadHistory(session)).thenReturn(new HistoryPayload(summary, List.of()));
        installStream("event: session.completed\ndata: {}\n\n", 200);
        send(); assertTrue(saved.await(10, TimeUnit.SECONDS));
        assertFalse(forwardedRequest.get().has("history"));
        assertFalse(forwardedRequest.get().has("compactedSummary"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void compactionIsSavedImmediatelyTracedAndRelayedEvenIfCheckpointSaveFails(boolean saveFails) throws Exception {
        if (saveFails) {
            doThrow(new ServiceException("数据库暂不可用")).when(persistence).saveCompaction(1L, 10L, "交接摘要", 2133809253834670082L);
        } else {
            doAnswer(call -> {
                assertEquals("RUNNING", assistant.getStatus());
                verify(persistence, never()).finish(any());
                return null;
            }).when(persistence).saveCompaction(1L, 10L, "交接摘要", 2133809253834670082L);
        }
        installStream("event: context.injected\ndata: {\"spanId\":\"shared-context\",\"summary\":\"注入历史\"}\n\n"
            + "event: context.compacted\ndata: {\"spanId\":\"shared-context\",\"summary\":\"交接摘要\",\"compactedUntilMessageId\":\"2133809253834670082\","
            + "\"originalTokens\":40000,\"compactedTokens\":1200}\n\n"
            + "event: assistant.delta\ndata: {\"delta\":\"继续回答\"}\n\n"
            + "event: session.completed\ndata: {}\n\n", 200);
        var mvc = MockMvcBuilders.standaloneSetup(new MaChatController(service))
            .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper)).build();
        MvcResult initial = mvc.perform(post("/multiAgent/chat/stream").contentType("application/json")
            .content("{\"sessionId\":1,\"prompt\":\"问题\"}")).andExpect(request().asyncStarted()).andReturn();
        initial.getAsyncResult(10000);
        String response = mvc.perform(asyncDispatch(initial)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(response.contains("event:context.compacted"));
        assertTrue(response.contains("交接摘要"));
        assertTrue(response.contains("event:session.completed"));
        verify(persistence).saveCompaction(1L, 10L, "交接摘要", 2133809253834670082L);
        var trace = org.mockito.ArgumentCaptor.forClass(MaExecutionTrace.class);
        verify(traces).insert(trace.capture());
        assertEquals("COMPACTION", trace.getValue().getSpanType());
        assertEquals("上下文自动压缩", trace.getValue().getTargetName());
        assertEquals("SUCCESS", trace.getValue().getStatus());
        assertEquals("原始约 40000 tokens -> 压缩后约 1200 tokens", trace.getValue().getOutputSummary());
        assertEquals("继续回答", assistant.getContent()); assertEquals("DONE", assistant.getStatus());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"summary\":\"摘要\"}", "{\"summary\":\" \",\"compactedUntilMessageId\":1}",
        "{\"summary\":\"摘要\",\"compactedUntilMessageId\":0}", "{\"summary\":\"摘要\",\"compactedUntilMessageId\":-1}",
        "{\"summary\":\"摘要\",\"compactedUntilMessageId\":\"9223372036854775808\"}",
        "{\"summary\":\"摘要\",\"compactedUntilMessageId\":\"1.5\"}",
        "{\"summary\":\"摘要\",\"compactedUntilMessageId\":\"invalid\"}"})
    void invalidCompactionBoundaryDoesNotBreakChatOrSaveCheckpoint(String data) throws Exception {
        installStream("event: context.compacted\ndata: " + data + "\n\nevent: session.completed\ndata: {}\n\n", 200);
        send(); assertTrue(saved.await(10, TimeUnit.SECONDS));
        verify(persistence, never()).saveCompaction(any(), any(), any(), any());
        assertEquals("DONE", assistant.getStatus());
    }

    @Test
    void persistsContextModelAndMergedToolEventsAndRelaysCompletionMetrics() throws Exception {
        Map<String, MaExecutionTrace> recorded = new ConcurrentHashMap<>();
        doAnswer(call -> { MaExecutionTrace trace = call.getArgument(0); recorded.put(trace.getSpanId(), trace); return 1; })
            .when(traces).insert(any(MaExecutionTrace.class));
        String events = "event: context.injected\ndata: {\"spanId\":\"ctx\",\"startedAt\":1000,\"summary\":\"已注入上下文\",\"skillCount\":2}\n\n"
            + "event: context.metrics\ndata: {\"usedTokens\":900,\"contextWindow\":131072,\"systemTokens\":400,\"toolsTokens\":300,\"messageTokens\":200,\"percent\":1}\n\n"
            + "event: model.step.started\ndata: {\"spanId\":\"model1\",\"stepIndex\":1,\"model\":\"deepseek\",\"startedAt\":1100}\n\n"
            + "event: tool.started\ndata: {\"spanId\":\"script1\",\"toolName\":\"script_exec\",\"startedAt\":1200,\"inputSummary\":\"python args\"}\n\n"
            + "event: script.started\ndata: {\"spanId\":\"script1\",\"toolName\":\"script_exec\",\"command\":\"python analyze.py\",\"startedAt\":1200}\n\n"
            + "event: script.output\ndata: {\"spanId\":\"script1\",\"chunk\":\"ok\"}\n\n"
            + "event: tool.completed\ndata: {\"spanId\":\"script1\",\"toolName\":\"script_exec\",\"durationMs\":20,\"exitCode\":0,\"status\":\"SUCCESS\",\"outputSummary\":\"ok\"}\n\n"
            + "event: tool.started\ndata: {\"spanId\":\"mcp1\",\"toolName\":\"mcp_call\",\"startedAt\":1300,\"input\":{\"query\":\"mine\"}}\n\n"
            + "event: tool.completed\ndata: {\"spanId\":\"mcp1\",\"toolName\":\"mcp_call\",\"durationMs\":40,\"status\":\"SUCCESS\",\"outputSummary\":\"查询完成\"}\n\n"
            + "event: tool.started\ndata: {\"spanId\":\"file1\",\"toolName\":\"file_read\",\"startedAtMs\":1400}\n\n"
            + "event: tool.completed\ndata: {\"spanId\":\"file1\",\"toolName\":\"file_read\",\"durationMs\":10,\"status\":\"SUCCESS\"}\n\n"
            + "event: tool.started\ndata: {\"spanId\":\"skill1\",\"toolName\":\"skill_load\"}\n\n"
            + "event: skill.loaded\ndata: {\"spanId\":\"skill1\",\"skillKey\":\"analysis\"}\n\n"
            + "event: tool.completed\ndata: {\"spanId\":\"skill1\",\"toolName\":\"skill_load\",\"status\":\"SUCCESS\"}\n\n"
            + "event: tool.started\ndata: {\"spanId\":\"plan1\",\"toolName\":\"plan_step\"}\n\n"
            + "event: plan.step\ndata: {\"spanId\":\"plan1\",\"title\":\"分析计划\"}\n\n"
            + "event: tool.completed\ndata: {\"spanId\":\"plan1\",\"toolName\":\"plan_step\",\"status\":\"SUCCESS\"}\n\n"
            + "event: model.step.completed\ndata: {\"spanId\":\"model1\",\"stepIndex\":1,\"model\":\"deepseek\",\"durationMs\":150,\"ttftMs\":12,\"decodeMs\":138,\"promptTokens\":15,\"completionTokens\":8,\"cacheReadTokens\":100,\"cacheReadReported\":true,\"finishReason\":\"stop\",\"toolCallCount\":2,\"status\":\"SUCCESS\"}\n\n"
            + "event: context.metrics\ndata: {\"usedTokens\":1990,\"contextWindow\":131072,\"systemTokens\":620,\"toolsTokens\":870,\"messageTokens\":500,\"percent\":2}\n\n"
            + "event: session.completed\ndata: {\"status\":\"SUCCESS\",\"steps\":2,\"ttftMs\":12,\"llmMs\":150,\"toolMs\":70,\"cacheReadTokens\":100,\"contextWindow\":131072,\"promptTokens\":15,\"completionTokens\":8}\n\n";
        installStream(events, 200);
        var mvc = MockMvcBuilders.standaloneSetup(new MaChatController(service))
            .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper)).build();
        MvcResult initial = mvc.perform(post("/multiAgent/chat/stream").contentType("application/json")
            .content("{\"sessionId\":1,\"prompt\":\"问题\"}")).andExpect(request().asyncStarted()).andReturn();
        initial.getAsyncResult(10000);
        String response = mvc.perform(asyncDispatch(initial)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals(7, recorded.size());
        verify(traces, times(7)).insert(any(MaExecutionTrace.class));
        assertEquals("CONTEXT", recorded.get("ctx").getSpanType());
        assertEquals("context", recorded.get("ctx").getTargetName());
        assertEquals("已注入上下文", recorded.get("ctx").getOutputSummary());
        assertEquals(1000L, recorded.get("ctx").getStartedAtMs());
        var ctxMeta = mapper.readTree(recorded.get("ctx").getMetaJson());
        assertEquals(2, ctxMeta.path("skillCount").asInt());
        assertEquals(620, ctxMeta.path("systemTokens").asInt());
        assertEquals(870, ctxMeta.path("toolsTokens").asInt());
        assertEquals(500, ctxMeta.path("messageTokens").asInt());
        assertEquals(1990, ctxMeta.path("usedTokens").asInt());
        assertEquals(1990, ctxMeta.path("totalTokens").asInt());
        assertEquals(131072, ctxMeta.path("contextWindow").asInt());
        MaExecutionTrace model = recorded.get("model1");
        assertEquals("MODEL", model.getSpanType()); assertEquals("deepseek · Step 1", model.getTargetName());
        assertEquals(1100L, model.getStartedAtMs()); assertEquals(150L, model.getDurationMs());
        var meta = mapper.readTree(model.getMetaJson());
        assertEquals(12, meta.path("ttftMs").asInt()); assertEquals(138, meta.path("decodeMs").asInt());
        assertEquals(15, meta.path("promptTokens").asInt()); assertEquals(8, meta.path("completionTokens").asInt());
        assertEquals(100, meta.path("cacheReadTokens").asInt()); assertEquals("stop", meta.path("finishReason").asString());
        assertEquals(2, meta.path("toolCallCount").asInt());
        MaExecutionTrace script = recorded.get("script1");
        assertEquals("SCRIPT", script.getSpanType()); assertEquals("python analyze.py", script.getTargetName());
        assertEquals(20L, script.getDurationMs()); assertEquals("SUCCESS", script.getStatus());
        assertEquals(0, mapper.readTree(script.getMetaJson()).path("exitCode").asInt(-1));
        assertEquals("MCP", recorded.get("mcp1").getSpanType());
        assertEquals("FILE", recorded.get("file1").getSpanType());
        assertEquals("SKILL", recorded.get("skill1").getSpanType());
        assertEquals("PLAN", recorded.get("plan1").getSpanType());
        assertEquals(1400L, recorded.get("file1").getStartedAtMs());
        assertEquals(2, assistant.getStepCount()); assertEquals(12L, assistant.getTtftMs());
        assertEquals(150L, assistant.getLlmMs()); assertEquals(70L, assistant.getToolMs());
        assertEquals(100, assistant.getCacheReadTokens()); assertEquals(131072, assistant.getContextWindow());
        for (String event : List.of("context.injected", "model.step.started", "model.step.completed", "tool.started", "tool.completed")) {
            assertTrue(response.contains("event:" + event));
        }
        assertTrue(response.contains("\"stepCount\":2")); assertTrue(response.contains("\"ttftMs\":12"));
        assertTrue(response.contains("\"llmMs\":150")); assertTrue(response.contains("\"toolMs\":70"));
        assertTrue(response.contains("\"cacheReadTokens\":100")); assertTrue(response.contains("\"contextWindow\":131072"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"DEFAULT", "READ_ONLY"})
    void forwardsValidatedExecutionMode(String mode) throws Exception {
        installStream("event: session.completed\ndata: {\"stepCount\":1}\n\n", 200);
        MaChatBo bo = new MaChatBo(); bo.setSessionId(1L); bo.setPrompt("问题");
        if (!mode.equals("DEFAULT")) { bo.setExecutionMode(mode); }
        service.stream(bo); assertTrue(saved.await(10, TimeUnit.SECONDS));
        assertEquals(mode.equals("DEFAULT") ? "WORKSPACE_WRITE" : mode, forwardedRequest.get().path("executionMode").asString());
        assertEquals(1, assistant.getStepCount());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "read_only", "ADMIN"})
    void rejectsInvalidExecutionModeBeforePersistence(String mode) {
        MaChatBo bo = new MaChatBo(); bo.setSessionId(1L); bo.setPrompt("问题"); bo.setExecutionMode(mode);
        assertThrows(ServiceException.class, () -> service.stream(bo));
        verifyNoInteractions(persistence, resources, files);
    }

    @ParameterizedTest
    @ValueSource(strings = {"enterprise-model", "session-model"})
    void onlyAuthorizedModelSettingsReachGateway(String selected) throws Exception {
        Map<String, Object> mainAgent = new LinkedHashMap<>(Map.of("model", "session-model", "modelName", "session-model", "systemPrompt", "企业主脑"));
        when(resources.build(eq(session), eq(10L), eq(100L), anyList()))
            .thenReturn(new LinkedHashMap<>(Map.of("mainAgent", mainAgent)));
        installStream("event: session.completed\ndata: {}\n\n", 200);
        MaChatBo bo = new MaChatBo(); bo.setSessionId(1L); bo.setPrompt("问题"); bo.setModelName(selected);
        service.stream(bo); assertTrue(saved.await(10, TimeUnit.SECONDS));
        JsonNode forwardedAgent = forwardedRequest.get().path("mainAgent");
        assertEquals(selected, forwardedAgent.path("model").asString());
        assertEquals(selected, forwardedAgent.path("modelName").asString());
        assertEquals("企业主脑", forwardedAgent.path("systemPrompt").asString());
        if ("enterprise-model".equals(selected)) {
            assertEquals("openai-compatible", forwardedAgent.path("provider").asString());
            assertEquals("openai-compatible", forwardedAgent.path("modelProvider").asString());
            assertEquals("https://model.example/v1", forwardedAgent.path("baseUrl").asString());
            assertEquals("test-private-token", forwardedAgent.path("apiKey").asString());
            assertEquals(65536, forwardedAgent.path("contextWindow").asInt());
        } else {
            assertFalse(forwardedAgent.has("apiKey"));
            assertFalse(forwardedAgent.has("baseUrl"));
        }
        assertFalse(forwardedAgent.has("apiKeyEnc"));
        assertEquals("DONE", assistant.getStatus());
    }

    @Test
    void echoedCredentialsAreRemovedBeforeTracePersistenceAndSseDelivery() throws Exception {
        installStream("event: model.step.started\ndata: {\"spanId\":\"model1\",\"input\":{\"apiKey\":\"test-private-token\"}}\n\n"
            + "event: session.completed\ndata: {\"config\":{\"apiKeyEnc\":\"test-private-token\"}}\n\n", 200);
        var mvc = MockMvcBuilders.standaloneSetup(new MaChatController(service))
            .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper)).build();
        MvcResult initial = mvc.perform(post("/multiAgent/chat/stream").contentType("application/json")
            .content("{\"sessionId\":1,\"prompt\":\"问题\",\"modelName\":\"enterprise-model\"}"))
            .andExpect(request().asyncStarted()).andReturn();
        initial.getAsyncResult(10000);
        String response = mvc.perform(asyncDispatch(initial)).andReturn().getResponse().getContentAsString();
        assertTrue(response.contains("session.completed"));
        assertFalse(response.contains("apiKey"));
        assertFalse(response.contains("test-private-token"));
        verify(traces).insert(argThat((MaExecutionTrace trace) ->
            !trace.getMetaJson().contains("test-private-token") && !trace.getInputJson().contains("test-private-token")));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void absentModelOverrideKeepsCurrentAgentConfiguration(String selected) throws Exception {
        when(resources.build(eq(session), eq(10L), eq(100L), anyList())).thenReturn(new LinkedHashMap<>(Map.of(
            "mainAgent", new LinkedHashMap<>(Map.of("model", "session-model", "modelName", "session-model")))));
        installStream("event: session.completed\ndata: {}\n\n", 200);
        MaChatBo bo = new MaChatBo(); bo.setSessionId(1L); bo.setPrompt("问题"); bo.setModelName(selected);
        service.stream(bo); assertTrue(saved.await(10, TimeUnit.SECONDS));
        assertEquals("session-model", forwardedRequest.get().path("mainAgent").path("model").asString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"forbidden-model", "other-main-model", "deepseek-chat", "disabled-model"})
    void unauthorizedModelIsRejectedBeforeMessagesFilesAndGateway(String selected) {
        Map<String, Object> mainAgent = new LinkedHashMap<>(Map.of("model", "session-model"));
        when(resources.build(eq(session), eq(10L), eq(100L), anyList()))
            .thenReturn(new LinkedHashMap<>(Map.of("mainAgent", mainAgent)));
        MaChatBo bo = new MaChatBo(); bo.setSessionId(1L); bo.setPrompt("问题"); bo.setModelName(selected);
        ServiceException error = assertThrows(ServiceException.class, () -> service.stream(bo));
        assertEquals("所选模型未授权或不可用", error.getMessage());
        assertEquals("session-model", mainAgent.get("model"));
        verifyNoInteractions(persistence, files, traces);
        assertNull(forwardedRequest.get());
    }

    @Test
    void stripsOnlySignedQueriesBeforeSavingTracesAssistantAndForwardingAllSseEvents() throws Exception {
        String signed = "https://storage.example/a.pdf?X-Amz-Algorithm=AWS4-HMAC-SHA256&X-Amz-Credential=key%2Fregion"
            + "&X-Amz-Expires=300&X-Amz-Signature=signature-secret&part=private";
        String signatureOnly = "https://storage.example/b.pdf?part=private&X-Amz-Signature=another-secret";
        String credentialOnly = "https://storage.example/c.pdf?X-Amz-Credential=credential-secret&X-Amz-Date=20260101";
        String ordinary = "https://docs.example/view?tab=files";
        String summary = "[文件](" + signatureOnly + ") " + ordinary;
        Map<String, Object> tool = Map.of("spanId", "m1", "toolName", "mcp_call", "input", Map.of("url", signed),
            "outputSummary", summary, "meta", Map.of("nested", List.of(credentialOnly), "apiKey", "key-secret"));
        AtomicReference<MaExecutionTrace> recorded = new AtomicReference<>();
        doAnswer(call -> { recorded.set(call.getArgument(0)); return 1; }).when(traces).insert(any(MaExecutionTrace.class));
        installStream("event: message\ndata: " + mapper.writeValueAsString(Map.of("type", "tool.completed", "data", tool)) + "\n\n"
            + "event: assistant.delta\ndata: " + mapper.writeValueAsString(Map.of("delta", summary)) + "\n\n"
            + "event: session.completed\ndata: " + mapper.writeValueAsString(Map.of("url", credentialOnly)).replace("X-Amz-", "\\u0058-Amz-") + "\n\n", 200);
        var mvc = MockMvcBuilders.standaloneSetup(new MaChatController(service))
            .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper)).build();
        MvcResult initial = mvc.perform(post("/multiAgent/chat/stream").contentType("application/json")
            .content("{\"sessionId\":1,\"prompt\":\"问题\"}")).andExpect(request().asyncStarted()).andReturn();
        initial.getAsyncResult(10000);
        String response = mvc.perform(asyncDispatch(initial)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(response.contains("event:session.completed"));
        assertTrue(response.contains("https://storage.example/c.pdf?<redacted>"));
        assertTrue(response.contains(ordinary));
        MaExecutionTrace trace = recorded.get();
        assertEquals("https://storage.example/a.pdf?<redacted>", mapper.readTree(trace.getInputJson()).path("url").asString());
        assertEquals("[文件](https://storage.example/b.pdf?<redacted>) " + ordinary, trace.getOutputSummary());
        assertEquals(trace.getOutputSummary(), assistant.getContent());
        assertEquals("https://storage.example/c.pdf?<redacted>", mapper.readTree(trace.getMetaJson()).at("/nested/0").asString());
        for (String text : List.of(response, trace.getInputJson(), trace.getOutputSummary(), trace.getMetaJson(), assistant.getContent())) {
            assertFalse(text.contains("X-Amz-"));
            assertFalse(text.contains("secret"));
            assertFalse(text.contains("part=private"));
        }
    }

    @Test
    void unspecifiedModelReplacesUnavailableAgentModelWithAuthorizedDefault() throws Exception {
        when(resources.build(eq(session), eq(10L), eq(100L), anyList())).thenReturn(new LinkedHashMap<>(Map.of(
            "mainAgent", new LinkedHashMap<>(Map.of("model", "forbidden-model")))));
        installStream("event: session.completed\ndata: {}\n\n", 200);
        send();
        assertTrue(saved.await(10, TimeUnit.SECONDS));
        assertEquals("DeepSeek-Chat", forwardedRequest.get().path("mainAgent").path("model").asString());
    }

    @Test
    void noModelsRejectsImplicitSelectionBeforeMessagesFilesAndGateway() {
        doReturn(List.of()).when(auth).visibleModels(10L, 100L, List.of());
        assertEquals("当前账号暂无可用模型，请联系管理员授权", assertThrows(ServiceException.class, this::send).getMessage());
        verifyNoInteractions(persistence, files, traces);
        assertNull(forwardedRequest.get());
    }

    @Test
    void completedFailureRetainsFailedScriptAndAssistantStatus() throws Exception {
        AtomicReference<MaExecutionTrace> trace = new AtomicReference<>();
        doAnswer(call -> { trace.set(call.getArgument(0)); return 1; }).when(traces).insert(any(MaExecutionTrace.class));
        installStream("event: script.started\ndata: {\"spanId\":\"s1\",\"command\":\"bad\"}\n\n"
            + "event: tool.completed\ndata: {\"spanId\":\"s1\",\"toolName\":\"script_exec\",\"exitCode\":7,\"durationMs\":2,\"status\":\"FAILED\"}\n\n"
            + "event: session.completed\ndata: {\"status\":\"FAILED\",\"steps\":1}\n\n", 200);
        send(); assertTrue(saved.await(10, TimeUnit.SECONDS));
        assertEquals("FAILED", assistant.getStatus()); assertEquals("FAILED", trace.get().getStatus());
        assertEquals("SCRIPT", trace.get().getSpanType()); assertEquals(2L, trace.get().getDurationMs());
        assertEquals(7, mapper.readTree(trace.get().getMetaJson()).path("exitCode").asInt());
    }

    @Test
    void connectedCommentCommitsSseHeadersBeforeGatewayResponds() throws Exception {
        CountDownLatch gatewayEntered = new CountDownLatch(1);
        CountDownLatch releaseGateway = new CountDownLatch(1);
        server.createContext("/internal/v1/sessions/session-a/chat", exchange -> {
            exchange.getRequestBody().readAllBytes();
            gatewayEntered.countDown();
            try {
                if (!releaseGateway.await(10, TimeUnit.SECONDS)) {
                    exchange.sendResponseHeaders(504, -1);
                    return;
                }
                byte[] events = "event: session.completed\ndata: {}\n\n".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, events.length);
                exchange.getResponseBody().write(events);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        var mvc = MockMvcBuilders.standaloneSetup(new MaChatController(service))
            .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper))
            .addInterceptors(new HandlerInterceptor() {
                @Override
                public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                    // Mock 响应允许修改已提交的头，这里模拟 Servlet 提交后忽略修改的行为。
                    if (!response.isCommitted()) {
                        response.setContentType("application/json;charset=UTF-8");
                    }
                    return true;
                }
            }).build();

        try {
            MvcResult initial = mvc.perform(post("/multiAgent/chat/stream").contentType("application/json")
                .content("{\"sessionId\":1,\"prompt\":\"问题\"}")).andExpect(request().asyncStarted()).andReturn();
            assertTrue(gatewayEntered.await(10, TimeUnit.SECONDS));
            assertTrue(initial.getResponse().isCommitted());
            assertTrue(initial.getResponse().getContentType().startsWith("text/event-stream"));
            assertEquals("UTF-8", initial.getResponse().getCharacterEncoding());
            assertEquals("no-cache", initial.getResponse().getHeader("Cache-Control"));
            assertEquals("no", initial.getResponse().getHeader("X-Accel-Buffering"));
            assertEquals(":connected\n\n", initial.getResponse().getContentAsString());

            releaseGateway.countDown();
            initial.getAsyncResult(10000);
            var response = mvc.perform(asyncDispatch(initial)).andExpect(status().isOk()).andReturn().getResponse();
            assertTrue(response.getContentType().startsWith("text/event-stream"));
            assertTrue(response.getContentAsString().startsWith(":connected\n\n"));
            assertTrue(response.getContentAsString().contains("session.completed"));
        } finally {
            releaseGateway.countDown();
        }
    }

    @Test
    void deptlessUserCanChatAndSuccessfulSseOmitsNullMessage() throws Exception {
        LoginUser user = new LoginUser(); user.setUserId(10L);
        login.when(LoginHelper::getLoginUser).thenReturn(user);
        installStream("event: session.completed\ndata: {\"message\":null,\"promptTokens\":1}\n\n", 200);
        var mvc = MockMvcBuilders.standaloneSetup(new MaChatController(service))
            .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper)).build();
        MvcResult initial = mvc.perform(post("/multiAgent/chat/stream").contentType("application/json")
            .content("{\"sessionId\":1,\"prompt\":\"问题\"}")).andExpect(request().asyncStarted()).andReturn();
        initial.getAsyncResult(10000);
        String response = mvc.perform(asyncDispatch(initial)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(response.contains("session.completed"));
        assertTrue(response.startsWith(":connected\n\n"));
        assertFalse(response.contains("\"message\":null"));
        assertNull(jwt.verify(forwardedToken.get()).deptId());
        assertEquals("DONE", assistant.getStatus());
    }

    @Test
    void forwardsOnlyValidatedInputFilesAndOutputCallback() throws Exception {
        when(files.prepareInputFiles(eq(session), eq(List.of(100L)), eq("http://127.0.0.1:8080"))).thenReturn(List.of(
            Map.of("fileName", "a.txt", "downloadUrl", "http://127.0.0.1:8080/multiAgent/internal/file/download/100", "targetPath", "/workspace/uploads/a.txt")));
        installStream("event: session.completed\ndata: {}\n\n", 200);
        MaChatBo bo = new MaChatBo(); bo.setSessionId(1L); bo.setPrompt("问题"); bo.setFileIds(List.of(100L));
        service.stream(bo); assertTrue(saved.await(10, TimeUnit.SECONDS));
        assertEquals("a.txt", forwardedRequest.get().path("inputFiles").get(0).path("fileName").asString());
        assertEquals("http://127.0.0.1:8080/multiAgent/internal/file/output", forwardedRequest.get().path("outputUploadCallback").asString());
        assertFalse(forwardedRequest.get().has("filePresignCallback"));
        verify(files).prepareInputFiles(session, List.of(100L), "http://127.0.0.1:8080");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void onlyRoundsWithAuthorizedMcpReceiveLazyPresignCallback(boolean hasMcp) throws Exception {
        List<?> servers = hasMcp ? List.of(Map.of("mcpCode", "docs", "tools", List.of(Map.of("name", "read_pdf")))) : List.of();
        when(resources.build(eq(session), eq(10L), eq(100L), anyList())).thenReturn(new LinkedHashMap<>(Map.of(
            "mainAgent", new LinkedHashMap<>(), "authorizedMcpServers", servers)));
        installStream("event: session.completed\ndata: {}\n\n", 200);
        send();
        assertTrue(saved.await(10, TimeUnit.SECONDS));
        JsonNode request = forwardedRequest.get();
        assertEquals(hasMcp, request.has("filePresignCallback"));
        if (hasMcp) {
            assertEquals("http://127.0.0.1:8080/multiAgent/internal/file/presign", request.path("filePresignCallback").asString());
            assertEquals("read_pdf", request.at("/authorizedMcpServers/0/tools/0/name").asString());
        }
        verify(files, never()).presignInternal(any(), any(), any());
    }

    @Test
    void streamsDeltasAndPersistsAssistantUsageAndMergedSpans() throws Exception {
        String events = "event: thinking.delta\ndata: {\"delta\":\"思考\"}\n\n"
            + "event: script.started\ndata: {\"spanId\":\"s1\",\"command\":\"python\"}\n\n"
            + "event: script.output\ndata: {\"spanId\":\"s1\",\"chunk\":\"ok\"}\n\n"
            + "event: assistant.delta\ndata: {\"delta\":\"回答\"}\n\n"
            + "event: session.completed\ndata: {\"promptTokens\":12,\"completionTokens\":6}\n\n";
        installStream(events, 200);
        send();
        assertTrue(saved.await(10, TimeUnit.SECONDS));
        assertEquals("DONE", assistant.getStatus());
        assertEquals("回答", assistant.getContent());
        assertEquals("思考", assistant.getThinking());
        assertEquals(12, assistant.getPromptTokens());
        assertEquals(6, assistant.getCompletionTokens());
        verify(traces).insert(argThat((MaExecutionTrace trace) -> trace.getUserId().equals(10L)
            && trace.getSessionId().equals(1L) && trace.getSpanId().equals("s1")));
        verify(traces, atLeastOnce()).updateById(argThat((MaExecutionTrace trace) -> "SUCCESS".equals(trace.getStatus())));
    }

    @ParameterizedTest
    @CsvSource({"EOF,FAILED", "HTTP,FAILED", "CANCELLED,CANCELLED", "ERROR,FAILED"})
    void storesFailureOrCancellationInsteadOfSuccessfulPartialAnswer(String mode, String expected) throws Exception {
        String events = "event: assistant.delta\ndata: {\"delta\":\"部分回答\"}\n\n";
        if (mode.equals("CANCELLED") || mode.equals("ERROR")) {
            events += "event: session.error\ndata: {\"code\":\"" + mode + "\",\"message\":\"stopped\"}\n\n";
        }
        installStream(events, mode.equals("HTTP") ? 502 : 200);
        send();
        assertTrue(saved.await(10, TimeUnit.SECONDS));
        assertEquals(expected, assistant.getStatus());
        assertNotNull(assistant.getErrorMsg());
        if (!mode.equals("HTTP")) { assertEquals("部分回答", assistant.getContent()); }
    }

    private void send() {
        MaChatBo bo = new MaChatBo(); bo.setSessionId(1L); bo.setPrompt("问题");
        assertNotNull(service.stream(bo));
    }

    @Test
    void enabledConversationInjectsOnlyStablePromptMemoryFieldsAndCallback() throws Exception {
        var memory = new org.dromara.multiagent.domain.vo.MaUserMemoryVo();
        memory.setId(2133809253834670082L); memory.setCategory("PREFERENCE"); memory.setTier("CORE");
        memory.setContent("输出表格使用中文表头"); memory.setPinned("1"); memory.setUserId(10L);
        when(memories.loadCoreMemoriesForPrompt(10L)).thenReturn(List.of(memory));
        installStream("event: session.completed\ndata: {}\n\n", 200);
        send(); assertTrue(saved.await(10, TimeUnit.SECONDS));
        JsonNode request = forwardedRequest.get();
        assertTrue(request.path("memoryEnabled").asBoolean());
        assertEquals("http://127.0.0.1:8080/multiAgent/internal/memory", request.path("memoryCallback").asString());
        assertEquals("2133809253834670082", request.at("/userMemories/0/id").asString());
        assertEquals("输出表格使用中文表头", request.at("/userMemories/0/content").asString());
        assertTrue(request.at("/userMemories/0/pinned").asBoolean());
        assertFalse(request.at("/userMemories/0").has("userId"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"incognito", "disabled"})
    void incognitoAndDisabledMemoryOmitMemoriesCallbacksAndExtraction(String mode) throws Exception {
        if (mode.equals("incognito")) { session.setIncognito("1"); }
        else { memories.getSetting(10L).setMemoryEnabled("0"); }
        when(resources.build(eq(session), eq(10L), nullable(Long.class), anyList())).thenReturn(new LinkedHashMap<>(Map.of(
            "mainAgent", new LinkedHashMap<>(), "userMemories", List.of(Map.of("content", "不应透传")), "memoryCallback", "http://unused")));
        installStream("event: assistant.delta\ndata: {\"delta\":\"回答\"}\n\nevent: session.completed\ndata: {}\n\n", 200);
        send(); assertTrue(saved.await(10, TimeUnit.SECONDS));
        assertFalse(forwardedRequest.get().path("memoryEnabled").asBoolean());
        assertFalse(forwardedRequest.get().has("userMemories")); assertFalse(forwardedRequest.get().has("memoryCallback"));
        verify(memories, never()).loadCoreMemoriesForPrompt(anyLong());
        verify(memories, after(150).never()).isExtractionEnabled(any());
    }

    @Test
    void normalCompletionExtractsInIndependentVirtualThreadAfterResponseAndAppliesVerifiedClaims() throws Exception {
        var existing = new org.dromara.multiagent.domain.vo.MaUserMemoryVo();
        existing.setId(77L); existing.setContent("原偏好"); existing.setCategory("PREFERENCE"); existing.setTier("CORE");
        when(memories.isExtractionEnabled(any())).thenReturn(true);
        when(memories.loadMemoriesForExtraction(10L)).thenReturn(List.of(existing));
        CountDownLatch extracting = new CountDownLatch(1);
        CountDownLatch releaseExtraction = new CountDownLatch(1);
        AtomicReference<JsonNode> extractionBody = new AtomicReference<>();
        AtomicReference<String> extractionToken = new AtomicReference<>();
        server.createContext("/internal/v1/sessions/session-a/extract-memory", exchange -> {
            extractionBody.set(mapper.readTree(exchange.getRequestBody().readAllBytes()));
            extractionToken.set(exchange.getRequestHeaders().getFirst("X-Internal-User-Token"));
            extracting.countDown();
            try {
                releaseExtraction.await(10, TimeUnit.SECONDS);
                byte[] output = "{\"operations\":[{\"action\":\"UPDATE\",\"memoryId\":\"77\",\"content\":\"新偏好\",\"confidence\":0.9}]}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json"); exchange.sendResponseHeaders(200, output.length);
                exchange.getResponseBody().write(output);
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            finally { exchange.close(); }
        });
        installStream("event: assistant.delta\ndata: {\"delta\":\"本轮回答\"}\n\nevent: session.completed\ndata: {}\n\n", 200);
        var mvc = MockMvcBuilders.standaloneSetup(new MaChatController(service))
            .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper)).build();
        try {
            MvcResult initial = mvc.perform(post("/multiAgent/chat/stream").contentType("application/json")
                .content("{\"sessionId\":1,\"prompt\":\"以后使用中文\"}")).andReturn();
            initial.getAsyncResult(10000);
            assertTrue(mvc.perform(asyncDispatch(initial)).andReturn().getResponse().getContentAsString().contains("session.completed"));
            assertTrue(extracting.await(10, TimeUnit.SECONDS));
            assertEquals("DONE", assistant.getStatus());
            verify(memories, never()).applyExtractedOperations(any(), any());
            assertEquals("以后使用中文", extractionBody.get().path("userPrompt").asString());
            assertEquals("本轮回答", extractionBody.get().path("assistantReply").asString());
            assertEquals("77", extractionBody.get().at("/existingMemories/0/id").asString());
            assertEquals(jwt.verify(forwardedToken.get()), jwt.verify(extractionToken.get()));
            releaseExtraction.countDown();
            verify(memories, timeout(10000)).applyExtractedOperations(argThat(c -> c.userId() == 10 && c.sessionId().equals("session-a")),
                argThat(ops -> ops.size() == 1 && ops.getFirst().getAction().equals("UPDATE") && ops.getFirst().getMemoryId() == 77));
        } finally { releaseExtraction.countDown(); }
    }

    @ParameterizedTest
    @ValueSource(strings = {"emptyReply", "failed", "cancelled", "error", "eof", "autoDisabled", "saveFailed"})
    void skipsExtractionForUnsuccessfulEmptyOrDisabledRounds(String mode) throws Exception {
        String events = mode.equals("emptyReply") ? "" : "event: assistant.delta\ndata: {\"delta\":\"回复\"}\n\n";
        if (mode.equals("failed") || mode.equals("cancelled")) {
            events += "event: session.completed\ndata: {\"status\":\"" + mode.toUpperCase(Locale.ROOT) + "\"}\n\n";
        } else if (mode.equals("error")) { events += "event: session.error\ndata: {}\n\n"; }
        else if (!mode.equals("eof")) { events += "event: session.completed\ndata: {}\n\n"; }
        if (mode.equals("saveFailed")) { doThrow(new ServiceException("保存失败")).when(persistence).finish(any()); }
        installStream(events, 200);
        var mvc = MockMvcBuilders.standaloneSetup(new MaChatController(service))
            .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper)).build();
        var initial = mvc.perform(post("/multiAgent/chat/stream").contentType("application/json").content("{\"sessionId\":1,\"prompt\":\"问题\"}")).andReturn();
        initial.getAsyncResult(10000);
        mvc.perform(asyncDispatch(initial));
        verify(memories, after(150).never()).loadMemoriesForExtraction(anyLong());
        verify(memories, never()).applyExtractedOperations(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"http", "json"})
    void extractionFailureCannotChangeSuccessfulChatResult(String mode) throws Exception {
        when(memories.isExtractionEnabled(any())).thenReturn(true);
        CountDownLatch attempted = new CountDownLatch(1);
        server.createContext("/internal/v1/sessions/session-a/extract-memory", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(mode.equals("http") ? 503 : 200, 0);
            exchange.getResponseBody().write("invalid-json".getBytes(StandardCharsets.UTF_8));
            exchange.close(); attempted.countDown();
        });
        installStream("event: assistant.delta\ndata: {\"delta\":\"正常回复\"}\n\nevent: session.completed\ndata: {}\n\n", 200);
        send(); assertTrue(saved.await(10, TimeUnit.SECONDS)); assertTrue(attempted.await(10, TimeUnit.SECONDS));
        assertEquals("DONE", assistant.getStatus()); assertEquals("正常回复", assistant.getContent());
        verify(memories, after(150).never()).applyExtractedOperations(any(), any());
    }

    @Test
    void memoryUpdatedEventsAreRelayedAndPromoteMergedToolSpanToMemory() throws Exception {
        AtomicReference<MaExecutionTrace> span = new AtomicReference<>();
        doAnswer(call -> { span.set(call.getArgument(0)); return 1; }).when(traces).insert(any(MaExecutionTrace.class));
        installStream("event: tool.started\ndata: {\"spanId\":\"memory-span\",\"toolName\":\"memory_save\"}\n\n"
            + "event: memory.updated\ndata: {\"spanId\":\"memory-span\",\"action\":\"ADD\",\"memoryId\":\"77\",\"content\":\"中文表头\",\"status\":\"SUCCESS\"}\n\n"
            + "event: tool.completed\ndata: {\"spanId\":\"memory-span\",\"toolName\":\"memory_save\"}\n\n"
            + "event: session.completed\ndata: {}\n\n", 200);
        var mvc = MockMvcBuilders.standaloneSetup(new MaChatController(service))
            .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper)).build();
        var initial = mvc.perform(post("/multiAgent/chat/stream").contentType("application/json").content("{\"sessionId\":1,\"prompt\":\"记住中文表头\"}")).andReturn();
        initial.getAsyncResult(10000);
        assertTrue(mvc.perform(asyncDispatch(initial)).andReturn().getResponse().getContentAsString().contains("event:memory.updated"));
        assertEquals("MEMORY", span.get().getSpanType());
        assertEquals("中文表头", mapper.readTree(span.get().getMetaJson()).path("content").asString());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void questionCompletionPreservesPromotedSpanAndStructuredAnswers(boolean skipped) throws Exception {
        AtomicReference<MaExecutionTrace> span = new AtomicReference<>();
        doAnswer(call -> { span.set(call.getArgument(0)); return 1; }).when(traces).insert(any(MaExecutionTrace.class));
        String questions = "[{\"id\":\"language\",\"header\":\"语言\",\"question\":\"目标语言？\"}]";
        String answers = skipped ? "[]" : "[{\"id\":\"language\",\"selected\":[\"中文\"],\"custom\":\"保留表格\"}]";
        String summary = skipped ? "用户跳过确认，按默认方案继续" : "已确认：语言：中文、保留表格";
        installStream("event: tool.started\ndata: {\"spanId\":\"question-span\",\"toolName\":\"ask_user_question\"}\n\n"
            + "event: user.question\ndata: {\"spanId\":\"question-span\",\"questionId\":\"request-1\",\"questions\":" + questions + "}\n\n"
            + "event: tool.completed\ndata: {\"spanId\":\"question-span\",\"toolName\":\"ask_user_question\",\"questions\":" + questions
            + ",\"answers\":" + answers + ",\"skipped\":" + skipped + ",\"outputSummary\":\"" + summary + "\",\"status\":\"SUCCESS\"}\n\n"
            + "event: tool.completed\ndata: {\"spanId\":\"question-span\",\"toolName\":\"ask_user_question\",\"status\":\"SUCCESS\"}\n\n"
            + "event: session.completed\ndata: {}\n\n", 200);
        send();
        assertTrue(saved.await(10, TimeUnit.SECONDS));
        verify(traces).insert(any(MaExecutionTrace.class));
        verify(traces, times(3)).updateById(any(MaExecutionTrace.class));
        assertEquals("QUESTION", span.get().getSpanType());
        assertEquals("用户确认", span.get().getTargetName());
        assertEquals("SUCCESS", span.get().getStatus());
        assertEquals(summary, span.get().getOutputSummary());
        JsonNode meta = mapper.readTree(span.get().getMetaJson());
        assertEquals(mapper.readTree(questions), meta.path("questions"));
        assertEquals(mapper.readTree(answers), meta.path("answers"));
        assertEquals(skipped, meta.path("skipped").asBoolean());
        assertEquals("request-1", meta.path("questionId").asString());
    }

    private void installStream(String events, int status) {
        server.createContext("/internal/v1/sessions/session-a/chat", exchange -> {
            forwardedRequest.set(mapper.readTree(exchange.getRequestBody().readAllBytes()));
            forwardedToken.set(exchange.getRequestHeaders().getFirst("X-Internal-User-Token"));
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(status, 0);
            exchange.getResponseBody().write(events.getBytes(StandardCharsets.UTF_8));
            exchange.close();
        });
    }
}
