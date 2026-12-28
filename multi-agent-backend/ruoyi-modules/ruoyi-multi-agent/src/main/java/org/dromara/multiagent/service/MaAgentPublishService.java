package org.dromara.multiagent.service;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.bo.MaAgentPublishBo;
import org.dromara.multiagent.domain.vo.MaAgentPublishVo;
import org.dromara.multiagent.mapper.*;
import org.dromara.system.api.UserService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class MaAgentPublishService {
    private static final List<String> PROTOCOLS = List.of("A2A", "HTTP_SSE", "MCP");
    private static final String AES_GCM_PREFIX = "aesgcm:v1:";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final MaAgentMapper agents;
    private final MaAgentPublishMapper publications;
    private final ObjectProvider<UserService> users;
    private final Map<Long, Deque<Long>> windows = new ConcurrentHashMap<>();
    @Value("${multi-agent.publish.api-key-secret:${multi-agent.gateway.jwt-secret:dev-multi-agent-internal-jwt-secret-change-me-32bytes}}")
    private String keySecret = "dev-multi-agent-internal-jwt-secret-change-me-32bytes";

    /** 仅在内部传递已验证的执行身份，不向协议层暴露发布密钥。 */
    public record Access(MaAgent agent, Long userId, int hop) {}

    private MaAgentPublish config(Long id) {
        var row = publications.selectOne(new LambdaQueryWrapper<MaAgentPublish>().eq(MaAgentPublish::getAgentId, id));
        if (row == null) {
            row = new MaAgentPublish();
            row.setAgentId(id);
            row.setEnabled("0");
            row.setProtocols(String.join(",", PROTOCOLS));
            row.setRateLimitRpm(60);
        }
        return row;
    }

    public MaAgentPublishVo get(Long id) {
        MaAgent agent = agents.selectById(id);
        if (agent == null) { throw new ServiceException("Agent 不存在"); }
        var row = config(id);
        return view(agent, row, null);
    }

    private MaAgentPublishVo view(MaAgent agent, MaAgentPublish row, String plain) {
        var vo = new MaAgentPublishVo();
        vo.setAgentId(agent.getId());
        vo.setAgentCode(agent.getAgentCode());
        vo.setAgentName(agent.getAgentName());
        vo.setAgentType(agent.getAgentType());
        vo.setEnabled(row.getEnabled());
        vo.setProtocols(Arrays.stream(row.getProtocols().split(",")).filter(s -> !s.isBlank()).toList());
        vo.setHasApiKey(row.getApiKeyHash() != null);
        vo.setApiKeyPrefix(row.getApiKeyPrefix());
        vo.setPlainApiKey(plain);
        vo.setRunAsUserId(row.getRunAsUserId());
        if (row.getRunAsUserId() != null && users.getIfAvailable() != null) {
            vo.setRunAsUserName(users.getObject().selectNicknameById(row.getRunAsUserId()));
        }
        vo.setRateLimitRpm(row.getRateLimitRpm());
        vo.setExpireTime(row.getExpireTime());
        vo.setRemark(row.getRemark());
        String base = "/multiAgent/open/agents/" + agent.getAgentCode();
        vo.setEndpoints(Map.of("agentCard", base + "/.well-known/agent.json", "a2a", base + "/a2a",
            "httpSse", base + "/chat", "mcp", base + "/mcp", "fileUpload", base + "/files",
            "fileDownloadTemplate", base + "/files/{fileId}"));
        return vo;
    }

    @Transactional(rollbackFor = Exception.class)
    public MaAgentPublishVo save(Long id, MaAgentPublishBo bo, boolean rotate) {
        var agent = agents.selectOne(new LambdaQueryWrapper<MaAgent>().eq(MaAgent::getId, id).last("FOR UPDATE"));
        if (agent == null) { throw new ServiceException("Agent 不存在"); }
        var row = config(id);
        if (!rotate) {
            if (!"0".equals(bo.getEnabled()) && !"1".equals(bo.getEnabled())) { throw new ServiceException("发布状态无效"); }
            var protocols = bo.getProtocols() == null ? PROTOCOLS : bo.getProtocols();
            if (protocols.isEmpty() && "1".equals(bo.getEnabled())
                || protocols.stream().anyMatch(p -> p == null || !PROTOCOLS.contains(p))) {
                throw new ServiceException("请选择有效的发布协议");
            }
            int rpm = Objects.requireNonNullElse(bo.getRateLimitRpm(), 60);
            if (rpm < 1) { throw new ServiceException("每分钟调用次数必须为正数"); }
            row.setRateLimitRpm(rpm);
            row.setEnabled(bo.getEnabled());
            row.setProtocols(String.join(",", new LinkedHashSet<>(protocols)));
            row.setRunAsUserId(bo.getRunAsUserId());
            row.setExpireTime(bo.getExpireTime());
            row.setRemark(bo.getRemark());
        }
        if (row.getRunAsUserId() == null) {
            row.setRunAsUserId(agent.getCreateBy() == null ? LoginHelper.getUserId() : agent.getCreateBy());
        }
        if (row.getRunAsUserId() == null || row.getRunAsUserId() <= 0) { throw new ServiceException("请指定执行账号"); }
        String plain = null;
        if (rotate || "1".equals(row.getEnabled()) && row.getApiKeyHash() == null) {
            byte[] bytes = new byte[32];
            RANDOM.nextBytes(bytes);
            plain = "ma_ak_" + HexFormat.of().formatHex(bytes);
            row.setApiKeyHash(DigestUtil.sha256Hex(plain));
            row.setApiKeyPrefix(plain.substring(0, 10) + "..." + plain.substring(plain.length() - 4));
            row.setApiKeyEnc(encryptApiKey(plain));
        }
        if (row.getId() == null) { publications.insert(row); }
        else { publications.updateById(row); }
        return view(agent, row, plain);
    }

    public String reveal(Long id) {
        var row = config(id);
        if (agents.selectById(id) == null || row.getApiKeyEnc() == null || row.getApiKeyHash() == null) {
            throw new ServiceException("密钥不存在或无法解密");
        }
        String plain = decryptApiKey(row.getApiKeyEnc());
        if (!MessageDigest.isEqual(row.getApiKeyHash().getBytes(StandardCharsets.US_ASCII),
            DigestUtil.sha256Hex(plain).getBytes(StandardCharsets.US_ASCII))) {
            throw new ServiceException("密钥校验失败，请重置 API Key");
        }
        return plain;
    }

    private SecretKeySpec deriveAesKey() {
        String material = keySecret == null || keySecret.isBlank()
            ? "dev-multi-agent-internal-jwt-secret-change-me-32bytes" : keySecret;
        return new SecretKeySpec(DigestUtil.sha256(material.getBytes(StandardCharsets.UTF_8)), "AES");
    }

    private String encryptApiKey(String plain) {
        try {
            byte[] iv = new byte[12];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, deriveAesKey(), new GCMParameterSpec(128, iv));
            byte[] encrypted = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
            return AES_GCM_PREFIX + enc.encodeToString(iv) + ":" + enc.encodeToString(encrypted);
        } catch (GeneralSecurityException e) {
            throw new ServiceException("API Key 加密失败");
        }
    }

    private String decryptApiKey(String stored) {
        if (stored == null || !stored.startsWith(AES_GCM_PREFIX)) {
            throw new ServiceException("密钥格式不支持，请重置 API Key");
        }
        String[] parts = stored.substring(AES_GCM_PREFIX.length()).split(":", 2);
        if (parts.length != 2) { throw new ServiceException("密钥数据损坏，请重置 API Key"); }
        try {
            Base64.Decoder dec = Base64.getUrlDecoder();
            byte[] iv = dec.decode(parts[0]);
            byte[] encrypted = dec.decode(parts[1]);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, deriveAesKey(), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new ServiceException("密钥解密失败，请重置 API Key");
        }
    }

    public Access authenticateOpenRequest(String code, String protocol, String authorization, String apiKey, Integer hop) {
        if (hop != null && (hop < 0 || hop > 3)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "调用层级无效");
        }
        var agent = agents.selectOne(new LambdaQueryWrapper<MaAgent>().eq(MaAgent::getAgentCode, code).eq(MaAgent::getStatus, "0"));
        if (agent == null) { throw new ResponseStatusException(HttpStatus.NOT_FOUND, "服务未发布"); }
        var row = publications.selectOne(new LambdaQueryWrapper<MaAgentPublish>()
            .select(MaAgentPublish::getEnabled, MaAgentPublish::getExpireTime, MaAgentPublish::getProtocols,
                MaAgentPublish::getRateLimitRpm, MaAgentPublish::getRunAsUserId, MaAgentPublish::getApiKeyHash)
            .eq(MaAgentPublish::getAgentId, agent.getId()));
        if (row == null) { throw new ResponseStatusException(HttpStatus.NOT_FOUND, "服务未发布"); }
        var allowed = Arrays.asList(row.getProtocols().split(","));
        boolean card = "AGENT_CARD".equals(protocol);
        if (!"1".equals(row.getEnabled()) || row.getRunAsUserId() == null || row.getApiKeyHash() == null
            || row.getExpireTime() != null && !row.getExpireTime().isAfter(LocalDateTime.now())
            || (protocol == null ? Collections.disjoint(PROTOCOLS, allowed) : !allowed.contains(card ? "A2A" : protocol))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "服务不可用或协议未开放");
        }
        if (!card) {
            String key = authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, 7)
                ? authorization.substring(7).strip() : apiKey;
            if (key == null || !MessageDigest.isEqual(row.getApiKeyHash().getBytes(StandardCharsets.US_ASCII),
                DigestUtil.sha256Hex(key).getBytes(StandardCharsets.US_ASCII))) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "API Key 无效");
            }
            var queue = windows.computeIfAbsent(agent.getId(), k -> new ArrayDeque<>());
            synchronized (queue) {
                long now = System.nanoTime();
                while (!queue.isEmpty() && now - queue.getFirst() >= TimeUnit.MINUTES.toNanos(1)) { queue.removeFirst(); }
                if (queue.size() >= row.getRateLimitRpm()) {
                    throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "调用频率超限");
                }
                queue.addLast(now);
            }
        }
        return new Access(agent, row.getRunAsUserId(), hop == null ? 0 : hop);
    }
}
