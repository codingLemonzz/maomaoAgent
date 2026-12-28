package org.dromara.multiagent.service;

import org.dromara.common.core.exception.ServiceException;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.bo.*;
import org.dromara.multiagent.domain.vo.*;
import org.dromara.multiagent.mapper.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** 通过真实SQL验证用户隔离、筛选、召回及审计回滚。 */
class MaUserMemoryServiceImplTest {
    private UserMemoryTestDatabase db;
    private org.dromara.multiagent.service.impl.MaUserMemoryServiceImpl service;
    private final InternalUserClaims claims = new InternalUserClaims(10L, 100L, List.of(), "session-a", "trace-a");

    @BeforeEach
    void open() throws Exception { db = new UserMemoryTestDatabase(); service = db.service; }

    @AfterEach
    void close() { db.close(); }

    @Test
    void defaultsAreEnabledWithoutWritingAndSettingsUpdatesStayIsolated() {
        var setting = service.getSetting(10L);
        assertEquals("1", setting.getMemoryEnabled());
        assertEquals("1", setting.getAutoExtractEnabled());
        assertEquals(25, setting.getMaxCoreItems());
        assertNull(db.sql.getMapper(MaUserMemorySettingMapper.class).selectById(10L));
        MaUserMemorySettingBo bo = new MaUserMemorySettingBo(); bo.setMemoryEnabled("0"); bo.setMaxCoreItems(30);
        var updated = service.updateSetting(10L, bo);
        assertEquals("0", updated.getMemoryEnabled());
        assertEquals("1", updated.getAutoExtractEnabled());
        assertEquals(30, updated.getMaxCoreItems());
        assertEquals("1", service.getSetting(20L).getMemoryEnabled());
        bo.setMaxCoreItems(31);
        assertThrows(ServiceException.class, () -> service.updateSetting(10L, bo));
        bo.setMaxCoreItems(0);
        assertThrows(ServiceException.class, () -> service.updateSetting(10L, bo));
        assertThrows(ServiceException.class, () -> service.getSetting(null));
    }

    @Test
    void everyReadAndWriteIsBoundToTheTrustedUserIncludingRollbackAndClear() {
        var mine = add(10L, "我使用中文");
        var other = add(20L, "我使用英文");
        MaUserMemoryBo query = new MaUserMemoryBo();
        assertEquals(List.of(mine.getMemoryId()), service.queryList(10L, query).stream().map(MaUserMemoryVo::getId).toList());
        assertEquals(List.of(other.getMemoryId()), service.loadCoreMemoriesForPrompt(20L).stream().map(MaUserMemoryVo::getId).toList());
        for (String action : List.of("UPDATE", "DELETE")) {
            MaUserMemoryBo bo = new MaUserMemoryBo(); bo.setId(other.getMemoryId()); bo.setContent("越权内容");
            assertEquals(403, assertThrows(ServiceException.class, () -> service.changeMemory(action, bo, 10L, null, "MANUAL", null)).getCode());
        }
        assertThrows(ServiceException.class, () -> service.togglePin(other.getMemoryId(), 10L));
        assertThrows(ServiceException.class, () -> service.rollbackAudit(other.getId(), 10L));
        assertEquals(1, service.queryAudits(10L).size());
        assertEquals(1, service.clear(10L));
        assertTrue(service.queryList(10L, query).isEmpty());
        assertEquals("我使用英文", service.queryList(20L, query).getFirst().getContent());
        assertEquals(2, service.queryAudits(10L).size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"sk-test", "Bearer test-token", "bearer\ttest", "ghp_test", "AKIAEXAMPLE", "X-Amz-Signature=test",
        "-----BEGIN RSA PRIVATE KEY-----", "-----BEGIN PRIVATE KEY-----", "password=test", "passwd: test", "pwd：test",
        "密码是测试", "密码：测试", "secret = test", "{\"password\":\"test\"}", "{'secret':'test'}", "11010519491231002X", "110105194912310020", "1234567890123456", "1234567890123456789"})
    void rejectsSensitiveContentKeywordsAndAuditReasonsWithoutAnyMemoryOrAuditWrite(String secret) {
        for (String field : List.of("content", "keywords", "reason")) {
            MaUserMemoryBo bo = new MaUserMemoryBo(); bo.setContent("偏好中文输出");
            switch (field) {
                case "content" -> bo.setContent(secret);
                case "keywords" -> bo.setKeywords(secret);
                case "reason" -> bo.setReason(secret);
            }
            assertTrue(assertThrows(ServiceException.class, () -> service.changeMemory("ADD", bo, 10L, null, "MANUAL", null))
                .getMessage().contains("敏感信息"));
        }
        assertTrue(service.queryList(10L, new MaUserMemoryBo()).isEmpty());
        assertTrue(service.queryAudits(10L).isEmpty());
    }

    @Test
    void validatesLimitsAndDeduplicatesPerUserEvenAtQuota() {
        MaUserMemoryBo bo = new MaUserMemoryBo(); bo.setContent("  输出中文表头  "); bo.setId(999L);
        var first = service.changeMemory("ADD", bo, 10L, 100L, "MANUAL", null);
        assertNotEquals(999L, first.getMemoryId());
        var stored = db.sql.getMapper(MaUserMemoryMapper.class).selectById(first.getMemoryId());
        assertEquals(10L, stored.getUserId()); assertEquals(100L, stored.getDeptId()); assertEquals("MANUAL", stored.getSourceType());
        assertNull(service.changeMemory("ADD", bo, 10L, null, "MANUAL", null));
        assertEquals(first.getMemoryId(), bo.getId());
        assertEquals(1, service.queryAudits(10L).size());
        add(20L, "输出中文表头");
        for (int i = 1; i < 200; i++) { seed(i, 10L, "条目" + i, "CORE", "0", "0", 1, 0); }
        assertNull(service.changeMemory("ADD", bo, 10L, null, "MANUAL", null));
        assertThrows(ServiceException.class, () -> add(10L, "超过配额"));
        bo.setContent("字".repeat(501));
        assertThrows(ServiceException.class, () -> service.changeMemory("ADD", bo, 30L, null, "MANUAL", null));
        bo.setContent(" ");
        assertThrows(ServiceException.class, () -> service.changeMemory("ADD", bo, 30L, null, "MANUAL", null));
        bo.setContent("有效内容"); bo.setCategory("UNKNOWN");
        assertThrows(ServiceException.class, () -> service.changeMemory("ADD", bo, 30L, null, "MANUAL", null));
    }

    @Test
    void coreSelectionUsesPriorityThenIdOrderAndHardCaps() {
        for (int i = 1; i <= 35; i++) { seed(i, 10L, "记忆" + i, "CORE", "0", "0", 0.9, i); }
        seed(40, 10L, "置顶优先", "CORE", "1", "0", 0.1, 0);
        seed(41, 10L, "归档", "ARCHIVAL", "0", "0", 1, 0);
        seed(42, 10L, "停用", "CORE", "1", "1", 1, 0);
        seed(43, 20L, "其他员工", "CORE", "1", "0", 1, 0);
        var core = service.loadCoreMemoriesForPrompt(10L);
        assertEquals(25, core.size());
        assertTrue(core.stream().anyMatch(m -> m.getId() == 40));
        assertEquals(12L, core.getFirst().getId());
        assertEquals(core.stream().map(MaUserMemoryVo::getId).sorted().toList(), core.stream().map(MaUserMemoryVo::getId).toList());
        var setting = new MaUserMemorySettingBo(); setting.setMaxCoreItems(1); service.updateSetting(10L, setting);
        assertEquals(40L, service.loadCoreMemoriesForPrompt(10L).getFirst().getId());
        var mapper = db.sql.getMapper(MaUserMemorySettingMapper.class);
        var corrupt = mapper.selectById(10L); corrupt.setMaxCoreItems(1000); mapper.updateById(corrupt);
        assertEquals(30, service.loadCoreMemoriesForPrompt(10L).size());
        setting.setMemoryEnabled("0"); setting.setMaxCoreItems(25); service.updateSetting(10L, setting);
        assertTrue(service.loadCoreMemoriesForPrompt(10L).isEmpty());
        assertTrue(service.searchInternal(10L, "记忆", null, 10).isEmpty());
    }

    @Test
    void corePromptBudgetIncludesLineMetadataAndRemainsStable() {
        for (int i = 1; i <= 8; i++) { seed(i, 10L, "字".repeat(499) + i, "CORE", "0", "0", 1, 0); }
        var selected = service.loadCoreMemoriesForPrompt(10L);
        assertEquals(4, selected.size());
        assertTrue(selected.stream().mapToInt(m -> m.getContent().length() + m.getCategory().length() + m.getId().toString().length() + 20).sum() <= 2400);
        assertEquals(selected.stream().map(MaUserMemoryVo::getId).toList(),
            service.loadCoreMemoriesForPrompt(10L).stream().map(MaUserMemoryVo::getId).toList());
    }

    @Test
    void keywordSearchScoresMultipleTermsAndBatchUpdatesOnlyReturnedUserRows() {
        seed(1, 10L, "项目使用Excel报表", "ARCHIVAL", "0", "0", 0.8, 0);
        seed(2, 10L, "项目简介", "CORE", "1", "0", 1, 99);
        seed(3, 10L, "无关内容", "CORE", "0", "0", 1, 0);
        seed(4, 20L, "项目Excel报表", "CORE", "1", "0", 1, 0);
        var mapper = db.sql.getMapper(MaUserMemoryMapper.class);
        var item = mapper.selectById(3L); item.setKeywords("Excel，报表"); item.setCategory("PROJECT"); mapper.updateById(item);
        var result = service.searchInternal(10L, "项目，报表；EXCEL", null, 2);
        assertEquals(List.of(1L, 3L), result.stream().map(MaUserMemoryVo::getId).toList());
        assertEquals(1, mapper.selectById(1L).getHitCount()); assertNotNull(mapper.selectById(1L).getLastUsedTime());
        assertEquals(1, mapper.selectById(3L).getHitCount()); assertEquals(99, mapper.selectById(2L).getHitCount());
        assertEquals(0, mapper.selectById(4L).getHitCount());
        assertEquals(List.of(3L), service.searchInternal(10L, "Excel 报表", "PROJECT", 10).stream().map(MaUserMemoryVo::getId).toList());
        assertTrue(service.searchInternal(10L, "完全不匹配", null, 20).isEmpty());
        assertThrows(ServiceException.class, () -> service.searchInternal(10L, "字".repeat(501), null, 20));
        for (int i = 5; i <= 30; i++) { seed(i, 10L, "关键词" + i, "CORE", "0", "0", 1, 0); }
        assertEquals(20, service.searchInternal(10L, "关键词", null, 999).size());
    }

    @Test
    void auditSnapshotsSupportUpdateDeleteAndAddRollbackIncludingSoftDeletedRows() {
        var added = add(10L, "原始内容");
        MaUserMemoryBo edit = new MaUserMemoryBo(); edit.setId(added.getMemoryId()); edit.setContent("新内容"); edit.setCategory("RULE"); edit.setTier("ARCHIVAL");
        var updated = service.changeMemory("UPDATE", edit, 10L, null, "MANUAL", null);
        assertEquals("原始内容", updated.getBeforeContent()); assertEquals("新内容", updated.getAfterContent());
        var rollback = service.rollbackAudit(updated.getId(), 10L);
        assertEquals("ROLLBACK", rollback.getAction()); assertEquals("ROLLBACK", rollback.getSourceType());
        var mapper = db.sql.getMapper(MaUserMemoryMapper.class);
        assertEquals("原始内容", mapper.selectById(added.getMemoryId()).getContent());
        assertEquals("FACT", mapper.selectById(added.getMemoryId()).getCategory());
        assertEquals("CORE", mapper.selectById(added.getMemoryId()).getTier());
        var deleted = service.changeMemory("DELETE", edit, 10L, null, "MANUAL", null);
        assertNull(deleted.getAfterContent()); assertNull(mapper.selectById(added.getMemoryId()));
        service.rollbackAudit(deleted.getId(), 10L);
        assertEquals("原始内容", mapper.selectById(added.getMemoryId()).getContent());
        service.rollbackAudit(added.getId(), 10L);
        assertNull(mapper.selectById(added.getMemoryId()));
        assertEquals(6, service.queryAudits(10L).size());
        assertThrows(ServiceException.class, () -> service.rollbackAudit(rollback.getId(), 10L));
    }

    @Test
    void pinPromotesToCoreAndListSupportsAllFiltersAndAuditsStopAt50() {
        var added = add(10L, "保留关键词");
        MaUserMemoryBo edit = new MaUserMemoryBo(); edit.setId(added.getMemoryId()); edit.setTier("ARCHIVAL"); edit.setKeywords("报表"); edit.setCategory("PROJECT"); edit.setStatus("1");
        service.changeMemory("UPDATE", edit, 10L, null, "MANUAL", null);
        MaUserMemoryBo query = new MaUserMemoryBo(); query.setTier("ARCHIVAL"); query.setCategory("PROJECT"); query.setStatus("1"); query.setKeyword("报表");
        assertEquals(1, service.queryList(10L, query).size());
        service.togglePin(added.getMemoryId(), 10L);
        assertEquals("CORE", db.sql.getMapper(MaUserMemoryMapper.class).selectById(added.getMemoryId()).getTier());
        assertTrue(service.queryList(10L, query).isEmpty());
        for (int i = 0; i < 55; i++) { service.togglePin(added.getMemoryId(), 10L); }
        assertEquals(50, service.queryAudits(10L).size());
    }

    @Test
    void extractionAppliesAddUpdateDeleteAndKeepsTrustedSourceAndSession() {
        var update = add(10L, "旧偏好"); var delete = add(10L, "过期项目");
        var operations = List.of(op("ADD", null, "长期偏好", "0.75"), op("UPDATE", update.getMemoryId(), "新偏好", "0.9"),
            op("DELETE", delete.getMemoryId(), null, "1"));
        var applied = service.applyExtractedOperations(claims, operations);
        assertEquals(List.of("ADD", "UPDATE", "DELETE"), applied.stream().map(MaUserMemoryAuditVo::getAction).toList());
        assertTrue(applied.stream().allMatch(a -> a.getUserId() == 10 && a.getSourceSessionId() == 1 && "AUTO_EXTRACT".equals(a.getSourceType())));
        assertEquals("新偏好", db.sql.getMapper(MaUserMemoryMapper.class).selectById(update.getMemoryId()).getContent());
        assertNull(db.sql.getMapper(MaUserMemoryMapper.class).selectById(delete.getMemoryId()));
        assertEquals(1L, db.sql.getMapper(MaUserMemoryMapper.class).selectById(update.getMemoryId()).getSourceSessionId());
        assertTrue(service.applyExtractedOperations(claims, List.of(op("ADD", null, "长期偏好", "0.9"))).isEmpty());
    }

    @Test
    void extractionRejectsSensitiveLowConfidenceNoopForeignIdsAndExcessOperations() {
        var other = add(20L, "别人的记忆");
        var invalid = List.of(op("ADD", null, "password=test", "0.9"), op("UPDATE", other.getMemoryId(), "越权", "0.9"), op("ADD", null, "低置信", "0.74"));
        assertTrue(service.applyExtractedOperations(claims, invalid).isEmpty());
        assertTrue(service.applyExtractedOperations(claims, List.of(op("NOOP", null, "已存在", "1"))).isEmpty());
        assertTrue(service.applyExtractedOperations(claims, List.of(op("DELETE", other.getMemoryId(), null, "1"))).isEmpty());
        assertTrue(service.applyExtractedOperations(claims, List.of(op("ADD", null, "无置信度", null))).isEmpty());
        assertTrue(service.queryAudits(10L).isEmpty());
        var applied = service.applyExtractedOperations(claims, List.of(op("ADD", null, "长期一", "1"), op("ADD", null, "长期二", "1"), op("ADD", null, "长期三", "1"), op("ADD", null, "长期四", "1")));
        assertEquals(3, applied.size());
        assertEquals(3, service.queryList(10L, new MaUserMemoryBo()).size());
        assertEquals("别人的记忆", service.queryList(20L, new MaUserMemoryBo()).getFirst().getContent());
    }

    @ParameterizedTest
    @ValueSource(strings = {"memory", "auto", "incognito"})
    void extractionAndInternalAccessRespectCurrentSettingsAndIncognito(String disabled) {
        if (disabled.equals("incognito")) {
            var mapper = db.sql.getMapper(MaSessionMapper.class); var session = mapper.selectById(1L); session.setIncognito("1"); mapper.updateById(session);
        } else {
            MaUserMemorySettingBo setting = new MaUserMemorySettingBo();
            if (disabled.equals("memory")) { setting.setMemoryEnabled("0"); } else { setting.setAutoExtractEnabled("0"); }
            service.updateSetting(10L, setting);
        }
        assertFalse(service.isExtractionEnabled(claims));
        assertTrue(service.applyExtractedOperations(claims, List.of(op("ADD", null, "长期偏好", "1"))).isEmpty());
        if (!disabled.equals("auto")) { assertThrows(ServiceException.class, () -> service.requireMemoryAccess(claims)); }
        assertTrue(service.queryAudits(10L).isEmpty());
        if (disabled.equals("incognito")) { assertNull(db.sql.getMapper(MaUserMemorySettingMapper.class).selectById(10L)); }
        assertThrows(ServiceException.class, () -> service.isExtractionEnabled(new InternalUserClaims(20L, null, List.of(), "session-a", "trace")));
        assertThrows(ServiceException.class, () -> service.requireMemoryAccess(new InternalUserClaims(10L, null, List.of(), "session-a", "trace", "skill-download")));
    }

    @Test
    void extractionContextHasAtMost60EnabledPersonalCoreAndRecentMemories() {
        for (int i = 1; i <= 70; i++) { seed(i, 10L, "条目" + i, "ARCHIVAL", "0", "0", 1, 0); }
        seed(71, 10L, "核心", "CORE", "0", "0", 1, 0); seed(72, 20L, "他人", "CORE", "1", "0", 1, 0);
        seed(73, 10L, "停用", "CORE", "1", "1", 1, 0);
        var context = service.loadMemoriesForExtraction(10L);
        assertEquals(60, context.size()); assertEquals(71L, context.getFirst().getId());
        assertTrue(context.stream().allMatch(m -> m.getUserId() == 10 && "0".equals(m.getStatus())));
    }

    @Test
    void concurrentTransactionsDeduplicateAndEnforceQuotaUnderOneUserLock() throws Exception {
        // 显式JDBC事务让真实Mapper的用户行锁覆盖检查、写入与审计。
        service.updateSetting(10L, new MaUserMemorySettingBo());
        for (boolean duplicate : List.of(true, false)) {
            if (!duplicate) {
                for (int i = 1; i <= 198; i++) { seed(i, 10L, "已有条目" + i, "CORE", "0", "0", 1, 0); }
            }
            CountDownLatch start = new CountDownLatch(1);
            try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                List<Future<Long>> writes = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    String content = duplicate ? "并发相同内容" : "最后配额" + i;
                    writes.add(executor.submit(() -> {
                        try (var sql = db.factory.openSession(false)) {
                            start.await(5, TimeUnit.SECONDS);
                            var concurrent = new org.dromara.multiagent.service.impl.MaUserMemoryServiceImpl(
                                sql.getMapper(MaUserMemoryMapper.class), sql.getMapper(MaUserMemorySettingMapper.class),
                                sql.getMapper(MaUserMemoryAuditMapper.class), sql.getMapper(MaSessionMapper.class), new MemorySanitizer());
                            var bo = new MaUserMemoryBo(); bo.setContent(content);
                            try {
                                concurrent.changeMemory("ADD", bo, 10L, null, "MANUAL", null);
                                sql.commit(); return bo.getId();
                            } catch (ServiceException e) { sql.rollback(); return null; }
                        }
                    }));
                }
                start.countDown();
                Long first = writes.get(0).get(10, TimeUnit.SECONDS), second = writes.get(1).get(10, TimeUnit.SECONDS);
                if (duplicate) { assertNotNull(first); assertEquals(first, second); }
                else { assertTrue(first == null ^ second == null); }
            }
            db.sql.clearCache();
        }
        assertEquals(200, service.queryList(10L, new MaUserMemoryBo()).size());
        assertEquals(2, service.queryAudits(10L).size());
    }

    private MaUserMemoryAuditVo add(Long userId, String content) {
        MaUserMemoryBo bo = new MaUserMemoryBo(); bo.setContent(content);
        return service.changeMemory("ADD", bo, userId, null, "MANUAL", null);
    }

    private void seed(long id, Long userId, String content, String tier, String pinned, String status, double confidence, int hits) {
        MaUserMemory memory = new MaUserMemory();
        memory.setId(id); memory.setUserId(userId); memory.setCategory("FACT"); memory.setTier(tier); memory.setContent(content);
        memory.setKeywords(""); memory.setConfidence(BigDecimal.valueOf(confidence)); memory.setPinned(pinned); memory.setStatus(status);
        memory.setSourceType("MANUAL"); memory.setHitCount(hits); memory.setDelFlag("0"); memory.setUpdateTime(LocalDateTime.of(2026, 12, 21, 0, 0));
        db.sql.getMapper(MaUserMemoryMapper.class).insert(memory);
    }

    private MaMemoryExtractOperationBo op(String action, Long id, String content, String confidence) {
        var operation = new MaMemoryExtractOperationBo(); operation.setAction(action); operation.setMemoryId(id); operation.setContent(content);
        operation.setConfidence(confidence == null ? null : new BigDecimal(confidence)); return operation;
    }
}
