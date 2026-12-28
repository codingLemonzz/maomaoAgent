package org.dromara.multiagent.controller;

import cn.dev33.satoken.interceptor.SaInterceptor;
import cn.dev33.satoken.stp.StpLogic;
import cn.dev33.satoken.stp.StpUtil;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.satoken.handler.SaTokenExceptionHandler;
import org.dromara.multiagent.domain.vo.MaAdminSessionDetailVo;
import org.dromara.multiagent.domain.vo.MaAdminSessionVo;
import org.dromara.multiagent.service.IMaAdminSessionService;
import org.junit.jupiter.api.*;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 验证管理员历史会话接口的 Sa-Token 权限边界：普通工作台用户不可访问。 */
class MaAdminSessionControllerTest {
    private final IMaAdminSessionService service = mock(IMaAdminSessionService.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private StpLogic original;
    private StpLogic logic;
    private MockMvc mvc;

    @BeforeEach
    void open() {
        original = StpUtil.getStpLogic();
        logic = spy(new StpLogic("admin-session-test"));
        doReturn("user-10").when(logic).getLoginId();
        doReturn(List.of("multiAgent:session:use")).when(logic).getPermissionList("user-10");
        StpUtil.setStpLogic(logic);
        mvc = MockMvcBuilders.standaloneSetup(new MaAdminSessionController(service))
            .addInterceptors(new SaInterceptor())
            .setControllerAdvice(new SaTokenExceptionHandler())
            .setMessageConverters(new JacksonJsonHttpMessageConverter(json)).build();
    }

    @AfterEach
    void close() { StpUtil.setStpLogic(original); }

    @Test
    void ordinaryWorkspaceUserIsBlockedFromAllAdminSessionEndpoints() throws Exception {
        var r1 = mvc.perform(get("/multiAgent/admin/session/list")).andReturn();
        assertEquals(403, json.readTree(r1.getResponse().getContentAsString()).path("code").asInt());
        var r2 = mvc.perform(get("/multiAgent/admin/session/100/detail")).andReturn();
        assertEquals(403, json.readTree(r2.getResponse().getContentAsString()).path("code").asInt());
        var r3 = mvc.perform(delete("/multiAgent/admin/session/100")).andReturn();
        assertEquals(403, json.readTree(r3.getResponse().getContentAsString()).path("code").asInt());
        var r4 = mvc.perform(get("/multiAgent/admin/session/users")).andReturn();
        assertEquals(403, json.readTree(r4.getResponse().getContentAsString()).path("code").asInt());
        var r5 = mvc.perform(get("/multiAgent/admin/session/file/99/download")).andReturn();
        assertEquals(403, json.readTree(r5.getResponse().getContentAsString()).path("code").asInt());
        verifyNoInteractions(service);
    }

    @Test
    void adminPermissionsAllowListDetailAndDelete() throws Exception {
        doReturn(List.of("multiAgent:session:list", "multiAgent:session:query", "multiAgent:session:remove"))
            .when(logic).getPermissionList("user-10");
        when(service.queryPageList(any(), any())).thenReturn(PageResult.build(List.of(), 0L));
        when(service.queryUserGroups(any(), any())).thenReturn(PageResult.build(List.of(), 0L));
        when(service.queryDetail(100L)).thenReturn(new MaAdminSessionDetailVo(new MaAdminSessionVo(), List.of(), List.of(), List.of()));
        when(service.deleteByIds(List.of(100L))).thenReturn(1);

        var r1 = mvc.perform(get("/multiAgent/admin/session/list").param("keyword", "报表")).andExpect(status().isOk()).andReturn();
        assertEquals(200, json.readTree(r1.getResponse().getContentAsString()).path("code").asInt());
        var r2 = mvc.perform(get("/multiAgent/admin/session/100/detail")).andExpect(status().isOk()).andReturn();
        assertEquals(200, json.readTree(r2.getResponse().getContentAsString()).path("code").asInt());
        var r3 = mvc.perform(delete("/multiAgent/admin/session/100")).andExpect(status().isOk()).andReturn();
        assertEquals(200, json.readTree(r3.getResponse().getContentAsString()).path("code").asInt());
        var r4 = mvc.perform(get("/multiAgent/admin/session/users").param("keyword", "alice")).andExpect(status().isOk()).andReturn();
        assertEquals(200, json.readTree(r4.getResponse().getContentAsString()).path("code").asInt());
        mvc.perform(get("/multiAgent/admin/session/file/99/download")).andExpect(status().isOk());
        verify(service).downloadFile(eq(99L), any());
    }
}
