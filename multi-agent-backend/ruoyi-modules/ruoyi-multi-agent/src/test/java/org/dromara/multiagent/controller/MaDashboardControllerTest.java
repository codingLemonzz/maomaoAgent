package org.dromara.multiagent.controller;

import cn.dev33.satoken.interceptor.SaInterceptor;
import cn.dev33.satoken.stp.StpLogic;
import cn.dev33.satoken.stp.StpUtil;
import org.dromara.common.satoken.handler.SaTokenExceptionHandler;
import org.dromara.multiagent.service.IMaDashboardService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 通过真实 Sa-Token 注解拦截和权限判定，验证管理权限边界。 */
class MaDashboardControllerTest {
    private final IMaDashboardService service = mock(IMaDashboardService.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private StpLogic original;
    private StpLogic logic;
    private MockMvc mvc;

    @BeforeEach
    void open() {
        original = StpUtil.getStpLogic();
        logic = spy(new StpLogic("dashboard-test"));
        // 仅提供已认证身份与权限清单，保留 checkPermissionOr 的真实判断。
        doReturn("user-10").when(logic).getLoginId();
        doReturn(List.of("multiAgent:session:use")).when(logic).getPermissionList("user-10");
        StpUtil.setStpLogic(logic);
        mvc = MockMvcBuilders.standaloneSetup(new MaDashboardController(service))
            .addInterceptors(new SaInterceptor())
            .setControllerAdvice(new SaTokenExceptionHandler())
            .setMessageConverters(new JacksonJsonHttpMessageConverter(json)).build();
    }

    @AfterEach
    void close() { StpUtil.setStpLogic(original); }

    @ParameterizedTest
    @ValueSource(strings = {"multiAgent:agent:list", "multiAgent:skill:list", "multiAgent:mcp:list",
        "multiAgent:model:list", "system:user:list", "*:*:*"})
    void anyManagementPermissionCanReadOverview(String permission) throws Exception {
        doReturn(List.of(permission)).when(logic).getPermissionList("user-10");
        var response = mvc.perform(get("/multiAgent/dashboard/overview")).andExpect(status().isOk()).andReturn();
        assertEquals(200, json.readTree(response.getResponse().getContentAsString()).path("code").asInt());
        verify(service).overview(14);
    }

    @ParameterizedTest
    @ValueSource(strings = {"multiAgent:session:use", "", "multiAgent:agent:query", "multiAgent:memory:list"})
    void ordinaryUsersCannotBypassWithQueryParameters(String permission) throws Exception {
        doReturn(List.of(permission)).when(logic).getPermissionList("user-10");
        var response = mvc.perform(get("/multiAgent/dashboard/overview").param("days", "30")
            .param("userId", "1").param("roles", "superadmin").param("permissions", "*:*:*"))
            .andReturn();
        // 与项目统一异常处理保持一致：R.code=403，拒绝请求不会进入统计服务。
        assertEquals(403, json.readTree(response.getResponse().getContentAsString()).path("code").asInt());
        verifyNoInteractions(service);
    }

    @Test
    void passesDaysAndRejectsMalformedParameters() throws Exception {
        doReturn(List.of("system:user:list")).when(logic).getPermissionList("user-10");
        mvc.perform(get("/multiAgent/dashboard/overview").param("days", "7")).andExpect(status().isOk());
        verify(service).overview(7);
        mvc.perform(get("/multiAgent/dashboard/overview").param("days", "invalid")).andExpect(status().isBadRequest());
        verifyNoMoreInteractions(service);
    }
}
