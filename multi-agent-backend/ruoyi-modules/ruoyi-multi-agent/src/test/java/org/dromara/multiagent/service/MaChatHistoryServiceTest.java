package org.dromara.multiagent.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.dromara.multiagent.domain.MaExecutionTrace;
import org.dromara.multiagent.domain.MaMessage;
import org.dromara.multiagent.domain.MaSession;
import org.dromara.multiagent.mapper.MaExecutionTraceMapper;
import org.dromara.multiagent.mapper.MaMessageMapper;
import org.junit.jupiter.api.*;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** 使用真实 SQL 验证历史消息和工具来源的双重归属约束。 */
class MaChatHistoryServiceTest {
    private SqlSession sql;
    private MaChatHistoryService service;
    private final MaSession session = new MaSession();

    @BeforeEach
    void initializeDatabase() throws Exception {
        var source = new UnpooledDataSource("org.h2.Driver", "jdbc:h2:mem:history_" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (var input = getClass().getResourceAsStream("/multi-agent-schema.sql");
             Connection connection = source.getConnection(); Statement statement = connection.createStatement()) {
            assertNotNull(input);
            for (String command : new String(input.readAllBytes(), StandardCharsets.UTF_8).split(";")) {
                if (!command.isBlank()) { statement.execute(command); }
            }
        }
        var configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("h2", new JdbcTransactionFactory(), source));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(MaMessageMapper.class);
        configuration.addMapper(MaExecutionTraceMapper.class);
        sql = new MybatisSqlSessionFactoryBuilder().build(configuration).openSession(true);
        service = new MaChatHistoryService(sql.getMapper(MaMessageMapper.class), sql.getMapper(MaExecutionTraceMapper.class));
        session.setId(1L); session.setUserId(10L);
    }

    @AfterEach
    void close() { if (sql != null) { sql.close(); } }

    @Test
    void isolatesOwnersAndSessionsAndFiltersCheckpointAndIncompleteMessagesInIdOrder() throws Exception {
        session.setCompactedSummary("已归并摘要"); session.setCompactedUntilMessageId(2L);
        try (Statement statement = sql.getConnection().createStatement()) {
            statement.execute("INSERT INTO ma_message(id,session_id,user_id,role,status,content) VALUES"
                + "(1,1,10,'USER','DONE','旧问题'),(2,1,10,'ASSISTANT','DONE','旧回答'),"
                + "(12,1,10,'ASSISTANT','FAILED','部分回答'),(3,1,10,'USER','DONE','新问题'),"
                + "(4,1,20,'USER','DONE','其他员工'),(5,2,10,'ASSISTANT','DONE','其他会话'),"
                + "(6,1,10,'USER','DONE','  '),(7,1,10,'USER','DONE',NULL),"
                + "(8,1,10,'ASSISTANT','RUNNING',''),(9,1,10,'ASSISTANT','RUNNING','未完成'),"
                + "(10,1,10,'ASSISTANT','FAILED',''),(11,1,10,'ASSISTANT','FAILED','  '),"
                + "(13,1,10,'ASSISTANT','DONE','完成回答'),(14,1,10,'ASSISTANT','CANCELLED','取消回答'),"
                + "(15,1,10,'SYSTEM','DONE','系统消息'),(16,1,10,'ASSISTANT','DONE',''),"
                + "(17,1,10,'ASSISTANT','CANCELLED',NULL)");
            statement.execute("INSERT INTO ma_execution_trace(id,session_id,message_id,user_id,trace_id,span_id,span_type,target_name) VALUES"
                + "(3,1,13,10,'t','s3','MCP','mcp_call'),(1,1,13,10,'t','s1','TOOL','web_fetch'),"
                + "(2,1,13,10,'t','s2','MODEL_STEP','noise'),(4,1,13,20,'t','s4','TOOL','foreign-owner'),"
                + "(5,2,13,10,'t','s5','TOOL','foreign-session'),(6,1,2,10,'t','s6','TOOL','compacted-trace')");
        }
        var payload = service.loadHistory(session);
        assertEquals("已归并摘要", payload.compactedSummary());
        assertEquals(List.of("3", "12", "13", "14", "16", "17"),
            payload.history().stream().map(item -> item.get("messageId")).toList());
        assertEquals("user", payload.history().getFirst().get("role"));
        assertFalse(payload.history().getFirst().containsKey("toolSummary"));
        assertEquals("assistant", payload.history().get(1).get("role"));
        assertEquals("部分回答", payload.history().get(1).get("content"));
        assertEquals("- web_fetch\n- mcp_call", payload.history().get(2).get("toolSummary"));
        assertEquals("", payload.history().getLast().get("content"));
    }

    @Test
    void capsLatestMeaningfulMessagesAt120AfterFilteringAndKeepsSnowflakeIdsAsStrings() throws Exception {
        long firstId = 2133809253834670000L;
        try (Statement statement = sql.getConnection().createStatement()) {
            for (int i = 0; i < 145; i++) {
                statement.execute("INSERT INTO ma_message(id,session_id,user_id,role,status,content) VALUES("
                    + (firstId + i) + ",1,10,'USER','DONE','问题')");
            }
            for (int i = 145; i < 280; i++) {
                statement.execute("INSERT INTO ma_message(id,session_id,user_id,role,status,content) VALUES("
                    + (firstId + i) + ",1,10,'ASSISTANT','RUNNING','')");
            }
        }
        var payload = service.loadHistory(session);
        assertNull(payload.compactedSummary());
        assertEquals(120, payload.history().size());
        assertEquals(Long.toString(firstId + 25), payload.history().getFirst().get("messageId"));
        assertEquals(Long.toString(firstId + 144), payload.history().getLast().get("messageId"));
    }

    @Test
    void attachesToolSourcesAndRedactsSignedQueriesSecretsAndBearerBeforeTruncation() {
        MaMessage message = new MaMessage();
        message.setId(1L); message.setSessionId(1L); message.setUserId(10L);
        message.setRole("ASSISTANT"); message.setStatus("DONE"); message.setContent("答案");
        sql.getMapper(MaMessageMapper.class).insert(message);
        var traces = sql.getMapper(MaExecutionTraceMapper.class);
        for (String type : List.of("TOOL", "MCP", "SKILL", "SCRIPT", "SUBAGENT", "FILE",
            "CONTEXT", "MODEL_STEP", "PLAN", "COMPACTION")) {
            MaExecutionTrace trace = new MaExecutionTrace();
            trace.setId((long) traces.selectCount(null) + 1); trace.setSessionId(1L); trace.setUserId(10L);
            trace.setMessageId(1L); trace.setTraceId("trace"); trace.setSpanId(type); trace.setSpanType(type);
            trace.setTargetName(type + " apiKey=target-secret");
            trace.setInputJson("{\"url\":\"https://source.example/paper?q=public\","
                + "\"file\":\"https://files.example/report?X-Amz-Credential=credential&X-Amz-Signature=signature\","
                + "\"apiKey\":\"api-secret\",\"nested\":{\"authSecret\":\"auth-secret\"}}");
            trace.setOutputSummary("来源 https://output.example/file?X-Amz-Signature=output-signature&other=hidden "
                + "Bearer " + "bearer-secret".repeat(30) + " apiKey=output-secret authSecret='quoted secret' "
                + "authSecret=Bearer auth-bearer-secret ok");
            traces.insert(trace);
        }
        var history = service.loadHistory(session).history();
        String summary = (String) history.getFirst().get("toolSummary");
        assertTrue(summary.length() <= 1500);
        assertTrue(summary.contains("https://source.example/paper?q=public"));
        assertTrue(summary.contains("https://files.example/report?<redacted>"));
        assertTrue(summary.contains("https://output.example/file?<redacted>"));
        assertTrue(summary.contains("Bearer <redacted>"));
        for (String secret : List.of("target-secret", "api-secret", "auth-secret", "output-secret", "quoted secret",
            "bearer-secret", "auth-bearer-secret", "credential", "signature", "hidden", "X-Amz-")) {
            assertFalse(summary.contains(secret), summary);
        }
        // 单独加载各个类型，避免 1500 字符上限掩盖后面的工具类型或噪声。
        for (String type : List.of("TOOL", "MCP", "SKILL", "SCRIPT", "SUBAGENT", "FILE",
            "CONTEXT", "MODEL_STEP", "PLAN", "COMPACTION")) {
            traces.delete(null);
            MaExecutionTrace trace = new MaExecutionTrace();
            trace.setSessionId(1L); trace.setUserId(10L); trace.setMessageId(1L);
            trace.setTraceId("t"); trace.setSpanId(type); trace.setSpanType(type); trace.setTargetName(type);
            trace.setInputJson("doc-parser / create_translation_task"); trace.setOutputSummary("结果".repeat(200));
            traces.insert(trace);
            var item = service.loadHistory(session).history().getFirst();
            if (Set.of("CONTEXT", "MODEL_STEP", "PLAN", "COMPACTION").contains(type)) {
                assertFalse(item.containsKey("toolSummary"));
            } else {
                String toolSummary = (String) item.get("toolSummary");
                assertEquals("- " + type + ": doc-parser / create_translation_task -> " + "结果".repeat(90), toolSummary);
            }
        }
    }

    @Test
    void emptyHistoryPreservesSummaryAndCheckpointMayCoverAllRows() {
        assertTrue(service.loadHistory(session).history().isEmpty());
        MaMessage message = new MaMessage(); message.setId(1L); message.setSessionId(1L); message.setUserId(10L);
        message.setRole("USER"); message.setContent("旧问题");
        sql.getMapper(MaMessageMapper.class).insert(message);
        session.setCompactedSummary("摘要"); session.setCompactedUntilMessageId(1L);
        var payload = service.loadHistory(session);
        assertEquals("摘要", payload.compactedSummary());
        assertTrue(payload.history().isEmpty());
    }
}
