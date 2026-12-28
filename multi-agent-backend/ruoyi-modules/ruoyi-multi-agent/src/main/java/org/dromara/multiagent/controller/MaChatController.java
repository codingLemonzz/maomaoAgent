package org.dromara.multiagent.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.web.core.BaseController;
import org.dromara.multiagent.domain.bo.MaChatAnswerBo;
import org.dromara.multiagent.domain.bo.MaChatBo;
import org.dromara.multiagent.domain.bo.MaChatCompactBo;
import org.dromara.multiagent.domain.bo.MaChatSteerBo;
import org.dromara.multiagent.service.MaChatService;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 员工个人会话的流式执行入口。 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/multiAgent/chat")
@SaCheckPermission("multiAgent:session:use")
public class MaChatController extends BaseController {
    private final MaChatService chatService;

    /** 发送问题并持续接收网关事件。 */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@Valid @RequestBody MaChatBo bo, HttpServletResponse response) {
        SseEmitter emitter = chatService.stream(bo);
        prepareSseResponse(response);
        return emitter;
    }

    /** 刷新页面或切回运行中会话时重连实时事件流，自动重放已输出内容。 */
    @GetMapping(value = "/subscribe/{sessionId}", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter subscribe(@NotNull @PathVariable Long sessionId, HttpServletResponse response) {
        SseEmitter emitter = chatService.subscribe(sessionId);
        prepareSseResponse(response);
        return emitter;
    }

    /** 业务校验成功后覆盖鉴权拦截器的 JSON 默认响应类型。 */
    private void prepareSseResponse(HttpServletResponse response) {
        response.setContentType(MediaType.TEXT_EVENT_STREAM_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");
    }

    /** 客户端仅接受 SSE 时，业务校验失败仍按统一 R 格式返回 JSON。 */
    @ExceptionHandler(ServiceException.class)
    public ResponseEntity<R<Void>> handleServiceException(ServiceException exception) {
        R<Void> result = exception.getCode() == null ? R.fail(exception.getMessage())
            : R.fail(exception.getCode(), exception.getMessage());
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(result);
    }

    /** 取消本人会话当前轮次。 */
    @PostMapping("/cancel/{sessionId}")
    public R<Void> cancel(@NotNull @PathVariable Long sessionId) {
        chatService.cancel(sessionId);
        return R.ok();
    }

    /** 回复运行中弹出的 ask_user_question 结构化提问卡片。 */
    @PostMapping("/answer")
    public R<Map<String, Object>> answer(@Valid @RequestBody MaChatAnswerBo bo) {
        return R.ok(chatService.answer(bo));
    }

    /** 运行中插话补充指令（Steer）。 */
    @PostMapping("/steer")
    public R<Map<String, Object>> steer(@Valid @RequestBody MaChatSteerBo bo) {
        return R.ok(chatService.steer(bo));
    }

    /** 手动触发空闲会话上下文压缩（/compact）。 */
    @PostMapping("/compact")
    public R<Map<String, Object>> compact(@Valid @RequestBody MaChatCompactBo bo) {
        return R.ok(chatService.compact(bo));
    }
}
