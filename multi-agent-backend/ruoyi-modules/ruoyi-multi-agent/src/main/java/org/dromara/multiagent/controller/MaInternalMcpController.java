package org.dromara.multiagent.controller;

import cn.dev33.satoken.annotation.SaIgnore;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.web.core.BaseController;
import org.dromara.multiagent.domain.vo.InternalUserClaims;
import org.dromara.multiagent.service.InternalJwtService;
import org.dromara.multiagent.service.MaInternalMcpService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.Map;

/** 机器间 MCP RPC：忽略浏览器 Sa-Token，但每个请求均验证内部 JWT。 */
@SaIgnore
@RestController
@RequiredArgsConstructor
@RequestMapping("/multiAgent/internal/mcp")
public class MaInternalMcpController extends BaseController {
    private final InternalJwtService jwtService;
    private final MaInternalMcpService mcpService;

    /** 执行 MCP 协议请求，仅使用已验签身份。 */
    @PostMapping("/rpc")
    public ResponseEntity<Map<String, Object>> rpc(
        @RequestHeader(value = "X-Internal-User-Token", required = false) String token, @RequestBody JsonNode request) {
        InternalUserClaims claims;
        try { claims = jwtService.verify(token); }
        catch (ServiceException e) {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("jsonrpc", "2.0"); error.put("id", request.get("id"));
            error.put("error", Map.of("code", -32001, "message", "Invalid internal user token"));
            return ResponseEntity.status(401).body(error);
        }
        Map<String, Object> result = mcpService.execute(request, claims);
        return result.isEmpty() ? ResponseEntity.accepted().build() : ResponseEntity.ok(result);
    }
}
