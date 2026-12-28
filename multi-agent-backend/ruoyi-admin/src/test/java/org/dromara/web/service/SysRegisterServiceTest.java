package org.dromara.web.service;

import cn.hutool.crypto.digest.BCrypt;
import cn.hutool.extra.spring.SpringUtil;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import jakarta.validation.Validation;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.user.UserException;
import org.dromara.common.core.utils.MessageUtils;
import org.dromara.common.core.utils.SpringUtils;
import org.dromara.common.log.event.LoginInfoEvent;
import org.dromara.common.mybatis.core.mapper.LambdaCrudChainWrapper;
import org.dromara.common.web.config.properties.CaptchaProperties;
import org.dromara.system.api.model.RegisterBody;
import org.dromara.system.domain.SysRole;
import org.dromara.system.domain.SysUser;
import org.dromara.system.domain.SysUserRole;
import org.dromara.system.domain.bo.SysUserBo;
import org.dromara.system.mapper.SysRoleMapper;
import org.dromara.system.mapper.SysUserMapper;
import org.dromara.system.mapper.SysUserRoleMapper;
import org.dromara.system.service.ISysUserService;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.context.ApplicationContext;
import org.springframework.context.support.StaticApplicationContext;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 注册验证码关闭、默认角色授权及失败分支回归。 */
class SysRegisterServiceTest {
    private ISysUserService users;
    private SysUserMapper userMapper;
    private SysRoleMapper roleMapper;
    private SysUserRoleMapper userRoleMapper;
    private SysRegisterService service;
    private RegisterBody body;
    private ApplicationContext context;
    private MockedStatic<SpringUtils> spring;
    private MockedStatic<MessageUtils> messages;

    @BeforeAll
    static void initializeTables() {
        var frameworkContext = new StaticApplicationContext();
        frameworkContext.refresh();
        new SpringUtil().setApplicationContext(frameworkContext);
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "register-test");
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, SysRole.class);
        TableInfoHelper.initTableInfo(assistant, SysUserRole.class);
    }

    @BeforeEach
    void open() {
        users = mock(ISysUserService.class);
        userMapper = mock(SysUserMapper.class);
        roleMapper = mock(SysRoleMapper.class);
        userRoleMapper = mock(SysUserRoleMapper.class);
        when(userMapper.currentModelClass()).thenReturn(SysUser.class);
        when(roleMapper.currentModelClass()).thenReturn(SysRole.class);
        when(userMapper.lambda()).thenAnswer(call -> new LambdaCrudChainWrapper<>(userMapper));
        when(roleMapper.lambda()).thenAnswer(call -> new LambdaCrudChainWrapper<>(roleMapper));
        when(users.registerUser(any())).thenReturn(true);
        var registered = new SysUser(); registered.setUserId(123L);
        when(userMapper.selectOne(any(Wrapper.class))).thenReturn(registered);
        var role = new SysRole(); role.setRoleId(1769000000000000100L);
        when(roleMapper.selectOne(any(Wrapper.class))).thenReturn(role);
        when(userRoleMapper.insert(any(SysUserRole.class))).thenReturn(1);
        var captcha = new CaptchaProperties(); captcha.setEnable(false);
        service = spy(new SysRegisterService(users, userMapper, roleMapper, userRoleMapper, captcha));
        body = new RegisterBody(); body.setUsername("new-user"); body.setPassword("test-password");
        body.setUserType("sys_user"); body.setClientId("test-client"); body.setGrantType("password");
        context = mock(ApplicationContext.class);
        spring = mockStatic(SpringUtils.class);
        spring.when(SpringUtils::context).thenReturn(context);
        messages = mockStatic(MessageUtils.class);
        messages.when(() -> MessageUtils.message("user.register.success")).thenReturn("注册成功");
    }

    @AfterEach
    void close() {
        if (messages != null) { messages.close(); }
        if (spring != null) { spring.close(); }
    }

    @Test
    void canRegisterWithoutCaptchaAndBindsOnlyWorkspaceRoleAfterInsert() {
        try (var validatorFactory = Validation.buildDefaultValidatorFactory()) {
            assertTrue(validatorFactory.getValidator().validate(body).isEmpty());
        }
        service.register(body);
        verify(service, never()).validateCaptcha(any(), any(), any());
        var registered = ArgumentCaptor.forClass(SysUserBo.class);
        verify(users).registerUser(registered.capture());
        assertEquals("new-user", registered.getValue().getUserName());
        assertTrue(BCrypt.checkpw(body.getPassword(), registered.getValue().getPassword()));
        var order = inOrder(users, roleMapper, userMapper, userRoleMapper);
        order.verify(users).registerUser(any());
        order.verify(roleMapper).selectOne(any(Wrapper.class));
        order.verify(userMapper).selectOne(any(Wrapper.class));
        var bound = ArgumentCaptor.forClass(SysUserRole.class);
        order.verify(userRoleMapper).insert(bound.capture());
        assertEquals(123L, bound.getValue().getUserId());
        assertEquals(1769000000000000100L, bound.getValue().getRoleId());
        verify(context).publishEvent(any(LoginInfoEvent.class));
    }

    @Test
    void defaultRoleQueryRequiresWorkspaceKeyAndEnabledStatus() {
        service.register(body);
        var query = ArgumentCaptor.forClass(Wrapper.class);
        verify(roleMapper).selectOne(query.capture());
        var wrapper = (LambdaCrudChainWrapper<?, ?>) query.getValue();
        assertTrue(wrapper.getSqlSegment().contains("role_key"));
        assertTrue(wrapper.getSqlSegment().contains("status"));
        assertTrue(wrapper.getParamNameValuePairs().containsValue("workspace_user"));
        assertTrue(wrapper.getParamNameValuePairs().containsValue("0"));
    }

    @Test
    void missingOrDisabledDefaultRoleDoesNotBlockRegistration() {
        when(roleMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        assertDoesNotThrow(() -> service.register(body));
        verify(users).registerUser(any());
        verify(userRoleMapper, never()).insert(any(SysUserRole.class));
        verify(context).publishEvent(any(LoginInfoEvent.class));
    }

    @Test
    void duplicateUsernameAndInsertFailureNeverGrantRoles() {
        when(userMapper.exists(any(Wrapper.class))).thenReturn(true);
        assertThrows(UserException.class, () -> service.register(body));
        verifyNoInteractions(users, roleMapper, userRoleMapper);
        when(userMapper.exists(any(Wrapper.class))).thenReturn(false);
        when(users.registerUser(any())).thenReturn(false);
        assertThrows(UserException.class, () -> service.register(body));
        verify(userRoleMapper, never()).insert(any(SysUserRole.class));
        verifyNoInteractions(roleMapper, context);
    }

    @Test
    void missingInsertedUserAndAuthorizationFailuresPropagateForTransactionRollback() {
        when(userMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        assertThrows(UserException.class, () -> service.register(body));
        verify(userRoleMapper, never()).insert(any(SysUserRole.class));
        var registered = new SysUser(); registered.setUserId(123L);
        when(userMapper.selectOne(any(Wrapper.class))).thenReturn(registered);
        doThrow(new IllegalStateException("authorization failed")).when(userRoleMapper).insert(any(SysUserRole.class));
        assertThrows(IllegalStateException.class, () -> service.register(body));
        verifyNoInteractions(context);
    }
}
