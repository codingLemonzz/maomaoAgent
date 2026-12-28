package org.dromara.multiagent.service.impl;

import cn.hutool.core.convert.Convert;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.bo.MaUsageQueryBo;
import org.dromara.multiagent.domain.vo.*;
import org.dromara.multiagent.domain.vo.MaDashboardOverviewVo.DeptUsageRank;
import org.dromara.multiagent.domain.vo.MaDashboardOverviewVo.UserUsageRank;
import org.dromara.multiagent.domain.vo.MaUsageSummaryVo.DailyUsagePoint;
import org.dromara.multiagent.domain.vo.MaUsageSummaryVo.ModelUsageItem;
import org.dromara.multiagent.mapper.MaModelMapper;
import org.dromara.multiagent.mapper.MaSessionMapper;
import org.dromara.multiagent.mapper.MaUsageLogMapper;
import org.dromara.multiagent.service.IMaUsageStatsService;
import org.dromara.system.api.DeptService;
import org.dromara.system.api.UserService;
import org.dromara.system.api.domain.DeptDTO;
import org.dromara.system.api.domain.UserDTO;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** AI 对话 Token 消耗与成本统计实现。 */
@Slf4j
@RequiredArgsConstructor
@Service
public class MaUsageStatsServiceImpl implements IMaUsageStatsService {

    public static final long UNASSIGNED_DEPT_ID = -1L;
    public static final String UNASSIGNED_DEPT_NAME = "未分配部门";
    private static final BigDecimal ONE_MILLION = BigDecimal.valueOf(1_000_000L);
    private static final DateTimeFormatter DATE_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /** 对话调用轮次口径：统计主对话 CHAT 与开放三协议入口 OPEN_* 行，避免子 Agent / 压缩 / 记忆抽取流水导致轮次虚高。 */
    private static final String CHAT_TURN_COUNT_EXPR = "COALESCE(SUM(CASE WHEN usage_type = 'CHAT' OR usage_type LIKE 'OPEN_%' THEN 1 ELSE 0 END), 0)";

    private final MaUsageLogMapper usageLogMapper;
    private final MaModelMapper modelMapper;
    private final MaSessionMapper sessionMapper;
    private final ObjectProvider<UserService> userServiceProvider;
    private final ObjectProvider<DeptService> deptServiceProvider;

    @Autowired(required = false)
    private PlatformTransactionManager transactionManager;

    @Override
    public void recordTurnUsage(MaChatTurn turn, MaModel model, Long userDeptId) {
        recordTurnUsage(turn, model, userDeptId, null);
    }

    @Override
    public void recordTurnUsage(MaChatTurn turn, MaModel model, Long userDeptId, JsonNode usageBreakdown) {
        if (turn == null || turn.assistant() == null || turn.session() == null || turn.assistant().getId() == null) {
            return;
        }
        try {
            Runnable persistTurn = () -> persistTurnUsageRows(turn, model, userDeptId, usageBreakdown);
            if (transactionManager != null) {
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> persistTurn.run());
            } else {
                persistTurn.run();
            }
        } catch (Exception e) {
            log.warn("写入 Token 用量流水失败 messageId={} error={}", turn.assistant().getId(), e.getClass().getSimpleName());
        }
    }

    private void persistTurnUsageRows(MaChatTurn turn, MaModel model, Long userDeptId, JsonNode usageBreakdown) {
        MaMessage msg = turn.assistant();
        MaSession session = turn.session();
        Long deptId = resolveDeptId(session, userDeptId);
        long existingChat = usageLogMapper.selectCount(new LambdaQueryWrapper<MaUsageLog>()
            .eq(MaUsageLog::getMessageId, msg.getId())
            .eq(MaUsageLog::getUsageType, turn.usageType()));
        if (existingChat > 0) {
            return;
        }
        long prompt = Math.max(0L, msg.getPromptTokens() == null ? 0L : msg.getPromptTokens().longValue());
        long completion = Math.max(0L, msg.getCompletionTokens() == null ? 0L : msg.getCompletionTokens().longValue());
        long cacheRead = Math.max(0L, msg.getCacheReadTokens() == null ? 0L : msg.getCacheReadTokens().longValue());
        insertUsageRow(session, deptId, model, msg.getId(), turn.traceId(), turn.usageType(), null, null,
            prompt, completion, cacheRead,
            msg.getStepCount() == null ? 0 : Math.max(0, msg.getStepCount()),
            msg.getCostMs() == null ? 0L : Math.max(0L, msg.getCostMs()),
            StringUtils.blankToDefault(msg.getStatus(), "DONE"));
        if (usageBreakdown != null && usageBreakdown.isArray() && !usageBreakdown.isEmpty()) {
            Map<String, MaModel> modelCache = new HashMap<>();
            if (model != null && StringUtils.isNotBlank(model.getModelCode())) {
                modelCache.put(model.getModelCode(), model);
            }
            for (JsonNode item : usageBreakdown) {
                if (!item.isObject()) { continue; }
                long p = Math.max(0L, item.path("promptTokens").asLong(0L));
                long c = Math.max(0L, item.path("completionTokens").asLong(0L));
                if (p <= 0L && c <= 0L) { continue; }
                long cached = Math.max(0L, item.path("cacheReadTokens").asLong(0L));
                int steps = Math.max(0, item.path("steps").asInt(0));
                long costMs = Math.max(0L, item.path("costMs").asLong(0L));
                String rawSource = item.path("source").asString("SUBAGENT").toUpperCase(Locale.ROOT);
                String usageType = Set.of("SUBAGENT", "COMPACT", "MEMORY_EXTRACT").contains(rawSource) ? rawSource : "SUBAGENT";
                String sourceCode = item.path("sourceCode").asString(null);
                String modelOverride = item.path("model").asString(null);
                MaModel resolvedModel = resolveModelByCode(modelOverride, model, modelCache);
                insertUsageRow(session, deptId, resolvedModel, msg.getId(), turn.traceId(), usageType, sourceCode,
                    modelOverride, p, c, cached, steps, costMs, StringUtils.blankToDefault(msg.getStatus(), "DONE"));
            }
        }
    }

    @Override
    public void recordAuxiliaryUsage(MaSession session, Long userDeptId, MaModel model, Long messageId, String traceId,
        String usageType, String sourceCode, String modelCodeOverride, long promptTokens, long completionTokens,
        long cacheReadTokens, int stepCount, long costMs, String status) {
        if (session == null || (promptTokens <= 0L && completionTokens <= 0L)) {
            return;
        }
        try {
            Long deptId = resolveDeptId(session, userDeptId);
            Map<String, MaModel> cache = new HashMap<>();
            if (model != null && StringUtils.isNotBlank(model.getModelCode())) {
                cache.put(model.getModelCode(), model);
            }
            MaModel resolved = resolveModelByCode(modelCodeOverride, model, cache);
            String safeType = StringUtils.blankToDefault(usageType, "COMPACT").toUpperCase(Locale.ROOT);
            insertUsageRow(session, deptId, resolved, messageId, traceId, safeType, sourceCode, modelCodeOverride,
                Math.max(0L, promptTokens), Math.max(0L, completionTokens), Math.max(0L, cacheReadTokens),
                Math.max(0, stepCount), Math.max(0L, costMs), StringUtils.blankToDefault(status, "DONE"));
        } catch (Exception e) {
            log.warn("写入辅助 Token 用量流水失败 sessionId={} type={} error={}",
                session.getId(), usageType, e.getClass().getSimpleName());
        }
    }

    private Long resolveDeptId(MaSession session, Long userDeptId) {
        Long deptId = session.getDeptId() != null ? session.getDeptId() : userDeptId;
        if (deptId == null && session.getUserId() != null) {
            UserDTO user = loadUserMap(Set.of(session.getUserId())).get(session.getUserId());
            if (user != null) { deptId = user.getDeptId(); }
        }
        return deptId;
    }

    private MaModel resolveModelByCode(String modelCodeOverride, MaModel fallback, Map<String, MaModel> cache) {
        if (StringUtils.isBlank(modelCodeOverride)) {
            return fallback;
        }
        String code = modelCodeOverride.strip();
        if (cache.containsKey(code)) {
            return cache.get(code);
        }
        MaModel found = modelMapper.selectOne(new LambdaQueryWrapper<MaModel>()
            .eq(MaModel::getModelCode, code).eq(MaModel::getStatus, "0").last("LIMIT 1"));
        cache.put(code, found != null ? found : fallback);
        return cache.get(code);
    }

    private void insertUsageRow(MaSession session, Long deptId, MaModel model, Long messageId, String traceId,
        String usageType, String sourceCode, String modelCodeOverride, long prompt, long completion, long cacheRead,
        int stepCount, long costMs, String status) {
        BigDecimal inputPrice = safePrice(model == null ? null : model.getInputPricePerMillion());
        BigDecimal outputPrice = safePrice(model == null ? null : model.getOutputPricePerMillion());
        BigDecimal cachePrice = safePrice(model == null ? null : model.getCacheReadPricePerMillion());
        BigDecimal cost = calculateCost(prompt, completion, cacheRead, inputPrice, outputPrice, cachePrice);

        MaUsageLog record = new MaUsageLog();
        record.setUsageDate(LocalDate.now());
        record.setSessionId(session.getId());
        record.setMessageId(messageId);
        record.setTraceId(traceId);
        record.setUserId(session.getUserId());
        record.setDeptId(deptId);
        record.setMainAgentId(session.getMainAgentId());
        record.setUsageType(StringUtils.blankToDefault(usageType, "CHAT"));
        record.setSourceCode(StringUtils.isBlank(sourceCode) ? null : sourceCode.substring(0, Math.min(100, sourceCode.length())));
        String effectiveCode = StringUtils.isNotBlank(modelCodeOverride)
            ? modelCodeOverride.strip()
            : (model != null && StringUtils.isNotBlank(model.getModelCode()) ? model.getModelCode() : "unknown");
        record.setModelCode(effectiveCode);
        record.setModelName(model != null && StringUtils.isNotBlank(model.getModelName())
            && effectiveCode.equals(model.getModelCode()) ? model.getModelName() : effectiveCode);
        record.setPromptTokens(prompt);
        record.setCompletionTokens(completion);
        record.setCacheReadTokens(cacheRead);
        record.setTotalTokens(prompt + completion);
        record.setStepCount(stepCount);
        record.setCostMs(costMs);
        record.setInputUnitPrice(inputPrice);
        record.setOutputUnitPrice(outputPrice);
        record.setCacheUnitPrice(cachePrice);
        record.setEstimatedCost(cost);
        record.setStatus(status);
        record.setCreateTime(LocalDateTime.now());
        usageLogMapper.insert(record);
    }

    @Override
    public MaUsageSummaryVo querySummary(MaUsageQueryBo query) {
        FilterContext filter = resolveFilter(query);
        if (filter.emptyMatch) {
            return new MaUsageSummaryVo(0, 0, 0, 0, 0.0, 0, 0, 0, 0, BigDecimal.ZERO, List.of(), List.of());
        }
        QueryWrapper<MaUsageLog> sumQw = new QueryWrapper<MaUsageLog>()
            .select(
                "COALESCE(SUM(total_tokens), 0) AS \"totalTokens\"",
                "COALESCE(SUM(prompt_tokens), 0) AS \"promptTokens\"",
                "COALESCE(SUM(completion_tokens), 0) AS \"completionTokens\"",
                "COALESCE(SUM(cache_read_tokens), 0) AS \"cacheReadTokens\"",
                CHAT_TURN_COUNT_EXPR + " AS \"requestCount\"",
                "COUNT(DISTINCT session_id) AS \"sessionCount\"",
                "COUNT(DISTINCT user_id) AS \"activeUsers\"",
                "COUNT(DISTINCT COALESCE(dept_id, -1)) AS \"activeDepts\"",
                "COALESCE(SUM(estimated_cost), 0) AS \"estimatedCost\""
            );
        applyFilter(sumQw, filter);
        List<Map<String, Object>> sumRows = usageLogMapper.selectMaps(sumQw);
        Map<String, Object> row = sumRows.isEmpty() ? Map.of() : sumRows.getFirst();
        long totalTokens = Convert.toLong(row.get("totalTokens"), 0L);
        long promptTokens = Convert.toLong(row.get("promptTokens"), 0L);
        long completionTokens = Convert.toLong(row.get("completionTokens"), 0L);
        long cacheReadTokens = Convert.toLong(row.get("cacheReadTokens"), 0L);
        double cacheHitRate = promptTokens == 0 ? 0.0 : Math.round(cacheReadTokens * 1000.0 / promptTokens) / 10.0;
        long requestCount = Convert.toLong(row.get("requestCount"), 0L);
        long sessionCount = Convert.toLong(row.get("sessionCount"), 0L);
        long activeUsers = Convert.toLong(row.get("activeUsers"), 0L);
        long activeDepts = Convert.toLong(row.get("activeDepts"), 0L);
        BigDecimal estimatedCost = toMoney(row.get("estimatedCost"));

        QueryWrapper<MaUsageLog> dailyQw = new QueryWrapper<MaUsageLog>()
            .select(
                "usage_date AS \"usageDate\"",
                "COALESCE(SUM(prompt_tokens), 0) AS \"promptTokens\"",
                "COALESCE(SUM(completion_tokens), 0) AS \"completionTokens\"",
                "COALESCE(SUM(total_tokens), 0) AS \"totalTokens\"",
                CHAT_TURN_COUNT_EXPR + " AS \"requestCount\"",
                "COALESCE(SUM(estimated_cost), 0) AS \"estimatedCost\""
            );
        applyFilter(dailyQw, filter);
        dailyQw.groupBy("usage_date").orderByAsc("usage_date");
        Map<String, DailyUsagePoint> dailyMap = new LinkedHashMap<>();
        for (Map<String, Object> item : usageLogMapper.selectMaps(dailyQw)) {
            String date = String.valueOf(item.get("usageDate"));
            dailyMap.put(date, new DailyUsagePoint(
                date,
                Convert.toLong(item.get("promptTokens"), 0L),
                Convert.toLong(item.get("completionTokens"), 0L),
                Convert.toLong(item.get("totalTokens"), 0L),
                Convert.toLong(item.get("requestCount"), 0L),
                toMoney(item.get("estimatedCost"))
            ));
        }
        List<DailyUsagePoint> dailyTrend = fillDateRange(dailyMap, filter.beginDate, filter.endDate);

        QueryWrapper<MaUsageLog> modelQw = new QueryWrapper<MaUsageLog>()
            .select(
                "model_code AS \"modelCode\"",
                "MAX(model_name) AS \"modelName\"",
                "COUNT(*) AS \"requestCount\"",
                "COALESCE(SUM(prompt_tokens), 0) AS \"promptTokens\"",
                "COALESCE(SUM(completion_tokens), 0) AS \"completionTokens\"",
                "COALESCE(SUM(total_tokens), 0) AS \"totalTokens\"",
                "COALESCE(SUM(estimated_cost), 0) AS \"estimatedCost\""
            );
        applyFilter(modelQw, filter);
        modelQw.groupBy("model_code").orderByDesc("COALESCE(SUM(total_tokens), 0)");
        List<ModelUsageItem> modelBreakdown = usageLogMapper.selectMaps(modelQw).stream()
            .map(item -> new ModelUsageItem(
                Convert.toStr(item.get("modelCode"), "unknown"),
                StringUtils.blankToDefault(Convert.toStr(item.get("modelName"), ""), Convert.toStr(item.get("modelCode"), "未知模型")),
                Convert.toLong(item.get("requestCount"), 0L),
                Convert.toLong(item.get("promptTokens"), 0L),
                Convert.toLong(item.get("completionTokens"), 0L),
                Convert.toLong(item.get("totalTokens"), 0L),
                toMoney(item.get("estimatedCost"))
            )).toList();

        return new MaUsageSummaryVo(totalTokens, promptTokens, completionTokens, cacheReadTokens, cacheHitRate,
            requestCount, sessionCount, activeUsers, activeDepts, estimatedCost, dailyTrend, modelBreakdown);
    }

    @Override
    public PageResult<MaDeptUsageVo> queryDeptPage(MaUsageQueryBo query, PageQuery pageQuery) {
        FilterContext filter = resolveFilter(query);
        if (filter.emptyMatch) {
            return PageResult.build(List.of(), 0L);
        }
        QueryWrapper<MaUsageLog> countQw = new QueryWrapper<MaUsageLog>()
            .select("COUNT(DISTINCT COALESCE(dept_id, -1)) AS \"cnt\"");
        applyFilter(countQw, filter);
        List<Map<String, Object>> countRows = usageLogMapper.selectMaps(countQw);
        long total = countRows.isEmpty() ? 0L : Convert.toLong(countRows.getFirst().get("cnt"), 0L);
        if (total == 0L) {
            return PageResult.build(List.of(), 0L);
        }
        int pageNum = safePageNum(pageQuery);
        int pageSize = safePageSize(pageQuery);
        long offset = (long) (pageNum - 1) * pageSize;

        QueryWrapper<MaUsageLog> groupQw = new QueryWrapper<MaUsageLog>()
            .select(
                "COALESCE(dept_id, -1) AS \"deptId\"",
                "COUNT(DISTINCT user_id) AS \"userCount\"",
                "COUNT(DISTINCT session_id) AS \"sessionCount\"",
                CHAT_TURN_COUNT_EXPR + " AS \"requestCount\"",
                "COALESCE(SUM(prompt_tokens), 0) AS \"promptTokens\"",
                "COALESCE(SUM(completion_tokens), 0) AS \"completionTokens\"",
                "COALESCE(SUM(cache_read_tokens), 0) AS \"cacheReadTokens\"",
                "COALESCE(SUM(total_tokens), 0) AS \"totalTokens\"",
                "COALESCE(SUM(estimated_cost), 0) AS \"estimatedCost\""
            );
        applyFilter(groupQw, filter);
        groupQw.groupBy("COALESCE(dept_id, -1)")
            .orderByDesc(resolveOrderExpr(query == null ? null : query.getOrderBy()))
            .orderByAsc("COALESCE(dept_id, -1)")
            .last("LIMIT " + pageSize + " OFFSET " + offset);

        List<Map<String, Object>> rows = usageLogMapper.selectMaps(groupQw);
        Set<Long> deptIds = rows.stream()
            .map(r -> Convert.toLong(r.get("deptId"), UNASSIGNED_DEPT_ID))
            .filter(id -> id > 0)
            .collect(Collectors.toSet());
        Map<Long, String> deptNames = loadDeptNameMap(deptIds);

        List<MaDeptUsageVo> list = new ArrayList<>(rows.size());
        for (Map<String, Object> r : rows) {
            Long deptId = Convert.toLong(r.get("deptId"), UNASSIGNED_DEPT_ID);
            long prompt = Convert.toLong(r.get("promptTokens"), 0L);
            long cacheRead = Convert.toLong(r.get("cacheReadTokens"), 0L);
            MaDeptUsageVo vo = new MaDeptUsageVo();
            vo.setDeptId(deptId);
            vo.setDeptName(deptId <= 0 ? UNASSIGNED_DEPT_NAME : deptNames.getOrDefault(deptId, "部门 #" + deptId));
            vo.setUserCount(Convert.toLong(r.get("userCount"), 0L));
            vo.setSessionCount(Convert.toLong(r.get("sessionCount"), 0L));
            vo.setRequestCount(Convert.toLong(r.get("requestCount"), 0L));
            vo.setPromptTokens(prompt);
            vo.setCompletionTokens(Convert.toLong(r.get("completionTokens"), 0L));
            vo.setCacheReadTokens(cacheRead);
            vo.setTotalTokens(Convert.toLong(r.get("totalTokens"), 0L));
            vo.setCacheHitRate(prompt == 0 ? 0.0 : Math.round(cacheRead * 1000.0 / prompt) / 10.0);
            vo.setEstimatedCost(toMoney(r.get("estimatedCost")));
            list.add(vo);
        }
        return PageResult.build(list, total);
    }

    @Override
    public PageResult<MaUserUsageVo> queryUserPage(MaUsageQueryBo query, PageQuery pageQuery) {
        FilterContext filter = resolveFilter(query);
        if (filter.emptyMatch) {
            return PageResult.build(List.of(), 0L);
        }
        QueryWrapper<MaUsageLog> countQw = new QueryWrapper<MaUsageLog>()
            .select("COUNT(DISTINCT user_id) AS \"cnt\"");
        applyFilter(countQw, filter);
        List<Map<String, Object>> countRows = usageLogMapper.selectMaps(countQw);
        long total = countRows.isEmpty() ? 0L : Convert.toLong(countRows.getFirst().get("cnt"), 0L);
        if (total == 0L) {
            return PageResult.build(List.of(), 0L);
        }
        int pageNum = safePageNum(pageQuery);
        int pageSize = safePageSize(pageQuery);
        long offset = (long) (pageNum - 1) * pageSize;

        QueryWrapper<MaUsageLog> groupQw = new QueryWrapper<MaUsageLog>()
            .select(
                "user_id AS \"userId\"",
                "MAX(dept_id) AS \"deptId\"",
                "COUNT(DISTINCT session_id) AS \"sessionCount\"",
                CHAT_TURN_COUNT_EXPR + " AS \"requestCount\"",
                "COALESCE(SUM(prompt_tokens), 0) AS \"promptTokens\"",
                "COALESCE(SUM(completion_tokens), 0) AS \"completionTokens\"",
                "COALESCE(SUM(cache_read_tokens), 0) AS \"cacheReadTokens\"",
                "COALESCE(SUM(total_tokens), 0) AS \"totalTokens\"",
                "COALESCE(SUM(estimated_cost), 0) AS \"estimatedCost\"",
                "MAX(create_time) AS \"lastActiveTime\""
            );
        applyFilter(groupQw, filter);
        groupQw.groupBy("user_id")
            .orderByDesc(resolveOrderExpr(query == null ? null : query.getOrderBy()))
            .orderByAsc("user_id")
            .last("LIMIT " + pageSize + " OFFSET " + offset);

        List<Map<String, Object>> rows = usageLogMapper.selectMaps(groupQw);
        Set<Long> userIds = rows.stream()
            .map(r -> Convert.toLong(r.get("userId")))
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        Map<Long, UserDTO> userMap = loadUserMap(userIds);
        Set<Long> deptIds = new HashSet<>();
        for (Map<String, Object> r : rows) {
            Long uid = Convert.toLong(r.get("userId"));
            UserDTO user = userMap.get(uid);
            Long did = user != null && user.getDeptId() != null ? user.getDeptId() : Convert.toLong(r.get("deptId"));
            if (did != null && did > 0) { deptIds.add(did); }
        }
        Map<Long, String> deptNames = loadDeptNameMap(deptIds);

        List<MaUserUsageVo> list = new ArrayList<>(rows.size());
        for (Map<String, Object> r : rows) {
            Long uid = Convert.toLong(r.get("userId"));
            UserDTO user = userMap.get(uid);
            Long did = user != null && user.getDeptId() != null ? user.getDeptId() : Convert.toLong(r.get("deptId"));
            long effectiveDeptId = did == null || did <= 0 ? UNASSIGNED_DEPT_ID : did;
            long prompt = Convert.toLong(r.get("promptTokens"), 0L);
            long cacheRead = Convert.toLong(r.get("cacheReadTokens"), 0L);
            MaUserUsageVo vo = new MaUserUsageVo();
            vo.setUserId(uid);
            vo.setUserName(user != null ? StringUtils.blankToDefault(user.getUserName(), "") : "");
            vo.setNickName(user != null ? StringUtils.blankToDefault(user.getNickName(), vo.getUserName()) : ("用户 #" + uid));
            vo.setDeptId(effectiveDeptId);
            vo.setDeptName(effectiveDeptId <= 0 ? UNASSIGNED_DEPT_NAME : deptNames.getOrDefault(effectiveDeptId, "部门 #" + effectiveDeptId));
            vo.setSessionCount(Convert.toLong(r.get("sessionCount"), 0L));
            vo.setRequestCount(Convert.toLong(r.get("requestCount"), 0L));
            vo.setPromptTokens(prompt);
            vo.setCompletionTokens(Convert.toLong(r.get("completionTokens"), 0L));
            vo.setCacheReadTokens(cacheRead);
            vo.setTotalTokens(Convert.toLong(r.get("totalTokens"), 0L));
            vo.setCacheHitRate(prompt == 0 ? 0.0 : Math.round(cacheRead * 1000.0 / prompt) / 10.0);
            vo.setEstimatedCost(toMoney(r.get("estimatedCost")));
            vo.setLastActiveTime(formatDateTime(r.get("lastActiveTime")));
            list.add(vo);
        }
        return PageResult.build(list, total);
    }

    @Override
    public PageResult<MaUsageDetailVo> queryDetailPage(MaUsageQueryBo query, PageQuery pageQuery) {
        FilterContext filter = resolveFilter(query);
        if (filter.emptyMatch) {
            return PageResult.build(List.of(), 0L);
        }
        QueryWrapper<MaUsageLog> qw = new QueryWrapper<>();
        applyFilter(qw, filter);
        qw.orderByDesc("create_time", "id");
        Page<MaUsageLog> page = usageLogMapper.selectPage(pageQuery == null ? new Page<>(1, 20) : pageQuery.build(), qw);
        if (page.getRecords().isEmpty()) {
            return PageResult.build(List.of(), page.getTotal());
        }
        Set<Long> userIds = page.getRecords().stream().map(MaUsageLog::getUserId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> sessionIds = page.getRecords().stream().map(MaUsageLog::getSessionId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, UserDTO> userMap = loadUserMap(userIds);
        Map<Long, String> sessionTitles = sessionIds.isEmpty() ? Map.of() : sessionMapper.selectList(
            new LambdaQueryWrapper<MaSession>().select(MaSession::getId, MaSession::getTitle).in(MaSession::getId, sessionIds))
            .stream().collect(Collectors.toMap(MaSession::getId, s -> StringUtils.blankToDefault(s.getTitle(), "未命名会话"), (a, b) -> a));
        Set<Long> deptIds = new HashSet<>();
        for (MaUsageLog item : page.getRecords()) {
            UserDTO user = userMap.get(item.getUserId());
            Long did = item.getDeptId() != null ? item.getDeptId() : (user == null ? null : user.getDeptId());
            if (did != null && did > 0) { deptIds.add(did); }
        }
        Map<Long, String> deptNames = loadDeptNameMap(deptIds);

        List<MaUsageDetailVo> list = new ArrayList<>(page.getRecords().size());
        for (MaUsageLog item : page.getRecords()) {
            UserDTO user = userMap.get(item.getUserId());
            Long did = item.getDeptId() != null ? item.getDeptId() : (user == null ? null : user.getDeptId());
            MaUsageDetailVo vo = new MaUsageDetailVo();
            vo.setId(String.valueOf(item.getId()));
            vo.setUsageDate(item.getUsageDate() == null ? "" : item.getUsageDate().toString());
            vo.setSessionId(String.valueOf(item.getSessionId()));
            vo.setSessionTitle(sessionTitles.getOrDefault(item.getSessionId(), "会话 #" + item.getSessionId()));
            vo.setMessageId(item.getMessageId() == null ? "" : String.valueOf(item.getMessageId()));
            vo.setUserId(String.valueOf(item.getUserId()));
            vo.setUserName(user != null ? StringUtils.blankToDefault(user.getUserName(), "") : "");
            vo.setNickName(user != null ? StringUtils.blankToDefault(user.getNickName(), vo.getUserName()) : ("用户 #" + item.getUserId()));
            vo.setDeptId(did == null || did <= 0 ? String.valueOf(UNASSIGNED_DEPT_ID) : String.valueOf(did));
            vo.setDeptName(did == null || did <= 0 ? UNASSIGNED_DEPT_NAME : deptNames.getOrDefault(did, "部门 #" + did));
            vo.setModelCode(item.getModelCode());
            vo.setModelName(StringUtils.blankToDefault(item.getModelName(), item.getModelCode()));
            vo.setUsageType(StringUtils.blankToDefault(item.getUsageType(), "CHAT"));
            vo.setSourceCode(item.getSourceCode());
            vo.setPromptTokens(item.getPromptTokens());
            vo.setCompletionTokens(item.getCompletionTokens());
            vo.setCacheReadTokens(item.getCacheReadTokens());
            vo.setTotalTokens(item.getTotalTokens());
            vo.setStepCount(item.getStepCount());
            vo.setCostMs(item.getCostMs());
            vo.setEstimatedCost(item.getEstimatedCost() == null ? BigDecimal.ZERO : item.getEstimatedCost());
            vo.setStatus(item.getStatus());
            vo.setCreateTime(item.getCreateTime() == null ? "" : item.getCreateTime().format(DATE_TIME_FMT));
            list.add(vo);
        }
        return PageResult.build(list, page.getTotal());
    }

    @Override
    public List<DeptUsageRank> topDeptUsage(int limit) {
        PageQuery pq = new PageQuery();
        pq.setPageNum(1);
        pq.setPageSize(Math.clamp(limit, 1, 50));
        PageResult<MaDeptUsageVo> page = queryDeptPage(new MaUsageQueryBo(), pq);
        return page.getRows().stream().map(row -> new DeptUsageRank(
            String.valueOf(row.getDeptId()), row.getDeptName(), row.getUserCount(), row.getSessionCount(),
            row.getRequestCount(), row.getPromptTokens(), row.getCompletionTokens(), row.getTotalTokens(),
            row.getEstimatedCost() == null ? BigDecimal.ZERO : row.getEstimatedCost()
        )).toList();
    }

    @Override
    public List<UserUsageRank> topUserUsage(int limit) {
        PageQuery pq = new PageQuery();
        pq.setPageNum(1);
        pq.setPageSize(Math.clamp(limit, 1, 50));
        PageResult<MaUserUsageVo> page = queryUserPage(new MaUsageQueryBo(), pq);
        return page.getRows().stream().map(row -> new UserUsageRank(
            String.valueOf(row.getUserId()), row.getUserName(), row.getNickName(),
            String.valueOf(row.getDeptId()), row.getDeptName(),
            row.getSessionCount(), row.getRequestCount(), row.getPromptTokens(), row.getCompletionTokens(),
            row.getTotalTokens(), row.getEstimatedCost() == null ? BigDecimal.ZERO : row.getEstimatedCost()
        )).toList();
    }

    @Override
    public BigDecimal[] queryDashboardCosts(int days) {
        int range = Math.clamp(days, 1, 365);
        LocalDate start = LocalDate.now().minusDays(range - 1L);
        List<Map<String, Object>> allRows = usageLogMapper.selectMaps(new QueryWrapper<MaUsageLog>()
            .select("COALESCE(SUM(estimated_cost), 0) AS \"totalCost\""));
        List<Map<String, Object>> periodRows = usageLogMapper.selectMaps(new QueryWrapper<MaUsageLog>()
            .select("COALESCE(SUM(estimated_cost), 0) AS \"periodCost\"")
            .ge("usage_date", start));
        BigDecimal totalCost = allRows.isEmpty() ? BigDecimal.ZERO : toMoney(allRows.getFirst().get("totalCost"));
        BigDecimal periodCost = periodRows.isEmpty() ? BigDecimal.ZERO : toMoney(periodRows.getFirst().get("periodCost"));
        return new BigDecimal[]{totalCost, periodCost};
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int recalculateCost(MaUsageQueryBo query) {
        FilterContext filter = resolveFilter(query);
        if (filter.emptyMatch) {
            return 0;
        }
        Map<String, MaModel> modelMap = modelMapper.selectList(new LambdaQueryWrapper<MaModel>().eq(MaModel::getStatus, "0"))
            .stream().collect(Collectors.toMap(MaModel::getModelCode, Function.identity(), (a, b) -> a));
        if (modelMap.isEmpty()) {
            return 0;
        }
        QueryWrapper<MaUsageLog> qw = new QueryWrapper<>();
        applyFilter(qw, filter);
        List<MaUsageLog> logs = usageLogMapper.selectList(qw);
        int updated = 0;
        for (MaUsageLog item : logs) {
            MaModel model = modelMap.get(item.getModelCode());
            if (model == null) { continue; }
            BigDecimal inputPrice = safePrice(model.getInputPricePerMillion());
            BigDecimal outputPrice = safePrice(model.getOutputPricePerMillion());
            BigDecimal cachePrice = safePrice(model.getCacheReadPricePerMillion());
            BigDecimal cost = calculateCost(
                item.getPromptTokens() == null ? 0L : item.getPromptTokens(),
                item.getCompletionTokens() == null ? 0L : item.getCompletionTokens(),
                item.getCacheReadTokens() == null ? 0L : item.getCacheReadTokens(),
                inputPrice, outputPrice, cachePrice);
            item.setInputUnitPrice(inputPrice);
            item.setOutputUnitPrice(outputPrice);
            item.setCacheUnitPrice(cachePrice);
            item.setEstimatedCost(cost);
            if (StringUtils.isNotBlank(model.getModelName())) {
                item.setModelName(model.getModelName());
            }
            updated += usageLogMapper.updateById(item);
        }
        return updated;
    }

    @Override
    public byte[] exportCsv(String dimension, MaUsageQueryBo query) {
        String dim = StringUtils.blankToDefault(dimension, "dept").toLowerCase(Locale.ROOT);
        PageQuery pq = new PageQuery();
        pq.setPageNum(1);
        pq.setPageSize(2000);
        StringBuilder sb = new StringBuilder("\uFEFF");
        if ("user".equals(dim)) {
            sb.append("用户昵称,登录账号,所属部门,会话数,调用轮次,输入Token,输出Token,缓存读取Token,总Token,缓存命中率(%),估算成本(元),最近使用时间\n");
            for (MaUserUsageVo row : queryUserPage(query, pq).getRows()) {
                sb.append(csv(row.getNickName())).append(',').append(csv(row.getUserName())).append(',')
                    .append(csv(row.getDeptName())).append(',').append(row.getSessionCount()).append(',')
                    .append(row.getRequestCount()).append(',').append(row.getPromptTokens()).append(',')
                    .append(row.getCompletionTokens()).append(',').append(row.getCacheReadTokens()).append(',')
                    .append(row.getTotalTokens()).append(',').append(row.getCacheHitRate()).append(',')
                    .append(row.getEstimatedCost()).append(',').append(csv(row.getLastActiveTime())).append('\n');
            }
        } else if ("detail".equals(dim)) {
            sb.append("日期,时间,来源,用户昵称,登录账号,所属部门,会话标题,模型名称,输入Token,输出Token,缓存读取Token,总Token,步数,耗时(ms),估算成本(元),状态\n");
            for (MaUsageDetailVo row : queryDetailPage(query, pq).getRows()) {
                String sourceLabel = StringUtils.isBlank(row.getSourceCode())
                    ? StringUtils.blankToDefault(row.getUsageType(), "CHAT")
                    : StringUtils.blankToDefault(row.getUsageType(), "CHAT") + ":" + row.getSourceCode();
                sb.append(csv(row.getUsageDate())).append(',').append(csv(row.getCreateTime())).append(',')
                    .append(csv(sourceLabel)).append(',')
                    .append(csv(row.getNickName())).append(',').append(csv(row.getUserName())).append(',')
                    .append(csv(row.getDeptName())).append(',').append(csv(row.getSessionTitle())).append(',')
                    .append(csv(row.getModelName())).append(',').append(row.getPromptTokens()).append(',')
                    .append(row.getCompletionTokens()).append(',').append(row.getCacheReadTokens()).append(',')
                    .append(row.getTotalTokens()).append(',').append(row.getStepCount()).append(',')
                    .append(row.getCostMs()).append(',').append(row.getEstimatedCost()).append(',')
                    .append(csv(row.getStatus())).append('\n');
            }
        } else {
            sb.append("部门名称,活跃用户数,会话数,调用轮次,输入Token,输出Token,缓存读取Token,总Token,缓存命中率(%),估算成本(元)\n");
            for (MaDeptUsageVo row : queryDeptPage(query, pq).getRows()) {
                sb.append(csv(row.getDeptName())).append(',').append(row.getUserCount()).append(',')
                    .append(row.getSessionCount()).append(',').append(row.getRequestCount()).append(',')
                    .append(row.getPromptTokens()).append(',').append(row.getCompletionTokens()).append(',')
                    .append(row.getCacheReadTokens()).append(',').append(row.getTotalTokens()).append(',')
                    .append(row.getCacheHitRate()).append(',').append(row.getEstimatedCost()).append('\n');
            }
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static BigDecimal calculateCost(long promptTokens, long completionTokens, long cacheReadTokens,
                                           BigDecimal inputPrice, BigDecimal outputPrice, BigDecimal cachePrice) {
        long billablePrompt = Math.max(0L, promptTokens - cacheReadTokens);
        BigDecimal total = BigDecimal.valueOf(billablePrompt).multiply(safePrice(inputPrice))
            .add(BigDecimal.valueOf(Math.max(0L, cacheReadTokens)).multiply(safePrice(cachePrice)))
            .add(BigDecimal.valueOf(Math.max(0L, completionTokens)).multiply(safePrice(outputPrice)));
        if (total.signum() == 0) {
            return BigDecimal.ZERO;
        }
        return total.divide(ONE_MILLION, 6, RoundingMode.HALF_UP);
    }

    private static BigDecimal safePrice(BigDecimal price) {
        return price == null || price.signum() < 0 ? BigDecimal.ZERO : price;
    }

    private static BigDecimal toMoney(Object value) {
        if (value == null) { return BigDecimal.ZERO; }
        BigDecimal bd = Convert.toBigDecimal(value, BigDecimal.ZERO);
        return bd.signum() == 0 ? BigDecimal.ZERO : bd.setScale(6, RoundingMode.HALF_UP);
    }

    private static String resolveOrderExpr(String orderBy) {
        if ("estimatedCost".equalsIgnoreCase(orderBy)) {
            return "COALESCE(SUM(estimated_cost), 0)";
        }
        if ("requestCount".equalsIgnoreCase(orderBy)) {
            return CHAT_TURN_COUNT_EXPR;
        }
        return "COALESCE(SUM(total_tokens), 0)";
    }

    private static int safePageNum(PageQuery pq) {
        return pq != null && pq.getPageNum() != null && pq.getPageNum() > 0 ? pq.getPageNum() : 1;
    }

    private static int safePageSize(PageQuery pq) {
        return pq != null && pq.getPageSize() != null && pq.getPageSize() > 0 ? Math.min(pq.getPageSize(), 2000) : 20;
    }

    private static String csv(String raw) {
        String text = raw == null ? "" : raw;
        if (!text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0) {
            text = "'" + text;
        }
        return '"' + text.replace("\"", "\"\"") + '"';
    }

    private static String formatDateTime(Object raw) {
        if (raw == null) { return ""; }
        if (raw instanceof LocalDateTime dt) { return dt.format(DATE_TIME_FMT); }
        if (raw instanceof Timestamp ts) { return ts.toLocalDateTime().format(DATE_TIME_FMT); }
        return String.valueOf(raw);
    }

    private List<DailyUsagePoint> fillDateRange(Map<String, DailyUsagePoint> dailyMap, LocalDate begin, LocalDate end) {
        if (begin == null || end == null || begin.isAfter(end)) {
            return new ArrayList<>(dailyMap.values());
        }
        long days = end.toEpochDay() - begin.toEpochDay() + 1;
        if (days > 180) {
            return new ArrayList<>(dailyMap.values());
        }
        List<DailyUsagePoint> result = new ArrayList<>((int) days);
        for (LocalDate cur = begin; !cur.isAfter(end); cur = cur.plusDays(1)) {
            String key = cur.toString();
            result.add(dailyMap.getOrDefault(key, new DailyUsagePoint(key, 0, 0, 0, 0, BigDecimal.ZERO)));
        }
        return result;
    }

    private record FilterContext(LocalDate beginDate, LocalDate endDate, Long deptId, Set<Long> deptIds,
                                 boolean includeUnassignedDept, Long userId, Set<Long> userIds,
                                 String modelCode, String status, boolean emptyMatch) {}

    private FilterContext resolveFilter(MaUsageQueryBo raw) {
        MaUsageQueryBo q = raw == null ? new MaUsageQueryBo() : raw;
        LocalDate begin = parseDate(q.getBeginDate());
        LocalDate end = parseDate(q.getEndDate());
        Set<Long> matchedDeptIds = null;
        boolean includeUnassigned = false;
        if (StringUtils.isNotBlank(q.getDeptKeyword())) {
            String kw = q.getDeptKeyword().strip().toLowerCase(Locale.ROOT);
            matchedDeptIds = new HashSet<>();
            if (UNASSIGNED_DEPT_NAME.contains(kw)) { includeUnassigned = true; }
            DeptService deptService = deptServiceProvider.getIfAvailable();
            if (deptService != null) {
                try {
                    List<DeptDTO> depts = deptService.selectDeptsByList();
                    if (depts != null) {
                        for (DeptDTO dept : depts) {
                            if (dept.getDeptName() != null && dept.getDeptName().toLowerCase(Locale.ROOT).contains(kw)) {
                                matchedDeptIds.add(dept.getDeptId());
                            }
                        }
                    }
                } catch (Exception e) {
                    log.debug("按关键词查询部门列表失败: {}", e.getClass().getSimpleName());
                }
            }
            if (matchedDeptIds.isEmpty() && !includeUnassigned) {
                return new FilterContext(begin, end, q.getDeptId(), null, false, q.getUserId(), null, q.getModelCode(), q.getStatus(), true);
            }
        }
        Set<Long> matchedUserIds = null;
        if (StringUtils.isNotBlank(q.getUserKeyword())) {
            String kw = q.getUserKeyword().strip();
            matchedUserIds = findUserIdsByKeyword(kw);
            if (matchedUserIds.isEmpty()) {
                return new FilterContext(begin, end, q.getDeptId(), matchedDeptIds, includeUnassigned, q.getUserId(), null, q.getModelCode(), q.getStatus(), true);
            }
        }
        return new FilterContext(begin, end, q.getDeptId(), matchedDeptIds, includeUnassigned, q.getUserId(), matchedUserIds,
            StringUtils.isBlank(q.getModelCode()) ? null : q.getModelCode().strip(),
            StringUtils.isBlank(q.getStatus()) ? null : q.getStatus().strip(), false);
    }

    private void applyFilter(QueryWrapper<MaUsageLog> qw, FilterContext f) {
        if (f.beginDate != null) { qw.ge("usage_date", f.beginDate); }
        if (f.endDate != null) { qw.le("usage_date", f.endDate); }
        if (f.deptId != null) {
            if (f.deptId <= 0) { qw.isNull("dept_id"); }
            else { qw.eq("dept_id", f.deptId); }
        }
        if (f.deptIds != null) {
            qw.and(w -> {
                if (!f.deptIds.isEmpty()) {
                    w.in("dept_id", f.deptIds);
                    if (f.includeUnassignedDept) { w.or().isNull("dept_id"); }
                } else if (f.includeUnassignedDept) {
                    w.isNull("dept_id");
                }
            });
        }
        if (f.userId != null) { qw.eq("user_id", f.userId); }
        if (f.userIds != null && !f.userIds.isEmpty()) { qw.in("user_id", f.userIds); }
        if (f.modelCode != null) { qw.eq("model_code", f.modelCode); }
        if (f.status != null) { qw.eq("status", f.status); }
    }

    private LocalDate parseDate(String raw) {
        if (StringUtils.isBlank(raw)) { return null; }
        try {
            return LocalDate.parse(raw.strip().substring(0, Math.min(10, raw.strip().length())));
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private Set<Long> findUserIdsByKeyword(String keyword) {
        Set<Long> matched = new LinkedHashSet<>();
        if (keyword.matches("\\d+")) {
            try { matched.add(Long.parseLong(keyword)); } catch (NumberFormatException ignored) { }
        }
        List<Map<String, Object>> uidRows = usageLogMapper.selectMaps(new QueryWrapper<MaUsageLog>()
            .select("DISTINCT user_id AS \"userId\"").isNotNull("user_id"));
        Set<Long> allUids = uidRows.stream().map(r -> Convert.toLong(r.get("userId")))
            .filter(Objects::nonNull).collect(Collectors.toSet());
        if (allUids.isEmpty()) { return matched; }
        String lower = keyword.toLowerCase(Locale.ROOT);
        for (UserDTO user : loadUserMap(allUids).values()) {
            boolean hit = (user.getNickName() != null && user.getNickName().toLowerCase(Locale.ROOT).contains(lower))
                || (user.getUserName() != null && user.getUserName().toLowerCase(Locale.ROOT).contains(lower));
            if (hit) { matched.add(user.getUserId()); }
        }
        return matched;
    }

    private Map<Long, UserDTO> loadUserMap(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) { return Map.of(); }
        UserService userService = userServiceProvider.getIfAvailable();
        if (userService == null) { return Map.of(); }
        try {
            List<UserDTO> users = userService.selectListByIds(userIds);
            if (users == null) { return Map.of(); }
            return users.stream().filter(u -> u.getUserId() != null)
                .collect(Collectors.toMap(UserDTO::getUserId, Function.identity(), (a, b) -> a));
        } catch (Exception e) {
            log.debug("批量查询用户信息失败: {}", e.getClass().getSimpleName());
            return Map.of();
        }
    }

    private Map<Long, String> loadDeptNameMap(Collection<Long> deptIds) {
        if (deptIds == null || deptIds.isEmpty()) { return Map.of(); }
        DeptService deptService = deptServiceProvider.getIfAvailable();
        if (deptService == null) { return Map.of(); }
        try {
            Map<Long, String> names = deptService.selectDeptNamesByIds(deptIds);
            return names == null ? Map.of() : names;
        } catch (Exception e) {
            log.debug("批量查询部门名称失败: {}", e.getClass().getSimpleName());
            return Map.of();
        }
    }
}
