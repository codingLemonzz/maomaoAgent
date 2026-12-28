package org.dromara.multiagent.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.mapper.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MaChatResourceServiceTest {
    private final ResourceAuthFilterService auth = mock(ResourceAuthFilterService.class);
    private final MaAgentMapper agents = mock(MaAgentMapper.class);
    private final MaSkillMapper skills = mock(MaSkillMapper.class);
    private final MaMcpServerMapper mcps = mock(MaMcpServerMapper.class);
    private final MaAgentBindingMapper bindings = mock(MaAgentBindingMapper.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final MaChatResourceService service = new MaChatResourceService(auth, agents, skills, mcps, bindings, json);
    private final MaSession session = new MaSession();
    private final MaMcpServer mcp = new MaMcpServer();

    @BeforeEach
    void setup() {
        session.setId(100L); session.setUserId(10L); session.setMainAgentId(1L);
        when(auth.resolveVisibleResourceIds("AGENT", 10L, 100L, List.of(9L))).thenReturn(Set.of(1L, 2L));
        when(auth.resolveVisibleResourceIds("SKILL", 10L, 100L, List.of(9L))).thenReturn(Set.of(10L, 12L));
        when(auth.resolveVisibleResourceIds("MCP", 10L, 100L, List.of(9L))).thenReturn(Set.of(20L));
        MaAgent main = new MaAgent(); main.setId(1L); main.setAgentCode("main"); main.setAgentRole("MAIN"); main.setAgentType("CONFIG"); main.setStatus("0");
        MaAgent sub = new MaAgent(); sub.setId(2L); sub.setAgentCode("sub"); sub.setAgentRole("SUB"); sub.setAgentType("CONFIG"); sub.setStatus("0");
        when(agents.selectById(1L)).thenReturn(main);
        when(agents.selectList(any(Wrapper.class))).thenReturn(List.of(sub));
        List<MaSkill> allowedSkills = new ArrayList<>();
        for (long id : List.of(10L, 12L)) {
            MaSkill skill = new MaSkill(); skill.setId(id); skill.setSkillKey("skill-" + id); skill.setSkillMdContent("指令"); allowedSkills.add(skill);
        }
        when(skills.selectList(any(Wrapper.class))).thenReturn(allowedSkills);
        mcp.setId(20L); mcp.setMcpCode("mcp-20"); mcp.setEndpointUrl("http://localhost/mcp");
        when(mcps.selectList(any(Wrapper.class))).thenReturn(List.of(mcp));
        when(bindings.selectList(any(Wrapper.class))).thenReturn(List.of(
            binding(1L,"SKILL",10L), binding(1L,"SKILL",11L), binding(1L,"MCP",20L), binding(1L,"MCP",21L),
            binding(1L,"SUBAGENT",2L), binding(1L,"SUBAGENT",3L), binding(2L,"SKILL",12L), binding(2L,"SKILL",11L)));
    }

    @Test
    void removesUnauthorizedBindingsAndRestrictsEachSubagentsSkillSubset() {
        Map<String, Object> request = service.build(session, 10L, 100L, List.of(9L));
        List<?> allowed = (List<?>) request.get("authorizedSkills");
        assertEquals(2, allowed.size());
        assertEquals(List.of("skill-10", "skill-12"), allowed.stream().map(item -> ((Map<?, ?>) item).get("skillKey")).toList());
        List<?> subagents = (List<?>) request.get("authorizedSubagents");
        assertEquals(1, subagents.size());
        Map<?, ?> sub = (Map<?, ?>) subagents.getFirst();
        assertEquals(List.of("skill-12"), sub.get("skillKeys"));
        assertEquals(List.of(), sub.get("mcpCodes"));
        assertEquals(1, ((List<?>) request.get("authorizedMcpServers")).size());
        assertFalse(sub.containsKey("systemPrompt"));
    }

    @Test
    void injectsAuthorizedPackageDownloadWithoutLeakingStoragePath() {
        MaSkill packaged = new MaSkill(); packaged.setId(10L); packaged.setSkillKey("skill-10");
        packaged.setPackageStoragePath("oss://private/secret.zip"); packaged.setPackageSha256("a".repeat(64));
        packaged.setHasScripts("1");
        packaged.setFileManifestJson("[{\"path\":\"SKILL.md\",\"directory\":false},{\"path\":\"scripts/\",\"directory\":true},{\"path\":\"scripts/a.py\",\"directory\":false}]");
        when(skills.selectList(any(Wrapper.class))).thenReturn(List.of(packaged));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "internalBaseUrl", "http://internal:8080/");
        JsonNode request = json.valueToTree(service.build(session, 10L, 100L, List.of(9L)));
        JsonNode item = request.at("/authorizedSkills/0");
        assertEquals("http://internal:8080/multiAgent/internal/skill/package/10", item.path("packageUrl").asString());
        assertEquals("a".repeat(64), item.path("packageSha256").asString());
        assertTrue(item.path("hasScripts").asBoolean()); assertEquals(2, item.path("fileCount").asInt());
        assertFalse(request.toString().contains("secret.zip"));
        packaged.setPackageSha256(null);
        assertFalse(json.valueToTree(service.build(session, 10L, 100L, List.of(9L))).at("/authorizedSkills/0").has("packageUrl"));
    }

    @Test
    void propagatesToolsOfAuthorizedSubagentsWithoutAddingThemToMainAgent() {
        mcp.setToolsCacheJson("[{\"name\":\"sub-task\"}]");
        when(bindings.selectList(any(Wrapper.class))).thenReturn(List.of(
            binding(1L, "SUBAGENT", 2L), binding(2L, "MCP", 20L), binding(1L, "MCP", 21L)));
        JsonNode request = json.valueToTree(service.build(session, 10L, 100L, List.of(9L)));
        assertEquals(0, request.at("/mainAgent/authorizedMcpServers").size());
        assertEquals("sub-task", request.at("/authorizedMcpServers/0/tools/0/name").asString());
        assertEquals(request.at("/authorizedMcpServers/0"), request.at("/authorizedSubagents/0/authorizedMcpServers/0"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void projectsOnlyToolCatalogFieldsFromArrayOrEnvelope(boolean wrapped) {
        String description = "查".repeat(199) + "📄" + "超长部分";
        String tools = """
            [{"name":"lookup","description":"%s","inputSchema":{"type":"object","properties":{"id":{"type":"string"}}},
              "extra":"private","authSecret":"private"},
             {"name":"download","description":"下载","inputSchema":["invalid"]},
             {"name":" "},{"name":7},{"description":"missing name"},null]
            """.formatted(description);
        mcp.setToolsCacheJson(wrapped ? "{\"tools\":" + tools + "}" : tools);
        JsonNode request = json.readTree(json.writeValueAsString(service.build(session, 10L, 100L, List.of(9L))));
        JsonNode catalog = request.at("/authorizedMcpServers/0/tools");
        assertEquals(catalog, request.at("/mainAgent/authorizedMcpServers/0/tools"));
        assertEquals(2, catalog.size());
        assertEquals("lookup", catalog.at("/0/name").asString());
        assertEquals("查".repeat(199) + "📄", catalog.at("/0/description").asString());
        assertEquals("string", catalog.at("/0/inputSchema/properties/id/type").asString());
        assertEquals("下载", catalog.at("/1/description").asString());
        assertFalse(catalog.get(1).has("inputSchema"));
        assertFalse(catalog.toString().contains("private"));
        assertFalse(request.toString().contains("toolsCacheJson"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "{bad", "not-json", "null", "42", "{}", "{\"tools\":true}", "[null,{}]", "[{\"name\":\"bad\"}] {}"})
    void invalidToolCacheKeepsAuthorizedServerAndSkipsCatalog(String value) {
        mcp.setToolsCacheJson(value);
        JsonNode request = json.valueToTree(service.build(session, 10L, 100L, List.of(9L)));
        JsonNode server = request.at("/authorizedMcpServers/0");
        assertEquals("mcp-20", server.path("mcpCode").asString());
        assertFalse(server.has("tools"));
    }

    @Test
    void rejectsRevokedMainAgentOnExistingSession() {
        when(auth.resolveVisibleResourceIds("AGENT", 10L, 100L, List.of(9L))).thenReturn(Set.of(2L));
        assertThrows(ServiceException.class, () -> service.build(session, 10L, 100L, List.of(9L)));
        verifyNoInteractions(skills, mcps, bindings);
    }

    @Test
    void rejectsMismatchedOwnerBeforeResolvingResources() {
        assertThrows(ServiceException.class, () -> service.build(session, 20L, 100L, List.of(9L)));
        verifyNoInteractions(auth, agents, skills, mcps, bindings);
    }

    private MaAgentBinding binding(Long owner, String type, Long id) {
        MaAgentBinding binding = new MaAgentBinding();
        binding.setAgentId(owner); binding.setBindType(type); binding.setTargetId(id);
        return binding;
    }
}
