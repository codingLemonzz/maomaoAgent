package org.dromara.multiagent.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.bo.MaChatAnswerBo;
import org.dromara.multiagent.domain.bo.MaChatBo;
import org.dromara.multiagent.domain.bo.MaChatCompactBo;
import org.dromara.multiagent.domain.bo.MaChatSteerBo;
import org.dromara.multiagent.domain.bo.MaMemoryExtractOperationBo;
import org.dromara.multiagent.domain.vo.*;
import org.dromara.multiagent.mapper.MaExecutionTraceMapper;
import org.dromara.system.api.model.LoginUser;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/** 请求线程完成身份与授权校验，虚拟线程转发网关事件并保存助手消息与执行轨迹。 */
@Slf4j
@RequiredArgsConstructor
@Service
public class MaChatService {
    // 删除整段签名查询串，保留对象路径、JSON 引号和 Markdown 链接边界。
    private static final Pattern PRESIGNED_QUERY = Pattern.compile(
        "\\?[^\\s\"'<>\\\\?#]*?X-Amz-(?:Signature|Credential)=[^\\s\"'<>\\\\#)\\]}]*");

    private final IMaSessionService sessionService;
    private final MaChatResourceService resourceService;
    private final MaChatPersistenceService persistenceService;
    private final InternalJwtService jwtService;
    private final HarnessGatewayClient gatewayClient;
    private final MaExecutionTraceMapper traceMapper;
    private final JsonMapper jsonMapper;
    private final IMaSessionFileService fileService;
    private final ResourceAuthFilterService authFilterService;
    private final MaChatHistoryService historyService;
    private final IMaUserMemoryService memoryService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private IMaUsageStatsService usageStatsService;
    @Value("${multi-agent.control-plane.internal-base-url:http://127.0.0.1:8080}")
    private String internalBaseUrl = "http://127.0.0.1:8080";
    @Value("${multi-agent.gateway.chat-timeout-seconds:1800}")
    private long chatTimeoutSeconds = 1800;
    private final Map<Long, ActiveRun> activeRuns = new ConcurrentHashMap<>();

    private record BufferedEvent(String id, String event, String data) {}

    private static final class ActiveRun {
        final Long sessionId;
        final Long userId;
        final String sessionKey;
        final String traceId;
        final Object lock = new Object();
        final StringBuilder content = new StringBuilder();
        final StringBuilder thinking = new StringBuilder();
        final List<BufferedEvent> events = new ArrayList<>();
        final List<SseEmitter> subscribers = new ArrayList<>();
        final AtomicBoolean cancelled = new AtomicBoolean();
        boolean finished;
        String latestMetricsJson;
        String activeQuestionJson;
        volatile Thread thread;

        ActiveRun(Long sessionId, Long userId, String sessionKey, String traceId) {
            this.sessionId = sessionId;
            this.userId = userId;
            this.sessionKey = sessionKey;
            this.traceId = traceId;
        }

        void addSubscriber(SseEmitter emitter) {
            synchronized (lock) {
                if (!finished) { subscribers.add(emitter); }
            }
        }

        void removeSubscriber(SseEmitter emitter) {
            synchronized (lock) {
                subscribers.remove(emitter);
            }
        }
    }

    /** 发起本人会话的一轮流式对话，授权失败时不会写入消息或调用网关。 */
    public SseEmitter stream(MaChatBo bo) {
        MaSession session = sessionService.requireOwned(bo.getSessionId());
        if (bo.getPrompt() == null || bo.getPrompt().isBlank() || bo.getPrompt().length() > 100000) {
            throw new ServiceException("请输入有效问题，最长 100000 字符");
        }
        String executionMode = bo.getExecutionMode() == null ? "WORKSPACE_WRITE" : bo.getExecutionMode();
        if (!Set.of("WORKSPACE_WRITE", "READ_ONLY").contains(executionMode)) {
            throw new ServiceException("不支持的执行模式");
        }
        LoginUser user = LoginHelper.getLoginUser();
        if (user == null || !session.getUserId().equals(LoginHelper.getUserId())) {
            throw new ServiceException("请先登录");
        }
        List<Long> roles = user.getRoles() == null ? List.of() : user.getRoles().stream().map(r -> r.getRoleId()).toList();
        String traceId = UUID.randomUUID().toString();
        Map<String, Object> request = resourceService.build(session, session.getUserId(), user.getDeptId(), roles);
        @SuppressWarnings("unchecked")
        Map<String, Object> mainAgent = (Map<String, Object>) request.get("mainAgent");
        MaModel chosen = authFilterService.resolveAuthorizedModel(bo.getModelName(), (String) mainAgent.get("model"),
            session.getUserId(), user.getDeptId(), roles);
        MaChatResourceService.applyModel(mainAgent, chosen);
        String callbackBase = internalBaseUrl.replaceAll("/+$", "");
        java.net.URI callback = java.net.URI.create(callbackBase);
        if (!Set.of("http", "https").contains(callback.getScheme()) || callback.getHost() == null || callback.getUserInfo() != null
            || callback.getQuery() != null || callback.getFragment() != null) { throw new ServiceException("控制面内部地址配置非法"); }
        request.put("inputFiles", fileService.prepareInputFiles(session, bo.getFileIds(), callbackBase));
        List<Map<String, Object>> restoreFiles = fileService.prepareWorkspaceRestoreFiles(session, bo.getFileIds(), callbackBase);
        if (restoreFiles != null && !restoreFiles.isEmpty()) {
            request.put("restoreFiles", restoreFiles);
        }
        request.put("outputUploadCallback", callbackBase + "/multiAgent/internal/file/output");
        if (request.get("authorizedMcpServers") instanceof Collection<?> servers && !servers.isEmpty()) {
            request.put("filePresignCallback", callbackBase + "/multiAgent/internal/file/presign");
        }
        boolean readOnly = "READ_ONLY".equals(executionMode);
        boolean memoryEnabled = !"1".equals(session.getIncognito())
            && "1".equals(memoryService.getSetting(LoginHelper.getUserId()).getMemoryEnabled());
        request.put("memoryEnabled", memoryEnabled);
        if (memoryEnabled) {
            request.put("userMemories", memoryService.loadCoreMemoriesForPrompt(LoginHelper.getUserId()).stream().map(m ->
                Map.<String, Object>of("id", m.getId().toString(), "category", m.getCategory(), "tier", m.getTier(),
                    "content", m.getContent(), "pinned", "1".equals(m.getPinned()))).toList());
            request.put("memoryCallback", callbackBase + "/multiAgent/internal/memory");
        } else {
            request.remove("userMemories");
            request.remove("memoryCallback");
        }
        InternalUserClaims claims = new InternalUserClaims(session.getUserId(), user.getDeptId(), roles, session.getSessionKey(), traceId);
        long effectiveTimeoutSeconds = Math.clamp(chatTimeoutSeconds, 60L, 3600L);
        // 凭证覆盖整轮 SSE 生命周期，并为产物回传预留 3 分钟。
        String token = jwtService.sign(claims, Math.max(jwtService.getTtlSeconds(), effectiveTimeoutSeconds + 180));
        request.put("sessionId", session.getSessionKey());
        request.put("traceId", traceId);
        request.put("prompt", bo.getPrompt());
        request.put("executionMode", executionMode);
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("userId", session.getUserId().toString());
        context.put("deptId", user.getDeptId() == null ? null : user.getDeptId().toString());
        context.put("roleIds", roles.stream().map(String::valueOf).toList());
        request.put("userContext", context);
        HistoryPayload history = historyService.loadHistory(session);
        if (history.compactedSummary() != null && !history.compactedSummary().isBlank()) {
            request.put("compactedSummary", history.compactedSummary());
        }
        if (!history.history().isEmpty()) {
            request.put("history", history.history());
        }
        MaChatTurn turn = persistenceService.start(session.getId(), bo.getPrompt(), traceId);
        SseEmitter emitter = new SseEmitter(effectiveTimeoutSeconds * 1000L);
        ActiveRun run = new ActiveRun(session.getId(), session.getUserId(), session.getSessionKey(), traceId);
        run.addSubscriber(emitter);
        Runnable detach = () -> run.removeSubscriber(emitter);
        emitter.onTimeout(detach);
        emitter.onError(error -> detach.run());
        emitter.onCompletion(detach);

        Thread thread = Thread.ofVirtual().name("multi-agent-chat-" + session.getId()).unstarted(() -> {
            long started = System.nanoTime();
            Map<String, MaExecutionTrace> spans = new LinkedHashMap<>();
            MaMessage assistant = turn.assistant();
            AtomicBoolean terminal = new AtomicBoolean();
            AtomicReference<GatewaySseEvent> terminalEvent = new AtomicReference<>();
            AtomicReference<JsonNode> usageBreakdownRef = new AtomicReference<>();
            try {
                gatewayClient.stream(session.getSessionKey(), token, request, event -> {
                    JsonNode envelope = jsonMapper.readTree(event.data());
                    // 持久化、实时转发及终态事件均使用同一份脱敏数据。
                    if (event.data().contains("apiKey") || event.data().contains("X-Amz-")
                        || event.data().contains("\\u")) {
                        JsonUtils.removeFields(envelope, "apiKey", "apiKeyEnc");
                        String sanitized = PRESIGNED_QUERY.matcher(envelope.toString()).replaceAll("?<redacted>");
                        envelope = jsonMapper.readTree(sanitized);
                        event = new GatewaySseEvent(event.id(), event.event(), sanitized);
                    }
                    JsonNode data = envelope.path("data").isObject() ? envelope.path("data") : envelope;
                    String type = "message".equals(event.event()) ? envelope.path("type").asString() : event.event();
                    if (type == null || type.isBlank()) {
                        throw new ServiceException("网关事件缺少类型");
                    }
                    if (run.cancelled.get()) {
                        throw new ServiceException("会话已取消");
                    }
                    switch (type) {
                        case "context.compacted" -> {
                            String summary = data.path("summary").asString("");
                            String compactedUntilRaw = data.path("compactedUntilMessageId").asString("");
                            Long compactedUntilId = null;
                            try {
                                long parsed = Long.parseLong(compactedUntilRaw);
                                if (parsed > 0) { compactedUntilId = parsed; }
                            } catch (NumberFormatException ignored) { }
                            if (!summary.isBlank() && compactedUntilId != null) {
                                try {
                                    persistenceService.saveCompaction(session.getId(), session.getUserId(), summary, compactedUntilId);
                                } catch (Exception e) {
                                    log.warn("上下文压缩检查点保存失败 sessionId={} traceId={} errorType={}",
                                        session.getId(), traceId, e.getClass().getSimpleName());
                                }
                            }
                            persistSpan(type, data, turn, spans);
                        }
                        case "context.metrics" -> {
                            // 实时上下文占用指标直接透传给前端仪表盘，不重复落库以免膨胀轨迹表。
                        }
                        case "assistant.delta", "thinking.delta" -> {
                            String delta = data.path("delta").asString();
                            if (delta == null) { delta = data.path("text").asString(); }
                            if (delta == null) { delta = data.path("content").asString(); }
                            if (delta != null) {
                                synchronized (run.lock) {
                                    StringBuilder destination = "assistant.delta".equals(type) ? run.content : run.thinking;
                                    if (destination.length() + delta.length() > 8 * 1024 * 1024) {
                                        throw new ServiceException("网关消息超出长度限制");
                                    }
                                    destination.append(delta);
                                }
                            }
                        }
                        case "session.completed" -> {
                            terminalEvent.set(event);
                            terminal.set(true);
                            String status = data.path("status").asString("").toUpperCase(Locale.ROOT);
                            assistant.setStatus("CANCELLED".equals(status) ? "CANCELLED"
                                : Set.of("FAILED", "ERROR").contains(status) ? "FAILED" : "DONE");
                            if ("FAILED".equals(assistant.getStatus())) {
                                assistant.setErrorMsg("网关执行失败");
                            } else {
                                String failedSummary = summarizeFailedArtifacts(data.path("failedArtifacts"));
                                if (failedSummary != null) {
                                    assistant.setErrorMsg(failedSummary);
                                }
                            }
                            synchronized (run.lock) {
                                if (run.content.isEmpty() && data.path("content").isString()) {
                                    run.content.append(data.path("content").asString());
                                }
                            }
                            JsonNode usage = data.path("usage").isObject() ? data.path("usage") : data;
                            assistant.setPromptTokens(usage.path("promptTokens").asInt(usage.path("prompt_tokens").asInt(0)));
                            assistant.setCompletionTokens(usage.path("completionTokens").asInt(usage.path("completion_tokens").asInt(0)));
                            assistant.setStepCount(Math.max(0, data.path("stepCount").asInt(data.path("steps").asInt(0))));
                            assistant.setTtftMs(Math.max(0, data.path("ttftMs").asLong(0)));
                            assistant.setLlmMs(Math.max(0, data.path("llmMs").asLong(0)));
                            assistant.setToolMs(Math.max(0, data.path("toolMs").asLong(0)));
                            assistant.setCacheReadTokens(Math.max(0, data.path("cacheReadTokens").asInt(0)));
                            assistant.setContextWindow(Math.max(0, data.path("contextWindow").asInt(0)));
                            if (data.path("usageBreakdown").isArray() && !data.path("usageBreakdown").isEmpty()) {
                                usageBreakdownRef.set(data.path("usageBreakdown"));
                            }
                        }
                        case "session.error" -> {
                            terminalEvent.set(event);
                            terminal.set(true);
                            String code = data.path("code").asString("");
                            assistant.setStatus("CANCELLED".equalsIgnoreCase(code) ? "CANCELLED" : "FAILED");
                            String error = data.path("message").asString();
                            if (error == null) { error = data.path("error").asString(); }
                            if ((error == null || error.isBlank()) && "TIMEOUT".equalsIgnoreCase(code)) {
                                error = "任务执行超时，请缩小范围后重试";
                            }
                            assistant.setErrorMsg(error == null ? "网关执行失败" : error.substring(0, Math.min(error.length(), 1000)));
                        }
                        default -> persistSpan(type, data, turn, spans);
                    }
                    // 终态事件等结果入库成功后再转发；客户端刷新/断开连接不影响后台执行。
                    if (!"session.completed".equals(type) && !"session.error".equals(type)) {
                        List<SseEmitter> targets;
                        synchronized (run.lock) {
                            if ("context.metrics".equals(type)) {
                                run.latestMetricsJson = event.data();
                            } else if ("user.question".equals(type)) {
                                run.activeQuestionJson = event.data();
                            } else if (!"assistant.delta".equals(type) && !"thinking.delta".equals(type)
                                && !"script.output".equals(type)) {
                                if (run.events.size() < 2000) {
                                    run.events.add(new BufferedEvent(event.id(), type, event.data()));
                                }
                            }
                            targets = new ArrayList<>(run.subscribers);
                        }
                        broadcastRaw(run, targets, event.id(), type, event.data());
                    }
                });
                if (!terminal.get()) {
                    throw new ServiceException("网关流提前结束，未收到终态事件");
                }
            } catch (Exception e) {
                boolean wasCancelled = run.cancelled.get() || Thread.currentThread().isInterrupted();
                assistant.setStatus(wasCancelled ? "CANCELLED" : "FAILED");
                assistant.setErrorMsg(wasCancelled ? "会话已取消" : "网关连接或事件处理失败");
                log.warn("Agent 对话中止 sessionId={} traceId={} errorType={}", session.getId(), traceId, e.getClass().getSimpleName());
                // 清除中断标志以完成数据库落库及远端取消；敏感请求体和令牌不写日志。
                Thread.interrupted();
                try { gatewayClient.cancel(session.getSessionKey(), jwtService.sign(claims)); }
                catch (Exception cancelError) { log.warn("网关取消未确认 sessionId={}", session.getId()); }
            } finally {
                synchronized (run.lock) {
                    assistant.setContent(run.content.toString());
                    assistant.setThinking(run.thinking.toString());
                }
                assistant.setCostMs((System.nanoTime() - started) / 1000000);
                assistant.setUpdateBy(session.getUserId());
                assistant.setUpdateTime(LocalDateTime.now());
                boolean saved = false;
                try {
                    persistFinalContextMetrics(run, turn, spans);
                    for (MaExecutionTrace span : spans.values()) {
                        if ("RUNNING".equals(span.getStatus())) {
                            span.setStatus("DONE".equals(assistant.getStatus()) ? "SUCCESS" : "FAILED");
                            traceMapper.updateById(span);
                        }
                    }
                    persistenceService.finish(turn);
                    if (usageStatsService != null) {
                        usageStatsService.recordTurnUsage(turn, chosen, user.getDeptId(), usageBreakdownRef.get());
                    }
                    saved = true;
                } catch (Exception e) {
                    log.error("Agent 对话结果落库失败 sessionId={} traceId={}", session.getId(), traceId, e);
                }
                List<SseEmitter> finalSubscribers;
                synchronized (run.lock) {
                    run.finished = true;
                    run.activeQuestionJson = null;
                    finalSubscribers = new ArrayList<>(run.subscribers);
                    run.subscribers.clear();
                }
                activeRuns.remove(session.getId(), run);
                String eventName = saved && "DONE".equals(assistant.getStatus()) ? "session.completed" : "session.error";
                Map<String, Object> result = new LinkedHashMap<>();
                GatewaySseEvent upstreamTerminal = terminalEvent.get();
                try {
                    if (upstreamTerminal != null) {
                        jsonMapper.readTree(upstreamTerminal.data()).properties()
                            .forEach(entry -> result.put(entry.getKey(), entry.getValue()));
                    }
                } catch (Exception ignored) { }
                result.put("sessionId", session.getSessionKey());
                result.put("traceId", traceId);
                result.put("messageId", assistant.getId().toString());
                result.put("status", saved ? assistant.getStatus() : "FAILED");
                result.put("stepCount", assistant.getStepCount() == null ? 0 : assistant.getStepCount());
                result.put("ttftMs", assistant.getTtftMs() == null ? 0 : assistant.getTtftMs());
                result.put("llmMs", assistant.getLlmMs() == null ? 0 : assistant.getLlmMs());
                result.put("toolMs", assistant.getToolMs() == null ? 0 : assistant.getToolMs());
                result.put("cacheReadTokens", assistant.getCacheReadTokens() == null ? 0 : assistant.getCacheReadTokens());
                result.put("contextWindow", assistant.getContextWindow() == null ? 0 : assistant.getContextWindow());
                String message = saved ? assistant.getErrorMsg() : "对话结果保存失败";
                if (message != null) { result.put("message", message); }
                else { result.remove("message"); }
                String terminalId = upstreamTerminal != null ? upstreamTerminal.id() : null;
                for (SseEmitter sub : finalSubscribers) {
                    try {
                        SseEmitter.SseEventBuilder builder = SseEmitter.event().name(eventName).data(result);
                        if (terminalId != null) { builder.id(terminalId); }
                        sub.send(builder);
                    } catch (Exception ignored) { }
                    try { sub.complete(); } catch (Exception ignored) { }
                }
                if (saved && terminal.get() && "DONE".equals(assistant.getStatus()) && !run.cancelled.get()
                    && memoryEnabled && !readOnly && !assistant.getContent().isBlank()) {
                    try {
                        Thread.ofVirtual().name("multi-agent-memory-" + session.getId()).start(() -> {
                            try {
                                if (!memoryService.isExtractionEnabled(claims)) { return; }
                                List<Map<String, Object>> existing = memoryService.loadMemoriesForExtraction(claims.userId()).stream()
                                    .map(m -> Map.<String, Object>of("id", m.getId().toString(), "category", m.getCategory(),
                                        "tier", m.getTier(), "content", m.getContent())).toList();
                                Map<String, Object> body = new LinkedHashMap<>();
                                body.put("mainAgent", new LinkedHashMap<>(mainAgent));
                                body.put("userPrompt", bo.getPrompt().substring(0, Math.min(bo.getPrompt().length(), 12000)));
                                body.put("assistantReply", assistant.getContent().substring(0, Math.min(assistant.getContent().length(), 12000)));
                                body.put("existingMemories", existing);
                                JsonNode extracted = gatewayClient.extractMemory(session.getSessionKey(),
                                    jwtService.sign(claims, Math.max(jwtService.getTtlSeconds(), 300)), body);
                                if (extracted != null && usageStatsService != null) {
                                    long ep = Math.max(0L, extracted.path("promptTokens").asLong(0L));
                                    long ec = Math.max(0L, extracted.path("completionTokens").asLong(0L));
                                    if (ep > 0L || ec > 0L) {
                                        usageStatsService.recordAuxiliaryUsage(session, user.getDeptId(), chosen,
                                            assistant.getId(), traceId, "MEMORY_EXTRACT", "auto",
                                            extracted.path("model").asString(null), ep, ec,
                                            Math.max(0L, extracted.path("cacheReadTokens").asLong(0L)), 1,
                                            Math.max(0L, extracted.path("costMs").asLong(0L)), "DONE");
                                    }
                                }
                                if (extracted != null && extracted.path("operations").isArray()) {
                                    List<MaMemoryExtractOperationBo> operations = Arrays.asList(jsonMapper.readValue(
                                        extracted.path("operations").toString(), MaMemoryExtractOperationBo[].class));
                                    memoryService.applyExtractedOperations(claims, operations);
                                }
                            } catch (Exception e) {
                                log.warn("个人记忆自动抽取未完成 sessionId={} traceId={} errorType={}",
                                    session.getId(), traceId, e.getClass().getSimpleName());
                            }
                        });
                    } catch (Exception e) {
                        log.warn("个人记忆自动抽取未启动 sessionId={} errorType={}", session.getId(), e.getClass().getSimpleName());
                    }
                }
            }
        });
        run.thread = thread;
        activeRuns.put(session.getId(), run);
        try {
            emitter.send(SseEmitter.event().comment("connected"));
        } catch (IOException e) {
            run.removeSubscriber(emitter);
            emitter.completeWithError(e);
            throw new ServiceException("建立流式连接失败");
        }
        thread.start();
        return emitter;
    }

    /** 刷新页面或切换回运行中会话时重连实时事件流，原子重放已缓冲状态并无缝续接。 */
    public SseEmitter subscribe(Long sessionId) {
        MaSession session = sessionService.requireOwned(sessionId);
        long effectiveTimeoutSeconds = Math.clamp(chatTimeoutSeconds, 60L, 3600L);
        SseEmitter emitter = new SseEmitter(effectiveTimeoutSeconds * 1000L);
        try {
            emitter.send(SseEmitter.event().comment("connected"));
        } catch (IOException e) {
            emitter.completeWithError(e);
            throw new ServiceException("建立重连流失败");
        }
        ActiveRun run = activeRuns.get(sessionId);
        if (run == null) {
            emitIdleAndComplete(emitter, session.getSessionKey());
            return emitter;
        }
        synchronized (run.lock) {
            if (run.finished) {
                emitIdleAndComplete(emitter, session.getSessionKey());
                return emitter;
            }
            try {
                for (BufferedEvent frame : run.events) {
                    SseEmitter.SseEventBuilder b = SseEmitter.event().name(frame.event()).data(frame.data(), MediaType.APPLICATION_JSON);
                    if (frame.id() != null) { b.id(frame.id()); }
                    emitter.send(b);
                }
                if (!run.thinking.isEmpty()) {
                    emitter.send(SseEmitter.event().name("thinking.delta")
                        .data(Map.of("delta", run.thinking.toString(), "sessionId", run.sessionKey, "traceId", run.traceId)));
                }
                if (!run.content.isEmpty()) {
                    emitter.send(SseEmitter.event().name("assistant.delta")
                        .data(Map.of("delta", run.content.toString(), "sessionId", run.sessionKey, "traceId", run.traceId)));
                }
                if (run.latestMetricsJson != null) {
                    emitter.send(SseEmitter.event().name("context.metrics").data(run.latestMetricsJson, MediaType.APPLICATION_JSON));
                }
                if (run.activeQuestionJson != null) {
                    emitter.send(SseEmitter.event().name("user.question").data(run.activeQuestionJson, MediaType.APPLICATION_JSON));
                }
            } catch (IOException e) {
                emitter.completeWithError(e);
                return emitter;
            }
            run.subscribers.add(emitter);
        }
        Runnable detach = () -> run.removeSubscriber(emitter);
        emitter.onTimeout(detach);
        emitter.onError(error -> detach.run());
        emitter.onCompletion(detach);
        return emitter;
    }

    private void emitIdleAndComplete(SseEmitter emitter, String sessionKey) {
        try {
            emitter.send(SseEmitter.event().name("session.idle").data(Map.of("status", "IDLE", "sessionId", sessionKey)));
        } catch (IOException ignored) { }
        emitter.complete();
    }

    private void broadcastRaw(ActiveRun run, List<SseEmitter> targets, String id, String type, String json) {
        for (SseEmitter sub : targets) {
            try {
                SseEmitter.SseEventBuilder builder = SseEmitter.event().name(type).data(json, MediaType.APPLICATION_JSON);
                if (id != null) { builder.id(id); }
                sub.send(builder);
            } catch (Exception e) {
                // 单个浏览器标签页刷新或断开只摘除该订阅者，后台任务继续运行。
                run.removeSubscriber(sub);
                try { sub.complete(); } catch (Exception ignored) { }
            }
        }
    }

    /** 提交 ask_user_question 的用户选择，唤醒暂停中的网关执行流。 */
    public Map<String, Object> answer(MaChatAnswerBo bo) {
        MaSession session = sessionService.requireOwned(bo.getSessionId());
        LoginUser user = requireLoginUser(session);
        List<Long> roles = extractRoleIds(user);
        String token = jwtService.sign(new InternalUserClaims(
            session.getUserId(), user.getDeptId(), roles, session.getSessionKey(), UUID.randomUUID().toString()));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("questionId", bo.getQuestionId());
        payload.put("skipped", Boolean.TRUE.equals(bo.getSkipped()));
        List<Map<String, Object>> answers = new ArrayList<>();
        if (bo.getAnswers() != null) {
            for (MaChatAnswerBo.AnswerEntry entry : bo.getAnswers()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", entry.getId());
                item.put("selected", entry.getSelected() == null ? List.of() : entry.getSelected());
                if (entry.getCustom() != null && !entry.getCustom().isBlank()) {
                    item.put("custom", entry.getCustom().strip());
                }
                answers.add(item);
            }
        }
        payload.put("answers", answers);
        JsonNode result = gatewayClient.answerQuestion(session.getSessionKey(), token, payload);
        ActiveRun active = activeRuns.get(session.getId());
        if (active != null) {
            synchronized (active.lock) { active.activeQuestionJson = null; }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", result.path("status").asString("answered"));
        out.put("questionId", result.path("questionId").asString(bo.getQuestionId()));
        return out;
    }

    /** 向当前运行中的会话注入插话补充指令（Steer）。 */
    public Map<String, Object> steer(MaChatSteerBo bo) {
        MaSession session = sessionService.requireOwned(bo.getSessionId());
        LoginUser user = requireLoginUser(session);
        if (bo.getPrompt() == null || bo.getPrompt().isBlank() || bo.getPrompt().length() > 20000) {
            throw new ServiceException("请输入有效的插话指令，最长 20000 字符");
        }
        List<Long> roles = extractRoleIds(user);
        String token = jwtService.sign(new InternalUserClaims(
            session.getUserId(), user.getDeptId(), roles, session.getSessionKey(), UUID.randomUUID().toString()));
        JsonNode result = gatewayClient.steer(session.getSessionKey(), token, bo.getPrompt().strip());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", result.path("status").asString("queued"));
        out.put("pending", result.path("pending").asInt(1));
        return out;
    }

    /** 手动触发空闲会话上下文压缩（对齐原生 DSH /compact），并将检查点持久化至会话表。 */
    public Map<String, Object> compact(MaChatCompactBo bo) {
        MaSession session = sessionService.requireOwned(bo.getSessionId());
        LoginUser user = requireLoginUser(session);
        if ("RUNNING".equals(session.getSandboxStatus()) || activeRuns.containsKey(session.getId())) {
            throw new ServiceException("会话正在执行，请等待本轮结束后再压缩上下文");
        }
        List<Long> roles = extractRoleIds(user);
        Map<String, Object> resource = resourceService.build(session, session.getUserId(), user.getDeptId(), roles);
        @SuppressWarnings("unchecked")
        Map<String, Object> mainAgent = (Map<String, Object>) resource.get("mainAgent");
        MaModel chosen = authFilterService.resolveAuthorizedModel(bo.getModelName(), (String) mainAgent.get("model"),
            session.getUserId(), user.getDeptId(), roles);
        mainAgent.put("model", chosen.getModelCode());
        mainAgent.put("modelName", chosen.getModelCode());
        if (chosen.getProvider() != null && !chosen.getProvider().isBlank()) {
            mainAgent.put("provider", chosen.getProvider());
        }
        if (chosen.getBaseUrl() != null && !chosen.getBaseUrl().isBlank()) {
            mainAgent.put("baseUrl", chosen.getBaseUrl().strip());
        }
        if (chosen.getApiKeyEnc() != null && !chosen.getApiKeyEnc().isBlank()) {
            mainAgent.put("apiKey", chosen.getApiKeyEnc());
        }
        if (chosen.getContextWindow() != null && chosen.getContextWindow() > 0) {
            mainAgent.put("contextWindow", chosen.getContextWindow());
        }
        HistoryPayload history = historyService.loadHistory(session);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("mainAgent", mainAgent);
        if (history.compactedSummary() != null && !history.compactedSummary().isBlank()) {
            body.put("compactedSummary", history.compactedSummary());
        }
        body.put("history", history.history());
        String token = jwtService.sign(new InternalUserClaims(
            session.getUserId(), user.getDeptId(), roles, session.getSessionKey(), UUID.randomUUID().toString()),
            Math.max(jwtService.getTtlSeconds(), 300));
        JsonNode result = gatewayClient.compact(session.getSessionKey(), token, body);
        if (usageStatsService != null && result != null) {
            long cp = Math.max(0L, result.path("promptTokens").asLong(0L));
            long cc = Math.max(0L, result.path("completionTokens").asLong(0L));
            if (cp > 0L || cc > 0L) {
                usageStatsService.recordAuxiliaryUsage(session, user.getDeptId(), chosen, null, null,
                    "COMPACT", "manual", result.path("model").asString(null), cp, cc,
                    Math.max(0L, result.path("cacheReadTokens").asLong(0L)), 1,
                    Math.max(0L, result.path("costMs").asLong(0L)), "DONE");
            }
        }
        boolean compacted = result.path("compacted").asBoolean(false);
        if (compacted) {
            String summary = result.path("summary").asString("");
            String untilRaw = result.path("compactedUntilMessageId").asString("");
            Long untilId = null;
            try {
                long parsed = Long.parseLong(untilRaw);
                if (parsed > 0) { untilId = parsed; }
            } catch (NumberFormatException ignored) { }
            if (!summary.isBlank() && untilId != null) {
                persistenceService.saveCompaction(session.getId(), session.getUserId(), summary, untilId);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("compacted", compacted);
        out.put("originalTokens", result.path("originalTokens").asInt(0));
        out.put("compactedTokens", result.path("compactedTokens").asInt(0));
        out.put("compactedMessages", result.path("compactedMessages").asInt(0));
        out.put("retainedMessages", result.path("retainedMessages").asInt(0));
        if (result.hasNonNull("compactedUntilMessageId")) {
            out.put("compactedUntilMessageId", result.path("compactedUntilMessageId").asString());
        }
        if (result.hasNonNull("reason")) {
            out.put("reason", result.path("reason").asString());
        }
        return out;
    }

    private LoginUser requireLoginUser(MaSession session) {
        LoginUser user = LoginHelper.getLoginUser();
        if (user == null || !session.getUserId().equals(LoginHelper.getUserId())) {
            throw new ServiceException("请先登录");
        }
        return user;
    }

    private List<Long> extractRoleIds(LoginUser user) {
        return user.getRoles() == null ? List.of() : user.getRoles().stream().map(r -> r.getRoleId()).toList();
    }

    /** 当前用户只可取消本人会话；跨节点或孤儿锁时强制解锁避免会话永久卡死。 */
    public void cancel(Long sessionId) {
        MaSession session = sessionService.requireOwned(sessionId);
        LoginUser user = LoginHelper.getLoginUser();
        if (user == null) {
            throw new ServiceException("请先登录");
        }
        List<Long> roles = user.getRoles() == null ? List.of() : user.getRoles().stream().map(r -> r.getRoleId()).toList();
        ActiveRun run = activeRuns.get(sessionId);
        if (run != null) { run.cancelled.set(true); }
        try {
            gatewayClient.cancel(session.getSessionKey(), jwtService.sign(new InternalUserClaims(
                session.getUserId(), user.getDeptId(), roles, session.getSessionKey(), UUID.randomUUID().toString())));
            if (run != null && run.thread != null) { run.thread.interrupt(); }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ServiceException("取消请求被中断");
        } catch (IOException e) {
            if (run != null && run.thread != null) { run.thread.interrupt(); }
            if (run == null && "RUNNING".equals(session.getSandboxStatus())) {
                persistenceService.forceUnlockSession(session.getId(), session.getUserId(), "CANCELLED", "会话已取消");
                return;
            }
            throw new ServiceException("网关取消请求失败");
        }
        if (run == null && "RUNNING".equals(session.getSandboxStatus())) {
            persistenceService.forceUnlockSession(session.getId(), session.getUserId(), "CANCELLED", "会话已取消");
        }
    }

    /** 服务启动完成时自动清理上次重启遗留的 RUNNING 会话与消息锁。 */
    @EventListener(ApplicationReadyEvent.class)
    public void recoverStaleRunsOnStartup() {
        try {
            int recovered = persistenceService.recoverStaleRuns("服务重启导致本轮任务中断，请重新发起");
            if (recovered > 0) {
                log.warn("服务启动自愈：已回收 {} 个残留 RUNNING 会话锁", recovered);
            }
        } catch (Exception e) {
            log.warn("服务启动自愈跳过或失败 error={}", e.getClass().getSimpleName());
        }
    }

    /** 定期回收超时且不在本机活跃表中的孤儿 RUNNING 会话锁（兜底防永久锁死）。 */
    @Scheduled(fixedDelay = 300_000L, initialDelay = 300_000L)
    public void reapOrphanRunningSessions() {
        try {
            long effectiveTimeoutSeconds = Math.clamp(chatTimeoutSeconds, 60L, 3600L);
            LocalDateTime threshold = LocalDateTime.now().minusSeconds(effectiveTimeoutSeconds + 300L);
            List<MaSession> stale = persistenceService.listStaleRunningSessions(threshold);
            for (MaSession item : stale) {
                if (!activeRuns.containsKey(item.getId())) {
                    int unlocked = persistenceService.forceUnlockSession(
                        item.getId(), item.getUserId(), "FAILED", "任务执行超时或异常中断，已自动释放会话锁");
                    if (unlocked > 0) {
                        log.warn("定时巡检已释放孤儿 RUNNING 会话锁 sessionId={}", item.getId());
                    }
                }
            }
        } catch (Exception e) {
            log.warn("孤儿 RUNNING 会话巡检异常 error={}", e.getClass().getSimpleName());
        }
    }

    private String summarizeFailedArtifacts(JsonNode failedArtifacts) {
        if (failedArtifacts == null || !failedArtifacts.isArray() || failedArtifacts.isEmpty()) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        int total = failedArtifacts.size();
        for (int i = 0; i < Math.min(3, total); i++) {
            JsonNode item = failedArtifacts.get(i);
            String name = item.path("fileName").asString("未命名产物");
            String err = item.path("error").asString("保存失败");
            parts.add(name + "（" + err + "）");
        }
        String suffix = total > 3 ? " 等共 " + total + " 个产物" : "";
        String summary = "部分产物保存失败（" + total + " 个）：" + String.join("；", parts) + suffix;
        return summary.length() > 900 ? summary.substring(0, 900) : summary;
    }

    /** 合并同一 spanId 的跨类型生命周期事件，脚本 span 保留 SCRIPT 分类。 */
    private void persistSpan(String type, JsonNode data, MaChatTurn turn, Map<String, MaExecutionTrace> spans) {
        String prefix = type.contains(".") ? type.substring(0, type.indexOf('.')) : type;
        String toolName = data.path("toolName").asString("");
        String spanType = switch (prefix) {
            case "context" -> "context.compacted".equals(type) ? "COMPACTION" : "CONTEXT";
            case "model" -> "MODEL";
            case "plan" -> "PLAN";
            case "todo" -> "TODO";
            case "user" -> "user.question".equals(type) ? "QUESTION" : null;
            case "session" -> "session.steered".equals(type) ? "STEER" : null;
            case "skill" -> "SKILL";
            case "tool" -> toolName.equals("mcp_call") || toolName.startsWith("mcp.") || toolName.startsWith("mcp:")
                ? "MCP" : toolName.startsWith("file_") || toolName.startsWith("file.") ? "FILE" : "TOOL";
            case "script" -> "SCRIPT";
            case "subagent" -> "SUBAGENT";
            case "file" -> "FILE";
            case "memory" -> "memory.updated".equals(type) ? "MEMORY" : null;
            default -> null;
        };
        if (spanType == null) { return; }
        JsonNode startedAt = data.hasNonNull("startedAtMs") ? data.path("startedAtMs")
            : data.hasNonNull("startedAt") ? data.path("startedAt") : data.path("timestampMs");
        String target = "CONTEXT".equals(spanType) ? "context" : data.path("targetName").asString();
        if ("SCRIPT".equals(spanType)) { target = data.path("command").asString(data.path("title").asString()); }
        if ("MODEL".equals(spanType)) {
            target = data.path("model").asString("model") + " · Step " + data.path("stepIndex").asInt(1);
        }
        for (String field : List.of("toolName", "agentCode", "skillKey", "command", "fileName", "title", "name")) {
            if (target == null || target.isBlank()) { target = data.path(field).asString(); }
        }
        if (target == null || target.isBlank()) { target = prefix; }
        if ("COMPACTION".equals(spanType)) { target = "上下文自动压缩"; }
        if ("TODO".equals(spanType)) { target = "任务清单"; }
        if ("QUESTION".equals(spanType)) { target = "用户确认"; }
        if ("STEER".equals(spanType)) { target = "运行中补充指令"; }
        if ("MEMORY".equals(spanType)) { target = "个人记忆"; }
        target = target.substring(0, Math.min(128, target.length()));
        String spanId = data.path("spanId").asString();
        boolean validSpanId = spanId != null && !spanId.isBlank() && spanId.length() <= 64;
        String key = validSpanId ? "span:" + spanId
            : "MODEL".equals(spanType) ? "model:" + data.path("stepIndex").asInt(1) : prefix + ":" + target;
        MaExecutionTrace span = spans.get(key);
        boolean insert = span == null;
        if (insert) {
            span = new MaExecutionTrace();
            span.setSessionId(turn.session().getId());
            span.setMessageId(turn.assistant().getId());
            span.setUserId(turn.session().getUserId());
            span.setTraceId(turn.traceId());
            span.setSpanId(validSpanId ? spanId : UUID.randomUUID().toString());
            String parent = data.path("parentSpanId").asString();
            span.setParentSpanId(parent != null && parent.length() <= 64 ? parent : null);
            span.setSpanType(spanType);
            span.setTargetName(target);
            span.setStartedAtMs(Math.max(0, startedAt.asLong(System.currentTimeMillis())));
            span.setCreateTime(LocalDateTime.now());
            spans.put(key, span);
        } else if ("PLAN".equals(spanType) && "PLAN".equals(span.getSpanType())) {
            if (target != null && !target.isBlank()) {
                span.setTargetName(target);
            }
        } else if ("SCRIPT".equals(spanType) || Set.of("TOOL", "MCP", "FILE").contains(span.getSpanType())
            && Set.of("PLAN", "SKILL", "SUBAGENT", "CONTEXT", "MODEL", "MEMORY", "QUESTION", "TODO").contains(spanType)) {
            span.setSpanType(spanType);
            if (!"SCRIPT".equals(spanType) || data.hasNonNull("command") || data.hasNonNull("title") || data.hasNonNull("targetName")) {
                span.setTargetName(target);
            }
        }
        if (startedAt.isIntegralNumber()) {
            span.setStartedAtMs(Math.max(0, startedAt.asLong()));
        }
        JsonNode input = data.has("input") ? data.get("input") : data.get("arguments");
        if (input == null) { input = data.get("inputSummary"); }
        if (input != null) { span.setInputJson(input.isString() ? input.asString() : input.toString()); }
        else if (insert) { span.setInputJson(data.toString()); }

        JsonNode output = data.get("summary");
        for (String field : List.of("outputSummary", "output", "result", "textPreview")) {
            if (output == null || output.isNull()) { output = data.get(field); }
        }
        if (output != null && !output.isNull()) { span.setOutputSummary(output.isString() ? output.asString() : output.toString()); }
        else if ("script.output".equals(type) && data.path("chunk").isString()) {
            span.setOutputSummary((span.getOutputSummary() == null ? "" : span.getOutputSummary()) + data.path("chunk").asString());
        } else if (insert) { span.setOutputSummary("CONTEXT".equals(spanType) || type.endsWith("started") ? "" : data.toString()); }
        if (data.has("durationMs")) { span.setDurationMs(Math.max(0, data.path("durationMs").asLong(0))); }
        else if (insert) { span.setDurationMs(0L); }

        var meta = jsonMapper.createObjectNode();
        if (span.getMetaJson() != null) {
            jsonMapper.readTree(span.getMetaJson()).properties().forEach(entry -> meta.set(entry.getKey(), entry.getValue()));
        }
        data.properties().forEach(entry -> meta.set(entry.getKey(), entry.getValue()));
        if (data.path("meta").isObject()) {
            data.path("meta").properties().forEach(entry -> meta.set(entry.getKey(), entry.getValue()));
        }
        span.setMetaJson(meta.toString());
        String status = data.path("status").asString("");
        boolean failed = type.endsWith("error") || Set.of("FAILED", "ERROR", "CANCELLED").contains(status.toUpperCase(Locale.ROOT))
            || data.hasNonNull("exitCode") && data.path("exitCode").asInt(0) != 0;
        if (failed) { span.setStatus("FAILED"); }
        else if (type.endsWith("started") || "RUNNING".equalsIgnoreCase(status)) { span.setStatus("RUNNING"); }
        else if ("script.output".equals(type)) {
            if (span.getStatus() == null) { span.setStatus("RUNNING"); }
        } else { span.setStatus("SUCCESS"); }
        if ("COMPACTION".equals(spanType)) {
            span.setSpanType(spanType);
            span.setTargetName(target);
            span.setOutputSummary("原始约 " + data.path("originalTokens").asLong(0)
                + " tokens -> 压缩后约 " + data.path("compactedTokens").asLong(0) + " tokens");
            span.setStatus("SUCCESS");
        }
        if (insert) { traceMapper.insert(span); } else { traceMapper.updateById(span); }
    }

    /** 将本轮最后一次 context.metrics 快照合并写入已有 CONTEXT 轨迹，避免历史会话回看时上下文明细缺失。 */
    private void persistFinalContextMetrics(ActiveRun run, MaChatTurn turn, Map<String, MaExecutionTrace> spans) {
        String latestMetricsJson;
        synchronized (run.lock) {
            latestMetricsJson = run.latestMetricsJson;
        }
        if (latestMetricsJson == null || latestMetricsJson.isBlank()) {
            return;
        }
        try {
            JsonNode parsed = jsonMapper.readTree(latestMetricsJson);
            JsonNode metrics = parsed.path("data").isObject() ? parsed.path("data") : parsed;
            if (!metrics.isObject()) {
                return;
            }
            int window = metrics.path("contextWindow").asInt(0);
            if (window > 0 && (turn.assistant().getContextWindow() == null || turn.assistant().getContextWindow() <= 0)) {
                turn.assistant().setContextWindow(window);
            }
            MaExecutionTrace contextSpan = null;
            for (MaExecutionTrace candidate : spans.values()) {
                if ("CONTEXT".equals(candidate.getSpanType())) {
                    contextSpan = candidate;
                }
            }
            var enriched = jsonMapper.createObjectNode();
            metrics.properties().forEach(entry -> enriched.set(entry.getKey(), entry.getValue()));
            if (metrics.hasNonNull("usedTokens") && !metrics.hasNonNull("totalTokens")) {
                enriched.set("totalTokens", metrics.get("usedTokens"));
            }
            if (contextSpan == null) {
                persistSpan("context.metrics", enriched, turn, spans);
                return;
            }
            var meta = jsonMapper.createObjectNode();
            if (contextSpan.getMetaJson() != null && !contextSpan.getMetaJson().isBlank()) {
                jsonMapper.readTree(contextSpan.getMetaJson()).properties()
                    .forEach(entry -> meta.set(entry.getKey(), entry.getValue()));
            }
            for (String field : List.of("systemTokens", "toolsTokens", "messageTokens", "usedTokens", "totalTokens", "contextWindow", "percent")) {
                if (enriched.hasNonNull(field)) {
                    meta.set(field, enriched.get(field));
                }
            }
            contextSpan.setMetaJson(meta.toString());
            traceMapper.updateById(contextSpan);
        } catch (Exception e) {
            log.warn("合并最终上下文指标失败 sessionId={} traceId={} errorType={}",
                turn.session().getId(), turn.traceId(), e.getClass().getSimpleName());
        }
    }
}
