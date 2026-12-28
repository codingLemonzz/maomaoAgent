package org.dromara.multiagent.controller;

import cn.dev33.satoken.annotation.SaIgnore;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.multiagent.service.*;
import org.dromara.multiagent.service.MaAgentPublishService.Access;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;

@SaIgnore
@RestController
@RequiredArgsConstructor
@RequestMapping("/multiAgent/open/agents/{agentCode}")
public class MaOpenAgentController {
    private final MaAgentPublishService publications;
    private final MaOpenAgentExecutionService execution;
    private final IMaSessionFileService files;
    private final JsonMapper json;
    @Value("${multi-agent.gateway.chat-timeout-seconds:1800}")
    private long chatTimeoutSeconds = 1800L;

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<?> rejected(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(R.fail(ex.getReason()));
    }

    @ExceptionHandler({ServiceException.class, IllegalArgumentException.class})
    public ResponseEntity<?> invalid(RuntimeException ex) {
        return ResponseEntity.badRequest().body(R.fail("请求参数无效或无权访问"));
    }

    private Access authenticate(String code, String protocol, HttpServletRequest request) {
        String hop = request.getHeader("X-Ma-Hop-Count");
        return publications.authenticateOpenRequest(code, protocol, request.getHeader("Authorization"),
            request.getHeader("X-API-Key"), hop == null ? null : Integer.valueOf(hop));
    }

    @PostMapping(value = "/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public R<?> upload(@PathVariable String agentCode, @RequestParam MultipartFile file,
        @RequestParam(required = false) String sessionKey, HttpServletRequest request) {
        var session = execution.open(authenticate(agentCode, null, request), sessionKey).session();
        var item = files.uploadForExternal(session, file);
        return R.ok(Map.of("sessionKey", session.getSessionKey(), "fileId", item.getId().toString(),
            "fileName", item.getFileName(), "fileSize", item.getFileSize(), "contentType", item.getContentType()));
    }

    @GetMapping("/files/{fileId}")
    public void download(@PathVariable String agentCode, @PathVariable Long fileId,
        HttpServletRequest request, HttpServletResponse response) {
        var access = authenticate(agentCode, null, request);
        response.setHeader("Cache-Control", "no-store");
        files.downloadForExternal(fileId, access.agent(), response);
    }

    @GetMapping("/.well-known/agent.json")
    public Map<String, Object> card(@PathVariable String agentCode, HttpServletRequest request) {
        var agent = authenticate(agentCode, "AGENT_CARD", request).agent();
        String url = request.getRequestURL().toString().replace("/.well-known/agent.json", "/a2a");
        String description = Objects.toString(agent.getDescription(), "");
        return Map.of("name", agent.getAgentName(), "description", description, "url", url, "version", "1.0.0",
            "capabilities", Map.of("streaming", true), "defaultInputModes", List.of("text", "file"),
            "defaultOutputModes", List.of("text", "file"), "authentication", Map.of("schemes", List.of("Bearer")),
            "skills", List.of(Map.of("id", agentCode, "name", agent.getAgentName(), "description", description, "tags", List.of())));
    }

    @PostMapping(value = "/chat", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Object chat(@PathVariable String agentCode, @RequestBody JsonNode body, HttpServletRequest request) {
        return invoke(authenticate(agentCode, "HTTP_SSE", request), "HTTP_SSE", body, null, null,
            body.path("stream").asBoolean(false) || Objects.toString(request.getHeader("Accept"), "").contains("text/event-stream"));
    }

    @PostMapping(value = "/chat", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Object multipart(@PathVariable String agentCode,
        @RequestParam(required = false) String prompt,
        @RequestParam(required = false) String message,
        @RequestParam(required = false) String sessionKey, @RequestParam(defaultValue = "false") boolean stream,
        @RequestParam(required = false) String modelCode,
        @RequestParam(name = "files", required = false) MultipartFile[] uploads,
        @RequestParam(name = "file", required = false) MultipartFile[] singleUploads,
        HttpServletRequest request) {
        String effectivePrompt = (prompt != null && !prompt.isBlank()) ? prompt : Objects.toString(message, "");
        List<MultipartFile> merged = new ArrayList<>();
        if (uploads != null) { merged.addAll(Arrays.asList(uploads)); }
        if (singleUploads != null) { merged.addAll(Arrays.asList(singleUploads)); }
        var body = json.createObjectNode().put("prompt", effectivePrompt).put("sessionKey", sessionKey).put("modelCode", modelCode);
        return invoke(authenticate(agentCode, "HTTP_SSE", request), "HTTP_SSE", body,
            merged.isEmpty() ? null : merged.toArray(MultipartFile[]::new), null,
            stream || Objects.toString(request.getHeader("Accept"), "").contains("text/event-stream"));
    }

    @PostMapping("/{transport:a2a|mcp}")
    public Object rpc(@PathVariable String agentCode, @PathVariable String transport, @RequestBody JsonNode body,
        HttpServletRequest request) {
        boolean a2a = "a2a".equals(transport);
        String protocol = a2a ? "A2A" : "MCP";
        var access = authenticate(agentCode, protocol, request);
        JsonNode id = body.path("id").isMissingNode() ? json.nullNode() : body.path("id");
        String method = body.path("method").asString("");
        JsonNode params = body.path("params");
        if (!"2.0".equals(body.path("jsonrpc").asString("")) || method.isBlank()) {
            return Map.of("jsonrpc", "2.0", "id", id, "error", Map.of("code", -32600, "message", "无效的 JSON-RPC 请求"));
        }
        try {
            if (a2a && ("message/send".equals(method) || "message/stream".equals(method))) {
                var args = json.createObjectNode();
                var inline = args.putArray("files");
                StringJoiner text = new StringJoiner("\n");
                for (var part : params.path("message").path("parts")) {
                    if ("text".equals(part.path("kind").asString(""))) { text.add(part.path("text").asString("")); }
                    if ("file".equals(part.path("kind").asString(""))) {
                        var file = part.path("file");
                        inline.addObject().put("fileName", file.path("name").asString("file"))
                            .put("contentType", file.path("mimeType").asString(null)).put("base64", file.path("bytes").asString(""));
                    }
                }
                args.put("prompt", text.toString());
                args.put("sessionKey", params.path("metadata").path("sessionKey").asString(null));
                if (params.path("metadata").has("fileIds")) { args.set("fileIds", params.path("metadata").get("fileIds")); }
                return invoke(access, protocol, args, null, id, "message/stream".equals(method));
            }
            if (!a2a) {
                String tool = "invoke_" + access.agent().getAgentCode().replaceAll("[^a-zA-Z0-9_-]", "_");
                switch (method) {
                    case "initialize" -> {
                        return result(id, Map.of("protocolVersion", "2025-03-26", "capabilities", Map.of("tools", Map.of()),
                            "serverInfo", Map.of("name", agentCode, "version", "1.0.0")));
                    }
                    case "notifications/initialized" -> { return ResponseEntity.accepted().build(); }
                    case "ping" -> { return result(id, Map.of()); }
                    case "tools/list" -> {
                        var string = Map.of("type", "string");
                        var file = Map.of("type", "object", "required", List.of("fileName", "base64"),
                            "properties", Map.of("fileName", string, "contentType", string, "base64", string));
                        var properties = Map.of("prompt", string, "sessionKey", string,
                            "fileIds", Map.of("type", "array", "items", string), "files", Map.of("type", "array", "items", file));
                        var schema = Map.of("type", "object", "properties", properties, "required", List.of("prompt"));
                        return result(id, Map.of("tools", List.of(Map.of("name", tool, "description", access.agent().getAgentName(),
                            "inputSchema", schema))));
                    }
                    case "tools/call" -> {
                        if (!tool.equals(params.path("name").asString(""))) { throw new ServiceException("工具不存在"); }
                        return invoke(access, protocol, params.path("arguments"), null, id, false);
                    }
                }
            }
        } catch (ServiceException | IllegalArgumentException e) {
            return Map.of("jsonrpc", "2.0", "id", id, "error", Map.of("code", -32602, "message", "参数无效或未获授权"));
        }
        return Map.of("jsonrpc", "2.0", "id", id, "error", Map.of("code", -32601, "message", "方法不存在"));
    }

    private Object invoke(Access access, String protocol, JsonNode args, MultipartFile[] uploads, JsonNode rpcId, boolean stream) {
        String text = args.path("prompt").asString("");
        if (text.isBlank()) { text = args.path("message").asString(""); }
        boolean a2a = "A2A".equals(protocol);
        List<Long> ids = new ArrayList<>();
        for (var id : args.path("fileIds")) { ids.add(Long.parseLong(id.asString())); }
        int count = ids.size() + args.path("files").size() + (uploads == null ? 0 : uploads.length);
        if (count > 100 || text.length() > 200_000 || text.isBlank() && (!a2a || count == 0)
            || args.has("fileIds") && !args.path("fileIds").isArray() || args.has("files") && !args.path("files").isArray()) {
            throw new ServiceException("提示词或附件数量无效");
        }
        String prompt = text.isBlank() ? "请处理所附文件。" : text;
        var context = execution.open(access, args.path("sessionKey").asString(null));
        if (uploads != null) {
            for (var file : uploads) { ids.add(files.uploadForExternal(context.session(), file).getId()); }
        }
        for (var file : args.path("files")) {
            String encoded = file.path("base64").asString("").strip();
            int comma = encoded.startsWith("data:") ? encoded.indexOf(";base64,") : -1;
            if (comma >= 0) { encoded = encoded.substring(comma + 8).strip(); }
            int limit = (a2a ? 10 : 100) * 1024 * 1024;
            if (encoded.length() > (limit + 2) / 3 * 4) { throw new ServiceException("内联附件过大"); }
            byte[] bytes = Base64.getDecoder().decode(encoded);
            if (bytes.length > limit) { throw new ServiceException("内联附件过大"); }
            ids.add(files.uploadBytesForExternal(context.session(), file.path("fileName").asString(null),
                file.path("contentType").asString(null), bytes).getId());
        }
        String model = args.path("modelCode").asString(null);
        if (!stream) {
            var output = execution.execute(context, protocol, prompt, model, ids, (event, data) -> {});
            return switch (protocol) {
                case "A2A" -> result(rpcId, task(output));
                case "MCP" -> result(rpcId, Map.of("content", List.of(Map.of("type", "text", "text", output.get("content"))),
                    "structuredContent", output, "isError", !"DONE".equals(output.get("status"))));
                default -> R.ok(output);
            };
        }
        long emitterTimeoutMs = Math.clamp(chatTimeoutSeconds, 60L, 3600L) * 1000L;
        var emitter = new SseEmitter(emitterTimeoutMs);
        Thread worker = Thread.ofVirtual().unstarted(() -> {
            try {
                var output = execution.execute(context, protocol, prompt, model, ids, (event, data) -> {
                    try {
                        if (a2a) {
                            String key = context.session().getSessionKey();
                            var update = new LinkedHashMap<String, Object>();
                            update.put("taskId", key);
                            update.put("contextId", key);
                            if ("assistant.delta".equals(event)) {
                                update.put("kind", "artifact-update");
                                update.put("append", true);
                                update.put("artifact", Map.of("artifactId", key, "parts", List.of(Map.of("kind", "text", "text", data.get("delta")))));
                            } else {
                                update.put("kind", "status-update");
                                update.put("status", Map.of("state", "working"));
                                update.put("metadata", data);
                                update.put("final", false);
                            }
                            emitter.send(SseEmitter.event().data(result(rpcId, update), MediaType.APPLICATION_JSON));
                        } else {
                            emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
                        }
                    } catch (IOException e) { throw new UncheckedIOException(e); }
                });
                if (a2a) { emitter.send(SseEmitter.event().data(result(rpcId, task(output)), MediaType.APPLICATION_JSON)); }
                else {
                    String event = "DONE".equals(output.get("status")) ? "session.completed" : "session.error";
                    emitter.send(SseEmitter.event().name(event).data(output, MediaType.APPLICATION_JSON));
                }
                emitter.complete();
            } catch (Exception e) {
                try {
                    if (a2a) {
                        emitter.send(SseEmitter.event().data(Map.of("jsonrpc", "2.0", "id", rpcId,
                            "error", Map.of("code", -32603, "message", "执行失败")), MediaType.APPLICATION_JSON));
                    } else { emitter.send(SseEmitter.event().name("session.error").data(Map.of("status", "FAILED"))); }
                } catch (Exception ignored) { /* 客户端已断开 */ }
                emitter.complete();
            }
        });
        emitter.onTimeout(worker::interrupt);
        emitter.onError(error -> worker.interrupt());
        worker.start();
        return emitter;
    }

    private Map<String, Object> result(JsonNode id, Object value) {
        return Map.of("jsonrpc", "2.0", "id", id, "result", value);
    }

    private Map<String, Object> task(Map<String, Object> output) {
        var parts = new ArrayList<Map<String, Object>>();
        parts.add(Map.of("kind", "text", "text", output.get("content")));
        for (var item : (List<?>) output.get("artifacts")) {
            var file = (Map<?, ?>) item;
            parts.add(Map.of("kind", "file", "file", Map.of("name", file.get("fileName"), "uri", file.get("downloadUrl"))));
        }
        return Map.of("kind", "task", "id", output.get("sessionKey"), "contextId", output.get("sessionKey"),
            "status", Map.of("state", "DONE".equals(output.get("status")) ? "completed" : "failed"),
            "metadata", Map.of("sessionKey", output.get("sessionKey"), "traceId", output.get("traceId")),
            "artifacts", List.of(Map.of("artifactId", output.get("sessionKey"), "parts", parts)));
    }
}
