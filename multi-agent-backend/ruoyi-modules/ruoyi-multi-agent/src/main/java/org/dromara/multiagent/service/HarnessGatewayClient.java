package org.dromara.multiagent.service;

import org.dromara.common.core.exception.ServiceException;
import org.dromara.multiagent.domain.vo.GatewaySseEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.*;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** Java 21 HTTP/SSE 网关客户端，不跟随重定向，防止内部令牌被转发至其他地址。 */
@Component
public class HarnessGatewayClient {
    private final String baseUrl;
    private final JsonMapper jsonMapper;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NEVER).build();
    private final Map<String, InputStream> activeStreams = new ConcurrentHashMap<>();

    public HarnessGatewayClient(@Value("${multi-agent.gateway.base-url:http://127.0.0.1:8787}") String baseUrl,
                                JsonMapper jsonMapper) {
        URI uri = URI.create(baseUrl);
        if (!java.util.Set.of("http", "https").contains(uri.getScheme()) || uri.getHost() == null
            || uri.getRawUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
            throw new IllegalArgumentException("网关地址必须是 HTTP(S) 服务地址");
        }
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.jsonMapper = jsonMapper;
    }

    /** 阻塞消费一轮 SSE；调用方应运行在虚拟线程，取消通过中断及关闭输入流生效。 */
    public void stream(String sessionKey, String token, Object body, Consumer<GatewaySseEvent> consumer)
        throws IOException, InterruptedException {
        // 长任务由 MaChatService 的 SSE 超时和取消控制，避免请求超时先于本轮任务截断连接。
        HttpRequest request = HttpRequest.newBuilder(endpoint(sessionKey, "/chat"))
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream").header("X-Internal-User-Token", token)
            .POST(HttpRequest.BodyPublishers.ofString(jsonMapper.writeValueAsString(body), StandardCharsets.UTF_8)).build();
        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream input = response.body()) {
            String contentType = response.headers().firstValue("Content-Type").orElse("");
            if (response.statusCode() != 200 || !contentType.toLowerCase(java.util.Locale.ROOT).startsWith("text/event-stream")) {
                throw new ServiceException("网关 SSE 请求失败，HTTP " + response.statusCode());
            }
            activeStreams.put(sessionKey, input);
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
                parseSse(reader, consumer);
            } finally {
                activeStreams.remove(sessionKey, input);
            }
        }
    }

    /** 通知网关取消；成功后关闭本地流，确保阻塞读取退出。 */
    public void cancel(String sessionKey, String token) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(endpoint(sessionKey, "/cancel"))
            .timeout(Duration.ofSeconds(15)).header("X-Internal-User-Token", token)
            .POST(HttpRequest.BodyPublishers.noBody()).build();
        HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new ServiceException("网关取消失败，HTTP " + response.statusCode());
        }
        InputStream input = activeStreams.get(sessionKey);
        if (input != null) {
            input.close();
        }
    }

    /** 提交 ask_user_question 用户回答，唤醒暂停中的网关执行流。 */
    public tools.jackson.databind.JsonNode answerQuestion(String sessionKey, String token, Object body) {
        return postSessionJson(sessionKey, "/answer", token, body, 15, "提交用户回答");
    }

    /** 向运行中的会话注入插话补充指令（Steer）。 */
    public tools.jackson.databind.JsonNode steer(String sessionKey, String token, String prompt) {
        return postSessionJson(sessionKey, "/steer", token, Map.of("prompt", prompt), 15, "运行中插话引导");
    }

    /** 手动触发空闲会话上下文压缩（/compact）。 */
    public tools.jackson.databind.JsonNode compact(String sessionKey, String token, Object body) {
        return postSessionJson(sessionKey, "/compact", token, body, 180, "手动压缩上下文");
    }

    /** 轮次结束后请求长期记忆抽取，调用方在独立虚拟线程中安全降级。 */
    public tools.jackson.databind.JsonNode extractMemory(String sessionKey, String token, Object body) {
        return postSessionJson(sessionKey, "/extract-memory", token, body, 180, "个人记忆抽取");
    }

    private tools.jackson.databind.JsonNode postSessionJson(String sessionKey, String action, String token,
                                                            Object body, int timeoutSeconds, String label) {
        HttpRequest request = HttpRequest.newBuilder(endpoint(sessionKey, action))
            .timeout(Duration.ofSeconds(timeoutSeconds))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("X-Internal-User-Token", token)
            .POST(HttpRequest.BodyPublishers.ofString(jsonMapper.writeValueAsString(body), StandardCharsets.UTF_8))
            .build();
        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                String detail = "";
                try {
                    tools.jackson.databind.JsonNode err = jsonMapper.readTree(response.body());
                    detail = err.path("error").asString("");
                } catch (Exception ignored) { }
                throw new ServiceException(detail.isBlank() ? label + "失败，HTTP " + response.statusCode() : label + "失败：" + detail);
            }
            return jsonMapper.readTree(response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ServiceException(label + "请求已中断", e);
        } catch (IOException | tools.jackson.core.JacksonException e) {
            throw new ServiceException(label + "网关不可用或返回无效数据", e);
        }
    }

    /** 沙箱 Python 管理代理，固定路径与超时，并拒绝转发重定向。 */
    public tools.jackson.databind.JsonNode pythonAdmin(String action, String token, Object body) {
        int timeout = switch (action) {
            case "packages" -> 30;
            case "install" -> 330;
            case "uninstall" -> 150;
            default -> throw new ServiceException("不支持的 Python 管理操作");
        };
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + "/internal/runtime/python/" + action))
            .timeout(Duration.ofSeconds(timeout)).header("X-Internal-User-Token", token).header("Accept", "application/json");
        if ("packages".equals(action)) { builder.GET(); }
        else { builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(
            jsonMapper.writeValueAsString(body), StandardCharsets.UTF_8)); }
        try {
            HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new ServiceException("Python 依赖管理请求失败，HTTP " + response.statusCode());
            }
            return jsonMapper.readTree(response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ServiceException("Python 依赖管理请求已中断", e);
        } catch (IOException | tools.jackson.core.JacksonException e) {
            throw new ServiceException("Python 依赖管理网关不可用或返回无效数据", e);
        }
    }

    /** 解析标准 SSE：忽略注释和未知字段，合并 data，空帧不触发事件。 */
    public static void parseSse(BufferedReader reader, Consumer<GatewaySseEvent> consumer) throws IOException {
        String id = null;
        String event = "message";
        StringBuilder data = new StringBuilder();
        boolean hasData = false;
        String line;
        boolean firstLine = true;
        while ((line = reader.readLine()) != null) {
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException("网关流已取消");
            }
            if (firstLine && line.startsWith("\uFEFF")) {
                line = line.substring(1);
            }
            firstLine = false;
            if (line.isEmpty()) {
                if (hasData) {
                    consumer.accept(new GatewaySseEvent(id, event, data.toString()));
                }
                event = "message";
                data.setLength(0);
                hasData = false;
                continue;
            }
            if (line.startsWith(":")) {
                continue;
            }
            int colon = line.indexOf(':');
            String field = colon < 0 ? line : line.substring(0, colon);
            String value = colon < 0 ? "" : line.substring(colon + 1);
            if (value.startsWith(" ")) {
                value = value.substring(1);
            }
            switch (field) {
                case "id" -> { if (value.indexOf('\0') < 0) { id = value; } }
                case "event" -> event = value.isEmpty() ? "message" : value;
                case "data" -> {
                    if (hasData) { data.append('\n'); }
                    data.append(value);
                    hasData = true;
                    if (data.length() > 4 * 1024 * 1024) {
                        throw new IOException("网关 SSE 帧过大");
                    }
                }
                default -> { }
            }
        }
        // 未以空行完成的帧按 SSE 协议丢弃，避免将截断帧当成完整结果。
    }

    private URI endpoint(String sessionKey, String action) {
        if (sessionKey == null || sessionKey.isBlank()) {
            throw new ServiceException("网关会话标识不能为空");
        }
        return URI.create(baseUrl + "/internal/v1/sessions/"
            + URLEncoder.encode(sessionKey, StandardCharsets.UTF_8).replace("+", "%20") + action);
    }
}
