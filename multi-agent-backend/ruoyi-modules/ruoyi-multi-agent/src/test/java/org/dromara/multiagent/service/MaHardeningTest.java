package org.dromara.multiagent.service;

import cn.hutool.extra.spring.SpringUtil;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.github.linpeilie.Converter;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.vo.InternalUserClaims;
import org.dromara.multiagent.domain.vo.MaChatTurn;
import org.dromara.multiagent.domain.vo.MaSessionFileVo;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.impl.MaSessionFileServiceImpl;
import org.dromara.multiagent.service.impl.MaUsageStatsServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 验证重启自愈、流式产物保存与多来源 Token 记账（纯 H2 SQL 闭环，无 Mock 依赖）。 */
class MaHardeningTest {

    private SqlSession sql;
    private MaSessionMapper sessionMapper;
    private MaMessageMapper messageMapper;
    private MaExecutionTraceMapper traceMapper;
    private MaSessionFileMapper fileMapper;
    private MaUsageLogMapper usageLogMapper;
    private MaModelMapper modelMapper;

    @BeforeAll
    static void initConverter() {
        StaticApplicationContext context = new StaticApplicationContext();
        context.getBeanFactory().registerSingleton("converter", new Converter());
        context.refresh();
        new SpringUtil().setApplicationContext(context);
    }

    @BeforeEach
    void setUp() throws Exception {
        var source = new UnpooledDataSource("org.h2.Driver", "jdbc:h2:mem:hardening_" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (var input = getClass().getResourceAsStream("/multi-agent-schema.sql");
             Connection connection = source.getConnection();
             Statement statement = connection.createStatement()) {
            assertNotNull(input);
            for (String command : new String(input.readAllBytes(), StandardCharsets.UTF_8).split(";")) {
                if (!command.isBlank()) {
                    statement.execute(command);
                }
            }
        }
        var configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("h2", new JdbcTransactionFactory(), source));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(MaSessionMapper.class);
        configuration.addMapper(MaMessageMapper.class);
        configuration.addMapper(MaExecutionTraceMapper.class);
        configuration.addMapper(MaSessionFileMapper.class);
        configuration.addMapper(MaUsageLogMapper.class);
        configuration.addMapper(MaModelMapper.class);
        sql = new MybatisSqlSessionFactoryBuilder().build(configuration).openSession(true);
        sessionMapper = sql.getMapper(MaSessionMapper.class);
        messageMapper = sql.getMapper(MaMessageMapper.class);
        traceMapper = sql.getMapper(MaExecutionTraceMapper.class);
        fileMapper = sql.getMapper(MaSessionFileMapper.class);
        usageLogMapper = sql.getMapper(MaUsageLogMapper.class);
        modelMapper = sql.getMapper(MaModelMapper.class);
    }

    @AfterEach
    void tearDown() {
        if (sql != null) {
            sql.close();
        }
    }

    @Test
    void recoverStaleRunsAndForceUnlockReleaseOrphanRunningSessions() throws Exception {
        try (Statement st = sql.getConnection().createStatement()) {
            st.execute("INSERT INTO ma_session(id,session_key,user_id,dept_id,main_agent_id,title,sandbox_status,last_active_time,del_flag) "
                + "VALUES(1,'sk-1',10,100,1,'测试1','RUNNING',TIMESTAMP '2026-01-01 00:00:00','0'),"
                + "(2,'sk-2',10,100,1,'测试2','RUNNING',CURRENT_TIMESTAMP,'0')");
            st.execute("INSERT INTO ma_message(id,session_id,user_id,role,status,content,trace_id) "
                + "VALUES(11,1,10,'ASSISTANT','RUNNING','','t1'),(12,2,10,'ASSISTANT','RUNNING','','t2')");
            st.execute("INSERT INTO ma_execution_trace(id,session_id,message_id,user_id,trace_id,span_id,span_type,target_name,status) "
                + "VALUES(21,1,11,10,'t1','sp1','TOOL','script_exec','RUNNING')");
        }
        MaChatPersistenceService persistence = new MaChatPersistenceService(null, sessionMapper, messageMapper);
        ReflectionTestUtils.setField(persistence, "traceMapper", traceMapper);

        List<MaSession> stale = persistence.listStaleRunningSessions(LocalDateTime.now().minusHours(1));
        assertEquals(1, stale.size());
        assertEquals(1L, stale.getFirst().getId());

        int unlocked = persistence.forceUnlockSession(1L, 10L, "CANCELLED", "手动解锁");
        assertEquals(1, unlocked);
        assertEquals("IDLE", sessionMapper.selectById(1L).getSandboxStatus());
        assertEquals("CANCELLED", messageMapper.selectById(11L).getStatus());
        assertEquals("CANCELLED", traceMapper.selectById(21L).getStatus());

        int recovered = persistence.recoverStaleRuns("服务重启中断");
        assertEquals(1, recovered);
        assertEquals("IDLE", sessionMapper.selectById(2L).getSandboxStatus());
        assertEquals("FAILED", messageMapper.selectById(12L).getStatus());
        assertEquals("服务重启中断", messageMapper.selectById(12L).getErrorMsg());
    }

    @Test
    void saveOutputStreamValidatesSha256AndStoresWithoutBase64(@TempDir Path tempDir) throws Exception {
        try (Statement st = sql.getConnection().createStatement()) {
            st.execute("INSERT INTO ma_session(id,session_key,user_id,dept_id,main_agent_id,title,sandbox_status,del_flag) "
                + "VALUES(5,'sk-stream',10,100,1,'流式产物','RUNNING','0')");
            st.execute("INSERT INTO ma_message(id,session_id,user_id,role,status,content,trace_id) "
                + "VALUES(50,5,10,'ASSISTANT','RUNNING','','tr-5')");
        }
        MaSessionFileServiceImpl service = new MaSessionFileServiceImpl(fileMapper, null, sessionMapper, messageMapper);
        ReflectionTestUtils.setField(service, "storageMode", "local");
        ReflectionTestUtils.setField(service, "localStorageDir", tempDir.toString());

        byte[] content = "hello-streaming-artifact-payload".getBytes(StandardCharsets.UTF_8);
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        MockMultipartFile multipart = new MockMultipartFile("file", "report.txt", "text/plain", content);
        InternalUserClaims claims = new InternalUserClaims(10L, 100L, List.of(2L), "sk-stream", "tr-5");

        MaSessionFileVo saved = service.saveOutputStream(
            "sk-stream", 10L, "tr-5", "report.txt", "/workspace/outputs/report.txt",
            "text/plain", (long) content.length, sha, multipart, claims);
        assertNotNull(saved.getId());
        assertEquals("report.txt", saved.getFileName());
        MaSessionFile row = fileMapper.selectById(saved.getId());
        assertEquals(50L, row.getMessageId());
        assertArrayEquals(content, Files.readAllBytes(Path.of(row.getStoragePath())));

        // 校验哈希不匹配被拒绝
        assertThrows(ServiceException.class, () -> service.saveOutputStream(
            "sk-stream", 10L, "tr-5", "bad.txt", "/workspace/outputs/bad.txt",
            "text/plain", (long) content.length, "0000", multipart, claims));
    }

    @Test
    void usageStatsRecordsChatSubagentCompactAndMemoryExtractSeparately() throws Exception {
        try (Statement st = sql.getConnection().createStatement()) {
            st.execute("INSERT INTO ma_session(id,session_key,user_id,dept_id,main_agent_id,title,sandbox_status,del_flag) "
                + "VALUES(9,'sk-usage',10,100,1,'多源记账','IDLE','0')");
            st.execute("INSERT INTO ma_model(id,model_name,model_code,provider,base_url,context_window,input_price_per_million,output_price_per_million,cache_read_price_per_million,status,del_flag) "
                + "VALUES(1,'主模型','main-m','openai','http://127.0.0.1/v1',131072,2.0000,8.0000,0.5000,'0','0'),"
                + "(2,'子模型','sub-m','openai','http://127.0.0.1/v1',131072,4.0000,12.0000,1.0000,'0','0')");
        }
        MaUsageStatsServiceImpl stats = new MaUsageStatsServiceImpl(
            usageLogMapper, modelMapper, sessionMapper, emptyProvider(), emptyProvider());

        MaSession session = sessionMapper.selectById(9L);
        MaMessage msg = new MaMessage();
        msg.setId(900L);
        msg.setSessionId(9L);
        msg.setUserId(10L);
        msg.setPromptTokens(1000);
        msg.setCompletionTokens(500);
        msg.setCacheReadTokens(200);
        msg.setStepCount(2);
        msg.setCostMs(1200L);
        msg.setStatus("DONE");

        MaModel mainModel = modelMapper.selectById(1L);
        JsonMapper mapper = JsonMapper.builder().build();
        JsonNode breakdown = mapper.readTree("""
            [
              {"source":"SUBAGENT","sourceCode":"ppt-document-sub","model":"sub-m","promptTokens":5000,"completionTokens":1000,"cacheReadTokens":1000,"steps":4,"costMs":8000},
              {"source":"COMPACT","sourceCode":"threshold","model":"main-m","promptTokens":2000,"completionTokens":300,"cacheReadTokens":0,"steps":1,"costMs":900}
            ]
            """);

        stats.recordTurnUsage(new MaChatTurn(session, msg, "tr-9"), mainModel, 100L, breakdown);
        // 同一 messageId 重复调用必须整轮幂等跳过（主 CHAT 与子 breakdown 均不重复写入）
        stats.recordTurnUsage(new MaChatTurn(session, msg, "tr-9"), mainModel, 100L, breakdown);
        stats.recordAuxiliaryUsage(session, 100L, mainModel, 900L, "tr-9", "MEMORY_EXTRACT", "auto",
            "main-m", 800L, 120L, 0L, 1, 400L, "DONE");

        List<MaUsageLog> rows = usageLogMapper.selectList(null);
        assertEquals(4, rows.size());
        assertTrue(rows.stream().anyMatch(r -> "CHAT".equals(r.getUsageType()) && r.getTotalTokens() == 1500L));
        MaUsageLog subRow = rows.stream().filter(r -> "SUBAGENT".equals(r.getUsageType())).findFirst().orElseThrow();
        assertEquals("ppt-document-sub", subRow.getSourceCode());
        assertEquals("sub-m", subRow.getModelCode());
        assertEquals(6000L, subRow.getTotalTokens());
        // sub-m 单价: (4000*4 + 1000*1 + 1000*12) / 1e6 = 0.029000
        assertEquals(0, new BigDecimal("0.029000").compareTo(subRow.getEstimatedCost()));
        assertTrue(rows.stream().anyMatch(r -> "COMPACT".equals(r.getUsageType()) && "threshold".equals(r.getSourceCode())));
        assertTrue(rows.stream().anyMatch(r -> "MEMORY_EXTRACT".equals(r.getUsageType()) && "auto".equals(r.getSourceCode())));

        // 统计总览、部门与用户维度：对话调用轮次只算 CHAT(=1)，Token 汇总全量(=10720)
        var summary = stats.querySummary(new org.dromara.multiagent.domain.bo.MaUsageQueryBo());
        assertEquals(1L, summary.requestCount());
        assertEquals(10720L, summary.totalTokens());
        var pq = new org.dromara.common.mybatis.core.page.PageQuery();
        pq.setPageNum(1); pq.setPageSize(10);
        var deptRow = stats.queryDeptPage(new org.dromara.multiagent.domain.bo.MaUsageQueryBo(), pq).getRows().iterator().next();
        assertEquals(1L, deptRow.getRequestCount());
        assertEquals(10720L, deptRow.getTotalTokens());
        var userRow = stats.queryUserPage(new org.dromara.multiagent.domain.bo.MaUsageQueryBo(), pq).getRows().iterator().next();
        assertEquals(1L, userRow.getRequestCount());
        assertEquals(10720L, userRow.getTotalTokens());
    }

    @Test
    void usageStatsRollsBackWholeTurnWhenBreakdownInsertFailsAndSucceedsOnRetry() throws Exception {
        var txSource = new UnpooledDataSource("org.h2.Driver", "jdbc:h2:mem:hardening_tx_" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (var input = getClass().getResourceAsStream("/multi-agent-schema.sql");
             Connection conn = txSource.getConnection();
             Statement st = conn.createStatement()) {
            assertNotNull(input);
            for (String command : new String(input.readAllBytes(), StandardCharsets.UTF_8).split(";")) {
                if (!command.isBlank()) {
                    st.execute(command);
                }
            }
            st.execute("INSERT INTO ma_session(id,session_key,user_id,dept_id,main_agent_id,title,sandbox_status,del_flag) "
                + "VALUES(10,'sk-tx',10,100,1,'事务回滚测试','IDLE','0')");
            st.execute("INSERT INTO ma_model(id,model_name,model_code,provider,base_url,context_window,input_price_per_million,output_price_per_million,cache_read_price_per_million,status,del_flag) "
                + "VALUES(1,'主模型','main-m','openai','http://127.0.0.1/v1',131072,2.0000,8.0000,0.5000,'0','0'),"
                + "(2,'子模型','sub-m','openai','http://127.0.0.1/v1',131072,4.0000,12.0000,1.0000,'0','0')");
            // 强制 SUBAGENT 行写入失败，验证已写入的主 CHAT 行随事务一起回滚
            st.execute("ALTER TABLE ma_usage_log ADD CONSTRAINT chk_block_subagent CHECK (usage_type <> 'SUBAGENT')");
        }
        var txConfig = new MybatisConfiguration();
        txConfig.setEnvironment(new Environment("h2-tx", new SpringManagedTransactionFactory(), txSource));
        txConfig.setMapUnderscoreToCamelCase(true);
        txConfig.addMapper(MaSessionMapper.class);
        txConfig.addMapper(MaUsageLogMapper.class);
        txConfig.addMapper(MaModelMapper.class);
        var factory = new MybatisSqlSessionFactoryBuilder().build(txConfig);
        var template = new SqlSessionTemplate(factory);
        var txManager = new DataSourceTransactionManager(txSource);

        MaUsageLogMapper txUsageMapper = template.getMapper(MaUsageLogMapper.class);
        MaModelMapper txModelMapper = template.getMapper(MaModelMapper.class);
        MaSessionMapper txSessionMapper = template.getMapper(MaSessionMapper.class);

        MaUsageStatsServiceImpl stats = new MaUsageStatsServiceImpl(
            txUsageMapper, txModelMapper, txSessionMapper, emptyProvider(), emptyProvider());
        ReflectionTestUtils.setField(stats, "transactionManager", txManager);

        MaSession session = txSessionMapper.selectById(10L);
        MaMessage msg = new MaMessage();
        msg.setId(1001L);
        msg.setSessionId(10L);
        msg.setUserId(10L);
        msg.setPromptTokens(1000);
        msg.setCompletionTokens(500);
        msg.setCacheReadTokens(0);
        msg.setStepCount(2);
        msg.setCostMs(1000L);
        msg.setStatus("DONE");

        MaModel mainModel = txModelMapper.selectById(1L);
        JsonNode breakdown = JsonMapper.builder().build().readTree("""
            [{"source":"SUBAGENT","sourceCode":"ppt-document-sub","model":"sub-m","promptTokens":5000,"completionTokens":1000,"cacheReadTokens":0,"steps":3,"costMs":5000}]
            """);

        // 第 1 次写入：SUBAGENT 触发约束失败，主 CHAT 必须同步回滚，不留半截数据
        stats.recordTurnUsage(new MaChatTurn(session, msg, "tr-tx"), mainModel, 100L, breakdown);
        assertEquals(0, txUsageMapper.selectList(null).size());

        // 解除约束后重新写入：整轮成功落库；再次调用保持幂等
        try (Connection conn = txSource.getConnection(); Statement st = conn.createStatement()) {
            st.execute("ALTER TABLE ma_usage_log DROP CONSTRAINT chk_block_subagent");
        }
        stats.recordTurnUsage(new MaChatTurn(session, msg, "tr-tx"), mainModel, 100L, breakdown);
        stats.recordTurnUsage(new MaChatTurn(session, msg, "tr-tx"), mainModel, 100L, breakdown);

        List<MaUsageLog> rows = txUsageMapper.selectList(null);
        assertEquals(2, rows.size());
        var summary = stats.querySummary(new org.dromara.multiagent.domain.bo.MaUsageQueryBo());
        assertEquals(1L, summary.requestCount());
        assertEquals(7500L, summary.totalTokens());
    }

    private static <T> ObjectProvider<T> emptyProvider() {
        return new ObjectProvider<>() {
            @Override public T getObject() { return null; }
            @Override public T getObject(Object... args) { return null; }
            @Override public T getIfAvailable() { return null; }
            @Override public T getIfUnique() { return null; }
        };
    }
}
