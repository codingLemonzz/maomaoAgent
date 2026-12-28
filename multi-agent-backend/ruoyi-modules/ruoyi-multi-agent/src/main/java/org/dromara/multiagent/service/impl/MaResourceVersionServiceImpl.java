package org.dromara.multiagent.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.multiagent.domain.MaAgent;
import org.dromara.multiagent.domain.MaResourceVersion;
import org.dromara.multiagent.domain.MaSkill;
import org.dromara.multiagent.domain.vo.MaResourceVersionVo;
import org.dromara.multiagent.mapper.MaAgentMapper;
import org.dromara.multiagent.mapper.MaResourceVersionMapper;
import org.dromara.multiagent.mapper.MaSkillMapper;
import org.dromara.multiagent.service.IMaResourceVersionService;
import org.dromara.multiagent.service.SkillPackageService;
import org.dromara.system.api.UserService;
import org.dromara.system.api.domain.UserDTO;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Agent 与 Skill 配置版本快照及一键回滚实现。 */
@Slf4j
@RequiredArgsConstructor
@Service
public class MaResourceVersionServiceImpl implements IMaResourceVersionService {

    private static final DateTimeFormatter DATE_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Set<String> VALID_TYPES = Set.of("AGENT", "SKILL");

    private final MaResourceVersionMapper versionMapper;
    private final MaAgentMapper agentMapper;
    private final MaSkillMapper skillMapper;
    private final SkillPackageService packageService;
    private final JsonMapper jsonMapper;
    private final ObjectProvider<UserService> userServiceProvider;

    @Override
    public void recordAgentSnapshot(MaAgent agent, String changeSummary) {
        if (agent == null || agent.getId() == null) { return; }
        Map<String, Object> snapshot = buildAgentSnapshot(agent);
        recordSnapshot("AGENT", agent.getId(), "", snapshot, changeSummary, false);
    }

    @Override
    public void recordSkillSnapshot(MaSkill skill, String changeSummary) {
        if (skill == null || skill.getId() == null) { return; }
        Map<String, Object> snapshot = buildSkillSnapshot(skill);
        recordSnapshot("SKILL", skill.getId(), StringUtils.blankToDefault(skill.getVersion(), ""), snapshot, changeSummary, false);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<MaResourceVersionVo> listVersions(String resourceType, Long resourceId) {
        String type = normalizeType(resourceType);
        if (resourceId == null) {
            throw new ServiceException("资源ID不能为空");
        }
        List<MaResourceVersion> rows = versionMapper.selectList(QueryBuilder.lambda(MaResourceVersion.class)
            .eq(MaResourceVersion::getResourceType, type)
            .eq(MaResourceVersion::getResourceId, resourceId)
            .orderByDesc(MaResourceVersion::getVersionNo).build());
        if (rows.isEmpty()) {
            // 存量资源首次打开版本历史时自动补录初始基线 v1，确保随时可对比与回滚。
            if ("AGENT".equals(type)) {
                MaAgent agent = agentMapper.selectById(resourceId);
                if (agent == null) { throw new ServiceException("Agent 不存在", 404); }
                recordSnapshot("AGENT", agent.getId(), "", buildAgentSnapshot(agent), "初始基线快照", true);
            } else {
                MaSkill skill = skillMapper.selectById(resourceId);
                if (skill == null) { throw new ServiceException("Skill 不存在", 404); }
                recordSnapshot("SKILL", skill.getId(), StringUtils.blankToDefault(skill.getVersion(), ""), buildSkillSnapshot(skill), "初始基线快照", true);
            }
            rows = versionMapper.selectList(QueryBuilder.lambda(MaResourceVersion.class)
                .eq(MaResourceVersion::getResourceType, type)
                .eq(MaResourceVersion::getResourceId, resourceId)
                .orderByDesc(MaResourceVersion::getVersionNo).build());
        }
        Set<Long> operatorIds = rows.stream().map(MaResourceVersion::getCreateBy).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, UserDTO> userMap = loadUserMap(operatorIds);
        return rows.stream().map(row -> toVo(row, userMap)).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MaResourceVersionVo rollback(String resourceType, Long resourceId, Long versionId) {
        String type = normalizeType(resourceType);
        if (resourceId == null || versionId == null) {
            throw new ServiceException("参数不能为空");
        }
        MaResourceVersion target = versionMapper.selectById(versionId);
        if (target == null || !type.equals(target.getResourceType()) || !resourceId.equals(target.getResourceId())) {
            throw new ServiceException("目标版本快照不存在", 404);
        }
        Map<String, Object> snap = parseSnapshot(target.getSnapshotJson());
        MaResourceVersion created;
        if ("AGENT".equals(type)) {
            MaAgent agent = agentMapper.selectById(resourceId);
            if (agent == null) { throw new ServiceException("Agent 不存在", 404); }
            applyAgentSnapshot(agent, snap);
            agentMapper.updateById(agent);
            created = recordSnapshot("AGENT", agent.getId(), "", buildAgentSnapshot(agent),
                "回滚至 v" + target.getVersionNo(), true);
        } else {
            MaSkill existing = packageService.requireSkill(resourceId, true);
            MaSkill updated = new MaSkill();
            updated.setId(existing.getId());
            updated.setSkillKey(existing.getSkillKey());
            updated.setSkillName(str(snap.get("skillName"), existing.getSkillName()));
            updated.setVersion(str(snap.get("version"), existing.getVersion()));
            updated.setDescription(str(snap.get("description"), existing.getDescription()));
            updated.setWhenToUse(str(snap.get("whenToUse"), existing.getWhenToUse()));
            updated.setSkillMdContent(str(snap.get("skillMdContent"), existing.getSkillMdContent()));
            updated.setRiskLevel(str(snap.get("riskLevel"), existing.getRiskLevel()));
            updated.setAllowWebFetch(str(snap.get("allowWebFetch"), existing.getAllowWebFetch()));
            updated.setScopeType(str(snap.get("scopeType"), existing.getScopeType()));
            updated.setStatus(str(snap.get("status"), existing.getStatus()));
            updated.setRemark(str(snap.get("remark"), existing.getRemark()));
            packageService.synchronizeMarkdown(existing, updated);
            skillMapper.updateById(updated);
            created = recordSnapshot("SKILL", updated.getId(), StringUtils.blankToDefault(updated.getVersion(), ""),
                buildSkillSnapshot(updated), "回滚至 v" + target.getVersionNo(), true);
        }
        Map<Long, UserDTO> userMap = created.getCreateBy() == null ? Map.of() : loadUserMap(Set.of(created.getCreateBy()));
        return toVo(created, userMap);
    }

    private MaResourceVersion recordSnapshot(String type, Long resourceId, String label,
                                             Map<String, Object> snapshot, String changeSummary, boolean force) {
        String json = jsonMapper.writeValueAsString(snapshot);
        MaResourceVersion latest = versionMapper.selectOne(QueryBuilder.lambda(MaResourceVersion.class)
            .eq(MaResourceVersion::getResourceType, type)
            .eq(MaResourceVersion::getResourceId, resourceId)
            .orderByDesc(MaResourceVersion::getVersionNo)
            .build().last("LIMIT 1"));
        if (!force && latest != null && Objects.equals(latest.getSnapshotJson(), json)) {
            return latest;
        }
        int nextNo = latest == null || latest.getVersionNo() == null ? 1 : latest.getVersionNo() + 1;
        MaResourceVersion entity = new MaResourceVersion();
        entity.setResourceType(type);
        entity.setResourceId(resourceId);
        entity.setVersionNo(nextNo);
        entity.setVersionLabel(StringUtils.isNotBlank(label) ? label : ("v" + nextNo));
        entity.setSnapshotJson(json);
        entity.setChangeSummary(StringUtils.blankToDefault(changeSummary, nextNo == 1 ? "初始创建" : "配置更新"));
        entity.setCreateBy(safeUserId());
        entity.setCreateTime(LocalDateTime.now());
        versionMapper.insert(entity);
        return entity;
    }

    private Map<String, Object> buildAgentSnapshot(MaAgent a) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("agentCode", nullToEmpty(a.getAgentCode()));
        map.put("agentName", nullToEmpty(a.getAgentName()));
        map.put("agentRole", nullToEmpty(a.getAgentRole()));
        map.put("agentType", nullToEmpty(a.getAgentType()));
        map.put("protocol", nullToEmpty(a.getProtocol()));
        map.put("description", nullToEmpty(a.getDescription()));
        map.put("modelProvider", nullToEmpty(a.getModelProvider()));
        map.put("modelName", nullToEmpty(a.getModelName()));
        map.put("systemPrompt", nullToEmpty(a.getSystemPrompt()));
        map.put("endpointUrl", nullToEmpty(a.getEndpointUrl()));
        map.put("authType", nullToEmpty(a.getAuthType()));
        map.put("authHeader", nullToEmpty(a.getAuthHeader()));
        map.put("passUserJwt", nullToEmpty(a.getPassUserJwt()));
        map.put("shareSandbox", nullToEmpty(a.getShareSandbox()));
        map.put("enableSandbox", nullToEmpty(a.getEnableSandbox()));
        map.put("scopeType", nullToEmpty(a.getScopeType()));
        map.put("status", nullToEmpty(a.getStatus()));
        map.put("remark", nullToEmpty(a.getRemark()));
        return map;
    }

    private void applyAgentSnapshot(MaAgent agent, Map<String, Object> snap) {
        agent.setAgentName(str(snap.get("agentName"), agent.getAgentName()));
        agent.setAgentRole(str(snap.get("agentRole"), agent.getAgentRole()));
        agent.setAgentType(str(snap.get("agentType"), agent.getAgentType()));
        agent.setProtocol(str(snap.get("protocol"), agent.getProtocol()));
        agent.setDescription(str(snap.get("description"), agent.getDescription()));
        agent.setModelProvider(str(snap.get("modelProvider"), agent.getModelProvider()));
        agent.setModelName(str(snap.get("modelName"), agent.getModelName()));
        agent.setSystemPrompt(str(snap.get("systemPrompt"), agent.getSystemPrompt()));
        String endpoint = str(snap.get("endpointUrl"), null);
        agent.setEndpointUrl(StringUtils.isBlank(endpoint) ? null : endpoint);
        agent.setAuthType(str(snap.get("authType"), agent.getAuthType()));
        agent.setAuthHeader(str(snap.get("authHeader"), agent.getAuthHeader()));
        agent.setPassUserJwt(str(snap.get("passUserJwt"), agent.getPassUserJwt()));
        agent.setShareSandbox(str(snap.get("shareSandbox"), agent.getShareSandbox()));
        agent.setEnableSandbox(str(snap.get("enableSandbox"), agent.getEnableSandbox()));
        agent.setScopeType(str(snap.get("scopeType"), agent.getScopeType()));
        agent.setStatus(str(snap.get("status"), agent.getStatus()));
        agent.setRemark(str(snap.get("remark"), agent.getRemark()));
    }

    private Map<String, Object> buildSkillSnapshot(MaSkill s) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("skillKey", nullToEmpty(s.getSkillKey()));
        map.put("skillName", nullToEmpty(s.getSkillName()));
        map.put("version", nullToEmpty(s.getVersion()));
        map.put("description", nullToEmpty(s.getDescription()));
        map.put("whenToUse", nullToEmpty(s.getWhenToUse()));
        map.put("skillMdContent", nullToEmpty(s.getSkillMdContent()));
        map.put("riskLevel", nullToEmpty(s.getRiskLevel()));
        map.put("allowWebFetch", nullToEmpty(s.getAllowWebFetch()));
        map.put("scopeType", nullToEmpty(s.getScopeType()));
        map.put("status", nullToEmpty(s.getStatus()));
        map.put("remark", nullToEmpty(s.getRemark()));
        return map;
    }

    private MaResourceVersionVo toVo(MaResourceVersion entity, Map<Long, UserDTO> userMap) {
        MaResourceVersionVo vo = new MaResourceVersionVo();
        vo.setId(entity.getId() == null ? "" : String.valueOf(entity.getId()));
        vo.setResourceType(entity.getResourceType());
        vo.setResourceId(entity.getResourceId() == null ? "" : String.valueOf(entity.getResourceId()));
        vo.setVersionNo(entity.getVersionNo());
        vo.setVersionLabel(entity.getVersionLabel());
        vo.setSnapshotJson(entity.getSnapshotJson());
        vo.setSnapshot(parseSnapshot(entity.getSnapshotJson()));
        vo.setChangeSummary(StringUtils.blankToDefault(entity.getChangeSummary(), ""));
        vo.setCreateBy(entity.getCreateBy() == null ? "" : String.valueOf(entity.getCreateBy()));
        if (entity.getCreateBy() != null) {
            UserDTO user = userMap.get(entity.getCreateBy());
            vo.setOperatorName(user != null ? StringUtils.blankToDefault(user.getNickName(), user.getUserName()) : ("用户 #" + entity.getCreateBy()));
        } else {
            vo.setOperatorName("系统");
        }
        vo.setCreateTime(entity.getCreateTime() == null ? "" : entity.getCreateTime().format(DATE_TIME_FMT));
        return vo;
    }

    private Map<String, Object> parseSnapshot(String json) {
        if (StringUtils.isBlank(json)) { return Map.of(); }
        try {
            return jsonMapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }

    private String normalizeType(String raw) {
        String type = raw == null ? "" : raw.strip().toUpperCase(Locale.ROOT);
        if (!VALID_TYPES.contains(type)) {
            throw new ServiceException("仅支持 AGENT 或 SKILL 版本管理");
        }
        return type;
    }

    private Long safeUserId() {
        try {
            return LoginHelper.getUserId();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String nullToEmpty(String v) {
        return v == null ? "" : v;
    }

    private static String str(Object val, String fallback) {
        return val == null ? fallback : String.valueOf(val);
    }

    private Map<Long, UserDTO> loadUserMap(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) { return Map.of(); }
        UserService userService = userServiceProvider.getIfAvailable();
        if (userService == null) { return Map.of(); }
        try {
            List<UserDTO> users = userService.selectListByIds(userIds);
            return users == null ? Map.of() : users.stream().filter(u -> u.getUserId() != null)
                .collect(Collectors.toMap(UserDTO::getUserId, Function.identity(), (a, b) -> a));
        } catch (Exception e) {
            log.debug("查询版本操作人失败: {}", e.getClass().getSimpleName());
            return Map.of();
        }
    }
}
