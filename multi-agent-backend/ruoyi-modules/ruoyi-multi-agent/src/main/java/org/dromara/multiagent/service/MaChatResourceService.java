package org.dromara.multiagent.service;

import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.mapper.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.*;

/** 构建网关执行清单，取员工授权与 Agent 绑定的交集，逐级裁剪子 Agent 能力。 */
@RequiredArgsConstructor(onConstructor_ = @Autowired)
@Service
public class MaChatResourceService {
    private final ResourceAuthFilterService authFilterService;
    private final MaAgentMapper agentMapper;
    private final MaSkillMapper skillMapper;
    private final MaMcpServerMapper mcpMapper;
    private final MaAgentBindingMapper bindingMapper;
    private final JsonMapper jsonMapper;
    @Value("${multi-agent.control-plane.internal-base-url:${multi-agent.internal.base-url:http://127.0.0.1:8080}}")
    private String internalBaseUrl = "http://127.0.0.1:8080";

    /** 兼容直接构造的调用方，Spring 运行时使用配置好的 JsonMapper。 */
    public MaChatResourceService(ResourceAuthFilterService authFilterService, MaAgentMapper agentMapper,
        MaSkillMapper skillMapper, MaMcpServerMapper mcpMapper, MaAgentBindingMapper bindingMapper) {
        this(authFilterService, agentMapper, skillMapper, mcpMapper, bindingMapper, JsonMapper.builder().build());
    }

    /** 每轮重新计算授权，已有会话不会绕过刚撤销的主脑权限。 */
    public Map<String, Object> build(MaSession session, Long userId, Long deptId, List<Long> roleIds) {
        if (!Objects.equals(session.getUserId(), userId)) {
            throw new ServiceException("会话不存在或无权访问");
        }
        return buildManifest(session.getMainAgentId(), userId, deptId, roleIds, false);
    }

    /** 发布入口允许平台型子 Agent，仍从数据库重新校验状态与授权。 */
    public Map<String, Object> buildForAgent(MaAgent targetAgent, Long userId, Long deptId, List<Long> roleIds) {
        return buildManifest(targetAgent.getId(), userId, deptId, roleIds, true);
    }

    private Map<String, Object> buildManifest(Long id, Long userId, Long deptId, List<Long> roleIds, boolean published) {
        Set<Long> agentIds = authFilterService.resolveVisibleResourceIds("AGENT", userId, deptId, roleIds);
        Set<Long> skillIds = authFilterService.resolveVisibleResourceIds("SKILL", userId, deptId, roleIds);
        Set<Long> mcpIds = authFilterService.resolveVisibleResourceIds("MCP", userId, deptId, roleIds);
        MaAgent main = agentIds.contains(id) ? agentMapper.selectById(id) : null;
        if (main == null || (!"MAIN".equals(main.getAgentRole()) && !(published && "SUB".equals(main.getAgentRole())))
            || published && !"CONFIG".equals(main.getAgentType()) || !"0".equals(main.getStatus())) {
            throw new ServiceException("主脑已停用或未授权");
        }
        Map<Long, MaSkill> skills = new HashMap<>();
        if (!skillIds.isEmpty()) {
            skillMapper.selectList(QueryBuilder.lambda(MaSkill.class).in(MaSkill::getId, skillIds)
                .eq(MaSkill::getStatus, "0").build()).forEach(s -> skills.put(s.getId(), s));
        }
        Map<Long, MaMcpServer> mcps = new HashMap<>();
        if (!mcpIds.isEmpty()) {
            mcpMapper.selectList(QueryBuilder.lambda(MaMcpServer.class).in(MaMcpServer::getId, mcpIds)
                .eq(MaMcpServer::getStatus, "0").build()).forEach(m -> mcps.put(m.getId(), m));
        }
        Map<Long, MaAgent> agents = new HashMap<>();
        if (!agentIds.isEmpty()) {
            agentMapper.selectList(QueryBuilder.lambda(MaAgent.class).in(MaAgent::getId, agentIds)
                .eq(MaAgent::getAgentRole, "SUB").eq(MaAgent::getStatus, "0").build())
                .forEach(a -> agents.put(a.getId(), a));
        }
        Map<Long, List<MaAgentBinding>> bindings = new HashMap<>();
        Set<Long> owners = new HashSet<>(agents.keySet());
        owners.add(main.getId());
        bindingMapper.selectList(QueryBuilder.lambda(MaAgentBinding.class).in(MaAgentBinding::getAgentId, owners)
            .orderByAsc(MaAgentBinding::getId).build()).forEach(b ->
                bindings.computeIfAbsent(b.getAgentId(), key -> new ArrayList<>()).add(b));
        Map<String, Object> configuration = agentConfiguration(main, agents, skills, mcps, bindings, new HashSet<>());
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("mainAgent", configuration);
        // 网关子 Agent 用 skillKeys/mcpCodes 从本轮总清单再取交集。
        Map<String, Object> roundSkills = new LinkedHashMap<>();
        Map<String, Object> roundMcps = new LinkedHashMap<>();
        Deque<Map<String, Object>> pending = new ArrayDeque<>();
        pending.add(configuration);
        while (!pending.isEmpty()) {
            Map<String, Object> current = pending.removeFirst();
            for (Object item : (List<?>) current.get("authorizedSkills")) {
                Map<?, ?> skill = (Map<?, ?>) item;
                roundSkills.put((String) skill.get("skillKey"), item);
            }
            for (Object item : (List<?>) current.get("authorizedMcpServers")) {
                Map<?, ?> mcp = (Map<?, ?>) item;
                roundMcps.put((String) mcp.get("mcpCode"), item);
            }
            for (Object item : (List<?>) current.get("authorizedSubagents")) {
                @SuppressWarnings("unchecked")
                Map<String, Object> subagent = (Map<String, Object>) item;
                pending.add(subagent);
            }
        }
        request.put("authorizedSkills", List.copyOf(roundSkills.values()));
        request.put("authorizedMcpServers", List.copyOf(roundMcps.values()));
        request.put("authorizedSubagents", configuration.get("authorizedSubagents"));
        boolean mainWebFetchAllowed = ((List<?>) configuration.get("authorizedSkills")).stream()
            .filter(Map.class::isInstance)
            .anyMatch(item -> Boolean.TRUE.equals(((Map<?, ?>) item).get("allowWebFetch")));
        request.put("webFetchAllowed", mainWebFetchAllowed);
        request.put("inputFiles", List.of());
        return request;
    }

    private Map<String, Object> agentConfiguration(MaAgent agent, Map<Long, MaAgent> agents,
        Map<Long, MaSkill> skills, Map<Long, MaMcpServer> mcps, Map<Long, List<MaAgentBinding>> bindings, Set<Long> ancestors) {
        if (ancestors.size() >= 16 || !ancestors.add(agent.getId())) {
            throw new ServiceException("子 Agent 绑定存在循环或嵌套过深");
        }
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("id", agent.getId().toString());
        config.put("agentCode", agent.getAgentCode());
        config.put("agentName", agent.getAgentName());
        config.put("type", agent.getAgentType());
        config.put("protocol", agent.getProtocol());
        config.put("description", agent.getDescription());
        config.put("modelProvider", agent.getModelProvider());
        config.put("provider", agent.getModelProvider());
        config.put("model", agent.getModelName());
        config.put("modelName", agent.getModelName());
        config.put("systemPrompt", agent.getSystemPrompt());
        config.put("endpoint", agent.getEndpointUrl());
        config.put("authType", agent.getAuthType());
        config.put("authHeader", agent.getAuthHeader());
        config.put("authSecret", agent.getAuthSecretEnc());
        config.put("passUserJwt", "1".equals(agent.getPassUserJwt()));
        config.put("shareSandbox", "1".equals(agent.getShareSandbox()));
        config.put("enableSandbox", "1".equals(agent.getEnableSandbox()));
        List<Map<String, Object>> allowedSkills = new ArrayList<>();
        List<Map<String, Object>> allowedMcps = new ArrayList<>();
        List<Map<String, Object>> allowedAgents = new ArrayList<>();
        for (MaAgentBinding binding : bindings.getOrDefault(agent.getId(), List.of())) {
            Long targetId = binding.getTargetId();
            if ("SKILL".equals(binding.getBindType()) && skills.containsKey(targetId)) {
                MaSkill skill = skills.get(targetId);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", skill.getId().toString());
                item.put("skillKey", skill.getSkillKey());
                item.put("skillName", skill.getSkillName());
                item.put("description", skill.getDescription());
                item.put("whenToUse", skill.getWhenToUse());
                item.put("skillMd", skill.getSkillMdContent());
                item.put("version", skill.getVersion());
                item.put("riskLevel", skill.getRiskLevel());
                item.put("allowWebFetch", "1".equals(skill.getAllowWebFetch()));
                if (skill.getPackageStoragePath() != null && skill.getPackageSha256() != null) {
                    item.put("packageUrl", internalBaseUrl.replaceAll("/+$", "") + "/multiAgent/internal/skill/package/" + skill.getId());
                    item.put("packageSha256", skill.getPackageSha256());
                    item.put("hasScripts", "1".equals(skill.getHasScripts()));
                    if (skill.getFileManifestJson() != null) {
                        try {
                            JsonNode manifest = jsonMapper.readTree(skill.getFileManifestJson());
                            if (manifest.isArray()) {
                                int fileCount = 0;
                                for (JsonNode file : manifest) { if (!file.path("directory").asBoolean(false)) { fileCount++; } }
                                item.put("fileCount", fileCount);
                            }
                        } catch (JacksonException ignored) { /* 旧清单损坏不影响已有正文使用。 */ }
                    }
                }
                item.values().removeIf(Objects::isNull);
                allowedSkills.add(item);
            } else if ("MCP".equals(binding.getBindType()) && mcps.containsKey(targetId)) {
                MaMcpServer mcp = mcps.get(targetId);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", mcp.getId().toString());
                item.put("mcpCode", mcp.getMcpCode());
                item.put("mcpName", mcp.getMcpName());
                item.put("transport", mcp.getTransport());
                item.put("endpoint", mcp.getEndpointUrl());
                item.put("authType", mcp.getAuthType());
                item.put("authHeader", mcp.getAuthHeader());
                item.put("authSecret", mcp.getAuthSecretEnc());
                item.put("passUserJwt", "1".equals(mcp.getPassUserJwt()));
                if (mcp.getToolsCacheJson() != null && !mcp.getToolsCacheJson().isBlank()) {
                    List<Map<String, Object>> tools = cachedTools(mcp.getToolsCacheJson());
                    if (!tools.isEmpty()) {
                        item.put("tools", tools);
                    }
                }
                item.values().removeIf(Objects::isNull);
                allowedMcps.add(item);
            } else if ("SUBAGENT".equals(binding.getBindType()) && agents.containsKey(targetId)) {
                allowedAgents.add(agentConfiguration(agents.get(targetId), agents, skills, mcps, bindings, ancestors));
            }
        }
        config.put("authorizedSkills", allowedSkills);
        config.put("authorizedMcpServers", allowedMcps);
        config.put("authorizedSubagents", allowedAgents);
        config.put("skillKeys", allowedSkills.stream().map(item -> item.get("skillKey")).toList());
        config.put("mcpCodes", allowedMcps.stream().map(item -> item.get("mcpCode")).toList());
        config.values().removeIf(Objects::isNull);
        ancestors.remove(agent.getId());
        return config;
    }

    /** 只透传已发现工具的公开目录字段，缓存损坏不阻断本轮对话。 */
    private List<Map<String, Object>> cachedTools(String cache) {
        JsonNode root;
        try {
            root = jsonMapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(cache);
        } catch (JacksonException e) {
            return List.of();
        }
        JsonNode tools = root.isArray() ? root : root.path("tools");
        if (!tools.isArray()) {
            return List.of();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (JsonNode tool : tools) {
            JsonNode name = tool.path("name");
            if (!name.isString() || name.asString().isBlank()) {
                continue;
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", name.asString());
            String description = tool.path("description").isString() ? tool.path("description").asString() : "";
            if (description.codePointCount(0, description.length()) > 200) {
                description = description.substring(0, description.offsetByCodePoints(0, 200));
            }
            entry.put("description", description);
            if (tool.path("inputSchema").isObject()) {
                entry.put("inputSchema", tool.get("inputSchema"));
            }
            result.add(entry);
        }
        return result;
    }

    static void applyModel(Map<String, Object> mainAgent, MaModel chosen) {
        mainAgent.put("model", chosen.getModelCode());
        mainAgent.put("modelName", chosen.getModelCode());
        if (chosen.getProvider() != null && !chosen.getProvider().isBlank()) {
            mainAgent.put("provider", chosen.getProvider());
            mainAgent.put("modelProvider", chosen.getProvider());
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
    }
}
