package org.dromara.multiagent.controller;

import org.dromara.multiagent.domain.bo.*;
import org.dromara.multiagent.domain.vo.InternalUserClaims;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.List;

/** 使用真实验签、Controller、服务和SQL验证内部身份边界。 */
class MaInternalMemoryControllerTest {
    private UserMemoryTestDatabase db;
    private MockMvc mvc;
    private InternalJwtService jwt;
    private String token;

    @BeforeEach
    void setup() throws Exception {
        db = new UserMemoryTestDatabase();
        jwt = new InternalJwtService("dev-multi-agent-internal-jwt-secret-change-me-32bytes", 300, db.json);
        token = jwt.sign(new InternalUserClaims(10L, 100L, List.of(), "session-a", "trace-a"));
        mvc = MockMvcBuilders.standaloneSetup(new MaInternalMemoryController(jwt, db.service))
            .setMessageConverters(new JacksonJsonHttpMessageConverter(db.json)).build();
    }

    @AfterEach
    void close() { db.close(); }

    @ParameterizedTest
    @ValueSource(strings = {"search", "save", "update", "delete", "apply-extract"})
    void everyEndpointRejectsMissingAndInvalidTokens(String action) throws Exception {
        for (String credential : List.of("", "unverified-token")) {
            mvc.perform(post("/multiAgent/internal/memory/" + action).contentType("application/json")
                .header("X-Internal-User-Token", credential).content("{}"))
                .andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/multiAgent/internal/memory/" + action).contentType("application/json").content("{}"))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void forgedUserAndSourceParametersCannotOverrideVerifiedClaims() throws Exception {
        var result = mvc.perform(post("/multiAgent/internal/memory/save").header("X-Internal-User-Token", token)
            .contentType("application/json").content("{\"userId\":20,\"sourceSessionId\":2,\"sourceType\":\"MANUAL\",\"content\":\"中文报表\"}"))
            .andExpect(status().isOk()).andReturn();
        long id = db.json.readTree(result.getResponse().getContentAsString()).path("data").path("memoryId").asLong();
        var memory = db.sql.getMapper(MaUserMemoryMapper.class).selectById(id);
        assertEquals(10L, memory.getUserId()); assertEquals(1L, memory.getSourceSessionId()); assertEquals("AGENT_TOOL", memory.getSourceType());
        var duplicate = mvc.perform(post("/multiAgent/internal/memory/save").header("X-Internal-User-Token", token)
            .contentType("application/json").content("{\"content\":\"中文报表\"}"))
            .andExpect(status().isOk()).andReturn();
        assertEquals(id, db.json.readTree(duplicate.getResponse().getContentAsString()).at("/data/memoryId").asLong());
        assertEquals(1, db.service.queryAudits(10L).size());
        MaUserMemoryBo other = new MaUserMemoryBo(); other.setContent("英文报表");
        db.service.changeMemory("ADD", other, 20L, null, "MANUAL", null);
        var search = mvc.perform(post("/multiAgent/internal/memory/search").header("X-Internal-User-Token", token)
            .contentType("application/json").content("{\"userId\":20,\"query\":\"报表\"}"))
            .andExpect(status().isOk()).andReturn();
        var found = db.json.readTree(search.getResponse().getContentAsString()).path("data");
        assertEquals(1, found.size()); assertEquals("中文报表", found.get(0).path("content").asString());
        for (String action : List.of("update", "delete")) {
            mvc.perform(post("/multiAgent/internal/memory/" + action).header("X-Internal-User-Token", token)
                .contentType("application/json").content("{\"userId\":20,\"memoryId\":\"" + other.getId() + "\",\"content\":\"越权\"}"))
                .andExpect(status().isForbidden());
        }
        mvc.perform(post("/multiAgent/internal/memory/update").header("X-Internal-User-Token", token)
            .contentType("application/json").content("{\"memoryId\":\"" + id + "\",\"content\":\"中文表头\"}"))
            .andExpect(status().isOk());
        mvc.perform(post("/multiAgent/internal/memory/delete").header("X-Internal-User-Token", token)
            .contentType("application/json").content("{\"memoryId\":\"" + id + "\"}"))
            .andExpect(status().isOk());
        assertNull(db.sql.getMapper(MaUserMemoryMapper.class).selectById(id));
        assertNotNull(db.sql.getMapper(MaUserMemoryMapper.class).selectById(other.getId()));
    }

    @Test
    void appliesOnlySafePersonalOperationsAndIgnoresForgedExtractionIdentity() throws Exception {
        var response = mvc.perform(post("/multiAgent/internal/memory/apply-extract").header("X-Internal-User-Token", token)
            .contentType("application/json").content("{\"userId\":20,\"sessionId\":2,\"operations\":["
                + "{\"action\":\"ADD\",\"content\":\"长期偏好\",\"confidence\":0.8,\"userId\":20},"
                + "{\"action\":\"ADD\",\"content\":\"secret=test\",\"confidence\":0.9}]}"))
            .andExpect(status().isOk()).andReturn();
        var data = db.json.readTree(response.getResponse().getContentAsString()).path("data");
        assertEquals(1, data.size()); assertEquals(10L, data.get(0).path("userId").asLong());
        assertEquals("AUTO_EXTRACT", data.get(0).path("sourceType").asString());
        assertEquals(1L, data.get(0).path("sourceSessionId").asLong());
        var setting = new MaUserMemorySettingBo(); setting.setAutoExtractEnabled("0"); db.service.updateSetting(10L, setting);
        var blocked = mvc.perform(post("/multiAgent/internal/memory/apply-extract").header("X-Internal-User-Token", token)
            .contentType("application/json").content("{\"operations\":[{\"action\":\"ADD\",\"content\":\"不可学习\",\"confidence\":1}]}"))
            .andExpect(status().isOk()).andReturn();
        assertEquals(0, db.json.readTree(blocked.getResponse().getContentAsString()).path("data").size());
    }

    @Test
    void rejectsSessionMismatchScopedTokensIncognitoDisabledMemoryAndSensitiveWrites() throws Exception {
        for (InternalUserClaims claims : List.of(new InternalUserClaims(20L, null, List.of(), "session-a", "t"),
            new InternalUserClaims(10L, null, List.of(), "session-a", "t", "skill-download"))) {
            mvc.perform(post("/multiAgent/internal/memory/search").header("X-Internal-User-Token", jwt.sign(claims))
                .contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
        }
        mvc.perform(post("/multiAgent/internal/memory/save").header("X-Internal-User-Token", token)
            .contentType("application/json").content("{\"content\":\"Bearer sensitive\"}"))
            .andExpect(status().isBadRequest());
        var sessionMapper = db.sql.getMapper(MaSessionMapper.class); var session = sessionMapper.selectById(1L);
        session.setIncognito("1"); sessionMapper.updateById(session);
        mvc.perform(post("/multiAgent/internal/memory/save").header("X-Internal-User-Token", token)
            .contentType("application/json").content("{\"content\":\"不可保存\"}"))
            .andExpect(status().isForbidden());
        session.setIncognito("0"); sessionMapper.updateById(session);
        var setting = new MaUserMemorySettingBo(); setting.setMemoryEnabled("0"); db.service.updateSetting(10L, setting);
        mvc.perform(post("/multiAgent/internal/memory/search").header("X-Internal-User-Token", token)
            .contentType("application/json").content("{}"))
            .andExpect(status().isForbidden());
        assertTrue(db.service.queryAudits(10L).isEmpty());
    }
}
