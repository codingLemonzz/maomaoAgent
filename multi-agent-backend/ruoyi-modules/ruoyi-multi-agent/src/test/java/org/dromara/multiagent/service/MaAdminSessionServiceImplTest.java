package org.dromara.multiagent.service;

import cn.hutool.extra.spring.SpringUtil;
import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import io.github.linpeilie.Converter;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.multiagent.domain.bo.MaAdminSessionQueryBo;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.impl.MaAdminSessionServiceImpl;
import org.dromara.system.api.UserService;
import org.dromara.system.api.domain.UserDTO;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.support.StaticApplicationContext;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.*;

/** 使用真实 Mapper/H2 验证管理员历史会话搜索、详情加载与运行中删除保护。 */
class MaAdminSessionServiceImplTest {
    private SqlSession sql;
    private Connection connection;
    private MaAdminSessionServiceImpl service;

    @BeforeAll
    static void initConverter() {
        var ctx = new StaticApplicationContext();
        ctx.getBeanFactory().registerSingleton("converter", new Converter());
        ctx.refresh();
        new SpringUtil().setApplicationContext(ctx);
    }

    @SuppressWarnings("unchecked")
    @BeforeEach
    void open() throws Exception {
        var source = new UnpooledDataSource("org.h2.Driver", "jdbc:h2:mem:admin_session_" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        connection = source.getConnection();
        try (var input = getClass().getResourceAsStream("/multi-agent-schema.sql");
             var st = connection.createStatement()) {
            for (String ddl : new String(Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8).split(";")) {
                if (!ddl.isBlank()) { st.execute(ddl); }
            }
            st.execute("CREATE TABLE IF NOT EXISTS sys_user (user_id BIGINT PRIMARY KEY, user_name VARCHAR(64), nick_name VARCHAR(64), del_flag CHAR(1) DEFAULT '0')");
            st.execute("INSERT INTO sys_user VALUES (10, 'alice', '爱丽丝', '0'), (20, 'bob', '鲍勃', '0')");
            st.execute("INSERT INTO ma_agent (id, agent_code, agent_name, agent_role, agent_type, status, del_flag) VALUES (1, 'main', '企业主脑', 'MAIN', 'CONFIG', '0', '0')");
            st.execute("INSERT INTO ma_session (id, session_key, user_id, dept_id, main_agent_id, title, sandbox_status, incognito, last_active_time, create_time, del_flag) VALUES "
                + "(101, 's-101', 10, 100, 1, '季度销售分析', 'IDLE', '0', '2026-12-20 10:00:00', '2026-12-20 09:00:00', '0'),"
                + "(102, 's-102', 20, 100, 1, '日常问答', 'RUNNING', '1', '2026-12-21 11:00:00', '2026-12-21 10:00:00', '0')");
            st.execute("INSERT INTO ma_message (id, session_id, user_id, role, content, prompt_tokens, completion_tokens, status) VALUES "
                + "(1001, 101, 10, 'USER', '帮我看下供应链成本异常', 100, 0, 'DONE'),"
                + "(1002, 101, 10, 'ASSISTANT', '已整理供应链成本报告', 200, 80, 'DONE'),"
                + "(1003, 102, 20, 'USER', '今天天气如何', 50, 0, 'DONE')");
        }
        var config = new MybatisConfiguration();
        config.setEnvironment(new Environment("h2", new JdbcTransactionFactory(), source));
        config.setMapUnderscoreToCamelCase(true);
        var interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.H2));
        config.addInterceptor(interceptor);
        GlobalConfigUtils.setGlobalConfig(config, new GlobalConfig().setDbConfig(new GlobalConfig.DbConfig()
            .setLogicDeleteValue("1").setLogicNotDeleteValue("0")));
        for (Class<?> mapper : List.of(MaSessionMapper.class, MaMessageMapper.class, MaExecutionTraceMapper.class,
            MaSessionFileMapper.class, MaAgentMapper.class)) {
            config.addMapper(mapper);
        }
        sql = new MybatisSqlSessionFactoryBuilder().build(config).openSession(true);
        UserService userService = mock(UserService.class);
        UserDTO u1 = new UserDTO(); u1.setUserId(10L); u1.setUserName("alice"); u1.setNickName("爱丽丝");
        UserDTO u2 = new UserDTO(); u2.setUserId(20L); u2.setUserName("bob"); u2.setNickName("鲍勃");
        when(userService.selectListByIds(anyCollection())).thenReturn(List.of(u1, u2));
        ObjectProvider<UserService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(userService);
        ObjectProvider<IMaSessionFileService> fileProvider = mock(ObjectProvider.class);
        service = new MaAdminSessionServiceImpl(sql.getMapper(MaSessionMapper.class), sql.getMapper(MaMessageMapper.class),
            sql.getMapper(MaExecutionTraceMapper.class), sql.getMapper(MaSessionFileMapper.class),
            sql.getMapper(MaAgentMapper.class), provider, fileProvider);
    }

    @AfterEach
    void close() throws Exception {
        if (sql != null) { sql.close(); }
        if (connection != null) { connection.close(); }
    }

    @Test
    void searchesByMessageContentUserKeywordAndFiltersAndLoadsDetail() {
        var page = new PageQuery(10, 1);
        var all = service.queryPageList(new MaAdminSessionQueryBo(), page);
        assertEquals(2L, all.getTotal());
        assertEquals("爱丽丝", all.getRows().stream().filter(r -> r.getId() == 101L).findFirst().orElseThrow().getNickName());

        // 按消息正文搜索
        var byContent = new MaAdminSessionQueryBo();
        byContent.setKeyword("供应链成本");
        var resContent = service.queryPageList(byContent, page);
        assertEquals(1L, resContent.getTotal());
        var firstContent = resContent.getRows().iterator().next();
        assertEquals(101L, firstContent.getId());
        assertEquals(2L, firstContent.getMessageCount());
        assertEquals(380L, firstContent.getTotalTokens());

        // 按用户昵称搜索
        var byUser = new MaAdminSessionQueryBo();
        byUser.setUserKeyword("鲍勃");
        var resUser = service.queryPageList(byUser, page);
        assertEquals(1L, resUser.getTotal());
        assertEquals(102L, resUser.getRows().iterator().next().getId());

        // 详情加载完整消息
        var detail = service.queryDetail(101L);
        assertEquals("企业主脑", detail.session().getMainAgentName());
        assertEquals(2, detail.messages().size());
    }

    @Test
    void blocksDeletingRunningSessionAndDeletesIdleSession() {
        assertThrows(ServiceException.class, () -> service.deleteByIds(List.of(102L)));
        assertEquals(1, service.deleteByIds(List.of(101L)));
        assertEquals(1L, service.queryPageList(new MaAdminSessionQueryBo(), new PageQuery(10, 1)).getTotal());
    }

    @Test
    void paginatesUserGroupsLazilyAndFiltersByExactUserId() throws Exception {
        try (var st = connection.createStatement()) {
            st.execute("INSERT INTO ma_session (id, session_key, user_id, dept_id, main_agent_id, title, sandbox_status, incognito, last_active_time, create_time, del_flag) VALUES "
                + "(103, 's-103', 10, 100, 1, '年度预算复盘', 'IDLE', '0', '2026-12-21 12:00:00', '2026-12-21 11:30:00', '0')");
        }

        // 第一级：按用户分页，每页 1 个用户，alice 最新活跃 12:00 排第一
        var page1 = service.queryUserGroups(null, new PageQuery(1, 1));
        assertEquals(2L, page1.getTotal());
        assertEquals(1, page1.getRows().size());
        var aliceGroup = page1.getRows().iterator().next();
        assertEquals(10L, aliceGroup.getUserId());
        assertEquals("爱丽丝", aliceGroup.getNickName());
        assertEquals(2L, aliceGroup.getSessionCount());
        assertFalse(Boolean.TRUE.equals(aliceGroup.getMatchedByUser()));

        var page2 = service.queryUserGroups(null, new PageQuery(1, 2));
        assertEquals(2L, page2.getTotal());
        assertEquals(1, page2.getRows().size());
        assertEquals(20L, page2.getRows().iterator().next().getUserId());

        // 按用户昵称检索：matchedByUser = true，展示该用户全部会话数
        var byNick = service.queryUserGroups("爱丽丝", new PageQuery(10, 1));
        assertEquals(1L, byNick.getTotal());
        var matchedAlice = byNick.getRows().iterator().next();
        assertTrue(Boolean.TRUE.equals(matchedAlice.getMatchedByUser()));
        assertEquals(2L, matchedAlice.getSessionCount());

        // 按消息内容检索：matchedByUser = false，只统计命中该内容的会话数
        var byContent = service.queryUserGroups("供应链成本", new PageQuery(10, 1));
        assertEquals(1L, byContent.getTotal());
        var contentAlice = byContent.getRows().iterator().next();
        assertFalse(Boolean.TRUE.equals(contentAlice.getMatchedByUser()));
        assertEquals(1L, contentAlice.getSessionCount());

        // 第二级：精确按 userId 分页加载该用户的会话
        var bo = new MaAdminSessionQueryBo();
        bo.setUserId(10L);
        var aliceSessionsPage1 = service.queryPageList(bo, new PageQuery(1, 1));
        assertEquals(2L, aliceSessionsPage1.getTotal());
        assertEquals(1, aliceSessionsPage1.getRows().size());
        assertEquals(103L, aliceSessionsPage1.getRows().iterator().next().getId());
    }
}
