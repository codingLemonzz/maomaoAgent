package org.dromara.multiagent.service;

import org.dromara.common.core.exception.ServiceException;
import org.dromara.multiagent.domain.vo.InternalUserClaims;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class InternalJwtServiceTest {
    private static final String SECRET = "dev-multi-agent-internal-jwt-secret-change-me-32bytes";
    private static final Clock NOW = Clock.fixed(Instant.parse("2026-12-10T01:00:00Z"), ZoneOffset.UTC);
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final InternalJwtService service = new InternalJwtService(SECRET, 300, mapper, NOW);
    private final InternalUserClaims claims = new InternalUserClaims(1761100000000000001L, 200L, List.of(10L, 11L), "session-a", "trace-a");

    @Test
    void signsAndVerifiesTypedClaimsWithoutLosingSnowflakePrecision() {
        String token = service.sign(claims);
        assertEquals(claims, service.verify(token));
        var payload = mapper.readTree(Base64.getUrlDecoder().decode(token.split("\\.")[1]));
        assertTrue(payload.path("userId").isString());
        assertEquals(claims.userId().toString(), payload.path("userId").asString());
        assertEquals(300, payload.path("exp").asLong() - payload.path("iat").asLong());
        assertEquals(300, service.getTtlSeconds());
    }

    @ParameterizedTest
    @CsvSource({"-9223372036854775808,60", "0,60", "59,60", "60,60", "1800,1800", "3780,3780",
        "7200,7200", "7201,7200", "9223372036854775807,7200"})
    void clampsCustomTtlAndVerifiesIssuedToken(long customTtl, long expectedTtl) {
        String token = service.sign(claims, customTtl);
        var payload = mapper.readTree(Base64.getUrlDecoder().decode(token.split("\\.")[1]));
        assertEquals(expectedTtl, payload.path("exp").asLong() - payload.path("iat").asLong());
        assertEquals(claims, service.verify(token));
    }

    @Test
    void acceptsUserWithoutDepartmentOrRoles() {
        var identity = new InternalUserClaims(2L, null, null, "session", "trace");
        assertEquals(identity, service.verify(service.sign(identity)));
    }

    @Test
    void rejectsTamperedSignature() {
        String token = service.sign(claims);
        String[] parts = token.split("\\.");
        byte[] signature = Base64.getUrlDecoder().decode(parts[2]);
        signature[0] ^= 1;
        assertThrows(ServiceException.class, () -> service.verify(parts[0] + "." + parts[1] + "."
            + Base64.getUrlEncoder().withoutPadding().encodeToString(signature)));
    }

    @Test
    void rejectsTamperedIdentity() {
        String[] parts = service.sign(claims).split("\\.");
        String changed = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"userId\":\"999\"}".getBytes(StandardCharsets.UTF_8));
        assertThrows(ServiceException.class, () -> service.verify(parts[0] + "." + changed + "." + parts[2]));
    }

    @ParameterizedTest
    @ValueSource(longs = {300, 1980, 3780, 7200})
    void rejectsExpiredTokenAtExactExpiryAndAfterwards(long ttl) {
        String token = service.sign(claims, ttl);
        var beforeExpiry = new InternalJwtService(SECRET, 300, mapper, Clock.offset(NOW, Duration.ofSeconds(ttl - 1)));
        assertEquals(claims, beforeExpiry.verify(token));
        for (long elapsed : List.of(ttl, ttl + 1)) {
            var later = new InternalJwtService(SECRET, 300, mapper, Clock.offset(NOW, Duration.ofSeconds(elapsed)));
            assertThrows(ServiceException.class, () -> later.verify(token));
        }
    }

    @Test
    void rejectsFutureIssuedToken() {
        var earlier = new InternalJwtService(SECRET, 300, mapper, Clock.offset(NOW, Duration.ofSeconds(-1)));
        assertThrows(ServiceException.class, () -> earlier.verify(service.sign(claims)));
    }

    @Test
    void rejectsInvalidIssuerEvenWithValidSignature() throws Exception {
        var payload = mapper.createObjectNode();
        payload.put("iss", "another-service");
        payload.put("iat", NOW.instant().getEpochSecond());
        payload.put("exp", NOW.instant().getEpochSecond() + 300);
        String[] parts = service.sign(claims).split("\\.");
        String content = parts[0] + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(mapper.writeValueAsBytes(payload));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String token = content + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(content.getBytes(StandardCharsets.US_ASCII)));
        assertThrows(ServiceException.class, () -> service.verify(token));
    }

    @Test
    void rejectsExcessiveTtlEvenWithValidSignature() throws Exception {
        String[] parts = service.sign(claims).split("\\.");
        ObjectNode payload = (ObjectNode) mapper.readTree(Base64.getUrlDecoder().decode(parts[1]));
        payload.put("exp", NOW.instant().getEpochSecond() + 7201);
        String content = parts[0] + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(mapper.writeValueAsBytes(payload));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String token = content + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(content.getBytes(StandardCharsets.US_ASCII)));
        assertThrows(ServiceException.class, () -> service.verify(token));
    }

    @Test
    void rejectsMalformedTokenAndWeakConfiguration() {
        for (String token : List.of("", "a.b.c", "a.b", "a.b.c.d")) {
            assertThrows(ServiceException.class, () -> service.verify(token));
        }
        assertThrows(ServiceException.class, () -> service.verify(null));
        assertThrows(IllegalArgumentException.class, () -> new InternalJwtService("short", 300, mapper, NOW));
        assertThrows(IllegalArgumentException.class, () -> new InternalJwtService(SECRET, 0, mapper, NOW));
        assertThrows(IllegalArgumentException.class, () -> new InternalJwtService(SECRET, 7201, mapper, NOW));
    }
}
