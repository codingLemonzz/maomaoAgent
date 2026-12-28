package org.dromara.multiagent.service;

import org.dromara.common.core.exception.ServiceException;
import org.dromara.multiagent.domain.vo.InternalUserClaims;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.*;

/** 基于 JCA HMAC 和项目 Jackson 的内部短期 JWT，不依赖第三方 JWT 库。 */
@Service
public class InternalJwtService {
    public static final String ISSUER = "multi-agent-control-plane";
    private final byte[] secret;
    private final long ttlSeconds;
    private final JsonMapper jsonMapper;
    private final Clock clock;

    @Autowired
    public InternalJwtService(
        @Value("${multi-agent.gateway.jwt-secret:dev-multi-agent-internal-jwt-secret-change-me-32bytes}") String secret,
        @Value("${multi-agent.gateway.jwt-ttl-seconds:1800}") long ttlSeconds, JsonMapper jsonMapper) {
        this(secret, ttlSeconds, jsonMapper, Clock.systemUTC());
    }

    /** 注入时钟以验证过期、签发时间边界。 */
    public InternalJwtService(String secret, long ttlSeconds, JsonMapper jsonMapper, Clock clock) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32 || ttlSeconds <= 0 || ttlSeconds > 7200) {
            throw new IllegalArgumentException("内部 JWT 密钥至少 32 字节，有效期应为 1 至 7200 秒");
        }
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.ttlSeconds = ttlSeconds;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    /** 为指定用户与会话签发短期凭证。 */
    public String sign(InternalUserClaims claims) {
        return sign(claims, ttlSeconds);
    }

    /** 按本轮所需有效期签发凭证，有效期限制在 60 至 7200 秒。 */
    public String sign(InternalUserClaims claims, long customTtlSeconds) {
        if (claims == null || claims.userId() == null || claims.userId() <= 0 || claims.sessionId() == null
            || claims.sessionId().isBlank() || claims.traceId() == null || claims.traceId().isBlank()) {
            throw new ServiceException("内部身份参数不完整");
        }
        long now = clock.instant().getEpochSecond();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("iss", ISSUER);
        payload.put("iat", now);
        payload.put("exp", now + Math.clamp(customTtlSeconds, 60L, 7200L));
        payload.put("userId", claims.userId().toString());
        payload.put("deptId", claims.deptId() == null ? null : claims.deptId().toString());
        payload.put("roleIds", claims.roleIds().stream().map(String::valueOf).toList());
        payload.put("sessionId", claims.sessionId());
        payload.put("traceId", claims.traceId());
        if (claims.scope() != null && !claims.scope().isBlank()) { payload.put("scope", claims.scope()); }
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String content = encoder.encodeToString(jsonMapper.writeValueAsBytes(Map.of("alg", "HS256", "typ", "JWT")))
            + "." + encoder.encodeToString(jsonMapper.writeValueAsBytes(payload));
        return content + "." + encoder.encodeToString(signature(content));
    }

    /** 返回配置的默认凭证有效期（秒）。 */
    public long getTtlSeconds() {
        return ttlSeconds;
    }

    /** 校验算法、签名、发行方及时间后返回类型化身份；非法令牌统一拒绝。 */
    public InternalUserClaims verify(String token) {
        try {
            if (token == null || token.length() > 16384) {
                throw new IllegalArgumentException();
            }
            String[] parts = token.split("\\.", -1);
            if (parts.length != 3) {
                throw new IllegalArgumentException();
            }
            Base64.Decoder decoder = Base64.getUrlDecoder();
            if (!MessageDigest.isEqual(signature(parts[0] + "." + parts[1]), decoder.decode(parts[2]))) {
                throw new IllegalArgumentException();
            }
            JsonNode header = jsonMapper.readTree(decoder.decode(parts[0]));
            JsonNode payload = jsonMapper.readTree(decoder.decode(parts[1]));
            long now = clock.instant().getEpochSecond();
            if (!"HS256".equals(header.path("alg").asString()) || !"JWT".equals(header.path("typ").asString())
                || !ISSUER.equals(payload.path("iss").asString())
                || !payload.path("iat").isIntegralNumber() || !payload.path("exp").isIntegralNumber()) {
                throw new IllegalArgumentException();
            }
            long iat = payload.path("iat").asLong();
            long exp = payload.path("exp").asLong();
            if (iat > now || iat < 0 || exp <= now || exp <= iat || exp - iat > 7200
                || !payload.path("roleIds").isArray()) {
                throw new IllegalArgumentException();
            }
            Long userId = Long.valueOf(payload.path("userId").asString());
            Long deptId = payload.path("deptId").isNull() ? null : Long.valueOf(payload.path("deptId").asString());
            List<Long> roles = new ArrayList<>();
            for (JsonNode role : payload.path("roleIds")) {
                long id = Long.parseLong(role.asString());
                if (id <= 0) {
                    throw new IllegalArgumentException();
                }
                roles.add(id);
            }
            String sessionId = payload.path("sessionId").asString();
            String traceId = payload.path("traceId").asString();
            if (userId <= 0 || sessionId == null || sessionId.isBlank() || traceId == null || traceId.isBlank()) {
                throw new IllegalArgumentException();
            }
            JsonNode scope = payload.path("scope");
            if (!scope.isMissingNode() && !scope.isNull() && (!scope.isString() || scope.asString().isBlank())) {
                throw new IllegalArgumentException();
            }
            return new InternalUserClaims(userId, deptId, roles, sessionId, traceId,
                scope.isString() ? scope.asString() : null);
        } catch (RuntimeException e) {
            throw new ServiceException("内部凭证无效或已过期");
        }
    }

    private byte[] signature(String content) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(content.getBytes(StandardCharsets.US_ASCII));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("无法初始化内部 JWT 签名", e);
        }
    }
}
