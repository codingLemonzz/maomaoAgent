package org.dromara.multiagent.service;

import cn.hutool.extra.spring.SpringUtil;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.sun.net.httpserver.HttpServer;
import io.github.linpeilie.Converter;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.system.api.model.LoginUser;
import org.dromara.common.encrypt.core.*;
import org.dromara.common.encrypt.enums.AlgorithmType;
import org.dromara.common.encrypt.interceptor.*;
import org.dromara.common.encrypt.properties.EncryptorProperties;
import org.dromara.multiagent.controller.MaOpenAgentController;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.bo.*;
import org.dromara.multiagent.domain.vo.*;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.impl.*;
import org.dromara.system.api.*;
import org.dromara.system.api.domain.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class MaDefaultMainAndOpenPublishTest {
    private static final String BASE = "/multiAgent/open/agents/bot";
    private final JsonMapper json = JsonMapper.builder().build();
    private final AtomicReference<String> forwarded = new AtomicReference<>();
    private final AtomicReference<String> hop = new AtomicReference<>();
    private final AtomicReference<String> token = new AtomicReference<>();
    private final AtomicReference<String> secret = new AtomicReference<>();
    private HttpServer server;
    private JdbcTemplate db;
    private MaDefaultMainAgentService defaults;
    private MaAgentPublishService publish;
    private MaAgentMapper agents;
    private ResourceAuthFilterService auth;
    private MaSessionServiceImpl workspace;
    private MaAgentServiceImpl management;
    private MaSessionFileServiceImpl files;
    private InternalJwtService jwt;
    private MockMvc mvc;
    private String key;
    @TempDir Path directory;

    @BeforeEach
    void setup() throws Exception {
        var context = new StaticApplicationContext();
        context.getBeanFactory().registerSingleton("converter", new Converter());
        var users = mock(UserService.class);
        var user = new UserDTO();
        user.setUserId(7L);
        user.setDeptId(30L);
        user.setStatus("0");
        user.setNickName("测试");
        user.setUserName("tester");
        when(users.selectById(7L)).thenReturn(user);
        when(users.selectListByIds(anyCollection())).thenReturn(List.of(user));
        var depts = mock(DeptService.class);
        var child = new DeptDTO();
        child.setDeptId(30L);
        child.setParentId(20L);
        var parent = new DeptDTO();
        parent.setDeptId(20L);
        parent.setParentId(10L);
        when(depts.selectDeptsByList()).thenReturn(List.of(child, parent));
        context.getBeanFactory().registerSingleton("users", users);
        context.getBeanFactory().registerSingleton("depts", depts);
        context.refresh();
        new SpringUtil().setApplicationContext(context);
        var source = new UnpooledDataSource("org.h2.Driver", "jdbc:h2:mem:open_" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(source);
        try (var schema = getClass().getResourceAsStream("/multi-agent-schema.sql")) {
            for (var command : new String(schema.readAllBytes(), UTF_8).split(";")) {
                if (!command.isBlank()) { db.execute(command); }
            }
        }
        db.execute("create table sys_user_role(user_id bigint,role_id bigint)");
        db.execute("create table sys_role(role_id bigint,status char(1),del_flag char(1))");
        db.execute("insert into sys_role values(9,'0','0'),(11,'1','0')");
        db.execute("insert into sys_user_role values(7,9),(7,11)");
        db.execute("insert into ma_model(id,model_code,model_name) values(10,'model','Model')");
        var config = new MybatisConfiguration();
        config.setEnvironment(new Environment("h2", new SpringManagedTransactionFactory(), source));
        config.setMapUnderscoreToCamelCase(true);
        var properties = new EncryptorProperties();
        properties.setAlgorithm(AlgorithmType.AES);
        properties.setPassword("0123456789abcdef");
        var processor = new EncryptedFieldProcessor(new EncryptorManager("org.dromara.multiagent.domain"),
            new EncryptContextFactory(properties));
        config.addInterceptor(new MybatisEncryptInterceptor(processor));
        config.addInterceptor(new MybatisDecryptInterceptor(processor));
        for (var type : List.of(MaAgentMapper.class, MaAgentPublishMapper.class, MaDefaultMainAgentMapper.class,
            MaSessionMapper.class, MaSessionFileMapper.class, MaResourceAuthMapper.class, MaModelMapper.class,
            MaSkillMapper.class, MaMcpServerMapper.class, MaAgentBindingMapper.class, MaMessageMapper.class,
            MaExecutionTraceMapper.class, MaUsageLogMapper.class)) { config.addMapper(type); }
        var sql = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        agents = sql.getMapper(MaAgentMapper.class);
        for (long i = 1; i <= 7; i++) {
            db.update("insert into ma_agent(id,agent_code,agent_name,agent_role,create_by) values(?,?,?,?,7)",
                i, i == 1 ? "bot" : "bot" + i, "Agent" + i, i == 7 ? "SUB" : "MAIN");
        }
        var grants = sql.getMapper(MaResourceAuthMapper.class);
        var rules = sql.getMapper(MaDefaultMainAgentMapper.class);
        var userProvider = context.getBeanProvider(UserService.class);
        var deptProvider = context.getBeanProvider(DeptService.class);
        defaults = new MaDefaultMainAgentService(rules, agents, grants, userProvider, deptProvider, context.getBeanProvider(RoleService.class));
        publish = new MaAgentPublishService(agents, sql.getMapper(MaAgentPublishMapper.class), userProvider);
        key = publish.save(1L, enabled(), false).getPlainApiKey();
        // 验证数据库落库的是独立 AES-256-GCM 密文而非明文
        String storedCipher = sql.getMapper(MaAgentPublishMapper.class).selectList(null).getFirst().getApiKeyEnc();
        assertTrue(storedCipher != null && storedCipher.startsWith("aesgcm:v1:") && !storedCipher.contains(key));
        var sessions = sql.getMapper(MaSessionMapper.class);
        var messages = sql.getMapper(MaMessageMapper.class);
        var fileMapper = sql.getMapper(MaSessionFileMapper.class);
        files = new MaSessionFileServiceImpl(fileMapper, null, sessions, messages);
        ReflectionTestUtils.setField(files, "storageMode", "local");
        ReflectionTestUtils.setField(files, "localStorageDir", directory.toString());
        var models = sql.getMapper(MaModelMapper.class);
        var skills = sql.getMapper(MaSkillMapper.class);
        var mcps = sql.getMapper(MaMcpServerMapper.class);
        auth = new ResourceAuthFilterService(agents, skills, mcps, grants, models);
        ReflectionTestUtils.setField(auth, "defaults", defaults);
        workspace = new MaSessionServiceImpl(sessions, messages, sql.getMapper(MaExecutionTraceMapper.class), fileMapper, auth);
        management = new MaAgentServiceImpl(agents, sql.getMapper(MaAgentBindingMapper.class), grants, sessions);
        ReflectionTestUtils.setField(management, "publishMapper", sql.getMapper(MaAgentPublishMapper.class));
        var resources = new MaChatResourceService(auth, agents, skills, mcps, sql.getMapper(MaAgentBindingMapper.class), json);
        var history = new MaChatHistoryService(messages, sql.getMapper(MaExecutionTraceMapper.class));
        var stats = new MaUsageStatsServiceImpl(sql.getMapper(MaUsageLogMapper.class), models, sessions, userProvider, deptProvider);
        jwt = new InternalJwtService("test-local-0123456789abcdef0123456789abcdef", 600, json);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                forwarded.set(new String(exchange.getRequestBody().readAllBytes(), UTF_8));
                hop.set(exchange.getRequestHeaders().getFirst("X-Ma-Hop-Count"));
                token.set(exchange.getRequestHeaders().getFirst("X-Internal-User-Token"));
                secret.set(exchange.getRequestHeaders().getFirst("Authorization"));
                String response = """
                    event: plan.step
                    data: {"title":"start"}

                    event: assistant.delta
                    data: {"delta":"hello"}

                    """;
                if (exchange.getRequestURI().getPath().startsWith("/internal/")) {
                    var claims = jwt.verify(token.get());
                    var file = new MockMultipartFile("file", "out.txt", "text/plain", "ok".getBytes(UTF_8));
                    var output = files.saveOutputStream(claims.sessionId(), 7L, claims.traceId(), "out.txt", "/workspace/outputs/out.txt",
                        "text/plain", 2L, cn.hutool.crypto.digest.DigestUtil.sha256Hex("ok"), file, claims);
                    response += "event: file.output\ndata: {\"fileId\":\"" + output.getId() + "\"}\n\n";
                }
                response += """
                    event: session.completed
                    data: {"usage":{"promptTokens":5,"completionTokens":2},"usageBreakdown":[{"source":"SUBAGENT","promptTokens":3}]}

                    """;
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, response.getBytes(UTF_8).length);
                exchange.getResponseBody().write(response.getBytes(UTF_8));
            }
        });
        server.start();
        var gateway = new HarnessGatewayClient("http://127.0.0.1:" + server.getAddress().getPort(), json);
        var exec = new MaOpenAgentExecutionService(users, rules, auth, sessions, fileMapper, files, resources, history,
            new MaChatPersistenceService(null, sessions, messages), stats, jwt, gateway, new MaOpenExternalClient(json, jwt), json);
        mvc = MockMvcBuilders.standaloneSetup(new MaOpenAgentController(publish, exec, files, json)).build();
    }

    @AfterEach
    void stop() {
        if (server != null) { server.stop(0); }
        db.execute("shutdown");
    }

    private MaAgentPublishBo enabled() {
        var bo = new MaAgentPublishBo();
        bo.setEnabled("1");
        return bo;
    }

    private void rule(String type, long target, long agent, int priority) {
        var bo = new MaDefaultMainAgentBo();
        bo.setTargetType(type);
        bo.setTargetId(target);
        bo.setAgentId(agent);
        bo.setPriority(priority);
        defaults.saveRule(bo);
    }

    @Test
    void defaultsUseOnlyVisibleEnabledMains() {
        var mains = new ArrayList<MaAgentVo>();
        for (long i = 1; i <= 6; i++) {
            var vo = new MaAgentVo();
            vo.setId(i);
            vo.setStatus("0");
            vo.setAgentRole("MAIN");
            mains.add(vo);
        }
        var roles = List.of(8L, 9L);
        assertEquals(1L, defaults.resolveDefaultMainAgentId(7L, 30L, roles, mains));
        rule("GLOBAL", 44, 2, 1);
        assertEquals(2L, defaults.resolveDefaultMainAgentId(7L, 30L, roles, mains));
        rule("DEPT", 10, 3, 1);
        rule("DEPT", 20, 4, 100);
        assertEquals(4L, defaults.resolveDefaultMainAgentId(7L, 30L, roles, mains));
        rule("ROLE", 8, 5, 20);
        rule("ROLE", 9, 6, 10);
        assertEquals(6L, defaults.resolveDefaultMainAgentId(7L, 30L, roles, mains));
        rule("USER", 7, 2, 900);
        rule("USER", 7, 3, 999);
        var list = defaults.listRules("USER");
        assertEquals(1, list.size());
        assertEquals("测试 (tester)", list.getFirst().getTargetName());
        assertEquals(3L, defaults.resolveDefaultMainAgentId(7L, 30L, roles, mains));
        db.execute("update ma_agent set scope_type='PRIVATE', create_by=42 where id=3");
        assertNotNull(defaults.listRules("USER").getFirst().getVisibleWarning());
        mains.remove(2);
        assertEquals(6L, defaults.resolveDefaultMainAgentId(7L, 30L, roles, mains));
        mains.getLast().setStatus("1");
        db.execute("update ma_agent set status='1' where id=6");
        assertEquals(5L, defaults.resolveDefaultMainAgentId(7L, 30L, roles, mains));
        defaults.deleteRule(list.getFirst().getId());
        assertTrue(defaults.listRules("USER").isEmpty());
        assertThrows(ServiceException.class, () -> rule("USER", 7, 6, 1));
        assertThrows(ServiceException.class, () -> rule("USER", 7, 7, 1));
    }

    @Test
    void keysAreEncryptedAndRotatable() throws Exception {
        assertTrue(key.matches("ma_ak_[0-9a-f]{64}"));
        assertNotEquals(key, db.queryForObject("select api_key_enc from ma_agent_publish", String.class));
        assertTrue(MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(key.getBytes(UTF_8)),
            HexFormat.of().parseHex(db.queryForObject("select api_key_hash from ma_agent_publish", String.class))));
        assertEquals(key, publish.reveal(1L));
        assertNull(publish.get(1L).getPlainApiKey());
        assertNull(publish.save(1L, enabled(), false).getPlainApiKey());
        String rotated = publish.save(1L, null, true).getPlainApiKey();
        assertNotEquals(key, rotated);
        assertEquals(401, assertThrows(ResponseStatusException.class,
            () -> publish.authenticateOpenRequest("bot", "A2A", "Bearer " + key, null, null)).getStatusCode().value());
        assertEquals(400, assertThrows(ResponseStatusException.class,
            () -> publish.authenticateOpenRequest("bot", "A2A", null, rotated, 4)).getStatusCode().value());
        var bo = enabled();
        bo.setRateLimitRpm(1);
        bo.setProtocols(List.of("A2A"));
        publish.save(1L, bo, false);
        assertThrows(ResponseStatusException.class, () -> publish.authenticateOpenRequest("bot", "MCP", null, rotated, 0));
        assertEquals(7L, publish.authenticateOpenRequest("bot", "A2A", null, rotated, 3).userId());
        assertEquals(429, assertThrows(ResponseStatusException.class,
            () -> publish.authenticateOpenRequest("bot", "A2A", null, rotated, 0)).getStatusCode().value());
        bo.setExpireTime(LocalDateTime.now().minusMinutes(1));
        publish.save(1L, bo, false);
        assertEquals(403, assertThrows(ResponseStatusException.class,
            () -> publish.authenticateOpenRequest("bot", "A2A", null, rotated, 0)).getStatusCode().value());
    }

    private JsonNode send(String path, Object body) throws Exception {
        var response = mvc.perform(post(BASE + path).header("Authorization", "Bearer " + key)
            .contentType("application/json").content(json.writeValueAsBytes(body))).andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray());
    }

    @Test
    void chatAndFilesAreSessionScoped() throws Exception {
        var input = new MockMultipartFile("file", "a.txt", "text/plain", "hi".getBytes(UTF_8));
        mvc.perform(multipart(BASE + "/files").file(input)).andExpect(status().isUnauthorized());
        var uploaded = mvc.perform(multipart(BASE + "/files").file(input).header("X-API-Key", key))
            .andExpect(status().isOk()).andReturn().getResponse();
        var data = json.readTree(uploaded.getContentAsByteArray()).path("data");
        var chat = send("/chat", Map.of("prompt", "test", "sessionKey", data.path("sessionKey"),
            "fileIds", List.of(data.path("fileId")), "files", List.of(Map.of("fileName", "b.txt", "base64", "YQ==")))).path("data");
        assertEquals("hello", chat.path("content").asString(), chat.toString());
        assertEquals(2, json.readTree(forwarded.get()).path("inputFiles").size());
        assertEquals(5, chat.path("usage").path("promptTokens").asInt());
        String url = chat.path("artifacts").path(0).path("downloadUrl").asString();
        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        assertEquals("ok", mvc.perform(get(url).header("X-API-Key", key)).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString());
        String other = publish.save(2L, enabled(), false).getPlainApiKey();
        mvc.perform(get(url.replace("/bot/", "/bot2/")).header("X-API-Key", other)).andExpect(status().isBadRequest());
        mvc.perform(post(BASE + "2/chat").header("X-API-Key", other).contentType("application/json")
            .content(json.writeValueAsBytes(Map.of("prompt", "test", "sessionKey", data.path("sessionKey"))))).andExpect(status().isBadRequest());
        var multipart = mvc.perform(multipart(BASE + "/chat").file(new MockMultipartFile("files", "hello.txt", "text/plain", "hello".getBytes(UTF_8)))
            .param("prompt", "upload").header("X-API-Key", key)).andExpect(status().isOk()).andReturn();
        assertEquals("DONE", json.readTree(multipart.getResponse().getContentAsByteArray()).path("data").path("status").asString());
        assertEquals(2, db.queryForObject("select count(*) from ma_usage_log where usage_type='OPEN_HTTP_SSE'", Integer.class));
        assertEquals(2, db.queryForObject("select count(*) from ma_usage_log where usage_type='SUBAGENT'", Integer.class));
        assertEquals(2, db.queryForObject("select count(*) from ma_session where group_name='__OPEN_API__'", Integer.class));
    }

    @Test
    void a2aAndMcpRouteThroughGateway() throws Exception {
        var card = mvc.perform(get(BASE + "/.well-known/agent.json")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertFalse(card.contains(key));
        assertTrue(json.readTree(card).path("capabilities").path("streaming").asBoolean());
        var parts = List.of(Map.of("kind", "text", "text", "test"), Map.of("kind", "file", "file", Map.of("name", "in.txt", "bytes", "YQ==")));
        var a2a = send("/a2a", Map.of("jsonrpc", "2.0", "id", 1, "method", "message/send", "params", Map.of("message", Map.of("parts", parts))));
        assertEquals("completed", a2a.path("result").path("status").path("state").asString(), a2a.toString());
        assertEquals(2, a2a.path("result").path("artifacts").path(0).path("parts").size());
        var init = send("/mcp", Map.of("jsonrpc", "2.0", "id", 2, "method", "initialize"));
        assertEquals("2025-03-26", init.path("result").path("protocolVersion").asString());
        var list = send("/mcp", Map.of("jsonrpc", "2.0", "id", 3, "method", "tools/list"));
        assertEquals("invoke_bot", list.path("result").path("tools").path(0).path("name").asString());
        var params = Map.of("name", "invoke_bot", "arguments", Map.of("prompt", "test"));
        var call = send("/mcp", Map.of("jsonrpc", "2.0", "id", 4, "method", "tools/call", "params", params));
        assertEquals("hello", call.path("result").path("structuredContent").path("content").asString());
        assertEquals(2, db.queryForObject("select count(*) from ma_usage_log where usage_type in ('OPEN_A2A','OPEN_MCP')", Integer.class));
    }

    @Test
    void externalProxyPassesScopedCredentialsAndHop() throws Exception {
        var agent = agents.selectById(1L);
        agent.setAgentType("EXTERNAL");
        agent.setAgentRole("SUB");
        agent.setProtocol("HTTP_SSE");
        agent.setEndpointUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/remote");
        agent.setAuthType("BEARER");
        agent.setAuthSecretEnc("remote-secret");
        agents.updateById(agent);
        var result = send("/chat", Map.of("prompt", "go", "files", List.of(Map.of("fileName", "x.txt", "base64", "YQ=="))));
        assertEquals("hello", result.path("data").path("content").asString());
        assertEquals("1", hop.get());
        assertEquals("Bearer remote-secret", secret.get());
        assertEquals(List.of(9L), jwt.verify(token.get()).roleIds());
        assertTrue(forwarded.get().contains("x.txt"));
        assertFalse(forwarded.get().contains(key));
    }

    @Test
    void streamsBothProtocolsForConfigSubagent() throws Exception {
        db.execute("update ma_agent set agent_role='SUB' where id=1");
        var response = mvc.perform(post(BASE + "/chat").header("X-API-Key", key).accept("text/event-stream")
            .contentType("application/json").content(json.writeValueAsBytes(Map.of("prompt", "test")))).andReturn();
        response.getAsyncResult(5000);
        var stream = response.getResponse().getContentAsString();
        assertTrue(stream.contains("event:plan.step"), stream);
        assertTrue(stream.contains("event:assistant.delta"), stream);
        assertTrue(stream.contains("event:session.completed"), stream);
        var parts = List.of(Map.of("kind", "text", "text", "test"));
        var body = Map.of("jsonrpc", "2.0", "method", "message/stream", "id", 8, "params", Map.of("message", Map.of("parts", parts)));
        var a2a = mvc.perform(post(BASE + "/a2a").header("X-API-Key", key).contentType("application/json")
            .content(json.writeValueAsBytes(body))).andReturn();
        a2a.getAsyncResult(5000);
        var events = a2a.getResponse().getContentAsString();
        assertTrue(events.contains("artifact-update"), events);
        assertTrue(events.contains("completed"), events);
    }

    @Test
    void proxiesA2aAndMcpDownstreams() throws Exception {
        server.createContext("/rpc", exchange -> {
            try (exchange) {
                var rpc = json.readTree(exchange.getRequestBody().readAllBytes());
                var method = rpc.path("method").asString();
                if ("notifications/initialized".equals(method)) {
                    exchange.sendResponseHeaders(202, -1);
                    return;
                }
                Object result = switch (method) {
                    case "message/stream" -> Map.of("status", Map.of("state", "completed"),
                        "artifacts", List.of(Map.of("parts", List.of(Map.of("kind", "text", "text", "remote-a2a")))));
                    case "initialize" -> Map.of("protocolVersion", "2025-03-26");
                    case "tools/list" -> Map.of("tools", List.of(Map.of("name", "call")));
                    case "tools/call" -> Map.of("content", List.of(Map.of("type", "text", "text", "remote-mcp")));
                    default -> throw new IllegalArgumentException(method);
                };
                byte[] bytes = json.writeValueAsBytes(Map.of("jsonrpc", "2.0", "id", rpc.get("id"), "result", result));
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        for (String protocol : List.of("A2A", "MCP")) {
            db.update("update ma_agent set agent_type='EXTERNAL',protocol=?,endpoint_url=? where id=1",
                protocol, "http://127.0.0.1:" + server.getAddress().getPort() + "/rpc");
            var output = send("/chat", Map.of("prompt", "go"));
            assertEquals("remote-" + protocol.toLowerCase(Locale.ROOT), output.path("data").path("content").asString());
        }
    }

    @Test
    void workspaceAndManagementUseRealVisibilityAndPublication() throws Exception {
        rule("GLOBAL", 0L, 4L, 100);
        rule("USER", 7L, 5L, 1);
        db.execute("update ma_agent set scope_type='ROLE' where id=5");
        assertNotNull(defaults.listRules("USER").getFirst().getVisibleWarning());
        db.execute("insert into ma_resource_auth(id,resource_type,resource_id,target_type,target_id) values(1,'AGENT',5,'ROLE',9)");
        assertNull(defaults.listRules("USER").getFirst().getVisibleWarning());
        send("/chat", Map.of("prompt", "test"));
        db.execute("insert into ma_session(id,session_key,user_id,main_agent_id) values(1,'private',7,1)");
        try (var login = mockStatic(LoginHelper.class)) {
            var user = new LoginUser();
            user.setUserId(7L);
            user.setDeptId(30L);
            login.when(LoginHelper::getLoginUser).thenReturn(user);
            login.when(LoginHelper::getUserId).thenReturn(7L);
            var mains = auth.availableMain();
            assertEquals(4L, mains.getFirst().getId());
            assertTrue(mains.getFirst().getIsDefault());
            assertTrue(mains.stream().skip(1).noneMatch(MaAgentVo::getIsDefault));
            assertFalse(mains.stream().anyMatch(a -> a.getId() == 5L));
            var page = workspace.queryPageList(new MaSessionBo(), new PageQuery(20, 1));
            assertEquals(1, page.getRows().size());
            assertEquals("private", page.getRows().iterator().next().getSessionKey());
            var list = management.queryPageList(new MaAgentBo(), new PageQuery(20, 1));
            var bot = list.getRows().stream().filter(a -> a.getId() == 1L).findFirst().orElseThrow();
            assertEquals("1", bot.getPublishEnabled());
            assertEquals(List.of("A2A", "HTTP_SSE", "MCP"), bot.getPublishProtocols());
        }
    }
}
