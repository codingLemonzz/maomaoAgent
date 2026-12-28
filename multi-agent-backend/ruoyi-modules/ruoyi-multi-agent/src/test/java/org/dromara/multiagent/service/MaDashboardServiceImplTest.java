package org.dromara.multiagent.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.dromara.multiagent.domain.vo.MaDashboardOverviewVo.*;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.impl.MaDashboardServiceImpl;
import org.dromara.system.api.UserService;
import org.dromara.system.api.domain.UserDTO;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 使用真实 Mapper/H2 验证统计 SQL、逻辑删除及响应边界。 */
class MaDashboardServiceImplTest {
    private SqlSession sql;
    private Connection connection;
    private MaDashboardServiceImpl service;
    private DefaultListableBeanFactory beans;
    private final LocalDate today = LocalDate.now();

    @BeforeEach
    void open() throws Exception {
        var source = new UnpooledDataSource("org.h2.Driver", "jdbc:h2:mem:dashboard_" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        connection = source.getConnection();
        try (var input = getClass().getResourceAsStream("/multi-agent-schema.sql");
             var statement = connection.createStatement()) {
            for (String ddl : new String(Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8).split(";")) {
                if (!ddl.isBlank()) { statement.execute(ddl); }
            }
        }
        var config = new MybatisConfiguration();
        config.setEnvironment(new Environment("h2", new JdbcTransactionFactory(), source));
        config.setMapUnderscoreToCamelCase(true);
        GlobalConfigUtils.setGlobalConfig(config, new GlobalConfig().setDbConfig(new GlobalConfig.DbConfig()
            .setLogicDeleteValue("1").setLogicNotDeleteValue("0")));
        for (Class<?> mapper : List.of(MaSessionMapper.class, MaMessageMapper.class, MaExecutionTraceMapper.class,
            MaAgentMapper.class, MaSkillMapper.class, MaMcpServerMapper.class, MaModelMapper.class, MaUserMemoryMapper.class)) {
            config.addMapper(mapper);
        }
        sql = new MybatisSqlSessionFactoryBuilder().build(config).openSession(true);
        beans = new DefaultListableBeanFactory();
        service = new MaDashboardServiceImpl(sql.getMapper(MaSessionMapper.class), sql.getMapper(MaMessageMapper.class),
            sql.getMapper(MaExecutionTraceMapper.class), sql.getMapper(MaAgentMapper.class), sql.getMapper(MaSkillMapper.class),
            sql.getMapper(MaMcpServerMapper.class), sql.getMapper(MaModelMapper.class), sql.getMapper(MaUserMemoryMapper.class),
            JsonMapper.builder().build(), beans.getBeanProvider(UserService.class));
    }

    @AfterEach
    void close() throws Exception {
        if (sql != null) { sql.close(); }
        if (connection != null) { connection.close(); }
    }

    @Test
    void emptyDatabaseReturnsZerosAndFourteenContinuousDaysWithoutNulls() {
        var result = service.overview(null);
        assertEquals(new Summary(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0), result.summary());
        assertEquals(14, result.dailyTrend().size());
        for (int i = 0; i < 14; i++) {
            assertEquals(new DailyTrend(today.minusDays(13 - i).toString(), 0, 0, 0, 0), result.dailyTrend().get(i));
        }
        assertEquals(List.of(), result.modelDistribution());
        assertEquals(List.of(), result.toolUsageTop());
        assertEquals(List.of(), result.recentSessions());
        assertFalse(JsonMapper.builder().build().writeValueAsString(result).contains(":null"));
    }

    @ParameterizedTest
    @CsvSource({"-2147483648,7", "0,7", "7,7", "14,14", "30,30", "2147483647,30"})
    void clampsDaysToSevenThroughThirty(int requested, int expected) {
        var trend = service.overview(requested).dailyTrend();
        assertEquals(expected, trend.size());
        assertEquals(today.minusDays(expected - 1L).toString(), trend.getFirst().date());
        assertEquals(today.toString(), trend.getLast().date());
    }

    @Test
    void totalsUseLongTokensAndAssistantLatencyAndExcludeDeletedSessions() throws Exception {
        session(1, 10, today.atStartOfDay(), today.atTime(12, 0), "0");
        session(2, 20, today.minusDays(1).atStartOfDay(), today.atTime(11, 0), "0");
        session(3, 30, today.atStartOfDay(), today.atTime(13, 0), "1");
        message(1, 1, "ASSISTANT", 2_000_000_000, 20, 500_000_000, 100L, today.atStartOfDay());
        message(2, 2, "ASSISTANT", 2_000_000_000, 30, 500_000_000, 300L, today.minusDays(1).atTime(23, 59));
        message(3, 1, "USER", null, null, null, 9000L, today.atTime(1, 0));
        message(4, 3, "ASSISTANT", 1000, 1000, 1000, 9000L, today.atStartOfDay());
        var result = service.overview(14);
        var summary = result.summary();
        assertEquals(2, summary.totalSessions()); assertEquals(1, summary.todaySessions());
        assertEquals(3, summary.totalMessages()); assertEquals(2, summary.todayMessages());
        assertEquals(4_000_000_000L, summary.totalPromptTokens());
        assertEquals(50, summary.totalCompletionTokens());
        assertEquals(1_000_000_000L, summary.totalCacheReadTokens());
        assertEquals(25.0, summary.cacheHitRate()); assertEquals(200, summary.avgCostMs());
        assertEquals(2, summary.activeUsers7d());
        assertEquals(new DailyTrend(today.toString(), 1, 2, 2_000_000_000L, 20), result.dailyTrend().getLast());
    }

    @Test
    void dailyTrendIncludesBothBoundariesAndFillsGaps() throws Exception {
        var first = today.minusDays(13).atStartOfDay();
        session(1, 10, first, first, "0");
        session(2, 10, today.atTime(23, 59, 59), today.atTime(23, 59, 59), "0");
        session(3, 10, first.minusSeconds(1), first.minusSeconds(1), "0");
        session(4, 10, today.plusDays(1).atStartOfDay(), today.plusDays(1).atStartOfDay(), "0");
        message(1, 1, "ASSISTANT", 100, 20, 0, 0L, first);
        message(2, 2, "ASSISTANT", 200, 30, 0, 0L, today.atTime(23, 59, 59));
        message(3, 3, "ASSISTANT", 300, 40, 0, 0L, first.minusSeconds(1));
        message(4, 4, "ASSISTANT", 400, 50, 0, 0L, today.plusDays(1).atStartOfDay());
        var result = service.overview(14);
        assertEquals(new DailyTrend(first.toLocalDate().toString(), 1, 1, 100, 20), result.dailyTrend().getFirst());
        assertEquals(new DailyTrend(today.toString(), 1, 1, 200, 30), result.dailyTrend().getLast());
        assertTrue(result.dailyTrend().subList(1, 13).stream().allMatch(day -> day.sessions() == 0 && day.messages() == 0));
        assertEquals(1, result.summary().todaySessions());
        assertEquals(1, result.summary().todayMessages());
    }

    @Test
    void activeUsersAreDistinctAndLimitedToSevenCalendarDays() throws Exception {
        session(1, 10, today.minusDays(20).atStartOfDay(), today.minusDays(6).atStartOfDay(), "0");
        session(2, 10, today.atStartOfDay(), today.atStartOfDay(), "0");
        session(3, 20, today.atStartOfDay(), today.atStartOfDay(), "0");
        session(4, 30, today.atStartOfDay(), today.minusDays(6).atStartOfDay().minusSeconds(1), "0");
        session(5, 40, today.atStartOfDay(), today.plusDays(1).atStartOfDay(), "0");
        session(6, 50, today.atStartOfDay(), today.atStartOfDay(), "1");
        assertEquals(2, service.overview(7).summary().activeUsers7d());
    }

    @Test
    void zeroPromptAndNullMetricsAreSafe() throws Exception {
        session(1, 10, today.atStartOfDay(), today.atStartOfDay(), "0");
        message(1, 1, "ASSISTANT", null, null, 10, null, today.atStartOfDay());
        var summary = service.overview(14).summary();
        assertEquals(0, summary.totalPromptTokens()); assertEquals(0, summary.totalCompletionTokens());
        assertEquals(0, summary.cacheHitRate()); assertEquals(0, summary.avgCostMs());
    }

    @Test
    void modelNamesMergeStepsAndMetadataWithoutRepeatingMessageTotals() throws Exception {
        session(1, 10, today.atStartOfDay(), today.atStartOfDay(), "0");
        session(2, 20, today.atStartOfDay(), today.atStartOfDay(), "1");
        trace(1, 1, "MODEL", "Qwen · Step 1", "SUCCESS", 10L, "{\"promptTokens\":100,\"completionTokens\":20}");
        trace(2, 1, "MODEL", "Qwen · Step 2", "SUCCESS", 10L,
            "{\"model\":\"Qwen\",\"usage\":{\"prompt_tokens\":200,\"completion_tokens\":30}}");
        trace(3, 1, "MODEL", "other · Step 3", "SUCCESS", 10L, "{\"model\":\"Qwen\",\"promptTokens\":50}");
        trace(4, 1, "MODEL", "Legacy · Step 1", "SUCCESS", 10L, "invalid-json");
        trace(5, 2, "MODEL", "Deleted", "SUCCESS", 10L, "{\"promptTokens\":999}");
        trace(6, 1, "CONTEXT", "context", "SUCCESS", 10L, null);
        var result = service.overview(14);
        assertEquals(List.of(new ModelDistribution("Qwen", 3, 350, 50, 400),
            new ModelDistribution("Legacy", 1, 0, 0, 0)), result.modelDistribution());
        assertEquals(0, result.summary().totalPromptTokens());
        assertEquals(List.of(), result.toolUsageTop());
    }

    @Test
    void fallbackUsesOnlyEnabledUndeletedModelsAndAssetCountsIgnoreDeletedRows() throws Exception {
        execute("INSERT INTO ma_agent(id,agent_code,agent_name,del_flag) VALUES(1,'a','a','0'),(2,'b','b','1')");
        execute("INSERT INTO ma_skill(id,skill_key,skill_name,skill_md_content,del_flag) VALUES(1,'a','a','','0'),(2,'b','b','','1')");
        execute("INSERT INTO ma_mcp_server(id,mcp_code,mcp_name,endpoint_url,del_flag) VALUES(1,'a','a','http://localhost','0'),(2,'b','b','http://localhost','1')");
        execute("INSERT INTO ma_model(id,model_code,model_name,status,del_flag) VALUES(1,'a','Enabled','0','0'),(2,'b','Disabled','1','0'),(3,'c','Deleted','0','1')");
        execute("INSERT INTO ma_user_memory(id,user_id,content,del_flag) VALUES(1,10,'a','0'),(2,10,'b','1')");
        var result = service.overview(14);
        assertEquals(List.of(new ModelDistribution("Enabled", 0, 0, 0, 0)), result.modelDistribution());
        assertEquals(1, result.summary().agentCount()); assertEquals(1, result.summary().skillCount());
        assertEquals(1, result.summary().mcpCount()); assertEquals(2, result.summary().modelCount());
        assertEquals(1, result.summary().memoryCount());
    }

    @Test
    void authMigrationIsRepeatableAndGrantsOnlyWorkspaceMenus() throws Exception {
        execute("CREATE TABLE sys_config(config_key VARCHAR(100) PRIMARY KEY,config_value VARCHAR(100))");
        execute("CREATE TABLE sys_menu(menu_id BIGINT PRIMARY KEY,visible CHAR(1),perms VARCHAR(100))");
        execute("CREATE TABLE sys_role(role_id BIGINT PRIMARY KEY,role_name VARCHAR(100),role_key VARCHAR(100),role_sort INT,data_scope CHAR(1),menu_check_strictly INT,dept_check_strictly INT,status CHAR(1),del_flag CHAR(1),create_by BIGINT,create_time TIMESTAMP,remark VARCHAR(255))");
        execute("CREATE TABLE sys_role_menu(role_id BIGINT,menu_id BIGINT,PRIMARY KEY(role_id,menu_id))");
        execute("INSERT INTO sys_config VALUES('sys.account.registerUser','false')");
        execute("INSERT INTO sys_menu VALUES(1769000000000000010,'0','multiAgent:session:use'),(1769000000000000011,'0','multiAgent:session:use'),(1,'0','system:user:list')");
        Path directory = Path.of("").toAbsolutePath();
        while (directory != null && !Files.exists(directory.resolve("docs/sql/20261221_auth_and_dashboard.sql"))) {
            directory = directory.getParent();
        }
        assertNotNull(directory, "未找到 SQL 增量迁移文件");
        String migration = Files.readString(directory.resolve("docs/sql/20261221_auth_and_dashboard.sql"));
        for (int i = 0; i < 2; i++) {
            for (String statement : migration.split(";")) {
                if (!statement.isBlank()) { execute(statement); }
            }
        }
        try (var statement = connection.createStatement()) {
            try (var rows = statement.executeQuery("SELECT config_value FROM sys_config WHERE config_key='sys.account.registerUser'")) {
                assertTrue(rows.next()); assertEquals("true", rows.getString(1));
            }
            try (var rows = statement.executeQuery("SELECT visible FROM sys_menu WHERE menu_id=1769000000000000010")) {
                assertTrue(rows.next()); assertEquals("1", rows.getString(1));
            }
            try (var rows = statement.executeQuery("SELECT r.role_key,r.status,r.del_flag,m.perms FROM sys_role r JOIN sys_role_menu rm ON rm.role_id=r.role_id JOIN sys_menu m ON m.menu_id=rm.menu_id")) {
                int count = 0;
                while (rows.next()) {
                    count++;
                    assertEquals("workspace_user", rows.getString(1)); assertEquals("0", rows.getString(2));
                    assertEquals("0", rows.getString(3)); assertEquals("multiAgent:session:use", rows.getString(4));
                }
                assertEquals(2, count);
            }
        }
    }

    @Test
    void toolTopTenSortsCallsAndComputesSuccessAndAverageByNameAndType() throws Exception {
        session(1, 10, today.atStartOfDay(), today.atStartOfDay(), "0");
        session(2, 20, today.atStartOfDay(), today.atStartOfDay(), "1");
        trace(1, 1, "SCRIPT", "script_exec", "SUCCESS", 100L, null);
        trace(2, 1, "SCRIPT", "script_exec", "SUCCESS", 200L, null);
        trace(3, 1, "SCRIPT", "script_exec", "FAILED", 300L, null);
        trace(4, 1, "SCRIPT", "script_exec", "RUNNING", null, null);
        for (int i = 0; i < 12; i++) { trace(10 + i, 1, "TOOL", "tool-" + i, "SUCCESS", 50L, null); }
        trace(30, 2, "SCRIPT", "script_exec", "SUCCESS", 10000L, null);
        trace(31, 1, "CONTEXT", "context", "SUCCESS", 10000L, null);
        trace(32, 1, "MODEL", "model", "SUCCESS", 10000L, null);
        trace(33, 1, "MCP", "script_exec", "SUCCESS", 40L, null);
        var tools = service.overview(14).toolUsageTop();
        assertEquals(10, tools.size());
        assertEquals(new ToolUsage("script_exec", "SCRIPT", 4, 50, 200), tools.getFirst());
        assertTrue(tools.stream().anyMatch(tool -> tool.spanType().equals("MCP") && tool.calls() == 1));
        assertTrue(tools.stream().noneMatch(tool -> List.of("CONTEXT", "MODEL").contains(tool.spanType())));
        assertTrue(tools.subList(1, 10).stream().allMatch(tool -> tool.calls() == 1 && tool.successRate() == 100));
    }

    @Test
    void recentSessionsLimitToTenAndKeepIdsAndNullFieldsSafe() throws Exception {
        for (int i = 1; i <= 12; i++) { session(i, 10, today.atStartOfDay(), today.atTime(10, i), "0"); }
        session(13, 10, today.atStartOfDay(), today.atTime(23, 0), "1");
        execute("UPDATE ma_session SET id = ?,user_id = ?,sandbox_status = NULL WHERE id = 12", 1769000000000000123L, 1769000000000000456L);
        var recent = service.overview(14).recentSessions();
        assertEquals(10, recent.size());
        assertEquals("1769000000000000123", recent.getFirst().id());
        assertEquals("1769000000000000456", recent.getFirst().userId());
        assertEquals("", recent.getFirst().nickName());
        assertEquals("", recent.getFirst().userName());
        assertEquals("", recent.getFirst().sandboxStatus());
        assertEquals(today + " 10:12:00", recent.getFirst().lastActiveTime());
        assertEquals("3", recent.getLast().id());
        execute("UPDATE ma_session SET last_active_time = NULL WHERE id <> ?", 1769000000000000123L);
        assertFalse(JsonMapper.builder().build().writeValueAsString(service.overview(14)).contains(":null"));
    }

    @Test
    void recentSessionsBatchLoadNicknamesAndAccountsAndKeepMissingUsersEmpty() throws Exception {
        session(1, 10, today.atStartOfDay(), today.atTime(12, 0), "0");
        session(2, 10, today.atStartOfDay(), today.atTime(11, 0), "0");
        session(3, 20, today.atStartOfDay(), today.atTime(10, 0), "0");
        UserService users = mock(UserService.class);
        UserDTO user = new UserDTO();
        user.setUserId(10L);
        user.setNickName("测试员工");
        user.setUserName("employee");
        beans.registerSingleton("userService", users);
        when(users.selectListByIds(Set.of(10L, 20L))).thenReturn(List.of(user));
        var recent = service.overview(14).recentSessions();
        assertEquals("测试员工", recent.getFirst().nickName());
        assertEquals("employee", recent.getFirst().userName());
        assertEquals("测试员工", recent.get(1).nickName());
        assertEquals("", recent.getLast().nickName());
        assertEquals("", recent.getLast().userName());
        verify(users).selectListByIds(Set.of(10L, 20L));
        verifyNoMoreInteractions(users);
    }

    @Test
    void unavailableUserDetailsDoNotBreakDashboard() throws Exception {
        session(1, 10, today.atStartOfDay(), today.atStartOfDay(), "0");
        UserService users = mock(UserService.class);
        beans.registerSingleton("userService", users);
        when(users.selectListByIds(Set.of(10L))).thenThrow(new IllegalStateException("unavailable"));
        var recent = service.overview(14).recentSessions().getFirst();
        assertEquals("10", recent.userId());
        assertEquals("", recent.nickName());
        assertEquals("", recent.userName());
    }

    private void session(long id, long user, LocalDateTime created, LocalDateTime active, String deleted) throws Exception {
        execute("INSERT INTO ma_session(id,session_key,user_id,main_agent_id,create_time,last_active_time,del_flag) VALUES(?,?,?,1,?,?,?)",
            id, "session-" + id, user, created, active, deleted);
    }

    private void message(long id, long session, String role, Integer prompt, Integer completion, Integer cache,
                         Long cost, LocalDateTime created) throws Exception {
        execute("INSERT INTO ma_message(id,session_id,user_id,role,prompt_tokens,completion_tokens,cache_read_tokens,cost_ms,create_time) VALUES(?,?,10,?,?,?,?,?,?)",
            id, session, role, prompt, completion, cache, cost, created);
    }

    private void trace(long id, long session, String type, String name, String status, Long duration, String meta) throws Exception {
        execute("INSERT INTO ma_execution_trace(id,session_id,message_id,user_id,trace_id,span_id,span_type,target_name,status,duration_ms,meta_json) VALUES(?,?,1,10,'trace',?,?,?,?,?,?)",
            id, session, "span-" + id, type, name, status, duration, meta);
    }

    private void execute(String statement, Object... values) throws Exception {
        try (var prepared = connection.prepareStatement(statement)) {
            for (int i = 0; i < values.length; i++) { prepared.setObject(i + 1, values[i]); }
            prepared.executeUpdate();
        }
    }
}
