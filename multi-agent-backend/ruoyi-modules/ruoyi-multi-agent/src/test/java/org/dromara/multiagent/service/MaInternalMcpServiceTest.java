package org.dromara.multiagent.service;

import cn.dev33.satoken.interceptor.SaInterceptor;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.multiagent.controller.MaInternalMcpController;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.vo.InternalUserClaims;
import org.dromara.multiagent.mapper.*;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MaInternalMcpServiceTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final MaSessionMapper sessions = mock(MaSessionMapper.class);
    private final MaAgentMapper agents = mock(MaAgentMapper.class);
    private final ResourceAuthFilterService auth = mock(ResourceAuthFilterService.class);
    private final InternalJwtService jwt = new InternalJwtService("dev-multi-agent-internal-jwt-secret-change-me-32bytes", 300, json);
    private final MaInternalMcpService service = new MaInternalMcpService(sessions, agents, auth, json);
    private final InternalUserClaims claims = new InternalUserClaims(10L, null, List.of(9L), "session-a", "trace-a");
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        for (Class<?> type : List.of(MaAgent.class, MaSession.class)) {
            TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "mcp-test"), type);
        }
        mvc = MockMvcBuilders.standaloneSetup(new MaInternalMcpController(jwt, service))
            .setMessageConverters(new JacksonJsonHttpMessageConverter(json))
            .addInterceptors(new SaInterceptor(handler -> { throw new AssertionError("内部 MCP 不应触发浏览器登录"); })).build();
    }

    @Test
    void initializesWithoutSaTokenCookieAndListsTools() throws Exception {
        mvc.perform(post("/multiAgent/internal/mcp/rpc").header("X-Internal-User-Token", jwt.sign(claims))
            .contentType("application/json").content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.result.serverInfo.name").value("ruoyi-enterprise-mcp"));
        mvc.perform(post("/multiAgent/internal/mcp/rpc").header("X-Internal-User-Token", jwt.sign(claims))
            .contentType("application/json").content("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.result.tools.length()").value(2));
    }

    @Test
    void rejectsMissingAndTamperedJwtBeforeAnyQuery() throws Exception {
        for (String token : List.of("", jwt.sign(claims) + "x")) {
            mvc.perform(post("/multiAgent/internal/mcp/rpc").header("X-Internal-User-Token", token)
                .contentType("application/json").content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value(-32001));
        }
        verifyNoInteractions(sessions, agents, auth);
    }

    @Test
    void queriesOnlyClaimedUserSessions() {
        MaSession row = new MaSession(); row.setId(1L); row.setUserId(10L); row.setMainAgentId(2L); row.setTitle("本人会话");
        when(sessions.selectList(any(Wrapper.class))).thenReturn(List.of(row));
        var result = service.execute(json.readTree("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"list_my_sessions\",\"arguments\":{}}}"), claims);
        assertTrue(json.writeValueAsString(result).contains("本人会话"));
        ArgumentCaptor<Wrapper<MaSession>> query = ArgumentCaptor.forClass(Wrapper.class);
        verify(sessions).selectList(query.capture());
        assertTrue(query.getValue().getSqlSegment().contains("user_id"));
        assertTrue(((com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<?>) query.getValue()).getParamNameValuePairs().containsValue(10L));
    }

    @Test
    void computesAgentsFromJwtDeptAndRolesAndNeverReturnsSecrets() {
        when(auth.resolveVisibleResourceIds("AGENT", 10L, null, List.of(9L))).thenReturn(Set.of(2L));
        MaAgent agent = new MaAgent(); agent.setId(2L); agent.setAgentName("授权Agent"); agent.setAuthSecretEnc("secret-must-not-leak");
        when(agents.selectList(any(Wrapper.class))).thenReturn(List.of(agent));
        var result = service.execute(json.readTree("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"list_my_authorized_agents\"}}"), claims);
        assertTrue(json.writeValueAsString(result).contains("授权Agent"));
        assertFalse(json.writeValueAsString(result).contains("secret-must-not-leak"));
        verify(auth).resolveVisibleResourceIds("AGENT", 10L, null, List.of(9L));
    }

    @Test
    void rejectsCallerSuppliedIdentityOverrides() {
        var result = service.execute(json.readTree("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"list_my_sessions\",\"arguments\":{\"userId\":20}}}"), claims);
        assertTrue(result.containsKey("error")); verifyNoInteractions(sessions, agents, auth);
    }
}
