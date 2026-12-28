package org.dromara.multiagent.domain.vo;

import java.util.List;

/** 已验签的内部身份；sessionId 是传给网关的 sessionKey，ID 在线上编码为字符串避免 JS 精度丢失。 */
public record InternalUserClaims(Long userId, Long deptId, List<Long> roleIds, String sessionId, String traceId, String scope) {
    /** 兼容不需要管理作用域的现有会话调用。 */
    public InternalUserClaims(Long userId, Long deptId, List<Long> roleIds, String sessionId, String traceId) {
        this(userId, deptId, roleIds, sessionId, traceId, null);
    }
    public InternalUserClaims {
        roleIds = roleIds == null ? List.of() : List.copyOf(roleIds);
    }
}
