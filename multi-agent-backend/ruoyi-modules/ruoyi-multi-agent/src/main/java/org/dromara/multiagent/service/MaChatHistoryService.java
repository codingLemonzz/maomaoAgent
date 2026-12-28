package org.dromara.multiagent.service;

import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.multiagent.domain.MaExecutionTrace;
import org.dromara.multiagent.domain.MaMessage;
import org.dromara.multiagent.domain.MaSession;
import org.dromara.multiagent.domain.vo.HistoryPayload;
import org.dromara.multiagent.mapper.MaExecutionTraceMapper;
import org.dromara.multiagent.mapper.MaMessageMapper;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Pattern;

/** 按会话及员工双重隔离加载多轮历史，并附上脱敏后的工具来源。 */
@RequiredArgsConstructor
@Service
public class MaChatHistoryService {
    private static final Set<String> TOOL_SPAN_TYPES = Set.of("TOOL", "MCP", "SKILL", "SCRIPT", "SUBAGENT", "FILE");
    /** 内部记忆/计划类工具已由系统提示词或前端独立承载，无需重复注入历史工具摘要。 */
    private static final Set<String> IGNORED_TOOL_NAMES = Set.of(
        "memory_save", "memory_update", "memory_delete", "memory_list", "memory_search",
        "todo_write", "plan_step", "ask_user_question"
    );
    private static final Pattern PRESIGNED_QUERY = Pattern.compile(
        "(?i)\\?[^\\s\"'<>\\\\?#]*?(?:X-Amz-[^=&#]+|X-Goog-[^=&#]+|Signature|OSSAccessKeyId)=[^\\s\"'<>\\\\#)\\]}]*");
    private static final Pattern SECRET = Pattern.compile(
        "(?i)([\"']?(?:apiKey(?:Enc)?|authSecret(?:Enc)?)[\"']?\\s*[:=]\\s*)"
            + "(?:\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'|[^\\s,;&}\\]]+)");
    private static final Pattern BEARER = Pattern.compile("(?i)\\bBearer\\s+[^\\s\"'<>\\\\,;}\\]]+");

    private final MaMessageMapper messageMapper;
    private final MaExecutionTraceMapper traceMapper;

    /** 加载压缩边界之后最新的 120 条有效消息（SQL 下推过滤并倒序限流后再翻正），不包含本次尚未创建的轮次。 */
    public HistoryPayload loadHistory(MaSession session) {
        List<MaMessage> raw = new ArrayList<>(messageMapper.selectList(QueryBuilder.lambda(MaMessage.class)
            .select(MaMessage::getId, MaMessage::getRole, MaMessage::getContent, MaMessage::getStatus)
            .eq(MaMessage::getSessionId, session.getId()).eq(MaMessage::getUserId, session.getUserId())
            .gtIfPresent(MaMessage::getId, session.getCompactedUntilMessageId())
            .build()
            .and(w -> w
                .nested(u -> u.eq(MaMessage::getRole, "USER").isNotNull(MaMessage::getContent).ne(MaMessage::getContent, ""))
                .or(a -> a.eq(MaMessage::getRole, "ASSISTANT")
                    .and(s -> s.in(MaMessage::getStatus, List.of("DONE", "CANCELLED"))
                        .or(f -> f.eq(MaMessage::getStatus, "FAILED").isNotNull(MaMessage::getContent).ne(MaMessage::getContent, "")))))
            .orderByDesc(MaMessage::getId)
            .last("LIMIT 160")));
        Collections.reverse(raw);
        List<MaMessage> messages = raw.stream()
            .filter(message -> "USER".equals(message.getRole())
                ? message.getContent() != null && !message.getContent().isBlank()
                : "ASSISTANT".equals(message.getRole()) && ("DONE".equals(message.getStatus())
                    || "CANCELLED".equals(message.getStatus()) || "FAILED".equals(message.getStatus())
                    && message.getContent() != null && !message.getContent().isBlank()))
            .toList();
        if (messages.size() > 120) { messages = messages.subList(messages.size() - 120, messages.size()); }
        List<Long> assistantIds = messages.stream().filter(message -> "ASSISTANT".equals(message.getRole()))
            .map(MaMessage::getId).toList();
        Map<Long, StringBuilder> toolSummaries = new HashMap<>();
        if (!assistantIds.isEmpty()) {
            List<MaExecutionTrace> traces = traceMapper.selectList(QueryBuilder.lambda(MaExecutionTrace.class)
                .select(MaExecutionTrace::getMessageId, MaExecutionTrace::getSpanType, MaExecutionTrace::getTargetName,
                    MaExecutionTrace::getInputJson, MaExecutionTrace::getOutputSummary)
                .eq(MaExecutionTrace::getSessionId, session.getId()).eq(MaExecutionTrace::getUserId, session.getUserId())
                .in(MaExecutionTrace::getMessageId, assistantIds).orderByAsc(MaExecutionTrace::getId).build());
            for (MaExecutionTrace trace : traces) {
                if (!TOOL_SPAN_TYPES.contains(trace.getSpanType())) { continue; }
                String rawTarget = trace.getTargetName() == null ? "" : trace.getTargetName().strip().toLowerCase(Locale.ROOT);
                if (IGNORED_TOOL_NAMES.contains(rawTarget)) { continue; }
                StringBuilder summary = toolSummaries.computeIfAbsent(trace.getMessageId(), ignored -> new StringBuilder());
                if (summary.length() >= 1500) { continue; }
                String target = redactToolText(trace.getTargetName());
                String input = redactToolText(trace.getInputJson());
                String output = redactToolText(trace.getOutputSummary());
                String line = (summary.isEmpty() ? "" : "\n") + "- "
                    + (target.isBlank() ? trace.getSpanType() : target.substring(0, Math.min(128, target.length())))
                    + (input.isBlank() ? "" : ": " + input.substring(0, Math.min(500, input.length())))
                    + (output.isBlank() ? "" : " -> " + output.substring(0, Math.min(180, output.length())));
                summary.append(line, 0, Math.min(line.length(), 1500 - summary.length()));
            }
        }
        List<Map<String, Object>> history = new ArrayList<>();
        for (MaMessage message : messages) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("messageId", message.getId().toString());
            item.put("role", message.getRole().toLowerCase(Locale.ROOT));
            item.put("content", message.getContent() == null ? "" : message.getContent());
            StringBuilder summary = toolSummaries.get(message.getId());
            if (summary != null && !summary.isEmpty()) { item.put("toolSummary", summary.toString()); }
            history.add(item);
        }
        return new HistoryPayload(session.getCompactedSummary(), history);
    }

    /** 在截断前完整脱敏，避免长凭证被截断后泄露前缀。 */
    private String redactToolText(String text) {
        if (text == null) { return ""; }
        String sanitized = PRESIGNED_QUERY.matcher(text).replaceAll("?<redacted>");
        sanitized = BEARER.matcher(sanitized).replaceAll("Bearer <redacted>");
        return SECRET.matcher(sanitized).replaceAll("$1\"<redacted>\"");
    }
}
