package org.dromara.multiagent.service;

import com.sun.net.httpserver.HttpServer;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.multiagent.domain.MaAgent;
import org.dromara.multiagent.domain.MaMcpServer;
import org.dromara.multiagent.domain.vo.MaAgentDiscoverVo;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.*;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.multiagent.controller.MaInternalMcpController;
import org.dromara.multiagent.domain.bo.MaAgentDiscoverBo;
import org.dromara.multiagent.mapper.*;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.system.api.model.LoginUser;
import org.junit.jupiter.api.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MaExternalDiscoveryServiceTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final MaAgentMapper agents = mock(MaAgentMapper.class);
    private final MaMcpServerMapper mcps = mock(MaMcpServerMapper.class);
    private final InternalJwtService jwt = new InternalJwtService("dev-multi-agent-internal-jwt-secret-change-me-32bytes", 300, json);
    private final MaExternalDiscoveryService service = new MaExternalDiscoveryService(agents, mcps, jwt, json);
    private HttpServer server;
    private String base;

    @BeforeEach
    void start() throws Exception {
        for (Class<?> type : List.of(MaAgent.class, MaMcpServer.class)) {
            TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "discovery-test"), type);
        }
        server = TestHttpTransport.server();
        server.start();
        org.springframework.test.util.ReflectionTestUtils.setField(service, "client", TestHttpTransport.client());
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() { server.stop(0); }

    @Test
    void discoversA2ACardWithBearerAuthAndFallback() {
        AtomicReference<String> auth = new AtomicReference<>();
        server.createContext("/.well-known/agent.json", exchange -> { exchange.sendResponseHeaders(404, -1); exchange.close(); });
        server.createContext("/agent.json", exchange -> {
            auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] data = json.writeValueAsBytes(Map.of("name", "财务Agent", "description", "查询回款", "url", base,
                "skills", List.of(Map.of("id", "finance")), "capabilities", Map.of("streaming", true)));
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, data.length); exchange.getResponseBody().write(data); exchange.close();
        });
        MaAgentDiscoverBo bo = request("A2A", base); bo.setAuthType("BEARER"); bo.setAuthSecret("probe-secret");
        var result = service.discover(bo);
        assertTrue(result.isReachable()); assertEquals("UP", result.getHealthStatus());
        assertEquals("财务Agent", result.getAgentName()); assertTrue(result.getAgentCardJson().contains("capabilities"));
        assertEquals("Bearer probe-secret", auth.get());
    }

    @Test
    void doesNotFollowRedirectOrLeakSecret() {
        AtomicReference<String> leaked = new AtomicReference<>();
        server.createContext("/.well-known/agent.json", exchange -> {
            exchange.getResponseHeaders().set("Location", base + "/leak"); exchange.sendResponseHeaders(302, -1); exchange.close();
        });
        server.createContext("/leak", exchange -> { leaked.set("called"); exchange.sendResponseHeaders(200, -1); exchange.close(); });
        assertFalse(service.discover(request("A2A", base)).isReachable());
        assertNull(leaked.get());
    }

    @Test
    void initializesMcpPreservesSessionAndDiscoversToolsFromSse() {
        List<String> methods = new ArrayList<>();
        AtomicReference<String> key = new AtomicReference<>();
        AtomicReference<String> session = new AtomicReference<>();
        server.createContext("/mcp", exchange -> {
            JsonNode body = json.readTree(exchange.getRequestBody().readAllBytes());
            String method = body.path("method").asString(); methods.add(method);
            key.set(exchange.getRequestHeaders().getFirst("X-Probe-Key"));
            if (method.equals("notifications/initialized")) { exchange.sendResponseHeaders(202, -1); exchange.close(); return; }
            Object result;
            if (method.equals("initialize")) {
                exchange.getResponseHeaders().set("Mcp-Session-Id", "session-token");
                result = Map.of("protocolVersion", "2024-11-05", "serverInfo", Map.of("name", "ERP-MCP"));
            } else {
                session.set(exchange.getRequestHeaders().getFirst("Mcp-Session-Id"));
                result = Map.of("tools", List.of(Map.of("name", "orders", "inputSchema", Map.of("type", "object"))));
            }
            String data = "event: message\ndata: " + json.writeValueAsString(Map.of("jsonrpc", "2.0", "id", body.get("id"), "result", result)) + "\n\n";
            byte[] bytes = data.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        MaAgentDiscoverBo bo = request("MCP", base + "/mcp"); bo.setAuthType("API_KEY"); bo.setAuthHeader("X-Probe-Key"); bo.setAuthSecret("key-a");
        var result = service.discover(bo);
        assertTrue(result.isReachable()); assertEquals("ERP-MCP", result.getAgentName());
        assertEquals("orders", result.getTools().get(0).path("name").asString());
        assertEquals("key-a", key.get()); assertEquals("session-token", session.get());
        assertEquals(List.of("initialize", "notifications/initialized", "tools/list"), methods);
    }

    @Test
    void discoversEnterpriseMcpThroughRealSignedJwtWithoutBrowserSession() {
        MaInternalMcpController controller = new MaInternalMcpController(jwt, new MaInternalMcpService(
            mock(MaSessionMapper.class), agents, mock(ResourceAuthFilterService.class), json));
        server.createContext("/rpc", exchange -> {
            var response = controller.rpc(exchange.getRequestHeaders().getFirst("X-Internal-User-Token"), json.readTree(exchange.getRequestBody().readAllBytes()));
            byte[] bytes = response.getBody() == null ? new byte[0] : json.writeValueAsBytes(response.getBody());
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(response.getStatusCode().value(), bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length != 0) { exchange.getResponseBody().write(bytes); }
            exchange.close();
        });
        try (var login = mockStatic(LoginHelper.class)) {
            LoginUser user = new LoginUser(); user.setUserId(10L);
            login.when(LoginHelper::getUserId).thenReturn(10L); login.when(LoginHelper::getLoginUser).thenReturn(user);
            MaAgentDiscoverBo bo = request("MCP", base + "/rpc"); bo.setAuthType("INTERNAL_JWT");
            var result = service.discover(bo);
            assertTrue(result.isReachable()); assertEquals(2, result.getTools().size());
        }
    }

    @Test
    void rejectsUnsafeUrlsAndHeaderInjection() {
        for (String url : List.of("file:///etc/passwd", "http://user:password@localhost", "http://localhost/#fragment")) {
            assertThrows(ServiceException.class, () -> service.discover(request("A2A", url)));
        }
        MaAgentDiscoverBo bo = request("A2A", base); bo.setAuthType("API_KEY"); bo.setAuthSecret("a\r\nb");
        assertThrows(ServiceException.class, () -> service.discover(bo));
    }

    @Test
    void healthProbePersistsDownForInvalidStoredConfiguration() {
        MaAgent agent = new MaAgent(); agent.setId(1L); agent.setAgentType("EXTERNAL");
        agent.setProtocol("A2A"); agent.setEndpointUrl("file:///invalid");
        when(agents.selectById(1L)).thenReturn(agent);
        assertEquals("DOWN", service.probeAgent(1L).getHealthStatus());
        ArgumentCaptor<Wrapper<MaAgent>> update = ArgumentCaptor.forClass(Wrapper.class);
        verify(agents).update(isNull(), update.capture());
        LambdaUpdateWrapper<?> wrapper = (LambdaUpdateWrapper<?>) update.getValue();
        assertTrue(wrapper.getSqlSet().contains("last_check_time"));
        assertTrue(wrapper.getParamNameValuePairs().containsValue("DOWN"));
    }

    @Test
    void mcpDiscoveryUpdatesToolsCacheOnlyOnSuccessfulProbe() {
        MaMcpServer mcp = new MaMcpServer(); mcp.setId(1L); mcp.setEndpointUrl(base + "/rpc");
        when(mcps.selectById(1L)).thenReturn(mcp);
        MaAgentDiscoverVo found = new MaAgentDiscoverVo(); found.setReachable(true); found.setHealthStatus("UP");
        found.setLastCheckTime(java.time.LocalDateTime.now()); found.setTools(json.readTree("[{\"name\":\"orders\"}]"));
        MaExternalDiscoveryService spy = spy(service); doReturn(found).when(spy).discover(any());
        assertTrue(spy.discoverMcp(1L).isReachable());
        ArgumentCaptor<Wrapper<MaMcpServer>> update = ArgumentCaptor.forClass(Wrapper.class);
        verify(mcps).update(isNull(), update.capture());
        assertTrue(((LambdaUpdateWrapper<?>) update.getValue()).getSqlSet().contains("tools_cache_json"));
        reset(mcps); when(mcps.selectById(1L)).thenReturn(mcp);
        found.setReachable(false); found.setHealthStatus("DOWN");
        spy.discoverMcp(1L); verify(mcps).update(isNull(), update.capture());
        assertFalse(((LambdaUpdateWrapper<?>) update.getValue()).getSqlSet().contains("tools_cache_json"));
    }

    @Test
    void probesHttpHealth() {
        server.createContext("/health", exchange -> { exchange.sendResponseHeaders(200, -1); exchange.close(); });
        assertEquals("UP", service.discover(request("HTTP_SSE", base)).getHealthStatus());
    }

    private MaAgentDiscoverBo request(String protocol, String endpoint) {
        MaAgentDiscoverBo bo = new MaAgentDiscoverBo(); bo.setProtocol(protocol); bo.setEndpointUrl(endpoint); return bo;
    }
}
