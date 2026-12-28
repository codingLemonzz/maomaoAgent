package org.dromara.multiagent.service.impl;

import cn.hutool.core.convert.Convert;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.vo.MaDashboardOverviewVo;
import org.dromara.multiagent.domain.vo.MaDashboardOverviewVo.*;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.IMaDashboardService;
import org.dromara.multiagent.service.IMaUsageStatsService;
import org.dromara.system.api.UserService;
import org.dromara.system.api.domain.UserDTO;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 基于真实会话、消息和轨迹汇总后台运营数据。 */
@Slf4j
@RequiredArgsConstructor
@Service
public class MaDashboardServiceImpl implements IMaDashboardService {

    // 消息和轨迹无独立逻辑删除字段，随所属会话一起过滤。
    private static final String ACTIVE_SESSIONS = "SELECT id FROM ma_session WHERE del_flag = '0'";

    private final MaSessionMapper sessionMapper;
    private final MaMessageMapper messageMapper;
    private final MaExecutionTraceMapper traceMapper;
    private final MaAgentMapper agentMapper;
    private final MaSkillMapper skillMapper;
    private final MaMcpServerMapper mcpMapper;
    private final MaModelMapper modelMapper;
    private final MaUserMemoryMapper memoryMapper;
    private final JsonMapper jsonMapper;
    private final ObjectProvider<UserService> userServiceProvider;

    @Autowired(required = false)
    private IMaUsageStatsService usageStatsService;

    @Override
    public MaDashboardOverviewVo overview(Integer days) {
        int range = Math.clamp(days == null ? 14 : days, 7, 30);
        LocalDate today = LocalDate.now();
        var start = today.minusDays(range - 1L).atStartOfDay();
        var tomorrow = today.plusDays(1).atStartOfDay();

        // 条件聚合和按日期分组在数据库中完成，避免加载消息正文。
        Map<String, Object> messages = messageMapper.selectMaps(new QueryWrapper<MaMessage>()
            .select("COUNT(*) AS \"totalMessages\"", "SUM(prompt_tokens) AS \"promptTokens\"",
                "SUM(completion_tokens) AS \"completionTokens\"", "SUM(cache_read_tokens) AS \"cacheReadTokens\"",
                "ROUND(AVG(CASE WHEN role = 'ASSISTANT' THEN cost_ms END), 0) AS \"avgCostMs\"")
            .inSql("session_id", ACTIVE_SESSIONS)).getFirst();
        long promptTokens = Convert.toLong(messages.get("promptTokens"), 0L);
        long completionTokens = Convert.toLong(messages.get("completionTokens"), 0L);
        long cacheReadTokens = Convert.toLong(messages.get("cacheReadTokens"), 0L);
        Map<String, Object> active = sessionMapper.selectMaps(new QueryWrapper<MaSession>()
            .select("COUNT(DISTINCT user_id) AS \"users\"")
            .ge("last_active_time", today.minusDays(6).atStartOfDay()).lt("last_active_time", tomorrow)).getFirst();
        BigDecimal[] costs = usageStatsService == null
            ? new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO}
            : usageStatsService.queryDashboardCosts(range);
        Summary summary = new Summary(sessionMapper.selectCount(null),
            sessionMapper.lambda().ge(MaSession::getCreateTime, today.atStartOfDay()).lt(MaSession::getCreateTime, tomorrow).count(),
            Convert.toLong(messages.get("totalMessages"), 0L),
            messageMapper.lambda().inSql(MaMessage::getSessionId, ACTIVE_SESSIONS)
                .ge(MaMessage::getCreateTime, today.atStartOfDay()).lt(MaMessage::getCreateTime, tomorrow).count(),
            Convert.toLong(active.get("users"), 0L), promptTokens, completionTokens, cacheReadTokens,
            promptTokens == 0 ? 0 : Math.round(cacheReadTokens * 1000.0 / promptTokens) / 10.0,
            Convert.toLong(messages.get("avgCostMs"), 0L), agentMapper.selectCount(null), skillMapper.selectCount(null),
            mcpMapper.selectCount(null), modelMapper.selectCount(null), memoryMapper.selectCount(null),
            costs[0], costs[1]);

        Map<String, Map<String, Object>> sessionDays = sessionMapper.selectMaps(new QueryWrapper<MaSession>()
            .select("DATE(create_time) AS \"date\"", "COUNT(*) AS \"sessions\"")
            .ge("create_time", start).lt("create_time", tomorrow).groupBy("DATE(create_time)"))
            .stream().collect(Collectors.toMap(row -> row.get("date").toString(), Function.identity()));
        Map<String, Map<String, Object>> messageDays = messageMapper.selectMaps(new QueryWrapper<MaMessage>()
            .select("DATE(create_time) AS \"date\"", "COUNT(*) AS \"messages\"",
                "SUM(prompt_tokens) AS \"promptTokens\"", "SUM(completion_tokens) AS \"completionTokens\"")
            .inSql("session_id", ACTIVE_SESSIONS).ge("create_time", start).lt("create_time", tomorrow)
            .groupBy("DATE(create_time)"))
            .stream().collect(Collectors.toMap(row -> row.get("date").toString(), Function.identity()));
        List<DailyTrend> dailyTrend = new ArrayList<>(range);
        for (int i = 0; i < range; i++) {
            String date = start.toLocalDate().plusDays(i).toString();
            Map<String, Object> session = sessionDays.getOrDefault(date, Map.of());
            Map<String, Object> message = messageDays.getOrDefault(date, Map.of());
            dailyTrend.add(new DailyTrend(date, Convert.toLong(session.get("sessions"), 0L),
                Convert.toLong(message.get("messages"), 0L), Convert.toLong(message.get("promptTokens"), 0L),
                Convert.toLong(message.get("completionTokens"), 0L)));
        }

        Map<String, ModelDistribution> models = new LinkedHashMap<>();
        // 元数据存在历史格式差异，仅读取模型轨迹的名称和统计字段，不读取输入输出内容。
        traceMapper.selectList(traceMapper.lambda()
            .select(MaExecutionTrace::getTargetName, MaExecutionTrace::getMetaJson)
            .eq(MaExecutionTrace::getSpanType, "MODEL").inSql(MaExecutionTrace::getSessionId, ACTIVE_SESSIONS), context -> {
            MaExecutionTrace trace = context.getResultObject();
            String name = StringUtils.blankToDefault(trace.getTargetName(), "未知模型")
                .replaceFirst("\\s*·\\s*Step\\s+\\d+\\s*$", "");
            long prompt = 0;
            long completion = 0;
            if (StringUtils.isNotBlank(trace.getMetaJson())) {
                try {
                    JsonNode meta = jsonMapper.readTree(trace.getMetaJson());
                    name = StringUtils.blankToDefault(meta.path("model").asString(""), name);
                    JsonNode usage = meta.hasNonNull("usage") ? meta.path("usage") : meta;
                    prompt = Math.max(0, usage.path("promptTokens").asLong(usage.path("prompt_tokens").asLong(0)));
                    completion = Math.max(0, usage.path("completionTokens").asLong(usage.path("completion_tokens").asLong(0)));
                } catch (JacksonException e) {
                    log.debug("忽略模型轨迹中无法解析的统计元数据");
                }
            }
            ModelDistribution old = models.getOrDefault(name, new ModelDistribution(name, 0, 0, 0, 0));
            models.put(name, new ModelDistribution(name, old.calls() + 1, old.promptTokens() + prompt,
                old.completionTokens() + completion, old.totalTokens() + prompt + completion));
        });
        if (models.isEmpty()) {
            for (MaModel model : modelMapper.lambda().select(MaModel::getModelName)
                .eq(MaModel::getStatus, "0").orderByAsc(MaModel::getId).list()) {
                String name = StringUtils.blankToDefault(model.getModelName(), "未知模型");
                models.putIfAbsent(name, new ModelDistribution(name, 0, 0, 0, 0));
            }
        }
        List<ModelDistribution> modelDistribution = models.values().stream()
            .sorted(Comparator.comparingLong(ModelDistribution::calls).reversed().thenComparing(ModelDistribution::modelName))
            .toList();

        List<ToolUsage> tools = traceMapper.selectMaps(new QueryWrapper<MaExecutionTrace>()
            .select("target_name AS \"name\"", "span_type AS \"spanType\"", "COUNT(*) AS \"calls\"",
                "ROUND(100.0 * SUM(CASE WHEN status = 'SUCCESS' THEN 1 ELSE 0 END) / COUNT(*), 1) AS \"successRate\"",
                "ROUND(AVG(duration_ms), 0) AS \"avgDurationMs\"")
            .inSql("session_id", ACTIVE_SESSIONS).notIn("span_type", "CONTEXT", "MODEL")
            .groupBy("target_name", "span_type").orderByDesc("COUNT(*)").orderByAsc("target_name", "span_type")
            .last("LIMIT 10"))
            .stream().map(row -> new ToolUsage(normalizeToolLabel(Convert.toStr(row.get("name"), "")),
                Convert.toStr(row.get("spanType"), ""), Convert.toLong(row.get("calls"), 0L),
                Convert.toDouble(row.get("successRate"), 0D), Convert.toLong(row.get("avgDurationMs"), 0L))).toList();
        DateTimeFormatter timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        List<MaSession> sessions = sessionMapper.lambda()
            .select(MaSession::getId, MaSession::getTitle, MaSession::getUserId,
                MaSession::getSandboxStatus, MaSession::getLastActiveTime)
            .orderByDesc(MaSession::getLastActiveTime, MaSession::getId).last("LIMIT 10").list();
        Set<Long> userIds = sessions.stream().map(MaSession::getUserId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, UserDTO> userMap = new LinkedHashMap<>();
        UserService userService = userServiceProvider.getIfAvailable();
        if (userService != null && !userIds.isEmpty()) {
            try {
                List<UserDTO> users = userService.selectListByIds(userIds);
                if (users != null) {
                    users.forEach(user -> userMap.put(user.getUserId(), user));
                }
            } catch (Exception e) {
                log.debug("批量查询最近会话用户信息失败: {}", e.getClass().getSimpleName());
            }
        }
        List<RecentSession> recentSessions = sessions.stream().map(session -> {
            UserDTO user = userMap.get(session.getUserId());
            return new RecentSession(session.getId().toString(), StringUtils.blankToDefault(session.getTitle(), ""),
                Convert.toStr(session.getUserId(), ""), user == null ? "" : StringUtils.blankToDefault(user.getNickName(), ""),
                user == null ? "" : StringUtils.blankToDefault(user.getUserName(), ""),
                StringUtils.blankToDefault(session.getSandboxStatus(), ""),
                session.getLastActiveTime() == null ? "" : session.getLastActiveTime().format(timeFormat));
        }).toList();
        List<DeptUsageRank> deptUsageTop = usageStatsService == null ? List.of() : usageStatsService.topDeptUsage(10);
        List<UserUsageRank> userUsageTop = usageStatsService == null ? List.of() : usageStatsService.topUserUsage(10);
        return new MaDashboardOverviewVo(summary, dailyTrend, modelDistribution, tools, recentSessions, deptUsageTop, userUsageTop);
    }

    /** 将多行脚本命令清洗为单行短标签，避免图表坐标轴换行重叠。 */
    private static String normalizeToolLabel(String raw) {
        if (raw == null || raw.isBlank()) { return ""; }
        String singleLine = raw.replaceAll("[\\r\\n\\t]+", " ").replaceAll(" {2,}", " ").strip();
        return singleLine.length() > 48 ? singleLine.substring(0, 48) + "…" : singleLine;
    }
}
