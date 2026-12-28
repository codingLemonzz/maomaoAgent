package org.dromara.multiagent.service;

import cn.hutool.extra.spring.SpringUtil;
import com.baomidou.mybatisplus.core.*;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import io.github.linpeilie.Converter;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.*;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.impl.MaUserMemoryServiceImpl;
import org.springframework.context.support.StaticApplicationContext;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;

/** 记忆服务与内部HTTP接口共用的真实Mapper/H2测试数据库。 */
public final class UserMemoryTestDatabase implements AutoCloseable {
    public final JsonMapper json = JsonMapper.builder().build();
    public final SqlSession sql;
    public final SqlSessionFactory factory;
    public final MaUserMemoryServiceImpl service;

    public UserMemoryTestDatabase() throws Exception {
        var context = new StaticApplicationContext();
        context.getBeanFactory().registerSingleton("converter", new Converter());
        context.getBeanFactory().registerSingleton("jsonMapper", json);
        context.refresh();
        new SpringUtil().setApplicationContext(context);
        var source = new UnpooledDataSource("org.h2.Driver", "jdbc:h2:mem:memory_" + UUID.randomUUID()
            + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (var input = getClass().getResourceAsStream("/multi-agent-schema.sql");
             var connection = source.getConnection(); var statement = connection.createStatement()) {
            for (String ddl : new String(Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8).split(";")) {
                if (!ddl.isBlank()) { statement.execute(ddl); }
            }
            statement.execute("INSERT INTO ma_session(id,session_key,user_id,main_agent_id) VALUES(1,'session-a',10,1),(2,'session-b',20,1)");
        }
        var config = new MybatisConfiguration();
        config.setEnvironment(new Environment("h2", new JdbcTransactionFactory(), source));
        config.setMapUnderscoreToCamelCase(true);
        GlobalConfigUtils.setGlobalConfig(config, new GlobalConfig().setDbConfig(new GlobalConfig.DbConfig()
            .setLogicDeleteValue("1").setLogicNotDeleteValue("0")));
        for (Class<?> mapper : List.of(MaUserMemoryMapper.class, MaUserMemorySettingMapper.class,
            MaUserMemoryAuditMapper.class, MaSessionMapper.class)) { config.addMapper(mapper); }
        factory = new MybatisSqlSessionFactoryBuilder().build(config);
        sql = factory.openSession(true);
        service = new MaUserMemoryServiceImpl(sql.getMapper(MaUserMemoryMapper.class), sql.getMapper(MaUserMemorySettingMapper.class),
            sql.getMapper(MaUserMemoryAuditMapper.class), sql.getMapper(MaSessionMapper.class), new MemorySanitizer());
    }

    @Override
    public void close() { sql.close(); }
}
