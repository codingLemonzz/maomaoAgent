package org.dromara.multiagent.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.multiagent.domain.MaAgent;
import org.dromara.multiagent.domain.MaMcpServer;
import org.dromara.multiagent.domain.bo.MaAgentDiscoverBo;
import org.dromara.multiagent.domain.vo.InternalUserClaims;
import org.dromara.multiagent.domain.vo.MaAgentDiscoverVo;
import org.dromara.multiagent.mapper.MaAgentMapper;
import org.dromara.multiagent.mapper.MaMcpServerMapper;
import org.dromara.system.api.model.LoginUser;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.StringReader;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

/** 外部服务发现及健康探测；不跟随重定向，防止鉴权头泄漏至跳转目标。 */
@RequiredArgsConstructor
@Service
public class MaExternalDiscoveryService {
    private final MaAgentMapper agentMapper;
    private final MaMcpServerMapper mcpMapper;
    private final InternalJwtService jwtService;
    private final JsonMapper jsonMapper;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NEVER).build();

    /** 按配置协议探测外部服务，网络失败返回 DOWN，不回显密钥或原始错误。 */
    public MaAgentDiscoverVo discover(MaAgentDiscoverBo bo) {
        URI endpoint = validateEndpoint(bo.getEndpointUrl());
        if (bo.getProtocol() == null || !Set.of("A2A", "MCP", "HTTP_SSE").contains(bo.getProtocol())) {
            throw new ServiceException("不支持的发现协议");
        }
        Map<String, String> headers = authHeaders(bo);
        MaAgentDiscoverVo result = new MaAgentDiscoverVo();
        result.setLastCheckTime(LocalDateTime.now());
        result.setHealthStatus("DOWN");
        try {
            String base = endpoint.getScheme() + "://" + endpoint.getRawAuthority() + endpoint.getRawPath().replaceAll("/+$", "");
            String query = endpoint.getRawQuery() == null ? "" : "?" + endpoint.getRawQuery();
            switch (bo.getProtocol()) {
                case "A2A" -> {
                    JsonNode card = null;
                    for (String path : List.of("/.well-known/agent.json", "/agent.json")) {
                        HttpResponse<String> response = send(URI.create(base + path + query), headers, null, "GET");
                        if (response.statusCode() == 404) { continue; }
                        card = parseResponse(response, null);
                        break;
                    }
                    if (card == null || !card.isObject() || !card.path("name").isString()
                        || card.path("name").asString().isBlank()) {
                        throw new ServiceException("Agent Card 无效");
                    }
                    result.setAgentName(card.path("name").asString());
                    result.setDescription(card.path("description").asString(""));
                    result.setAgentCardJson(card.toString());
                }
                case "MCP" -> {
                    Map<String, Object> initialize = Map.of("jsonrpc", "2.0", "id", "discover-init", "method", "initialize",
                        "params", Map.of("protocolVersion", "2024-11-05", "capabilities", Map.of(),
                            "clientInfo", Map.of("name", "ruoyi-multi-agent", "version", "1.0.0")));
                    HttpResponse<String> response = send(endpoint, headers, initialize, "POST");
                    JsonNode initialized = parseResponse(response, "discover-init");
                    Map<String, String> sessionHeaders = new LinkedHashMap<>(headers);
                    response.headers().firstValue("Mcp-Session-Id").ifPresent(value -> sessionHeaders.put("Mcp-Session-Id", value));
                    String protocol = initialized.path("protocolVersion").asString("2024-11-05");
                    sessionHeaders.put("MCP-Protocol-Version", protocol);
                    HttpResponse<String> notification = send(endpoint, sessionHeaders,
                        Map.of("jsonrpc", "2.0", "method", "notifications/initialized"), "POST");
                    if (notification.statusCode() < 200 || notification.statusCode() >= 300) {
                        throw new ServiceException("MCP 初始化通知失败");
                    }
                    List<JsonNode> tools = new ArrayList<>();
                    Set<String> cursors = new HashSet<>();
                    String cursor = null;
                    do {
                        Map<String, Object> params = cursor == null ? Map.of() : Map.of("cursor", cursor);
                        JsonNode listed = parseResponse(send(endpoint, sessionHeaders,
                            Map.of("jsonrpc", "2.0", "id", "discover-tools", "method", "tools/list", "params", params), "POST"), "discover-tools");
                        if (!listed.path("tools").isArray()) { throw new ServiceException("MCP 工具清单无效"); }
                        listed.path("tools").forEach(tools::add);
                        cursor = listed.path("nextCursor").asString();
                        if (tools.size() > 1000 || cursor != null && !cursors.add(cursor)) {
                            throw new ServiceException("MCP 工具清单过大或分页循环");
                        }
                    } while (cursor != null && !cursor.isBlank());
                    result.setTools(jsonMapper.valueToTree(tools));
                    result.setAgentName(initialized.path("serverInfo").path("name").asString("MCP Agent"));
                    result.setDescription("MCP 工具：" + String.join("、", tools.stream()
                        .map(tool -> tool.path("name").asString("")).filter(name -> !name.isBlank()).toList()));
                }
                case "HTTP_SSE" -> {
                    HttpResponse<String> response = send(URI.create(base + "/health" + query), headers, null, "GET");
                    if (response.statusCode() < 200 || response.statusCode() >= 300) {
                        response = send(endpoint, headers, null, "HEAD");
                        if (response.statusCode() == 405 || response.statusCode() == 501) {
                            response = send(endpoint, headers, null, "GET");
                        }
                    }
                    if (response.statusCode() < 200 || response.statusCode() >= 300) {
                        throw new ServiceException("HTTP 服务不可用");
                    }
                    result.setAgentName(endpoint.getHost());
                    result.setDescription("HTTP-SSE 外部 Agent");
                }
                default -> throw new IllegalStateException();
            }
            result.setReachable(true);
            result.setHealthStatus("UP");
            if (result.getAgentName() != null && result.getAgentName().length() > 100) {
                result.setAgentName(result.getAgentName().substring(0, 100));
            }
            if (result.getDescription() != null && result.getDescription().length() > 1000) {
                result.setDescription(result.getDescription().substring(0, 1000));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
            // 返回稳定的探测结果；远端错误正文可能包含认证信息，不对外回显。
        }
        return result;
    }

    /** 探测已注册外部 Agent 并持久化健康状态。 */
    public MaAgentDiscoverVo probeAgent(Long id) {
        MaAgent agent = agentMapper.selectById(id);
        if (agent == null || !"EXTERNAL".equals(agent.getAgentType())) {
            throw new ServiceException("外部 Agent 不存在");
        }
        MaAgentDiscoverBo bo = new MaAgentDiscoverBo();
        bo.setProtocol(agent.getProtocol()); bo.setEndpointUrl(agent.getEndpointUrl());
        bo.setAuthType(agent.getAuthType()); bo.setAuthHeader(agent.getAuthHeader()); bo.setAuthSecret(agent.getAuthSecretEnc());
        MaAgentDiscoverVo result;
        try { result = discover(bo); }
        catch (ServiceException e) {
            result = new MaAgentDiscoverVo(); result.setHealthStatus("DOWN"); result.setLastCheckTime(LocalDateTime.now());
        }
        agentMapper.update(null, new LambdaUpdateWrapper<MaAgent>().eq(MaAgent::getId, id)
            .set(MaAgent::getHealthStatus, result.getHealthStatus()).set(MaAgent::getLastCheckTime, result.getLastCheckTime())
            .set(MaAgent::getUpdateBy, LoginHelper.getUserId()).set(MaAgent::getUpdateTime, LocalDateTime.now()));
        return result;
    }

    /** 发现注册 MCP 的工具并刷新缓存，失败时保留上次可用清单。 */
    public MaAgentDiscoverVo discoverMcp(Long id) {
        MaMcpServer mcp = mcpMapper.selectById(id);
        if (mcp == null) { throw new ServiceException("MCP 服务不存在"); }
        MaAgentDiscoverBo bo = new MaAgentDiscoverBo();
        bo.setProtocol("MCP"); bo.setEndpointUrl(mcp.getEndpointUrl()); bo.setAuthType(mcp.getAuthType());
        bo.setAuthHeader(mcp.getAuthHeader()); bo.setAuthSecret(mcp.getAuthSecretEnc());
        MaAgentDiscoverVo result;
        try { result = discover(bo); }
        catch (ServiceException e) {
            result = new MaAgentDiscoverVo(); result.setHealthStatus("DOWN"); result.setLastCheckTime(LocalDateTime.now());
        }
        LambdaUpdateWrapper<MaMcpServer> update = new LambdaUpdateWrapper<MaMcpServer>().eq(MaMcpServer::getId, id)
            .set(MaMcpServer::getHealthStatus, result.getHealthStatus()).set(MaMcpServer::getLastCheckTime, result.getLastCheckTime())
            .set(MaMcpServer::getUpdateBy, LoginHelper.getUserId()).set(MaMcpServer::getUpdateTime, LocalDateTime.now());
        if (result.isReachable()) { update.set(MaMcpServer::getToolsCacheJson, result.getTools().toString()); }
        mcpMapper.update(null, update);
        return result;
    }

    private URI validateEndpoint(String address) {
        try {
            URI uri = URI.create(address);
            if (!Set.of("http", "https").contains(uri.getScheme()) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getFragment() != null) {
                throw new IllegalArgumentException();
            }
            return uri;
        } catch (RuntimeException e) { throw new ServiceException("必须配置有效的 HTTP(S) 服务地址，不能包含凭据或片段"); }
    }

    private Map<String, String> authHeaders(MaAgentDiscoverBo bo) {
        Map<String, String> headers = new LinkedHashMap<>();
        String type = bo.getAuthType() == null ? "NONE" : bo.getAuthType();
        switch (type) {
            case "NONE" -> { }
            case "BEARER", "API_KEY" -> {
                if (bo.getAuthSecret() == null || bo.getAuthSecret().isBlank() || bo.getAuthSecret().matches("(?s).*[\\r\\n].*")) {
                    throw new ServiceException("请配置有效的发现鉴权密钥");
                }
                String header = "BEARER".equals(type) ? "Authorization"
                    : bo.getAuthHeader() == null || bo.getAuthHeader().isBlank() ? "X-API-Key" : bo.getAuthHeader();
                if (!header.matches("[A-Za-z0-9-]+") || Set.of("host", "content-length", "connection").contains(header.toLowerCase(Locale.ROOT))) {
                    throw new ServiceException("鉴权请求头名称非法");
                }
                headers.put(header, "BEARER".equals(type) ? "Bearer " + bo.getAuthSecret() : bo.getAuthSecret());
            }
            case "INTERNAL_JWT" -> {
                LoginUser user = LoginHelper.getLoginUser();
                if (user == null || LoginHelper.getUserId() == null) { throw new ServiceException("请先登录"); }
                headers.put("X-Internal-User-Token", jwtService.sign(new InternalUserClaims(LoginHelper.getUserId(), user.getDeptId(),
                    user.getRoles() == null ? List.of() : user.getRoles().stream().map(r -> r.getRoleId()).toList(),
                    "discovery", UUID.randomUUID().toString())));
            }
            default -> throw new ServiceException("不支持的鉴权方式");
        }
        return headers;
    }

    private HttpResponse<String> send(URI endpoint, Map<String, String> headers, Object body, String method)
        throws java.io.IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(10))
            .header("Accept", "application/json, text/event-stream");
        headers.forEach(request::header);
        if (body == null) { request.method(method, HttpRequest.BodyPublishers.noBody()); }
        else { request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(jsonMapper.writeValueAsString(body))); }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private JsonNode parseResponse(HttpResponse<String> response, String expectedId) throws java.io.IOException {
        if (response.statusCode() < 200 || response.statusCode() >= 300 || response.body().length() > 4 * 1024 * 1024) {
            throw new ServiceException("远端发现请求失败");
        }
        JsonNode result;
        if (response.headers().firstValue("Content-Type").orElse("").toLowerCase(Locale.ROOT).contains("text/event-stream")) {
            List<JsonNode> frames = new ArrayList<>();
            HarnessGatewayClient.parseSse(new BufferedReader(new StringReader(response.body())), event -> {
                JsonNode frame = jsonMapper.readTree(event.data());
                if (expectedId != null && expectedId.equals(frame.path("id").asString())) { frames.add(frame); }
            });
            if (frames.isEmpty()) { throw new ServiceException("MCP 响应缺失"); }
            result = frames.getLast();
        } else { result = jsonMapper.readTree(response.body()); }
        if (expectedId == null) { return result; }
        if (!expectedId.equals(result.path("id").asString()) || result.has("error") || !result.path("result").isObject()) {
            throw new ServiceException("MCP JSON-RPC 响应无效");
        }
        return result.path("result");
    }
}
