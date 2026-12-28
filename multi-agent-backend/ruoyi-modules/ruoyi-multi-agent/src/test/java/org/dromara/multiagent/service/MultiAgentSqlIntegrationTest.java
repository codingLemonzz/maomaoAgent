package org.dromara.multiagent.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import cn.hutool.extra.spring.SpringUtil;
import io.github.linpeilie.Converter;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.*;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.dromara.common.core.constant.Constants;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.encrypt.core.EncryptContextFactory;
import org.dromara.common.encrypt.core.EncryptedFieldProcessor;
import org.dromara.common.encrypt.core.EncryptorManager;
import org.dromara.common.encrypt.enums.AlgorithmType;
import org.dromara.common.encrypt.interceptor.MybatisDecryptInterceptor;
import org.dromara.common.encrypt.interceptor.MybatisEncryptInterceptor;
import org.dromara.common.encrypt.properties.EncryptorProperties;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.controller.MaChatController;
import org.dromara.multiagent.domain.vo.GatewaySseEvent;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.impl.MaModelServiceImpl;
import org.dromara.multiagent.service.impl.MaResourceAuthServiceImpl;
import org.dromara.multiagent.service.impl.MaSessionServiceImpl;
import org.dromara.multiagent.domain.bo.MaChatBo;
import org.dromara.multiagent.domain.bo.MaModelBo;
import org.dromara.multiagent.domain.bo.MaResourceAuthBo;
import org.dromara.multiagent.domain.vo.MaModelOptionVo;
import org.dromara.multiagent.domain.vo.MaModelVo;
import org.dromara.multiagent.domain.bo.MaSessionBo;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.system.api.domain.RoleDTO;
import org.dromara.system.api.model.LoginUser;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.function.Consumer;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** 使用真实 Mapper SQL 验证表字段映射、授权裁剪与会话状态转换。 */
class MultiAgentSqlIntegrationTest {
    private SqlSessionFactory factory;
    private final IMaUserMemoryService memories = mock(IMaUserMemoryService.class);

    @BeforeAll
    static void mapperContext() {
        StaticApplicationContext context = new StaticApplicationContext();
        context.getBeanFactory().registerSingleton("converter", new Converter());
        context.refresh();
        new SpringUtil().setApplicationContext(context);
    }

    @BeforeEach
    void initializeDatabase() throws Exception {
        when(memories.getSetting(10L)).thenReturn(new org.dromara.multiagent.domain.vo.MaUserMemorySettingVo());
        var source = new UnpooledDataSource("org.h2.Driver", "jdbc:h2:mem:ma_" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (var input = getClass().getResourceAsStream("/multi-agent-schema.sql");
             Connection connection = source.getConnection(); Statement statement = connection.createStatement()) {
            assertNotNull(input);
            for (String sql : new String(input.readAllBytes(), StandardCharsets.UTF_8).split(";")) {
                if (!sql.isBlank()) { statement.execute(sql); }
            }
            statement.execute("INSERT INTO ma_agent(id,agent_code,agent_name,scope_type,create_by) VALUES(1,'main','主脑','ALL',10)");
            statement.execute("INSERT INTO ma_skill(id,skill_key,skill_name,skill_md_content,scope_type,create_by) VALUES(1,'a','技能','正文','DEPT',10)");
            statement.execute("INSERT INTO ma_mcp_server(id,mcp_code,mcp_name,endpoint_url,scope_type,create_by) VALUES(1,'m','工具','http://127.0.0.1','PRIVATE',10)");
            statement.execute("INSERT INTO ma_model(id,model_code,model_name) VALUES(1,'public','公共模型')");
            statement.execute("INSERT INTO ma_resource_auth(id,resource_type,resource_id,target_type,target_id) VALUES(1,'SKILL',1,'DEPT',100)");
            statement.execute("INSERT INTO ma_agent_binding(id,agent_id,bind_type,target_id) VALUES(1,1,'SKILL',1)");
            statement.execute("INSERT INTO ma_session(id,session_key,user_id,dept_id,main_agent_id) VALUES(1,'session-a',10,100,1)");
            statement.execute("INSERT INTO ma_message(id,session_id,user_id,role) VALUES(1,1,10,'USER')");
            statement.execute("INSERT INTO ma_execution_trace(id,session_id,message_id,user_id,trace_id,span_id,span_type,target_name) VALUES(1,1,1,10,'t','s','TOOL','tool')");
            statement.execute("INSERT INTO ma_session_file(id,session_id,user_id,file_name) VALUES(1,1,10,'a.txt')");
        }
        var configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("h2", new JdbcTransactionFactory(), source));
        configuration.setMapUnderscoreToCamelCase(true);
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor());
        configuration.addInterceptor(interceptor);
        EncryptorProperties encryption = new EncryptorProperties();
        encryption.setAlgorithm(AlgorithmType.AES);
        encryption.setPassword("test-key-1234567");
        var processor = new EncryptedFieldProcessor(new EncryptorManager(null), new EncryptContextFactory(encryption));
        configuration.addInterceptor(new MybatisEncryptInterceptor(processor));
        configuration.addInterceptor(new MybatisDecryptInterceptor(processor));
        GlobalConfigUtils.setGlobalConfig(configuration, new GlobalConfig().setDbConfig(new GlobalConfig.DbConfig()
            .setLogicDeleteValue("1").setLogicNotDeleteValue("0")));
        for (Class<?> mapper : List.of(MaAgentMapper.class, MaSkillMapper.class, MaMcpServerMapper.class, MaModelMapper.class,
            MaAgentBindingMapper.class, MaResourceAuthMapper.class, MaSessionMapper.class, MaMessageMapper.class,
            MaExecutionTraceMapper.class, MaSessionFileMapper.class)) {
            configuration.addMapper(mapper);
        }
        factory = new MybatisSqlSessionFactoryBuilder().build(configuration);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Agent", "Skill", "McpServer", "Model", "AgentBinding", "ResourceAuth", "Session", "Message", "ExecutionTrace", "SessionFile"})
    void allEntitiesSelectOnlyColumnsExistingInImportedSchema(String name) throws Exception {
        try (SqlSession sql = factory.openSession()) {
            Class<?> mapperType = Class.forName("org.dromara.multiagent.mapper.Ma" + name + "Mapper");
            var mapper = (com.baomidou.mybatisplus.core.mapper.BaseMapper<?>) sql.getMapper(mapperType);
            assertNotNull(mapper.selectById(1L));
        }
    }

    private ResourceAuthFilterService authFilter(SqlSession sql) {
        return new ResourceAuthFilterService(sql.getMapper(MaAgentMapper.class), sql.getMapper(MaSkillMapper.class),
            sql.getMapper(MaMcpServerMapper.class), sql.getMapper(MaResourceAuthMapper.class), sql.getMapper(MaModelMapper.class));
    }

    @Test
    void authorizationUsesRealDeptGrantAndCreatorPredicates() {
        try (SqlSession sql = factory.openSession()) {
            var filter = authFilter(sql);
            assertEquals(Set.of(1L), filter.resolveVisibleResourceIds("AGENT", 20L, 200L, List.of()));
            assertEquals(Set.of(1L), filter.resolveVisibleResourceIds("SKILL", 20L, 100L, List.of()));
            assertEquals(Set.of(), filter.resolveVisibleResourceIds("SKILL", 20L, 200L, List.of()));
            assertEquals(Set.of(), filter.resolveVisibleResourceIds("MCP", 20L, 100L, List.of()));
            assertEquals(Set.of(1L), filter.resolveVisibleResourceIds("MCP", 10L, 100L, List.of()));
        }
    }

    @Test
    void skillPackageOverwriteAndLegacyJsonEditUseRealSchemaAndPreserveGrants(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws Exception {
        try (SqlSession sql = factory.openSession(true); var permissions = mockStatic(cn.dev33.satoken.stp.StpUtil.class)) {
            var mapper = sql.getMapper(MaSkillMapper.class);
            var packages = new SkillPackageService(mapper, JsonMapper.builder().build());
            org.springframework.test.util.ReflectionTestUtils.setField(packages, "storageMode", "local");
            org.springframework.test.util.ReflectionTestUtils.setField(packages, "localStorageDir", directory.toString());
            var request = new org.dromara.multiagent.domain.bo.SkillPackageImportBo();
            request.setSkillKey("a"); request.setOverwrite(true);
            byte[] zip = SkillPackageServiceTest.zip(Map.of("SKILL.md", "# Imported".getBytes(StandardCharsets.UTF_8),
                "scripts/a.py", "print('ok')".getBytes(StandardCharsets.UTF_8)));
            var view = packages.importPackage(new org.springframework.mock.web.MockMultipartFile("file", "skill.zip", "application/zip", zip), request);
            assertEquals(1L, view.getId()); assertEquals("1", view.getHasScripts());
            assertNotNull(view.getPackageSha256());
            assertFalse(JsonMapper.builder().build().writeValueAsString(view).contains("packageStoragePath"));
            assertEquals(1, sql.getMapper(MaAgentBindingMapper.class).selectCount(null));
            assertEquals(1, sql.getMapper(MaResourceAuthMapper.class).selectCount(null));
            assertEquals("DEPT", mapper.selectById(1L).getScopeType());
            var crud = new org.dromara.multiagent.service.impl.MaSkillServiceImpl(mapper,
                sql.getMapper(MaAgentBindingMapper.class), sql.getMapper(MaResourceAuthMapper.class), packages);
            var edit = new org.dromara.multiagent.domain.bo.MaSkillBo();
            edit.setId(1L); edit.setSkillKey("a"); edit.setSkillName("Edited"); edit.setSkillMdContent("# Edited");
            assertTrue(crud.updateByBo(edit));
            assertEquals("# Edited", packages.readFile(1L, "SKILL.md").content());
            assertEquals("print('ok')", packages.readFile(1L, "scripts/a.py").content());
            MaSkill stored = mapper.selectById(1L);
            assertEquals("# Edited", stored.getSkillMdContent());
            assertEquals(stored.getPackageSha256(), packages.files(1L).packageSha256());
            assertEquals(stored.getPackageSize(), packages.exportPackage(stored).length);
        }
    }

    @Test
    void chatOccupancyPreventsSecondRunAndPersistsTerminalMessage() {
        try (SqlSession sql = factory.openSession(true); var login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(10L);
            var sessions = sql.getMapper(MaSessionMapper.class);
            var messages = sql.getMapper(MaMessageMapper.class);
            var service = new MaSessionServiceImpl(sessions, messages, sql.getMapper(MaExecutionTraceMapper.class),
                sql.getMapper(MaSessionFileMapper.class), mock(ResourceAuthFilterService.class));
            var persistence = new MaChatPersistenceService(service, sessions, messages);
            var turn = persistence.start(1L, "用户问题", "trace-a");
            assertEquals("RUNNING", sessions.selectById(1L).getSandboxStatus());
            assertThrows(ServiceException.class, () -> persistence.start(1L, "并发问题", "trace-b"));
            assertThrows(ServiceException.class, () -> service.deleteById(1L));
            turn.assistant().setStatus("DONE");
            turn.assistant().setContent("助手回答");
            turn.assistant().setStepCount(3); turn.assistant().setTtftMs(25L);
            turn.assistant().setLlmMs(300L); turn.assistant().setToolMs(120L);
            turn.assistant().setCacheReadTokens(100); turn.assistant().setContextWindow(131072);
            persistence.finish(turn);
            assertEquals("IDLE", sessions.selectById(1L).getSandboxStatus());
            assertEquals("助手回答", messages.selectById(turn.assistant().getId()).getContent());
            assertEquals("DONE", messages.selectById(turn.assistant().getId()).getStatus());
            assertEquals(10L, messages.selectById(turn.assistant().getId()).getUpdateBy());
            MaMessage stored = messages.selectById(turn.assistant().getId());
            assertEquals(3, stored.getStepCount()); assertEquals(25L, stored.getTtftMs());
            assertEquals(300L, stored.getLlmMs()); assertEquals(120L, stored.getToolMs());
            assertEquals(100, stored.getCacheReadTokens()); assertEquals(131072, stored.getContextWindow());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"title", "group", "pinned", "combined", "ungroup"})
    void updatesOnlyProvidedSessionFields(String change) {
        try (SqlSession sql = factory.openSession(true); var login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(10L);
            var sessions = sql.getMapper(MaSessionMapper.class);
            var service = new MaSessionServiceImpl(sessions, sql.getMapper(MaMessageMapper.class), sql.getMapper(MaExecutionTraceMapper.class),
                sql.getMapper(MaSessionFileMapper.class), mock(ResourceAuthFilterService.class));
            MaSessionBo bo = new MaSessionBo(); bo.setId(1L);
            if (change.equals("title") || change.equals("combined")) { bo.setTitle("新标题"); }
            if (change.equals("group") || change.equals("combined")) { bo.setGroupName("财务"); }
            if (change.equals("pinned") || change.equals("combined")) { bo.setPinned("1"); }
            if (change.equals("ungroup")) {
                MaSession old = new MaSession(); old.setId(1L); old.setGroupName("旧分组"); sessions.updateById(old);
                bo.setGroupName("");
            }
            assertTrue(service.updateByBo(bo));
            MaSession result = sessions.selectById(1L);
            assertEquals(bo.getTitle() == null ? "新对话" : bo.getTitle(), result.getTitle());
            assertEquals(bo.getGroupName() == null ? "" : bo.getGroupName(), result.getGroupName());
            assertEquals(bo.getPinned() == null ? "0" : bo.getPinned(), result.getPinned());
        }
    }

    @Test
    void incognitoDefaultsPersistsAcrossPatchesAndForksAndCannotChangeDuringRun() {
        try (SqlSession sql = factory.openSession(true); var login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(10L);
            LoginUser user = new LoginUser(); user.setUserId(10L); user.setDeptId(100L);
            login.when(LoginHelper::getLoginUser).thenReturn(user);
            var sessions = sql.getMapper(MaSessionMapper.class);
            assertEquals("0", sessions.selectById(1L).getIncognito());
            ResourceAuthFilterService auth = mock(ResourceAuthFilterService.class);
            org.dromara.multiagent.domain.vo.MaAgentVo main = new org.dromara.multiagent.domain.vo.MaAgentVo(); main.setId(1L);
            when(auth.availableMain()).thenReturn(List.of(main));
            var service = new MaSessionServiceImpl(sessions, sql.getMapper(MaMessageMapper.class), sql.getMapper(MaExecutionTraceMapper.class),
                sql.getMapper(MaSessionFileMapper.class), auth);
            MaSessionBo create = new MaSessionBo(); create.setMainAgentId(1L);
            assertEquals("0", service.insertByBo(create).getIncognito());
            create.setIncognito("1");
            assertEquals("1", service.insertByBo(create).getIncognito());
            MaSessionBo bo = new MaSessionBo(); bo.setId(1L); bo.setIncognito("1");
            assertTrue(service.updateByBo(bo)); assertEquals("1", service.queryById(1L).getIncognito());
            MaSessionBo title = new MaSessionBo(); title.setId(1L); title.setTitle("无痕会话"); service.updateByBo(title);
            assertEquals("1", sessions.selectById(1L).getIncognito());
            assertEquals("1", service.fork(1L, null).getIncognito());
            MaSession running = new MaSession(); running.setId(1L); running.setSandboxStatus("RUNNING"); sessions.updateById(running);
            bo.setIncognito("0"); assertThrows(ServiceException.class, () -> service.updateByBo(bo));
            bo.setIncognito("2"); assertThrows(ServiceException.class, () -> service.updateByBo(bo));
        }
    }

    @Test
    void sessionPageOrdersPinnedBeforeActivityAndKeepsPersonalIsolation() throws Exception {
        try (SqlSession sql = factory.openSession(true); var login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(10L);
            try (Statement statement = sql.getConnection().createStatement()) {
                statement.execute("INSERT INTO ma_session(id,session_key,user_id,main_agent_id,pinned,group_name,last_active_time) VALUES"
                    + "(2,'s2',10,1,'1','finance','2020-01-01'),(3,'s3',10,1,'1','','2022-01-01'),"
                    + "(4,'s4',20,1,'1','finance','2026-01-01'),(5,'s5',10,1,'1','finance','2022-01-01')");
            }
            var service = new MaSessionServiceImpl(sql.getMapper(MaSessionMapper.class), sql.getMapper(MaMessageMapper.class), sql.getMapper(MaExecutionTraceMapper.class),
                sql.getMapper(MaSessionFileMapper.class), mock(ResourceAuthFilterService.class));
            PageQuery page = new PageQuery(); page.setPageSize(20); page.setPageNum(1);
            page.setOrderByColumn("id"); page.setIsAsc("asc");
            MaSessionBo bo = new MaSessionBo();
            assertEquals(List.of(5L, 3L, 2L, 1L), service.queryPageList(bo, page).getRows().stream().map(row -> row.getId()).toList());
            bo.setGroupName("finance");
            assertEquals(List.of(5L, 2L), service.queryPageList(bo, page).getRows().stream().map(row -> row.getId()).toList());
        }
    }

    @Test
    void capabilitiesUseRealAuthAndOnlyReturnEnabledSubagentsAndSafeSkillFields() throws Exception {
        try (SqlSession sql = factory.openSession(true); var login = mockStatic(LoginHelper.class)) {
            LoginUser user = new LoginUser(); user.setUserId(10L); user.setDeptId(100L);
            login.when(LoginHelper::getUserId).thenReturn(10L); login.when(LoginHelper::getLoginUser).thenReturn(user);
            try (Statement statement = sql.getConnection().createStatement()) {
                statement.execute("INSERT INTO ma_agent(id,agent_code,agent_name,agent_role,scope_type,auth_secret_enc) VALUES"
                    + "(2,'main-2','主脑2','MAIN','ALL','secret-main'),(3,'sub-hidden','隐藏子Agent','SUB','PRIVATE','secret-hidden')");
                statement.execute("INSERT INTO ma_skill(id,skill_key,skill_name,skill_md_content,status,scope_type) VALUES"
                    + "(2,'off','停用技能','secret-md','1','ALL'),(3,'hidden','私有技能','secret-md','0','PRIVATE')");
            }
            var filter = authFilter(sql);
            var result = filter.capabilities();
            assertEquals(List.of(1L), result.skills().stream().map(row -> row.id()).toList());
            assertEquals(List.of(1L), result.subagents().stream().map(row -> row.id()).toList());
            String payload = JsonMapper.builder().build().writeValueAsString(result);
            assertFalse(payload.contains("skillMdContent")); assertFalse(payload.contains("authSecretEnc"));
            user.setDeptId(null);
            assertTrue(filter.capabilities().skills().isEmpty());
        }
    }

    @Test
    void capabilitiesUseOnlyEnabledAuthorizedModelsAndNeverAppendMainAgentModels() throws Exception {
        try (SqlSession sql = factory.openSession(true); var login = mockStatic(LoginHelper.class);
             Statement statement = sql.getConnection().createStatement()) {
            LoginUser user = new LoginUser(); user.setUserId(10L); user.setDeptId(100L);
            RoleDTO role = new RoleDTO(); role.setRoleId(9L); user.setRoles(List.of(role));
            login.when(LoginHelper::getUserId).thenReturn(10L); login.when(LoginHelper::getLoginUser).thenReturn(user);
            statement.execute("UPDATE ma_agent SET agent_role='MAIN', model_name='other-private' WHERE id=1");
            statement.execute("INSERT INTO ma_model(id,model_code,model_name,scope_type,create_by,status,del_flag,is_default,sort_order) VALUES"
                + "(2,'dept','部门','DEPT',20,'0','0','0',1),(3,'role','角色','ROLE',20,'0','0','1',30),"
                + "(4,'mine','本人','PRIVATE',10,'0','0','0',1),(5,'other-private','他人','PRIVATE',20,'0','0','0',2),"
                + "(6,'off','停用','ALL',10,'1','0','1',0),(7,'deleted','已删除','ALL',10,'0','1','0',0),"
                + "(8,'user-dept','部门补充','DEPT',20,'0','0','0',2),(9,'user-role','角色补充','ROLE',20,'0','0','0',2),"
                + "(10,'wrong-role','范围错配','ROLE',10,'0','0','0',2),(11,'wrong-dept','范围错配','DEPT',10,'0','0','0',2)");
            statement.execute("UPDATE ma_model SET api_key_enc='private-credential',base_url='https://hidden.example' WHERE id=3");
            statement.execute("INSERT INTO ma_resource_auth(id,resource_type,resource_id,target_type,target_id) VALUES"
                + "(2,'MODEL',2,'DEPT',100),(3,'MODEL',3,'ROLE',9),(4,'MODEL',5,'USER',10),"
                + "(5,'MODEL',8,'USER',10),(6,'MODEL',9,'USER',10),(7,'MODEL',10,'DEPT',100),(8,'MODEL',11,'ROLE',9)");
            var filter = authFilter(sql);
            assertEquals(Set.of(1L, 2L, 3L, 4L, 8L, 9L), filter.resolveVisibleResourceIds("MODEL", 10L, 100L, List.of(9L)));
            var capabilities = filter.capabilities();
            assertEquals(List.of("role", "public", "dept", "mine", "user-dept", "user-role"), capabilities.models());
            assertEquals(capabilities.models(), capabilities.modelItems().stream().map(MaModelOptionVo::modelCode).toList());
            assertEquals(new MaModelOptionVo(3L, "role", "角色", "openai-compatible", 131072, "1"), capabilities.modelItems().getFirst());
            String payload = JsonMapper.builder().build().writeValueAsString(capabilities);
            for (String forbidden : List.of("other-private", "apiKey", "private-credential", "baseUrl", "hidden.example")) {
                assertFalse(payload.contains(forbidden));
            }
            assertEquals("role", filter.resolveAuthorizedModel(null, "other-private", 10L, 100L, List.of(9L)).getModelCode());
            user.setDeptId(null); user.setRoles(null);
            assertEquals(List.of("public", "mine", "user-dept", "user-role"), filter.capabilities().models());
            user.setUserId(30L); login.when(LoginHelper::getUserId).thenReturn(30L);
            assertEquals(List.of("public"), filter.capabilities().models());
            assertEquals("public", filter.resolveAuthorizedModel(null, "other-private", 30L, null, null).getModelCode());
        }
    }

    @Test
    void chatRejectsDisabledAndUnauthorizedModelsIncludingTheConfiguredMainModel() throws Exception {
        try (SqlSession sql = factory.openSession(true); var login = mockStatic(LoginHelper.class);
             Statement statement = sql.getConnection().createStatement()) {
            LoginUser user = new LoginUser(); user.setUserId(10L); user.setDeptId(100L);
            login.when(LoginHelper::getUserId).thenReturn(10L); login.when(LoginHelper::getLoginUser).thenReturn(user);
            statement.execute("UPDATE ma_agent SET agent_role='MAIN',model_name='public' WHERE id=1");
            statement.execute("UPDATE ma_model SET status='1' WHERE id=1");
            statement.execute("INSERT INTO ma_model(id,model_code,model_name,scope_type,create_by) VALUES(2,'hidden','隐藏','PRIVATE',20)");
            var filter = authFilter(sql);
            var resources = new MaChatResourceService(filter, sql.getMapper(MaAgentMapper.class), sql.getMapper(MaSkillMapper.class),
                sql.getMapper(MaMcpServerMapper.class), sql.getMapper(MaAgentBindingMapper.class));
            var sessions = new MaSessionServiceImpl(sql.getMapper(MaSessionMapper.class), sql.getMapper(MaMessageMapper.class),
                sql.getMapper(MaExecutionTraceMapper.class), sql.getMapper(MaSessionFileMapper.class), filter);
            var persistence = mock(MaChatPersistenceService.class);
            var gateway = mock(HarnessGatewayClient.class);
            var files = mock(IMaSessionFileService.class);
            var chat = new MaChatService(sessions, resources, persistence, mock(InternalJwtService.class), gateway,
                sql.getMapper(MaExecutionTraceMapper.class), JsonMapper.builder().build(), files, filter, mock(MaChatHistoryService.class), memories);
            assertTrue(filter.capabilities().modelItems().isEmpty());
            MaChatBo bo = new MaChatBo(); bo.setSessionId(1L); bo.setPrompt("问题");
            for (String model : List.of("public", "hidden")) {
                bo.setModelName(model);
                assertEquals("所选模型未授权或不可用", assertThrows(ServiceException.class, () -> chat.stream(bo)).getMessage());
            }
            bo.setModelName(null);
            assertEquals("当前账号暂无可用模型，请联系管理员授权", assertThrows(ServiceException.class, () -> chat.stream(bo)).getMessage());
            verifyNoInteractions(persistence, gateway, files);
        }
    }

    @Test
    void modelCrudKeepsSecretsEncryptedAndOnlyClearsOnExplicitRequest() throws Exception {
        try (SqlSession sql = factory.openSession(true); Statement statement = sql.getConnection().createStatement()) {
            var models = sql.getMapper(MaModelMapper.class);
            var service = new MaModelServiceImpl(models, sql.getMapper(MaResourceAuthMapper.class));
            MaModelBo bo = new MaModelBo();
            bo.setModelCode("private-model"); bo.setModelName("私有模型"); bo.setScopeType("PRIVATE");
            bo.setBaseUrl("https://llm.example/v1"); bo.setApiKeyEnc("private-key-value"); bo.setContextWindow(32768);
            assertTrue(service.insertByBo(bo));
            assertNotNull(bo.getId());
            String selectKey = "SELECT api_key_enc FROM ma_model WHERE id=" + bo.getId();
            String encrypted;
            try (ResultSet result = statement.executeQuery(selectKey)) {
                assertTrue(result.next());
                encrypted = result.getString(1);
                assertTrue(encrypted.startsWith(Constants.ENCRYPT_HEADER));
                assertFalse(encrypted.contains("private-key-value"));
            }
            assertEquals("private-key-value", models.selectById(bo.getId()).getApiKeyEnc());
            var detail = service.queryById(bo.getId());
            assertTrue(detail.getHasApiKey());
            assertEquals("openai-compatible", detail.getProvider());
            assertEquals(32768, detail.getContextWindow());
            assertFalse(service.queryById(1L).getHasApiKey());
            MaModelBo filter = new MaModelBo();
            filter.setModelCode("vate-mo"); filter.setModelName("有模"); filter.setProvider("openai-compatible");
            filter.setScopeType("PRIVATE"); filter.setStatus("0");
            var list = service.queryPageList(filter, new PageQuery());
            assertEquals(1L, list.getTotal());
            assertTrue(list.getRows().iterator().next().getHasApiKey());
            var json = JsonMapper.builder().build();
            String response = json.writeValueAsString(List.of(detail, list, service.listOptions()));
            assertFalse(response.contains("apiKeyEnc"));
            assertFalse(response.contains("private-key-value"));
            assertFalse(response.contains(encrypted));
            assertThrows(ServiceException.class, () -> service.insertByBo(bo));
            MaModelBo edit = new MaModelBo(); edit.setId(bo.getId()); edit.setModelCode("public");
            assertThrows(ServiceException.class, () -> service.updateByBo(edit));
            edit.setModelCode("private-model"); edit.setModelName("新名称"); edit.setApiKeyEnc("  ");
            assertTrue(service.updateByBo(edit));
            assertEquals("新名称", service.queryById(bo.getId()).getModelName());
            assertEquals(32768, service.queryById(bo.getId()).getContextWindow());
            try (ResultSet result = statement.executeQuery(selectKey)) {
                assertTrue(result.next()); assertEquals(encrypted, result.getString(1));
            }
            edit.setApiKeyEnc("replacement");
            assertTrue(service.updateByBo(edit));
            assertEquals("replacement", models.selectById(bo.getId()).getApiKeyEnc());
            edit.setClearApiKey(true);
            assertTrue(service.updateByBo(edit));
            assertFalse(service.queryById(bo.getId()).getHasApiKey());
            try (ResultSet result = statement.executeQuery(selectKey)) {
                assertTrue(result.next()); assertNull(result.getString(1));
            }
        }
    }

    @Test
    void modelDefaultsAreExclusiveAndOptionsIgnoreScopeButExcludeDisabledAndDeletedModels() throws Exception {
        try (SqlSession sql = factory.openSession(true); Statement statement = sql.getConnection().createStatement()) {
            var service = new MaModelServiceImpl(sql.getMapper(MaModelMapper.class), sql.getMapper(MaResourceAuthMapper.class));
            statement.execute("UPDATE ma_model SET is_default='1' WHERE id=1");
            statement.execute("INSERT INTO ma_model(id,model_code,model_name,status,del_flag,scope_type,sort_order) VALUES"
                + "(2,'private','私有','0','0','PRIVATE',-1),(3,'role','角色','0','0','ROLE',-1),"
                + "(4,'inactive','停用','1','0','ALL',5),(5,'deleted','已删除','0','1','ALL',6)");
            MaModelBo add = new MaModelBo();
            add.setModelCode("preferred"); add.setModelName("首选"); add.setIsDefault("1"); add.setSortOrder(10);
            assertTrue(service.insertByBo(add));
            assertEquals("0", service.queryById(1L).getIsDefault());
            assertEquals(List.of("preferred", "private", "role", "public"),
                service.listOptions().stream().map(MaModelOptionVo::modelCode).toList());
            MaModelBo edit = new MaModelBo(); edit.setId(1L); edit.setIsDefault("1");
            assertTrue(service.updateByBo(edit));
            assertEquals("0", service.queryById(add.getId()).getIsDefault());
            assertEquals(List.of("public", "private", "role", "preferred"),
                service.listOptions().stream().map(MaModelOptionVo::modelCode).toList());
            PageQuery page = new PageQuery(); page.setPageSize(3); page.setOrderByColumn("id"); page.setIsAsc("desc");
            var result = service.queryPageList(new MaModelBo(), page);
            assertEquals(5, result.getTotal());
            assertEquals(List.of(2L, 3L, 1L), result.getRows().stream().map(MaModelVo::getId).toList());
            MaModelBo filter = new MaModelBo();
            filter.setStatus("1");
            assertEquals(List.of(4L), service.queryPageList(filter, page).getRows().stream().map(MaModelVo::getId).toList());
        }
    }

    @Test
    void deletingModelRemovesOnlyItsOwnGrantsAndReservesItsUniqueCode() throws Exception {
        try (SqlSession sql = factory.openSession(true); Statement statement = sql.getConnection().createStatement()) {
            var models = sql.getMapper(MaModelMapper.class);
            var grants = sql.getMapper(MaResourceAuthMapper.class);
            var service = new MaModelServiceImpl(models, grants);
            var auth = new MaResourceAuthServiceImpl(grants, sql.getMapper(MaAgentMapper.class),
                sql.getMapper(MaSkillMapper.class), sql.getMapper(MaMcpServerMapper.class), models);
            MaResourceAuthBo grant = new MaResourceAuthBo();
            grant.setTargetType("USER"); grant.setTargetId(10L); grant.setResourceType("AGENT"); grant.setResourceId(99L);
            auth.replaceAuth("MODEL", 1L, List.of(grant));
            assertEquals(10L, auth.queryByResource("MODEL", 1L).getFirst().getTargetId());
            assertTrue(service.deleteWithValidByIds(List.of(1L), true));
            assertNull(service.queryById(1L));
            assertTrue(auth.queryByResource("MODEL", 1L).isEmpty());
            assertEquals(1, auth.queryByResource("SKILL", 1L).size());
            assertThrows(ServiceException.class, () -> auth.replaceAuth("MODEL", 1L, List.of(grant)));
            try (ResultSet result = statement.executeQuery("SELECT del_flag FROM ma_model WHERE id=1")) {
                assertTrue(result.next()); assertEquals("1", result.getString(1));
            }
            MaModelBo duplicate = new MaModelBo(); duplicate.setModelCode("public"); duplicate.setModelName("重复");
            assertThrows(ServiceException.class, () -> service.insertByBo(duplicate));
        }
    }

    @Test
    void sessionPageQueryDoesNotReadCompactedSummaryColumn() throws Exception {
        try (SqlSession sql = factory.openSession(true); Statement statement = sql.getConnection().createStatement();
             var login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(10L);
            // 实际移除大字段，确保分页 SQL 从未将其加入 SELECT，而非仅在 VO 转换时丢弃。
            statement.execute("ALTER TABLE ma_session DROP COLUMN compacted_summary");
            var sessions = new MaSessionServiceImpl(sql.getMapper(MaSessionMapper.class), sql.getMapper(MaMessageMapper.class),
                sql.getMapper(MaExecutionTraceMapper.class), sql.getMapper(MaSessionFileMapper.class), mock(ResourceAuthFilterService.class));
            var page = sessions.queryPageList(new MaSessionBo(), new PageQuery());
            assertEquals(1L, page.getTotal());
            assertFalse(JsonMapper.builder().build().writeValueAsString(page).contains("compactedSummary"));
        }
    }

    @Test
    void compactionCheckpointIsOwnerIsolatedMonotonicAndNeverChangesMessageRows() throws Exception {
        try (SqlSession sql = factory.openSession(true); Statement statement = sql.getConnection().createStatement()) {
            var sessions = sql.getMapper(MaSessionMapper.class);
            var messages = sql.getMapper(MaMessageMapper.class);
            var persistence = new MaChatPersistenceService(mock(IMaSessionService.class), sessions, messages);
            statement.execute("INSERT INTO ma_session(id,session_key,user_id,main_agent_id) VALUES(2,'other',20,1)");
            MaMessage before = messages.selectById(1L);
            persistence.saveCompaction(1L, 20L, "越权", 100L);
            persistence.saveCompaction(2L, 10L, "其他会话", 100L);
            assertNull(sessions.selectById(1L).getCompactedSummary());
            assertNull(sessions.selectById(2L).getCompactedUntilMessageId());
            persistence.saveCompaction(1L, 10L, "首个摘要", 10L);
            persistence.saveCompaction(1L, 10L, "较新摘要", 20L);
            persistence.saveCompaction(1L, 10L, "迟到的旧摘要", 15L);
            MaSession saved = sessions.selectById(1L);
            assertEquals("较新摘要", saved.getCompactedSummary());
            assertEquals(20L, saved.getCompactedUntilMessageId());
            assertEquals(10L, saved.getUpdateBy()); assertNotNull(saved.getUpdateTime());
            persistence.saveCompaction(1L, 10L, "同边界重试", 20L);
            assertEquals("同边界重试", sessions.selectById(1L).getCompactedSummary());
            persistence.saveCompaction(1L, 10L, "x".repeat(200_000), Long.MAX_VALUE);
            assertEquals(200_000, sessions.selectById(1L).getCompactedSummary().length());
            for (String invalid : Arrays.asList(null, "", "  ", "x".repeat(200_001))) {
                assertThrows(ServiceException.class, () -> persistence.saveCompaction(1L, 10L, invalid, 21L));
            }
            for (Long invalid : Arrays.asList(null, 0L, -1L)) {
                assertThrows(ServiceException.class, () -> persistence.saveCompaction(1L, 10L, "摘要", invalid));
            }
            assertThrows(ServiceException.class, () -> persistence.saveCompaction(null, 10L, "摘要", 21L));
            assertThrows(ServiceException.class, () -> persistence.saveCompaction(1L, null, "摘要", 21L));
            assertEquals(Long.MAX_VALUE, sessions.selectById(1L).getCompactedUntilMessageId());
            assertEquals(before, messages.selectById(1L));
            assertEquals(1L, messages.selectCount(null));
        }
    }

    @Test
    void gatewayHistoryExcludesCurrentTurnAndSseCompactionPersistsBeforeCompletion() throws Exception {
        try (SqlSession sql = factory.openSession(true); Statement statement = sql.getConnection().createStatement();
             var login = mockStatic(LoginHelper.class)) {
            LoginUser user = new LoginUser(); user.setUserId(10L); user.setDeptId(100L);
            login.when(LoginHelper::getUserId).thenReturn(10L); login.when(LoginHelper::getLoginUser).thenReturn(user);
            statement.execute("UPDATE ma_agent SET agent_role='MAIN',model_name='public' WHERE id=1");
            statement.execute("UPDATE ma_session SET compacted_summary='先前摘要',compacted_until_message_id=1 WHERE id=1");
            statement.execute("INSERT INTO ma_message(id,session_id,user_id,role,status,content) VALUES"
                + "(2,1,10,'USER','DONE','历史问题'),(3,1,10,'ASSISTANT','DONE','历史回答')");
            var sessionMapper = sql.getMapper(MaSessionMapper.class);
            var messages = sql.getMapper(MaMessageMapper.class);
            var traces = sql.getMapper(MaExecutionTraceMapper.class);
            var filter = authFilter(sql);
            var sessions = new MaSessionServiceImpl(sessionMapper, messages, traces, sql.getMapper(MaSessionFileMapper.class), filter);
            var persistence = new MaChatPersistenceService(sessions, sessionMapper, messages);
            var resources = new MaChatResourceService(filter, sql.getMapper(MaAgentMapper.class), sql.getMapper(MaSkillMapper.class),
                sql.getMapper(MaMcpServerMapper.class), sql.getMapper(MaAgentBindingMapper.class));
            var history = new MaChatHistoryService(messages, traces);
            var gateway = mock(HarnessGatewayClient.class);
            var json = JsonMapper.builder().build();
            var previousMessages = messages.selectList(null);
            doAnswer(call -> {
                Map<?, ?> request = call.getArgument(2);
                assertEquals("先前摘要", request.get("compactedSummary"));
                var forwarded = json.valueToTree(request.get("history"));
                assertEquals(2, forwarded.size());
                assertEquals("2", forwarded.get(0).path("messageId").asString());
                assertEquals("3", forwarded.get(1).path("messageId").asString());
                assertEquals("本轮问题", request.get("prompt"));
                Consumer<GatewaySseEvent> consumer = call.getArgument(3);
                consumer.accept(new GatewaySseEvent(null, "context.compacted",
                    "{\"summary\":\"本轮压缩摘要\",\"compactedUntilMessageId\":\"3\",\"originalTokens\":10000,\"compactedTokens\":500}"));
                sql.clearCache();
                assertEquals("本轮压缩摘要", sessionMapper.selectById(1L).getCompactedSummary());
                assertEquals("RUNNING", sessionMapper.selectById(1L).getSandboxStatus());
                consumer.accept(new GatewaySseEvent(null, "context.compacted",
                    "{\"summary\":\"迟到的旧摘要\",\"compactedUntilMessageId\":2,\"originalTokens\":1000,\"compactedTokens\":100}"));
                consumer.accept(new GatewaySseEvent(null, "assistant.delta", "{\"delta\":\"本轮回答\"}"));
                consumer.accept(new GatewaySseEvent(null, "session.completed", "{}"));
                return null;
            }).when(gateway).stream(anyString(), any(), anyMap(), any());
            var chat = new MaChatService(sessions, resources, persistence, mock(InternalJwtService.class), gateway,
                traces, json, mock(IMaSessionFileService.class), filter, history, memories);
            var mvc = MockMvcBuilders.standaloneSetup(new MaChatController(chat))
                .setMessageConverters(new JacksonJsonHttpMessageConverter(json)).build();
            var initial = mvc.perform(post("/multiAgent/chat/stream")
                .contentType("application/json").content("{\"sessionId\":1,\"prompt\":\"本轮问题\"}")).andReturn();
            initial.getAsyncResult(10000);
            String response = mvc.perform(asyncDispatch(initial))
                .andReturn().getResponse().getContentAsString();
            assertTrue(response.contains("event:context.compacted"));
            assertTrue(response.contains("event:session.completed"), response);
            sql.clearCache();
            MaSession saved = sessionMapper.selectById(1L);
            assertEquals("本轮压缩摘要", saved.getCompactedSummary());
            assertEquals(3L, saved.getCompactedUntilMessageId());
            assertEquals("IDLE", saved.getSandboxStatus());
            assertEquals(5L, messages.selectCount(null));
            for (MaMessage old : previousMessages) { assertEquals(old, messages.selectById(old.getId())); }
            var newHistory = history.loadHistory(saved).history();
            assertEquals(List.of("本轮问题", "本轮回答"), newHistory.stream().map(item -> item.get("content")).toList());
            var compactionSpans = traces.selectList(new LambdaQueryWrapper<MaExecutionTrace>()
                .eq(MaExecutionTrace::getSpanType, "COMPACTION"));
            assertEquals(1, compactionSpans.size());
            assertEquals("SUCCESS", compactionSpans.getFirst().getStatus());
            assertEquals("上下文自动压缩", compactionSpans.getFirst().getTargetName());
        }
    }

    @Test
    void traceMetadataAndStartedTimeRoundTripThroughMapperAndVo() {
        try (SqlSession sql = factory.openSession(true)) {
            var mapper = sql.getMapper(MaExecutionTraceMapper.class);
            MaExecutionTrace trace = new MaExecutionTrace(); trace.setId(1L); trace.setStartedAtMs(1765360000123L);
            trace.setMetaJson("{\"ttftMs\":25,\"exitCode\":0}");
            assertEquals(1, mapper.updateById(trace));
            var result = mapper.selectVoById(1L);
            assertEquals(1765360000123L, result.getStartedAtMs());
            assertTrue(result.getMetaJson().contains("ttftMs"));
        }
    }

    @Test
    void deletingOwnedSessionRemovesChildrenAndLogicallyDeletesParent() {
        try (SqlSession sql = factory.openSession(true); var login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(10L);
            var sessions = sql.getMapper(MaSessionMapper.class);
            var messages = sql.getMapper(MaMessageMapper.class);
            var traces = sql.getMapper(MaExecutionTraceMapper.class);
            var files = sql.getMapper(MaSessionFileMapper.class);
            var service = new MaSessionServiceImpl(sessions, messages, traces, files, mock(ResourceAuthFilterService.class));
            assertTrue(service.deleteById(1L));
            assertNull(sessions.selectById(1L));
            assertNull(messages.selectById(1L));
            assertNull(traces.selectById(1L));
            assertNull(files.selectById(1L));
        }
    }
}
