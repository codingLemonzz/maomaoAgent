package org.dromara.multiagent.controller;

import org.dromara.common.core.exception.ServiceException;
import org.dromara.multiagent.domain.bo.MaChatBo;
import org.dromara.multiagent.service.MaChatService;
import org.dromara.common.web.handler.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.HandlerInterceptor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MaChatControllerTest {
    private final MaChatService service = mock(MaChatService.class);
    private final MaChatController controller = new MaChatController(service);

    @Test
    void successfulStreamOverridesSecurityJsonHeaders() {
        MaChatBo bo = new MaChatBo();
        SseEmitter emitter = new SseEmitter(900000L);
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setContentType("application/json;charset=UTF-8");
        when(service.stream(bo)).thenAnswer(call -> {
            assertTrue(response.getContentType().startsWith("application/json"));
            return emitter;
        });

        assertSame(emitter, controller.stream(bo, response));
        assertTrue(response.getContentType().startsWith("text/event-stream"));
        assertEquals("UTF-8", response.getCharacterEncoding());
        assertEquals("no-cache", response.getHeader("Cache-Control"));
        assertEquals("no", response.getHeader("X-Accel-Buffering"));
    }

    @Test
    void failedValidationPreservesJsonResponseForExceptionHandler() {
        MaChatBo bo = new MaChatBo();
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setContentType("application/json;charset=UTF-8");
        String originalContentType = response.getContentType();
        when(service.stream(bo)).thenThrow(new ServiceException("会话不存在或无权访问"));

        assertThrows(ServiceException.class, () -> controller.stream(bo, response));
        assertEquals(originalContentType, response.getContentType());
        assertNull(response.getHeader("Cache-Control"));
        assertNull(response.getHeader("X-Accel-Buffering"));
    }

    @Test
    void accessDeniedReturnsJsonEvenWhenClientAcceptsSse() throws Exception {
        when(service.stream(any())).thenThrow(new ServiceException("会话不存在或无权访问"));
        var mvc = MockMvcBuilders.standaloneSetup(controller)
            .setMessageConverters(new JacksonJsonHttpMessageConverter(JsonMapper.builder().build()))
            .setControllerAdvice(new GlobalExceptionHandler())
            .addInterceptors(new HandlerInterceptor() {
                @Override
                public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                    response.setContentType("application/json;charset=UTF-8");
                    return true;
                }
            }).build();

        mvc.perform(post("/multiAgent/chat/stream").contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.TEXT_EVENT_STREAM).content("{\"sessionId\":1,\"prompt\":\"问题\"}"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.msg").value("会话不存在或无权访问"));
    }
}
