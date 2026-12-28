package org.dromara.multiagent.service;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import cn.hutool.extra.spring.SpringUtil;
import io.github.linpeilie.Converter;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.web.interceptor.PlusWebInvokeTimeInterceptor;
import org.dromara.multiagent.controller.MaModelController;
import org.dromara.multiagent.domain.MaModel;
import org.dromara.multiagent.domain.bo.MaModelBo;
import org.dromara.multiagent.mapper.MaModelMapper;
import org.dromara.multiagent.mapper.MaResourceAuthMapper;
import org.dromara.multiagent.service.impl.MaModelServiceImpl;
import org.hibernate.validator.messageinterpolation.ParameterMessageInterpolator;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MaModelServiceImplTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static ValidatorFactory validatorFactory;
    private static Validator validator;
    private final MaModelMapper models = mock(MaModelMapper.class);
    private final MaResourceAuthMapper grants = mock(MaResourceAuthMapper.class);
    private final MaModelServiceImpl service = new MaModelServiceImpl(models, grants);

    @BeforeAll
    static void setup() {
        StaticApplicationContext context = new StaticApplicationContext();
        context.getBeanFactory().registerSingleton("converter", new Converter());
        context.getBeanFactory().registerSingleton("jsonMapper", JSON);
        context.refresh();
        new SpringUtil().setApplicationContext(context);
        validatorFactory = Validation.byDefaultProvider().configure()
            .messageInterpolator(new ParameterMessageInterpolator()).buildValidatorFactory();
        validator = validatorFactory.getValidator();
    }

    @AfterAll
    static void close() {
        validatorFactory.close();
    }

    @Test
    void insertIgnoresClientIdAndAppliesDefaults() {
        MaModelBo bo = new MaModelBo();
        bo.setId(123L); bo.setModelCode("test"); bo.setModelName("模型"); bo.setApiKeyEnc("  ");
        when(models.selectIdByCodeIncludingDeleted("test")).thenReturn(null);
        when(models.insert(any(MaModel.class))).thenAnswer(call -> {
            MaModel entity = call.getArgument(0);
            assertNull(entity.getId());
            assertEquals("openai-compatible", entity.getProvider());
            assertEquals(131072, entity.getContextWindow());
            assertEquals(0, entity.getSortOrder());
            assertEquals("0", entity.getIsDefault());
            assertEquals("0", entity.getStatus());
            assertEquals("ALL", entity.getScopeType());
            assertNull(entity.getApiKeyEnc());
            entity.setId(99L);
            return 1;
        });
        assertTrue(service.insertByBo(bo));
        assertEquals(99L, bo.getId());
    }

    @Test
    void invalidMutationDoesNotResetDefaultOrDeleteGrants() {
        MaModelBo bo = new MaModelBo();
        bo.setId(10L); bo.setModelCode("duplicate"); bo.setModelName("已存在"); bo.setIsDefault("1");
        when(models.selectIdByCodeIncludingDeleted("duplicate")).thenReturn(10L);
        assertThrows(ServiceException.class, () -> service.insertByBo(bo));
        assertThrows(ServiceException.class, () -> service.updateByBo(bo));
        assertThrows(ServiceException.class, () -> service.deleteWithValidByIds(List.of(), true));
        assertThrows(ServiceException.class, () -> service.deleteWithValidByIds(null, true));
        verify(models, never()).insert(any(MaModel.class));
        verify(models, never()).update(any(), any());
        verifyNoInteractions(grants);
    }

    @Test
    void addAndEditValidationAllowPartialEditsAndRejectInvalidFlags() {
        MaModelBo bo = new MaModelBo();
        assertEquals(2, validator.validate(bo, AddGroup.class).size());
        assertEquals(1, validator.validate(bo, EditGroup.class).size());
        bo.setId(1L);
        assertTrue(validator.validate(bo, EditGroup.class).isEmpty());
        bo.setModelCode("a".repeat(100)); bo.setModelName("名称"); bo.setContextWindow(1);
        assertTrue(validator.validate(bo, AddGroup.class).isEmpty());
        bo.setContextWindow(0); bo.setScopeType("USER"); bo.setStatus("Y"); bo.setIsDefault("2");
        for (Class<?> group : List.of(AddGroup.class, EditGroup.class)) {
            assertEquals(Set.of("contextWindow", "scopeType", "status", "isDefault"),
                validator.validate(bo, group).stream().map(error -> error.getPropertyPath().toString())
                    .collect(java.util.stream.Collectors.toSet()));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "model name", "model\tname", "model\u3000name", "\nname"})
    void rejectsWhitespaceAndOversizedModelCodes(String code) {
        MaModelBo bo = new MaModelBo(); bo.setId(1L); bo.setModelName("名称"); bo.setModelCode(code);
        assertFalse(validator.validate(bo, AddGroup.class).isEmpty());
        assertFalse(validator.validate(bo, EditGroup.class).isEmpty());
        bo.setModelCode("a".repeat(101));
        assertFalse(validator.validate(bo, EditGroup.class).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://user:pass@host/v1", "http://@host", "ftp://host", "my-host/v1",
        "https://", "http:/v1", "http://not a host", "http://host:65536", "https://host:abc/path"})
    void rejectsInvalidBaseUrlsForAddAndEdit(String url) {
        MaModelBo bo = new MaModelBo();
        bo.setId(1L); bo.setModelCode("test"); bo.setModelName("名称"); bo.setBaseUrl(url);
        assertFalse(validator.validate(bo, AddGroup.class).isEmpty());
        assertFalse(validator.validate(bo, EditGroup.class).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "http://127.0.0.1:8080/v1", "https://llm.example/v1", "http://[::1]:8080"})
    void acceptsEmptyOrHttpBaseUrls(String url) {
        MaModelBo bo = new MaModelBo(); bo.setId(1L); bo.setBaseUrl(url);
        assertTrue(validator.validate(bo, EditGroup.class).isEmpty());
    }

    @Test
    void keyIsWriteOnlyAndRemovedFromRequestLogsEvenOnInvalidJson() throws Exception {
        String request = "{\"modelCode\":\"example\",\"apiKeyEnc\":\"private-key\"}";
        MaModelBo bo = JSON.readValue(request, MaModelBo.class);
        assertEquals("private-key", bo.getApiKeyEnc());
        MaModel model = new MaModel(); model.setApiKeyEnc(bo.getApiKeyEnc());
        for (Object target : List.of(bo, model)) {
            assertFalse(JSON.writeValueAsString(target).contains("apiKeyEnc"));
            assertFalse(target.toString().contains("private-key"));
        }
        var interceptor = new PlusWebInvokeTimeInterceptor();
        String safe = ReflectionTestUtils.invokeMethod(interceptor, "sanitizeJsonParam", request);
        assertEquals("{\"modelCode\":\"example\"}", safe);
        String invalid = ReflectionTestUtils.invokeMethod(interceptor, "sanitizeJsonParam", request.substring(0, request.length() - 1));
        assertFalse(invalid.contains("private-key"));
        for (String method : List.of("add", "edit")) {
            assertFalse(MaModelController.class.getMethod(method, MaModelBo.class).getAnnotation(Log.class).isSaveRequestData());
        }
    }

    @Test
    void optionsPermissionAllowsAgentEditorsButRequiresAnAdministrativePermission() throws Exception {
        var permission = MaModelController.class.getMethod("options").getAnnotation(SaCheckPermission.class);
        assertEquals(SaMode.OR, permission.mode());
        assertEquals(Set.of("multiAgent:model:list", "multiAgent:agent:query", "multiAgent:agent:add", "multiAgent:agent:edit"),
            Set.of(permission.value()));
    }
}
