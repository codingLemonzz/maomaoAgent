package org.dromara.multiagent.controller;

import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.multiagent.domain.bo.MaUserMemoryBo;
import org.dromara.multiagent.mapper.MaUserMemoryMapper;
import org.dromara.multiagent.service.UserMemoryTestDatabase;
import org.junit.jupiter.api.*;
import org.mockito.MockedStatic;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 本人管理接口身份与完整增删改、置顶、设置及审计回滚流程。 */
class MaUserMemoryControllerTest {
    private UserMemoryTestDatabase db;
    private MockedStatic<LoginHelper> login;
    private MockMvc mvc;

    @BeforeEach
    void open() throws Exception {
        db = new UserMemoryTestDatabase();
        login = mockStatic(LoginHelper.class);
        login.when(LoginHelper::getUserId).thenReturn(10L);
        login.when(LoginHelper::getDeptId).thenReturn(100L);
        mvc = MockMvcBuilders.standaloneSetup(new MaUserMemoryController(db.service))
            .setMessageConverters(new JacksonJsonHttpMessageConverter(db.json)).build();
    }

    @AfterEach
    void close() { login.close(); db.close(); }

    @Test
    void managementCrudAndRollbackUseOnlyLoginIdentity() throws Exception {
        var created = mvc.perform(post("/multiAgent/memory").contentType("application/json")
            .content("{\"userId\":20,\"sourceType\":\"AUTO_EXTRACT\",\"content\":\"长期项目\",\"tier\":\"ARCHIVAL\"}"))
            .andExpect(status().isOk()).andReturn();
        long id = db.json.readTree(created.getResponse().getContentAsString()).at("/data/memoryId").asLong();
        var stored = db.sql.getMapper(MaUserMemoryMapper.class).selectById(id);
        assertEquals(10L, stored.getUserId()); assertEquals(100L, stored.getDeptId()); assertEquals("MANUAL", stored.getSourceType());
        mvc.perform(put("/multiAgent/memory").contentType("application/json")
            .content("{\"id\":\"" + id + "\",\"content\":\"长期项目背景\",\"category\":\"PROJECT\",\"keywords\":\"项目\"}"))
            .andExpect(status().isOk());
        mvc.perform(put("/multiAgent/memory/" + id + "/pin")).andExpect(status().isOk());
        var listed = mvc.perform(get("/multiAgent/memory/list").param("userId", "20").param("category", "PROJECT").param("tier", "CORE").param("keyword", "项目"))
            .andExpect(status().isOk()).andReturn();
        assertEquals(1, db.json.readTree(listed.getResponse().getContentAsString()).path("data").size());
        var deleted = mvc.perform(delete("/multiAgent/memory/" + id)).andExpect(status().isOk()).andReturn();
        long auditId = db.json.readTree(deleted.getResponse().getContentAsString()).at("/data/id").asLong();
        assertNull(db.sql.getMapper(MaUserMemoryMapper.class).selectById(id));
        mvc.perform(post("/multiAgent/memory/audits/" + auditId + "/rollback")).andExpect(status().isOk());
        assertEquals("长期项目背景", db.sql.getMapper(MaUserMemoryMapper.class).selectById(id).getContent());
        var audits = mvc.perform(get("/multiAgent/memory/audits").param("userId", "20")).andExpect(status().isOk()).andReturn();
        assertEquals(5, db.json.readTree(audits.getResponse().getContentAsString()).path("data").size());
        mvc.perform(delete("/multiAgent/memory/clear")).andExpect(status().isOk());
        assertTrue(db.service.queryList(10L, new MaUserMemoryBo()).isEmpty());
    }

    @Test
    void settingsIgnoreForgedUserAndPreserveOtherUsersDefaults() throws Exception {
        var defaults = mvc.perform(get("/multiAgent/memory/setting").param("userId", "20")).andExpect(status().isOk()).andReturn();
        assertEquals("1", db.json.readTree(defaults.getResponse().getContentAsString()).at("/data/memoryEnabled").asString());
        var updated = mvc.perform(put("/multiAgent/memory/setting").contentType("application/json")
            .content("{\"userId\":20,\"memoryEnabled\":\"0\",\"autoExtractEnabled\":\"0\",\"maxCoreItems\":30}"))
            .andExpect(status().isOk()).andReturn();
        assertEquals(10L, db.json.readTree(updated.getResponse().getContentAsString()).at("/data/userId").asLong());
        assertEquals("0", db.service.getSetting(10L).getMemoryEnabled());
        assertEquals("1", db.service.getSetting(20L).getMemoryEnabled());
        mvc.perform(put("/multiAgent/memory/setting").contentType("application/json").content("{\"maxCoreItems\":31}"))
            .andExpect(status().isBadRequest());
    }
}
