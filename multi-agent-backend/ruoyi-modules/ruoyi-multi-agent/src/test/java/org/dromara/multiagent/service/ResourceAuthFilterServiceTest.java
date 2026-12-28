package org.dromara.multiagent.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.mapper.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ResourceAuthFilterServiceTest {
    private final MaAgentMapper agents = mock(MaAgentMapper.class);
    private final MaSkillMapper skills = mock(MaSkillMapper.class);
    private final MaMcpServerMapper mcps = mock(MaMcpServerMapper.class);
    private final MaResourceAuthMapper grants = mock(MaResourceAuthMapper.class);
    private final MaModelMapper models = mock(MaModelMapper.class);
    private final ResourceAuthFilterService service = new ResourceAuthFilterService(agents, skills, mcps, grants, models);

    @BeforeEach
    void resources() {
        for (Class<?> entity : List.of(MaAgent.class, MaSkill.class, MaMcpServer.class, MaModel.class)) {
            TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), entity);
        }
        List<MaAgent> a = new ArrayList<>();
        List<MaSkill> s = new ArrayList<>();
        List<MaMcpServer> m = new ArrayList<>();
        List<MaModel> registered = new ArrayList<>();
        String[] scopes = {"ALL", "DEPT", "DEPT", "ROLE", "PRIVATE", "PRIVATE", "UNKNOWN", "ROLE"};
        for (int i = 0; i < scopes.length; i++) {
            Long id = (long) i + 1;
            Long creator = i == 4 ? 10L : 20L;
            MaAgent agent = new MaAgent(); agent.setId(id); agent.setScopeType(scopes[i]); agent.setCreateBy(creator); a.add(agent);
            MaSkill skill = new MaSkill(); skill.setId(id); skill.setScopeType(scopes[i]); skill.setCreateBy(creator); s.add(skill);
            MaMcpServer mcp = new MaMcpServer(); mcp.setId(id); mcp.setScopeType(scopes[i]); mcp.setCreateBy(creator); m.add(mcp);
            MaModel model = new MaModel(); model.setId(id); model.setScopeType(scopes[i]); model.setCreateBy(creator); registered.add(model);
        }
        lenient().when(agents.selectList(any(Wrapper.class))).thenReturn(a);
        lenient().when(skills.selectList(any(Wrapper.class))).thenReturn(s);
        lenient().when(mcps.selectList(any(Wrapper.class))).thenReturn(m);
        when(models.selectList(any(Wrapper.class))).thenReturn(registered);
        when(grants.selectList(any(Wrapper.class))).thenReturn(List.of(
            grant(2L, "DEPT", 100L), grant(3L, "DEPT", 200L), grant(4L, "ROLE", 9L),
            grant(6L, "USER", 10L), grant(8L, "USER", 10L)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"AGENT", "SKILL", "MCP", "MODEL"})
    void departmentASeesAllItsDepartmentMatchedRolesOwnPrivateAndExplicitUserOnly(String type) {
        assertEquals(Set.of(1L, 2L, 4L, 5L, 8L), service.resolveVisibleResourceIds(type, 10L, 100L, List.of(9L)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"AGENT", "SKILL", "MCP", "MODEL"})
    void departmentBDoesNotSeeDepartmentAOrOtherUsersPrivateResources(String type) {
        assertEquals(Set.of(1L, 3L), service.resolveVisibleResourceIds(type, 30L, 200L, List.of(8L)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"AGENT", "SKILL", "MCP", "MODEL"})
    void privateScopeNeverBecomesVisibleThroughExplicitUserGrant(String type) {
        assertFalse(service.resolveVisibleResourceIds(type, 10L, null, null).contains(6L));
    }

    @ParameterizedTest
    @ValueSource(strings = {"AGENT", "SKILL", "MCP", "MODEL"})
    void noDepartmentAndNoRolesFailsClosed(String type) {
        assertEquals(Set.of(1L), service.resolveVisibleResourceIds(type, 30L, null, null));
    }

    @Test
    void rejectsMissingUserAndUnknownResourceType() {
        assertThrows(ServiceException.class, () -> service.resolveVisibleResourceIds("AGENT", null, 100L, List.of()));
        assertThrows(ServiceException.class, () -> service.resolveVisibleResourceIds("OTHER", 10L, 100L, List.of()));
    }

    @Test
    void explicitSelectionIsExactAndImplicitSelectionPrefersAuthorizedAgentThenDefault() {
        MaModel first = new MaModel(); first.setId(1L); first.setModelCode("Default"); first.setScopeType("ALL");
        MaModel second = new MaModel(); second.setId(2L); second.setModelCode("Agent"); second.setScopeType("ALL");
        when(models.selectList(any(Wrapper.class))).thenReturn(List.of(first, second));
        assertSame(first, service.resolveAuthorizedModel(" Default ", "Agent", 10L, null, null));
        assertSame(second, service.resolveAuthorizedModel(null, "Agent", 10L, null, null));
        assertSame(first, service.resolveAuthorizedModel("  ", "Forbidden", 10L, null, null));
        assertSame(first, service.resolveAuthorizedModel(null, null, 10L, null, null));
        for (String code : List.of("default", "Forbidden", " ".repeat(100) + "Agent")) {
            ServiceException error = assertThrows(ServiceException.class,
                () -> service.resolveAuthorizedModel(code, "Agent", 10L, null, null));
            assertEquals("所选模型未授权或不可用", error.getMessage());
        }
    }

    @Test
    void emptyAuthorizationNeverRunsAnUnfilteredQueryOrAdmitsTheCurrentAgentModel() {
        MaModel hidden = new MaModel(); hidden.setId(1L); hidden.setScopeType("PRIVATE"); hidden.setCreateBy(20L);
        when(models.selectList(any(Wrapper.class))).thenReturn(List.of(hidden));
        assertEquals("当前账号暂无可用模型，请联系管理员授权", assertThrows(ServiceException.class,
            () -> service.resolveAuthorizedModel(null, "hidden", 10L, null, null)).getMessage());
        assertEquals("所选模型未授权或不可用", assertThrows(ServiceException.class,
            () -> service.resolveAuthorizedModel("hidden", "hidden", 10L, null, null)).getMessage());
        verify(models, times(2)).selectList(any(Wrapper.class));
    }

    private MaResourceAuth grant(Long id, String target, Long targetId) {
        MaResourceAuth auth = new MaResourceAuth();
        auth.setResourceId(id); auth.setTargetType(target); auth.setTargetId(targetId);
        return auth;
    }
}
