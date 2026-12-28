package org.dromara.multiagent.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.bo.*;
import org.dromara.multiagent.domain.vo.*;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.IMaUserMemoryService;
import org.dromara.multiagent.service.MemorySanitizer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

/** 员工个人记忆隔离、召回、审计与自动学习。 */
@RequiredArgsConstructor
@Service
public class MaUserMemoryServiceImpl implements IMaUserMemoryService {
    private final MaUserMemoryMapper memoryMapper;
    private final MaUserMemorySettingMapper settingMapper;
    private final MaUserMemoryAuditMapper auditMapper;
    private final MaSessionMapper sessionMapper;
    private final MemorySanitizer sanitizer;

    @Override
    public List<MaUserMemoryVo> queryList(Long userId, MaUserMemoryBo bo) {
        requireUserId(userId);
        return memoryMapper.selectVoList(QueryBuilder.lambda(MaUserMemory.class)
            .eq(MaUserMemory::getUserId, userId)
            .eqIfText(MaUserMemory::getCategory, bo.getCategory()).eqIfText(MaUserMemory::getTier, bo.getTier())
            .eqIfText(MaUserMemory::getStatus, bo.getStatus())
            .build().and(bo.getKeyword() != null && !bo.getKeyword().isBlank(), q ->
                q.like(MaUserMemory::getContent, bo.getKeyword()).or().like(MaUserMemory::getKeywords, bo.getKeyword()))
            .orderByDesc(MaUserMemory::getPinned).orderByDesc(MaUserMemory::getUpdateTime).orderByDesc(MaUserMemory::getId));
    }

    @Override
    public MaUserMemorySettingVo getSetting(Long userId) {
        requireUserId(userId);
        MaUserMemorySettingVo setting = settingMapper.selectVoById(userId);
        if (setting == null) {
            setting = new MaUserMemorySettingVo();
            setting.setUserId(userId);
            setting.setMemoryEnabled("1");
            setting.setAutoExtractEnabled("1");
            setting.setMaxCoreItems(25);
        }
        return setting;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MaUserMemorySettingVo updateSetting(Long userId, MaUserMemorySettingBo bo) {
        if (bo == null || bo.getMemoryEnabled() != null && !Set.of("0", "1").contains(bo.getMemoryEnabled())
            || bo.getAutoExtractEnabled() != null && !Set.of("0", "1").contains(bo.getAutoExtractEnabled())
            || bo.getMaxCoreItems() != null && (bo.getMaxCoreItems() < 1 || bo.getMaxCoreItems() > 30)) {
            throw new ServiceException("个人记忆设置非法，核心配额须为1到30");
        }
        lockSettings(userId);
        MaUserMemorySetting update = MapstructUtils.convert(bo, MaUserMemorySetting.class);
        update.setUserId(userId);
        update.setUpdateTime(LocalDateTime.now());
        settingMapper.updateById(update);
        return getSetting(userId);
    }

    @Override
    public List<MaUserMemoryVo> loadCoreMemoriesForPrompt(Long userId) {
        MaUserMemorySettingVo setting = getSetting(userId);
        if (!"1".equals(setting.getMemoryEnabled())) { return List.of(); }
        int limit = setting.getMaxCoreItems() == null ? 25 : Math.clamp(setting.getMaxCoreItems(), 1, 30);
        List<MaUserMemoryVo> candidates = memoryMapper.selectVoList(QueryBuilder.lambda(MaUserMemory.class)
            .eq(MaUserMemory::getUserId, userId).eq(MaUserMemory::getStatus, "0").eq(MaUserMemory::getTier, "CORE")
            .orderByDesc(MaUserMemory::getPinned).orderByDesc(MaUserMemory::getConfidence)
            .orderByDesc(MaUserMemory::getHitCount).orderByDesc(MaUserMemory::getUpdateTime)
            .orderByAsc(MaUserMemory::getId).build().last("LIMIT " + limit));
        List<MaUserMemoryVo> selected = new ArrayList<>();
        int remaining = 2400;
        for (MaUserMemoryVo item : candidates) {
            // 同时预留固定行格式和ID/分类长度，保证内容注入预算。
            int chars = item.getContent().length() + item.getCategory().length() + item.getId().toString().length() + 20;
            if (chars > remaining) { continue; }
            selected.add(item);
            remaining -= chars;
        }
        selected.sort(Comparator.comparing(MaUserMemoryVo::getId));
        return selected;
    }

    @Override
    public List<MaUserMemoryVo> searchInternal(Long userId, String query, String category, int limit) {
        if (!"1".equals(getSetting(userId).getMemoryEnabled())) { return List.of(); }
        if (query != null && query.length() > 500) { throw new ServiceException("检索内容不能超过500字符"); }
        List<String> terms = query == null ? List.of() : Arrays.stream(query.toLowerCase(Locale.ROOT)
            .split("[\\s\\p{Z}\\p{P}\\p{S}]+"))
            .filter(s -> !s.isBlank()).distinct().limit(20).toList();
        List<MaUserMemoryVo> candidates = memoryMapper.selectVoList(QueryBuilder.lambda(MaUserMemory.class)
            .eq(MaUserMemory::getUserId, userId).eq(MaUserMemory::getStatus, "0")
            .eqIfText(MaUserMemory::getCategory, category).build());
        Map<Long, Double> scores = new HashMap<>();
        for (MaUserMemoryVo item : candidates) {
            String text = (item.getContent() + " " + Objects.toString(item.getKeywords(), "")).toLowerCase(Locale.ROOT);
            long hits = terms.stream().filter(text::contains).count();
            if (!terms.isEmpty() && hits == 0) { continue; }
            double score = hits * 100 + ("1".equals(item.getPinned()) ? 10 : 0)
                + item.getConfidence().doubleValue() + Math.min(item.getHitCount(), 100) * 0.01;
            scores.put(item.getId(), score);
        }
        List<MaUserMemoryVo> result = candidates.stream().filter(m -> scores.containsKey(m.getId()))
            .sorted(Comparator.<MaUserMemoryVo>comparingDouble(m -> scores.get(m.getId())).reversed()
                .thenComparing(MaUserMemoryVo::getId))
            .limit(Math.clamp(limit, 1, 20)).toList();
        if (!result.isEmpty()) {
            LocalDateTime now = LocalDateTime.now();
            memoryMapper.update(null, new LambdaUpdateWrapper<MaUserMemory>()
                .eq(MaUserMemory::getUserId, userId).eq(MaUserMemory::getStatus, "0")
                .in(MaUserMemory::getId, result.stream().map(MaUserMemoryVo::getId).toList())
                .setSql("hit_count = hit_count + 1").set(MaUserMemory::getLastUsedTime, now));
            result.forEach(m -> { m.setHitCount(m.getHitCount() + 1); m.setLastUsedTime(now); });
        }
        return result;
    }

    private MaSession requireInternalSession(InternalUserClaims claims) {
        if (claims == null || claims.userId() == null || claims.sessionId() == null || claims.scope() != null) {
            throw new ServiceException("会话不存在或无权访问", 403);
        }
        requireUserId(claims.userId());
        MaSession session = sessionMapper.selectOne(QueryBuilder.lambda(MaSession.class)
            .eq(MaSession::getUserId, claims.userId()).eq(MaSession::getSessionKey, claims.sessionId()).build());
        if (session == null || !claims.userId().equals(session.getUserId())) {
            throw new ServiceException("会话不存在或无权访问", 403);
        }
        return session;
    }

    @Override
    public MaSession requireMemoryAccess(InternalUserClaims claims) {
        MaSession session = requireInternalSession(claims);
        if ("1".equals(session.getIncognito()) || !"1".equals(getSetting(claims.userId()).getMemoryEnabled())) {
            throw new ServiceException("当前会话未启用个人记忆", 403);
        }
        return session;
    }

    @Override
    public boolean isExtractionEnabled(InternalUserClaims claims) {
        MaSession session = requireInternalSession(claims);
        if ("1".equals(session.getIncognito())) { return false; }
        MaUserMemorySettingVo setting = getSetting(claims.userId());
        return "1".equals(setting.getMemoryEnabled()) && "1".equals(setting.getAutoExtractEnabled());
    }

    @Override
    public List<MaUserMemoryVo> loadMemoriesForExtraction(Long userId) {
        if (!"1".equals(getSetting(userId).getMemoryEnabled())) { return List.of(); }
        return memoryMapper.selectVoList(QueryBuilder.lambda(MaUserMemory.class)
            .eq(MaUserMemory::getUserId, userId).eq(MaUserMemory::getStatus, "0")
            .orderByDesc(MaUserMemory::getPinned).orderByDesc(MaUserMemory::getTier)
            .orderByDesc(MaUserMemory::getUpdateTime).orderByDesc(MaUserMemory::getId).build().last("LIMIT 60"));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MaUserMemoryAuditVo changeMemory(String action, MaUserMemoryBo bo, Long userId, Long deptId,
                                            String sourceType, Long sourceSessionId) {
        lockSettings(userId);
        if (!Set.of("ADD", "UPDATE", "DELETE").contains(Objects.toString(action, "")) || bo == null
            || !Set.of("MANUAL", "AGENT_TOOL", "AUTO_EXTRACT").contains(Objects.toString(sourceType, ""))) {
            throw new ServiceException("个人记忆变更参数非法");
        }
        if (!"MANUAL".equals(sourceType)) {
            MaSession session = sourceSessionId == null ? null : sessionMapper.selectOne(QueryBuilder.lambda(MaSession.class)
                .eq(MaSession::getId, sourceSessionId).eq(MaSession::getUserId, userId).build().last("FOR UPDATE"));
            MaUserMemorySettingVo setting = getSetting(userId);
            if (session == null || !userId.equals(session.getUserId()) || "1".equals(session.getIncognito())
                || !"1".equals(setting.getMemoryEnabled())
                || "AUTO_EXTRACT".equals(sourceType) && !"1".equals(setting.getAutoExtractEnabled())) {
                throw new ServiceException("当前会话未启用个人记忆写入", 403);
            }
        }
        MaUserMemory before = null;
        if (!"ADD".equals(action)) { before = requireOwned(bo.getId(), userId, false); }
        sanitizer.validate(bo.getReason());
        if (bo.getReason() != null && bo.getReason().length() > 500) { throw new ServiceException("变更说明不能超过500字符"); }
        if ("DELETE".equals(action)) {
            memoryMapper.delete(QueryBuilder.lambda(MaUserMemory.class)
                .eq(MaUserMemory::getId, before.getId()).eq(MaUserMemory::getUserId, userId).build());
            return recordAudit(userId, before.getId(), action, sourceType, sourceSessionId, before, null, bo.getReason());
        }
        MaUserMemory after = MapstructUtils.convert(bo, MaUserMemory.class);
        after.setUserId(userId);
        after.setContent(bo.getContent() == null && before != null ? before.getContent()
            : bo.getContent() == null ? null : bo.getContent().strip());
        after.setCategory(bo.getCategory() == null ? before == null ? "FACT" : before.getCategory() : bo.getCategory());
        after.setTier(bo.getTier() == null ? before == null ? "CORE" : before.getTier() : bo.getTier());
        after.setKeywords(bo.getKeywords() == null ? before == null ? "" : before.getKeywords() : bo.getKeywords());
        after.setConfidence(bo.getConfidence() == null ? before == null ? BigDecimal.ONE : before.getConfidence() : bo.getConfidence());
        after.setPinned(bo.getPinned() == null ? before == null ? "0" : before.getPinned() : bo.getPinned());
        after.setStatus(bo.getStatus() == null ? before == null ? "0" : before.getStatus() : bo.getStatus());
        if ("1".equals(after.getPinned())) { after.setTier("CORE"); }
        if (after.getContent() == null || after.getContent().isBlank() || after.getContent().length() > 500
            || after.getKeywords().length() > 512 || !Set.of("PROFILE", "PREFERENCE", "PROJECT", "RULE", "FACT").contains(after.getCategory())
            || !Set.of("CORE", "ARCHIVAL").contains(after.getTier()) || !Set.of("0", "1").contains(after.getPinned())
            || !Set.of("0", "1").contains(after.getStatus()) || after.getConfidence().compareTo(BigDecimal.ZERO) < 0
            || after.getConfidence().compareTo(BigDecimal.ONE) > 0) {
            throw new ServiceException("个人记忆参数非法，内容须为1到500字符");
        }
        sanitizer.validate(after.getContent());
        sanitizer.validate(after.getKeywords());
        MaUserMemory duplicate = memoryMapper.selectOne(QueryBuilder.lambda(MaUserMemory.class)
            .eq(MaUserMemory::getUserId, userId).eq(MaUserMemory::getContent, after.getContent())
            .build().ne(before != null, MaUserMemory::getId, before == null ? null : before.getId()).last("LIMIT 1"));
        if (duplicate != null) {
            if (before != null) { throw new ServiceException("已存在相同内容的个人记忆"); }
            bo.setId(duplicate.getId());
            return null;
        }
        after.setSourceType(sourceType);
        after.setSourceSessionId(sourceSessionId);
        after.setUpdateBy(userId);
        after.setUpdateTime(LocalDateTime.now());
        if (before == null) {
            checkQuota(userId);
            // 新增时永不使用请求提供的ID。
            after.setId(null);
            after.setDeptId(deptId);
            after.setHitCount(0);
            after.setDelFlag("0");
            after.setCreateBy(userId);
            after.setCreateDept(deptId);
            after.setCreateTime(LocalDateTime.now());
            memoryMapper.insert(after);
            bo.setId(after.getId());
        } else {
            after.setId(before.getId());
            memoryMapper.update(after, QueryBuilder.lambda(MaUserMemory.class)
                .eq(MaUserMemory::getId, before.getId()).eq(MaUserMemory::getUserId, userId).build());
        }
        return recordAudit(userId, after.getId(), action, sourceType, sourceSessionId, before, after, bo.getReason());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MaUserMemoryAuditVo togglePin(Long id, Long userId) {
        lockSettings(userId);
        MaUserMemory memory = requireOwned(id, userId, false);
        MaUserMemoryBo bo = new MaUserMemoryBo();
        bo.setId(id);
        bo.setPinned("1".equals(memory.getPinned()) ? "0" : "1");
        bo.setReason("切换置顶");
        return changeMemory("UPDATE", bo, userId, null, "MANUAL", null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int clear(Long userId) {
        lockSettings(userId);
        List<MaUserMemory> memories = memoryMapper.selectList(QueryBuilder.lambda(MaUserMemory.class)
            .eq(MaUserMemory::getUserId, userId).build());
        for (MaUserMemory memory : memories) {
            MaUserMemoryBo bo = new MaUserMemoryBo();
            bo.setId(memory.getId());
            bo.setReason("清空全部个人记忆");
            changeMemory("DELETE", bo, userId, null, "MANUAL", null);
        }
        return memories.size();
    }

    @Override
    public List<MaUserMemoryAuditVo> queryAudits(Long userId) {
        requireUserId(userId);
        return auditMapper.selectVoList(QueryBuilder.lambda(MaUserMemoryAudit.class)
            .eq(MaUserMemoryAudit::getUserId, userId).orderByDesc(MaUserMemoryAudit::getCreateTime)
            .orderByDesc(MaUserMemoryAudit::getId).build().last("LIMIT 50"));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MaUserMemoryAuditVo rollbackAudit(Long auditId, Long userId) {
        lockSettings(userId);
        MaUserMemoryAudit audit = auditMapper.selectOne(QueryBuilder.lambda(MaUserMemoryAudit.class)
            .eq(MaUserMemoryAudit::getId, auditId).eq(MaUserMemoryAudit::getUserId, userId).build());
        if (audit == null || !userId.equals(audit.getUserId())) { throw new ServiceException("记忆变更不存在或无权访问", 403); }
        MaUserMemory before = requireOwned(audit.getMemoryId(), userId, true);
        MaUserMemory after = null;
        if ("ADD".equals(audit.getAction())) {
            if (!"0".equals(before.getDelFlag())) { throw new ServiceException("该记忆已删除"); }
            memoryMapper.delete(QueryBuilder.lambda(MaUserMemory.class)
                .eq(MaUserMemory::getId, before.getId()).eq(MaUserMemory::getUserId, userId).build());
        } else if (Set.of("DELETE", "UPDATE").contains(audit.getAction())) {
            if ("DELETE".equals(audit.getAction()) != "1".equals(before.getDelFlag())) {
                throw new ServiceException("记忆当前状态不支持此回滚");
            }
            sanitizer.validate(audit.getBeforeContent());
            if (audit.getBeforeContent() == null || audit.getBeforeContent().isBlank() || audit.getBeforeContent().length() > 500) {
                throw new ServiceException("历史记忆内容非法");
            }
            if (memoryMapper.exists(QueryBuilder.lambda(MaUserMemory.class).eq(MaUserMemory::getUserId, userId)
                .eq(MaUserMemory::getContent, audit.getBeforeContent()).build().ne(MaUserMemory::getId, before.getId()))) {
                throw new ServiceException("已存在相同内容的个人记忆");
            }
            after = new MaUserMemory();
            after.setId(before.getId());
            after.setUserId(userId);
            after.setContent(audit.getBeforeContent());
            after.setCategory(audit.getBeforeCategory());
            after.setTier(audit.getBeforeTier());
            after.setUpdateBy(userId);
            after.setUpdateTime(LocalDateTime.now());
            if ("DELETE".equals(audit.getAction())) {
                checkQuota(userId);
                memoryMapper.restore(after, userId, LocalDateTime.now());
            } else {
                memoryMapper.update(after, QueryBuilder.lambda(MaUserMemory.class)
                    .eq(MaUserMemory::getId, before.getId()).eq(MaUserMemory::getUserId, userId).build());
            }
        } else { throw new ServiceException("仅支持回滚新增、修改或删除记录"); }
        return recordAudit(userId, before.getId(), "ROLLBACK", "ROLLBACK", audit.getSourceSessionId(),
            "1".equals(before.getDelFlag()) ? null : before, after, "回滚历史变更 " + auditId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<MaUserMemoryAuditVo> applyExtractedOperations(InternalUserClaims claims, List<MaMemoryExtractOperationBo> operations) {
        if (!isExtractionEnabled(claims) || operations == null || operations.isEmpty()) { return List.of(); }
        // 与设置更新使用同一把行锁，抽取途中关闭开关后，落库前会再次读取当前配置。
        lockSettings(claims.userId());
        if (!isExtractionEnabled(claims)) { return List.of(); }
        MaSession session = requireInternalSession(claims);
        List<MaUserMemoryAuditVo> applied = new ArrayList<>();
        for (MaMemoryExtractOperationBo operation : operations.stream().limit(3).toList()) {
            if (operation == null || !Set.of("ADD", "UPDATE", "DELETE").contains(Objects.toString(operation.getAction(), ""))
                || operation.getConfidence() == null || operation.getConfidence().compareTo(new BigDecimal("0.75")) < 0
                || operation.getConfidence().compareTo(BigDecimal.ONE) > 0) { continue; }
            MaUserMemoryBo bo = new MaUserMemoryBo();
            bo.setId(operation.getMemoryId());
            bo.setContent(operation.getContent());
            bo.setCategory(operation.getCategory());
            bo.setTier(operation.getTier());
            bo.setKeywords(operation.getKeywords());
            bo.setConfidence(operation.getConfidence());
            bo.setReason(operation.getReason());
            try {
                MaUserMemoryAuditVo changed = changeMemory(operation.getAction(), bo, claims.userId(), claims.deptId(),
                    "AUTO_EXTRACT", session.getId());
                if (changed != null) { applied.add(changed); }
            } catch (ServiceException ignored) {
                // 不可信候选逐条拒绝，避免一条低质量抽取阻断其它合法变更。
            }
        }
        return applied;
    }

    private MaUserMemory requireOwned(Long id, Long userId, boolean includingDeleted) {
        requireUserId(userId);
        MaUserMemory memory = id == null ? null : includingDeleted ? memoryMapper.selectIncludingDeleted(id, userId)
            : memoryMapper.selectOne(QueryBuilder.lambda(MaUserMemory.class)
                .eq(MaUserMemory::getId, id).eq(MaUserMemory::getUserId, userId).build());
        if (memory == null || !userId.equals(memory.getUserId())) { throw new ServiceException("记忆不存在或无权访问", 403); }
        return memory;
    }

    private void requireUserId(Long userId) {
        if (userId == null || userId <= 0) { throw new ServiceException("请先登录或提供有效内部身份", 403); }
    }

    private void lockSettings(Long userId) {
        requireUserId(userId);
        settingMapper.insertDefault(userId);
        settingMapper.selectOne(QueryBuilder.lambda(MaUserMemorySetting.class)
            .eq(MaUserMemorySetting::getUserId, userId).build().last("FOR UPDATE"));
    }

    private void checkQuota(Long userId) {
        if (memoryMapper.selectCount(QueryBuilder.lambda(MaUserMemory.class).eq(MaUserMemory::getUserId, userId).build()) >= 200) {
            throw new ServiceException("个人记忆最多保留200条，请先删除不再需要的记忆");
        }
    }

    private MaUserMemoryAuditVo recordAudit(Long userId, Long memoryId, String action, String sourceType,
        Long sourceSessionId, MaUserMemory before, MaUserMemory after, String reason) {
        MaUserMemoryAudit audit = new MaUserMemoryAudit();
        audit.setUserId(userId);
        audit.setMemoryId(memoryId);
        audit.setAction(action);
        audit.setSourceType(sourceType);
        audit.setSourceSessionId(sourceSessionId);
        audit.setBeforeContent(before == null ? null : before.getContent());
        audit.setBeforeCategory(before == null ? null : before.getCategory());
        audit.setBeforeTier(before == null ? null : before.getTier());
        audit.setAfterContent(after == null ? null : after.getContent());
        audit.setAfterCategory(after == null ? null : after.getCategory());
        audit.setAfterTier(after == null ? null : after.getTier());
        audit.setReason(reason);
        audit.setCreateTime(LocalDateTime.now());
        auditMapper.insert(audit);
        return MapstructUtils.convert(audit, MaUserMemoryAuditVo.class);
    }
}
