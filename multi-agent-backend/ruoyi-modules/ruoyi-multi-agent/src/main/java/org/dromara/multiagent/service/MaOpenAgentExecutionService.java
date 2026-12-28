package org.dromara.multiagent.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.vo.InternalUserClaims;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.MaAgentPublishService.Access;
import org.dromara.system.api.UserService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

@Slf4j
@Service
@RequiredArgsConstructor
public class MaOpenAgentExecutionService {
    private final UserService users;
    private final MaDefaultMainAgentMapper identities;
    private final ResourceAuthFilterService auth;
    private final MaSessionMapper sessions;
    private final MaSessionFileMapper fileMapper;
    private final IMaSessionFileService files;
    private final MaChatResourceService resources;
    private final MaChatHistoryService history;
    private final MaChatPersistenceService persistence;
    private final IMaUsageStatsService stats;
    private final InternalJwtService jwt;
    private final HarnessGatewayClient gateway;
    private final MaOpenExternalClient external;
    private final JsonMapper json;

    @Value("${multi-agent.control-plane.internal-base-url:${multi-agent.internal.base-url:http://127.0.0.1:8080}}")
    private String internalBaseUrl = "http://127.0.0.1:8080";
    @Value("${multi-agent.gateway.chat-timeout-seconds:1800}")
    private long chatTimeoutSeconds = 1800L;

    public record Context(Access access, MaSession session, List<Long> roles) {}

    public Context open(Access access, String key) {
        var user = users.selectById(access.userId());
        if (user == null || !"0".equals(user.getStatus())) { throw new ServiceException("执行账号不可用"); }
        var roles = identities.activeRoleIds(access.userId());
        var agent = access.agent();
        if (!auth.resolveVisibleResourceIds("AGENT", access.userId(), user.getDeptId(), roles).contains(agent.getId())) {
            throw new ServiceException("执行账号未获授权");
        }
        MaSession session;
        if (key != null && !key.isBlank()) {
            session = sessions.selectOne(new LambdaQueryWrapper<MaSession>()
                .eq(MaSession::getSessionKey, key).eq(MaSession::getUserId, access.userId())
                .eq(MaSession::getMainAgentId, agent.getId()).eq(MaSession::getGroupName, MaSession.OPEN_GROUP));
            if (session == null || !MaSession.OPEN_GROUP.equals(session.getGroupName()) || !key.equals(session.getSessionKey())) {
                throw new ServiceException("开放会话不存在或无权访问");
            }
            session.setDeptId(user.getDeptId());
        } else {
            session = new MaSession();
            session.setSessionKey(UUID.randomUUID().toString());
            session.setTitle("[开放API] " + agent.getAgentName());
            session.setGroupName(MaSession.OPEN_GROUP);
            session.setMainAgentId(agent.getId());
            session.setUserId(access.userId());
            session.setDeptId(user.getDeptId());
            session.setCreateDept(user.getDeptId());
            session.setCreateBy(access.userId());
            session.setSandboxMode("LOCAL_ISOLATED");
            session.setSandboxStatus("IDLE");
            session.setLastActiveTime(LocalDateTime.now());
            sessions.insert(session);
        }
        return new Context(access, session, roles);
    }

    public Map<String, Object> execute(Context context, String protocol, String prompt, String modelCode,
        List<Long> fileIds, BiConsumer<String, Map<String, Object>> emit) {
        var session = context.session();
        var agent = context.access().agent();
        String trace = UUID.randomUUID().toString();
        var claims = new InternalUserClaims(session.getUserId(), session.getDeptId(), context.roles(), session.getSessionKey(), trace);
        String base = internalBaseUrl.replaceAll("/+$", "");
        var inputs = files.prepareInputFiles(session, fileIds, base);
        var request = new LinkedHashMap<String, Object>();
        MaModel model = null;
        if ("CONFIG".equals(agent.getAgentType())) {
            request.putAll(resources.buildForAgent(agent, claims.userId(), claims.deptId(), claims.roleIds()));
            @SuppressWarnings("unchecked")
            var main = (Map<String, Object>) request.get("mainAgent");
            model = auth.resolveAuthorizedModel(modelCode, agent.getModelName(), claims.userId(), claims.deptId(), claims.roleIds());
            MaChatResourceService.applyModel(main, model);
            request.put("inputFiles", inputs);
            request.put("restoreFiles", files.prepareWorkspaceRestoreFiles(session, fileIds, base));
            request.put("outputUploadCallback", base + "/multiAgent/internal/file/output");
            request.put("filePresignCallback", base + "/multiAgent/internal/file/presign");
            request.put("sessionId", claims.sessionId());
            request.put("traceId", trace);
            request.put("prompt", prompt);
            request.put("executionMode", "WORKSPACE_WRITE");
            request.put("memoryEnabled", false);
            Map<String, Object> user = new LinkedHashMap<>();
            user.put("userId", claims.userId().toString());
            user.put("deptId", Objects.toString(claims.deptId(), null));
            user.put("roleIds", claims.roleIds().stream().map(String::valueOf).toList());
            request.put("userContext", user);
            var past = history.loadHistory(session);
            if (past.compactedSummary() != null) { request.put("compactedSummary", past.compactedSummary()); }
            request.put("history", past.history());
        } else if (!"EXTERNAL".equals(agent.getAgentType())) {
            throw new ServiceException("不支持该 Agent 类型");
        }
        var turn = persistence.startTurn(session, prompt, trace, "OPEN_" + protocol);
        var answer = turn.assistant();
        var text = new StringBuilder();
        var breakdown = new AtomicReference<JsonNode>();
        var artifacts = new ArrayList<Map<String, Object>>();
        long begin = System.nanoTime();
        try {
            BiConsumer<String, JsonNode> consume = (type, data) -> {
                if (!"RUNNING".equals(answer.getStatus())) { return; }
                switch (type) {
                    case "plan.step" -> emit.accept(type, Map.of("title", data.path("title").asString(data.path("stage").asString("执行中"))));
                    case "assistant.delta" -> {
                        String delta = data.path("delta").asString(data.path("text").asString(data.path("content").asString("")));
                        if (text.length() + delta.length() > 8 * 1024 * 1024) { throw new ServiceException("回答过长"); }
                        text.append(delta);
                        emit.accept(type, Map.of("delta", delta));
                    }
                    case "file.output" -> {
                        // 仅暴露本轮已通过内部上传回调落库的产物。
                        long id = data.path("fileId").asLong(0);
                        var file = id > 0 ? fileMapper.selectById(id) : null;
                        if (file != null && session.getId().equals(file.getSessionId()) && answer.getId().equals(file.getMessageId())
                            && "OUTPUT".equals(file.getDirection()) && session.getUserId().equals(file.getUserId())) {
                            Map<String, Object> artifact = Map.of("fileId", Long.toString(id), "fileName", file.getFileName(),
                                "downloadUrl", "/multiAgent/open/agents/" + agent.getAgentCode() + "/files/" + id);
                            artifacts.add(artifact);
                            emit.accept(type, artifact);
                        }
                    }
                    case "session.error", "error" -> throw new ServiceException("执行失败");
                    case "session.completed" -> {
                        var usage = data.path("usage").isObject() ? data.path("usage") : data;
                        answer.setPromptTokens(usage.path("promptTokens").asInt(usage.path("prompt_tokens").asInt(0)));
                        answer.setCompletionTokens(usage.path("completionTokens").asInt(usage.path("completion_tokens").asInt(0)));
                        answer.setCacheReadTokens(data.path("cacheReadTokens").asInt(0));
                        answer.setStepCount(data.path("stepCount").asInt(0));
                        breakdown.set(data.path("usageBreakdown"));
                        if (Set.of("FAILED", "ERROR", "CANCELLED", "CANCELED", "REJECTED")
                            .contains(data.path("status").asString("").toUpperCase(Locale.ROOT))) {
                            throw new ServiceException("执行失败");
                        }
                        if (text.isEmpty()) { text.append(data.path("content").asString("")); }
                        answer.setStatus("DONE");
                    }
                    default -> { }
                }
            };
            if ("CONFIG".equals(agent.getAgentType())) {
                long effectiveJwtTtl = Math.clamp(Math.max(jwt.getTtlSeconds(), chatTimeoutSeconds + 180L), 60L, 7200L);
                gateway.stream(claims.sessionId(), jwt.sign(claims, effectiveJwtTtl), request, event -> {
                    JsonNode envelope = json.readTree(event.data());
                    String type = "message".equals(event.event()) ? envelope.path("type").asString("") : event.event();
                    consume.accept(type, envelope.path("data").isObject() ? envelope.path("data") : envelope);
                });
            } else {
                StringBuilder input = new StringBuilder(prompt);
                for (var item : inputs) { input.append("\n已保存附件：").append(item.get("fileName")); }
                external.invoke(context.access(), claims, input.toString(), consume);
            }
            if (!"DONE".equals(answer.getStatus())) { throw new ServiceException("未收到执行终态"); }
        } catch (Exception e) {
            if (e instanceof InterruptedException) { Thread.currentThread().interrupt(); }
            log.warn("开放调用失败 traceId={} errorType={}", trace, e.getClass().getSimpleName());
            answer.setStatus("FAILED");
            answer.setErrorMsg("执行失败");
        } finally {
            answer.setContent(text.toString());
            answer.setCostMs((System.nanoTime() - begin) / 1_000_000);
            persistence.finish(turn);
            stats.recordTurnUsage(turn, model, session.getDeptId(), breakdown.get());
        }
        return Map.of("agentCode", agent.getAgentCode(), "sessionKey", session.getSessionKey(), "traceId", trace,
            "status", answer.getStatus(), "content", answer.getContent(), "artifacts", artifacts,
            "usage", Map.of("promptTokens", Objects.requireNonNullElse(answer.getPromptTokens(), 0),
                "completionTokens", Objects.requireNonNullElse(answer.getCompletionTokens(), 0)));
    }
}
