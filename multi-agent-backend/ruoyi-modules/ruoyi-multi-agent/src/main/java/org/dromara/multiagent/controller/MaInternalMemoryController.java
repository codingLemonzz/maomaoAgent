package org.dromara.multiagent.controller;

import cn.dev33.satoken.annotation.SaIgnore;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.web.core.BaseController;
import org.dromara.multiagent.domain.MaSession;
import org.dromara.multiagent.domain.bo.*;
import org.dromara.multiagent.domain.vo.*;
import org.dromara.multiagent.service.IMaUserMemoryService;
import org.dromara.multiagent.service.InternalJwtService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;

/** 内部记忆回调，仅信任已验签JWT中的员工与会话身份。 */
@SaIgnore
@RestController
@RequiredArgsConstructor
@RequestMapping("/multiAgent/internal/memory")
public class MaInternalMemoryController extends BaseController {
    private final InternalJwtService jwtService;
    private final IMaUserMemoryService memoryService;

    /** 检索凭证所属员工的记忆。 */
    @PostMapping("/search")
    public ResponseEntity<R<List<MaUserMemoryVo>>> search(
        @RequestHeader(value = "X-Internal-User-Token", required = false) String token,
        @Valid @RequestBody MaMemorySearchBo bo) {
        InternalUserClaims claims;
        try { claims = jwtService.verify(token); }
        catch (ServiceException e) { return ResponseEntity.status(401).body(R.fail("内部凭证无效或已过期")); }
        try {
            memoryService.requireMemoryAccess(claims);
            return ResponseEntity.ok(R.ok(memoryService.searchInternal(claims.userId(), bo.getQuery(), bo.getCategory(),
                bo.getLimit() == null ? 10 : bo.getLimit())));
        } catch (ServiceException e) { return ResponseEntity.status(e.getCode() == null ? 400 : e.getCode()).body(R.fail(e.getMessage())); }
    }

    /** 新增记忆；请求中的sourceType及userId均不参与赋值。 */
    @PostMapping("/save")
    public ResponseEntity<R<Object>> save(
        @RequestHeader(value = "X-Internal-User-Token", required = false) String token,
        @Valid @RequestBody MaUserMemoryBo bo) {
        InternalUserClaims claims;
        try { claims = jwtService.verify(token); }
        catch (ServiceException e) { return ResponseEntity.status(401).body(R.fail("内部凭证无效或已过期")); }
        try {
            MaSession session = memoryService.requireMemoryAccess(claims);
            MaUserMemoryAuditVo changed = memoryService.changeMemory("ADD", bo, claims.userId(), claims.deptId(), "AGENT_TOOL", session.getId());
            // 幂等命中仍返回原记忆ID，供工具确认成功；不伪造新的审计记录。
            return ResponseEntity.ok(R.ok(changed == null ? Map.of("memoryId", bo.getId().toString(), "unchanged", true) : changed));
        } catch (ServiceException e) { return ResponseEntity.status(e.getCode() == null ? 400 : e.getCode()).body(R.fail(e.getMessage())); }
    }

    /** 修改本人记忆，禁止跨员工ID操作。 */
    @PostMapping("/update")
    public ResponseEntity<R<MaUserMemoryAuditVo>> update(
        @RequestHeader(value = "X-Internal-User-Token", required = false) String token,
        @Valid @RequestBody MaUserMemoryBo bo) {
        InternalUserClaims claims;
        try { claims = jwtService.verify(token); }
        catch (ServiceException e) { return ResponseEntity.status(401).body(R.fail("内部凭证无效或已过期")); }
        try {
            MaSession session = memoryService.requireMemoryAccess(claims);
            return ResponseEntity.ok(R.ok(memoryService.changeMemory("UPDATE", bo, claims.userId(), claims.deptId(), "AGENT_TOOL", session.getId())));
        } catch (ServiceException e) { return ResponseEntity.status(e.getCode() == null ? 400 : e.getCode()).body(R.fail(e.getMessage())); }
    }

    /** 软删本人记忆。 */
    @PostMapping("/delete")
    public ResponseEntity<R<MaUserMemoryAuditVo>> delete(
        @RequestHeader(value = "X-Internal-User-Token", required = false) String token,
        @Valid @RequestBody MaUserMemoryBo bo) {
        InternalUserClaims claims;
        try { claims = jwtService.verify(token); }
        catch (ServiceException e) { return ResponseEntity.status(401).body(R.fail("内部凭证无效或已过期")); }
        try {
            MaSession session = memoryService.requireMemoryAccess(claims);
            return ResponseEntity.ok(R.ok(memoryService.changeMemory("DELETE", bo, claims.userId(), claims.deptId(), "AGENT_TOOL", session.getId())));
        } catch (ServiceException e) { return ResponseEntity.status(e.getCode() == null ? 400 : e.getCode()).body(R.fail(e.getMessage())); }
    }

    /** 批量应用自动抽取结果，返回实际生效的变更。 */
    @PostMapping("/apply-extract")
    public ResponseEntity<R<List<MaUserMemoryAuditVo>>> applyExtract(
        @RequestHeader(value = "X-Internal-User-Token", required = false) String token,
        @RequestBody MaMemoryExtractBo bo) {
        InternalUserClaims claims;
        try { claims = jwtService.verify(token); }
        catch (ServiceException e) { return ResponseEntity.status(401).body(R.fail("内部凭证无效或已过期")); }
        try {
            return ResponseEntity.ok(R.ok(memoryService.applyExtractedOperations(claims, bo.getOperations())));
        } catch (ServiceException e) { return ResponseEntity.status(e.getCode() == null ? 400 : e.getCode()).body(R.fail(e.getMessage())); }
    }
}
