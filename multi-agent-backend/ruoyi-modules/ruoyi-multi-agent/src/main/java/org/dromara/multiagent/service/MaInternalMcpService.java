package org.dromara.multiagent.service;

import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.multiagent.domain.MaAgent;
import org.dromara.multiagent.domain.MaSession;
import org.dromara.multiagent.domain.vo.InternalUserClaims;
import org.dromara.multiagent.mapper.MaAgentMapper;
import org.dromara.multiagent.mapper.MaSessionMapper;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;

/** 企业 MCP 演示工具，所有数据查询固定使用已验签的员工身份。 */
@RequiredArgsConstructor
@Service
public class MaInternalMcpService {
    private final MaSessionMapper sessionMapper;
    private final MaAgentMapper agentMapper;
    private final ResourceAuthFilterService authFilterService;
    private final JsonMapper jsonMapper;

    /** 处理 MCP JSON-RPC 请求；仅列出本人会话与授权 Agent，无身份覆盖参数。 */
    public Map<String, Object> execute(JsonNode request, InternalUserClaims claims) {
        Object id = request.path("id").isMissingNode() ? null : request.get("id");
        if (!request.isObject() || !"2.0".equals(request.path("jsonrpc").asString()) || !request.path("method").isString()) {
            return error(id, -32600, "Invalid Request");
        }
        String method = request.path("method").asString();
        Map<String, Object> result;
        switch (method) {
            case "initialize" -> result = Map.of("protocolVersion", "2024-11-05", "capabilities", Map.of("tools", Map.of("listChanged", false)),
                "serverInfo", Map.of("name", "ruoyi-enterprise-mcp", "version", "1.0.0"));
            case "notifications/initialized" -> { return Map.of(); }
            case "tools/list" -> {
                List<Map<String, Object>> tools = new ArrayList<>();
                for (String name : List.of("list_my_sessions", "list_my_authorized_agents")) {
                    tools.add(Map.of("name", name, "description", "list_my_sessions".equals(name) ? "列出当前员工最近 100 条本人会话" : "列出当前员工获授权的 Agent",
                        "inputSchema", Map.of("type", "object", "properties", Map.of(), "additionalProperties", false)));
                }
                result = Map.of("tools", tools);
            }
            case "tools/call" -> {
                JsonNode params = request.path("params");
                String name = params.path("name").asString();
                JsonNode arguments = params.path("arguments");
                if (arguments.isObject() && !arguments.isEmpty() || !arguments.isObject() && !arguments.isMissingNode()) {
                    return error(id, -32602, "These tools accept no identity or query arguments");
                }
                List<Map<String, Object>> rows = new ArrayList<>();
                if ("list_my_sessions".equals(name)) {
                    for (MaSession session : sessionMapper.selectList(QueryBuilder.lambda(MaSession.class)
                        .eq(MaSession::getUserId, claims.userId()).orderByDesc(MaSession::getLastActiveTime).last("LIMIT 100").build())) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("id", session.getId().toString()); row.put("sessionKey", session.getSessionKey());
                        row.put("title", session.getTitle()); row.put("mainAgentId", String.valueOf(session.getMainAgentId()));
                        row.put("lastActiveTime", session.getLastActiveTime());
                        rows.add(row);
                    }
                } else if ("list_my_authorized_agents".equals(name)) {
                    Set<Long> ids = authFilterService.resolveVisibleResourceIds("AGENT", claims.userId(), claims.deptId(), claims.roleIds());
                    if (!ids.isEmpty()) {
                        for (MaAgent agent : agentMapper.selectList(QueryBuilder.lambda(MaAgent.class)
                            .select(MaAgent::getId, MaAgent::getAgentCode, MaAgent::getAgentName, MaAgent::getAgentRole,
                                MaAgent::getAgentType, MaAgent::getDescription).in(MaAgent::getId, ids)
                            .eq(MaAgent::getStatus, "0").orderByAsc(MaAgent::getId).build())) {
                            Map<String, Object> row = new LinkedHashMap<>();
                            row.put("id", agent.getId().toString()); row.put("agentCode", agent.getAgentCode());
                            row.put("agentName", agent.getAgentName()); row.put("agentRole", agent.getAgentRole());
                            row.put("agentType", agent.getAgentType()); row.put("description", agent.getDescription());
                            rows.add(row);
                        }
                    }
                } else { return error(id, -32602, "Unknown tool"); }
                result = Map.of("content", List.of(Map.of("type", "text", "text", jsonMapper.writeValueAsString(rows))),
                    "structuredContent", Map.of("items", rows), "isError", false);
            }
            default -> { return error(id, -32601, "Method not found"); }
        }
        if (id == null) { return Map.of(); }
        return Map.of("jsonrpc", "2.0", "id", id, "result", result);
    }

    private Map<String, Object> error(Object id, int code, String message) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", "2.0"); response.put("id", id);
        response.put("error", Map.of("code", code, "message", message));
        return response;
    }
}
