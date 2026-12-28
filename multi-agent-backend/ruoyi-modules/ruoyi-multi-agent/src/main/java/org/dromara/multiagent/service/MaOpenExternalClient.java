package org.dromara.multiagent.service;

import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.multiagent.domain.vo.InternalUserClaims;
import org.dromara.multiagent.service.MaAgentPublishService.Access;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

/** 只向已注册的下游地址发送该 Agent 自身的凭证，禁用重定向。 */
@Component
@RequiredArgsConstructor
public class MaOpenExternalClient {
    private final JsonMapper json;
    private final InternalJwtService jwt;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NEVER).build();

    public void invoke(Access access, InternalUserClaims claims, String prompt, BiConsumer<String, JsonNode> emit)
        throws IOException, InterruptedException {
        var agent = access.agent();
        var request = HttpRequest.newBuilder(URI.create(agent.getEndpointUrl())).timeout(Duration.ofMinutes(30))
            .header("Accept", "application/json, text/event-stream").header("Content-Type", "application/json");
        if ("BEARER".equals(agent.getAuthType())) {
            request.header("Authorization", "Bearer " + agent.getAuthSecretEnc());
        } else if ("API_KEY".equals(agent.getAuthType())) {
            String header = agent.getAuthHeader();
            request.header(header == null || header.isBlank() ? "X-API-Key" : header, agent.getAuthSecretEnc());
        }
        if ("1".equals(agent.getPassUserJwt()) || "INTERNAL_JWT".equals(agent.getAuthType())) {
            request.setHeader("X-Internal-User-Token", jwt.sign(claims));
        }
        request.setHeader("X-Ma-Hop-Count", Integer.toString(access.hop() + 1));
        String trace = claims.traceId();
        switch (agent.getProtocol()) {
            case "HTTP_SSE" -> {
                var body = Map.of("prompt", prompt, "sessionId", claims.sessionId(), "traceId", trace, "stream", true);
                post(request, body, (event, node) -> {
                    if (node.has("code") && node.path("code").asInt() != 200) { throw new ServiceException("下游调用失败"); }
                    JsonNode data = node.path("data").isObject() ? node.path("data") : node;
                    String type = "message".equals(event) ? node.path("type").asString(node.path("event").asString("")) : event;
                    if (type.isEmpty()) {
                        type = data.has("delta") ? "assistant.delta" : data.has("content") ? "session.completed" : "plan.step";
                    }
                    emit.accept(type, data);
                });
            }
            case "A2A" -> {
                var message = Map.of("kind", "message", "role", "user", "messageId", trace,
                    "parts", List.of(Map.of("kind", "text", "text", prompt)));
                var params = Map.of("message", message, "metadata", Map.of("sessionId", claims.sessionId(), "traceId", trace));
                post(request, Map.of("jsonrpc", "2.0", "id", trace, "method", "message/stream", "params", params), (event, node) -> {
                    JsonNode result = node.path("result");
                    String state = result.path("status").path("state").asString("");
                    if (Set.of("failed", "canceled", "rejected").contains(state)) { throw new ServiceException("下游执行失败"); }
                    if ("working".equals(state)) {
                        emit.accept("plan.step", result.path("status"));
                    }
                    for (var part : result.path("artifact").path("parts")) {
                        if (part.has("text")) { emit.accept("assistant.delta", part); }
                    }
                    StringBuilder content = new StringBuilder();
                    for (var part : result.path("parts")) { content.append(part.path("text").asString("")); }
                    for (var artifact : result.path("artifacts")) {
                        for (var part : artifact.path("parts")) { content.append(part.path("text").asString("")); }
                    }
                    if ("completed".equals(state) || result.path("final").asBoolean(false) || result.has("parts")) {
                        if (content.isEmpty()) {
                            for (var part : result.path("status").path("message").path("parts")) {
                                content.append(part.path("text").asString(""));
                            }
                        }
                        emit.accept("session.completed", json.createObjectNode().put("content", content.toString()));
                    }
                });
            }
            case "MCP" -> {
                var initialize = Map.of("protocolVersion", "2025-03-26", "capabilities", Map.of(),
                    "clientInfo", Map.of("name", "multi-agent", "version", "1.0.0"));
                post(request, Map.of("jsonrpc", "2.0", "method", "initialize", "id", 1, "params", initialize), (e, n) -> {
                    if (!n.has("result")) { throw new ServiceException("MCP 初始化失败"); }
                });
                post(request, Map.of("jsonrpc", "2.0", "method", "notifications/initialized"), (e, n) -> {});
                var tool = new AtomicReference<String>();
                post(request, Map.of("jsonrpc", "2.0", "method", "tools/list", "id", 2, "params", Map.of()), (e, n) -> {
                    if (n.has("result")) { tool.set(n.path("result").path("tools").path(0).path("name").asString(null)); }
                });
                if (tool.get() == null) { throw new ServiceException("MCP 未提供工具"); }
                var params = Map.of("name", tool.get(), "arguments", Map.of("prompt", prompt));
                post(request, Map.of("jsonrpc", "2.0", "id", trace, "method", "tools/call", "params", params), (e, n) -> {
                    if ("notifications/progress".equals(n.path("method").asString(""))) {
                        emit.accept("plan.step", n.path("params"));
                        return;
                    }
                    var result = n.path("result");
                    if (result.path("isError").asBoolean(false)) { throw new ServiceException("MCP 调用失败"); }
                    for (var item : result.path("content")) {
                        if (item.has("text")) { emit.accept("assistant.delta", item); }
                    }
                    if (n.has("result")) { emit.accept("session.completed", result.path("structuredContent")); }
                });
            }
            default -> throw new ServiceException("下游协议无效");
        }
    }

    private void post(HttpRequest.Builder builder, Map<String, ?> body, BiConsumer<String, JsonNode> consume)
        throws IOException, InterruptedException {
        var request = builder.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var input = response.body()) {
            if (response.statusCode() / 100 != 2) { throw new ServiceException("下游请求失败"); }
            response.headers().firstValue("Mcp-Session-Id").ifPresent(id -> builder.setHeader("Mcp-Session-Id", id));
            if ("notifications/initialized".equals(body.get("method"))) { return; }
            BiConsumer<String, JsonNode> checked = (event, node) -> {
                if (node.has("error")) { throw new ServiceException("下游调用异常"); }
                consume.accept(event, node);
            };
            if (response.headers().firstValue("Content-Type").orElse("").startsWith("text/event-stream")) {
                HarnessGatewayClient.parseSse(new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8)), frame -> {
                    if ("[DONE]".equals(frame.data())) {
                        checked.accept("session.completed", json.createObjectNode());
                    } else {
                        checked.accept(frame.event(), json.readTree(frame.data()));
                    }
                });
            } else {
                byte[] bytes = input.readNBytes(8 * 1024 * 1024 + 1);
                if (bytes.length > 8 * 1024 * 1024) { throw new ServiceException("下游响应过大"); }
                checked.accept("message", json.readTree(bytes));
            }
        }
    }
}
