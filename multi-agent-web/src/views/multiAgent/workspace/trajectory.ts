import type { ExecutionTrace, SseEvent } from '@/api/multiAgent/types';
import type { TimelineProjection, TrajectoryRecord, WorkspaceMessage, WorkspaceTrace } from './types';

export function parseTraceJson(value?: string): Record<string, any> {
  try {
    const result = JSON.parse(value || '{}');
    return result && typeof result === 'object' && !Array.isArray(result) ? result : {};
  } catch {
    return {};
  }
}
export function traceText(value: unknown): string {
  if (value == null) return '';
  return typeof value === 'string' ? value : JSON.stringify(value, null, 2);
}

/** 实时与历史上下文记录使用相同摘要，压缩正文仅保留短预览。 */
function normalizeContextTrace(
  trace: WorkspaceTrace,
  summary = trace.summary || traceText(trace.meta?.summary)
): WorkspaceTrace {
  const meta = trace.meta || {};
  if (trace.kind === 'COMPACTION') {
    const nested = meta.meta;
    trace.meta = { ...meta, ...(nested && typeof nested === 'object' && !Array.isArray(nested) ? nested : {}) };
    delete trace.meta.meta;
    for (const field of ['summary', 'compactedSummary', 'summaryPreview', 'outputSummary', 'output', 'textPreview']) {
      const value = trace.meta[field];
      if (typeof value === 'string') {
        const preview = value.replace(/\s+/g, ' ').trim();
        trace.meta[field] = preview.length > 240 ? preview.slice(0, 240) + '…' : preview;
      }
    }
    const { compactedMessages, originalTokens, compactedTokens } = trace.meta;
    const details = [];
    if (typeof compactedMessages === 'number' && Number.isFinite(compactedMessages) && compactedMessages >= 0)
      details.push(`${compactedMessages} 条消息`);
    if (
      typeof originalTokens === 'number' &&
      Number.isFinite(originalTokens) &&
      originalTokens >= 0 &&
      typeof compactedTokens === 'number' &&
      Number.isFinite(compactedTokens) &&
      compactedTokens >= 0
    )
      details.push(`约 ${originalTokens} → ${compactedTokens} tokens`);
    trace.title = '上下文自动压缩';
    trace.status ||= 'SUCCESS';
    trace.summary = `已自动压缩早期上下文${details.length ? `（${details.join('：')}）` : ''}`;
    trace.output = trace.summary;
  } else if (trace.kind === 'CONTEXT') {
    const details = [];
    if (typeof meta.historyCount === 'number' && Number.isFinite(meta.historyCount) && meta.historyCount >= 0)
      details.push(`历史消息 ${meta.historyCount} 条`);
    if (typeof meta.hasCompactedSummary === 'boolean')
      details.push(meta.hasCompactedSummary ? '已注入压缩摘要' : '未注入压缩摘要');
    if (details.length) {
      const base = summary?.replace(/\s+/g, ' ').trim();
      trace.summary = [
        base && !/^(recorded|ok|done|success|completed)$/i.test(base) && !/^[{["]/.test(base)
          ? base.length > 30
            ? base.slice(0, 30) + '…'
            : base
          : '已注入会话上下文',
        ...details
      ].join(' · ');
    }
  }
  return trace;
}

export function historyTrace(trace: ExecutionTrace): WorkspaceTrace {
  const input = parseTraceJson(trace.inputJson),
    output = parseTraceJson(trace.outputSummary),
    meta = { ...input, ...output, ...parseTraceJson(trace.metaJson) };
  const resolvedKind =
    trace.spanType === 'QUESTION' || (trace.spanType === 'TOOL' && trace.targetName === 'ask_user_question')
      ? 'QUESTION'
      : trace.spanType === 'TOOL' && trace.targetName === 'todo_write' && Array.isArray(meta.todos)
        ? 'TODO'
        : trace.spanType || 'TRACE';
  return normalizeContextTrace({
    key: `${resolvedKind}:${trace.spanId || trace.id}`,
    spanId: trace.spanId,
    parentSpanId: trace.parentSpanId,
    kind: resolvedKind,
    title: resolvedKind === 'QUESTION' ? '用户确认' : resolvedKind === 'TODO' ? '任务清单' : trace.targetName || '执行步骤',
    status: trace.status,
    startedAtMs: trace.startedAtMs ?? meta.startedAtMs ?? meta.startedAt ?? meta.timestampMs,
    durationMs: trace.durationMs,
    meta,
    agentType: meta.agentType || meta.type,
    protocol: meta.protocol,
    input: traceText(
      input.input ?? input.prompt ?? input.task ?? (Object.keys(input).length ? input : trace.inputJson)
    ),
    command: meta.command,
    output: traceText(output.output ?? output.chunk ?? trace.outputSummary),
    summary: output.summary || (trace.spanType === 'SCRIPT' ? undefined : trace.outputSummary),
    exitCode: meta.exitCode
  });
}

/** 同一个 span 的开始/结束合并，脚本 chunk 累积；历史和实时共享这份持久化投影。 */
export function applyExecutionEvent(message: WorkspaceMessage, event: SseEvent, now = Date.now()): boolean {
  const kinds: Record<string, string> = {
    'context.injected': 'CONTEXT',
    'context.compacted': 'COMPACTION',
    'model.step.started': 'MODEL',
    'model.step.completed': 'MODEL',
    'tool.started': 'TOOL',
    'tool.completed': 'TOOL',
    'plan.step': 'PLAN',
    'todo.updated': 'TODO',
    'memory.updated': 'MEMORY',
    'user.question': 'QUESTION',
    'session.steered': 'STEER',
    'skill.loaded': 'SKILL',
    'script.started': 'SCRIPT',
    'script.output': 'SCRIPT',
    'subagent.started': 'SUBAGENT',
    'subagent.finished': 'SUBAGENT'
  };
  let kind = kinds[event.event];
  if (!kind) return false;
  const data = event.data as Record<string, any>;
  if (kind === 'TOOL' && data.toolName === 'ask_user_question') kind = 'QUESTION';
  const specificTitle = [data.title, data.command]
    .find(
      value =>
        typeof value === 'string' &&
        value.trim() &&
        !['mcp_call', 'mcp_poll_until', 'script_exec', 'subagent_delegate', 'file_presign', 'mcp_fetch_file'].includes(value.trim().toLowerCase())
    )
    ?.trim();
  const spanId =
    data.spanId ||
    data.callId ||
    (kind === 'MODEL' && (data.stepIndex ?? data.step) != null ? `model-${data.stepIndex ?? data.step}` : undefined);
  let index = message.traces.findIndex(trace => spanId && trace.spanId === spanId);
  if (index >= 0) {
    const previous = message.traces[index];
    // 脚本、Skill、计划、子 Agent 与通用工具事件共享 span，保留专用披露行。
    if (['TOOL', 'MCP', 'FILE'].includes(previous.kind) && !['TOOL', 'MCP', 'FILE'].includes(kind)) {
      previous.kind = kind;
      previous.title = data.command || data.agentCode || data.skillKey || data.title || previous.title;
    }
    kind = previous.kind;
  } else if (kind === 'TOOL') {
    const tool = data.toolName || '';
    if (tool === 'mcp_call' || /^mcp[.:]/.test(tool)) kind = 'MCP';
    else if (/^file[_.]/.test(tool) || tool === 'mcp_fetch_file') kind = 'FILE';
  }
  if (index < 0 && !spanId && /completed|finished|output$/.test(event.event))
    index = message.traces.findLastIndex(trace => trace.kind === kind && trace.status === 'RUNNING');
  if (event.event === 'plan.step')
    message.traces
      .filter(trace => trace.kind === 'PLAN' && trace.status === 'RUNNING' && (!spanId || trace.spanId !== spanId))
      .forEach(trace => {
        trace.status = 'SUCCESS';
      });
  if (index < 0) {
    const parent =
      data.parentSpanId ||
      (!['MODEL', 'CONTEXT', 'COMPACTION'].includes(kind)
        ? message.traces.findLast(trace => trace.kind === 'MODEL')?.spanId
        : undefined);
    message.traces.push({
      key: `${kind}:${spanId || message.traces.length}`,
      spanId,
      parentSpanId: parent,
      kind,
      title:
        (['TOOL', 'MCP', 'FILE'].includes(kind)
          ? specificTitle || data.agentCode || data.skillKey || data.toolName || data.name
          : data.toolName || data.name || data.command || data.agentCode || data.skillKey || data.title) ||
        data.model ||
        (kind === 'MODEL'
          ? `模型步 ${data.stepIndex || data.step || message.traces.filter(trace => trace.kind === 'MODEL').length + 1}`
          : kind === 'CONTEXT'
            ? '上下文注入'
            : kind),
      startedAtMs: data.startedAtMs ?? data.startedAt ?? data.timestampMs ?? now,
      status: 'RUNNING',
      meta: {}
    });
    index = message.traces.length - 1;
  }
  const trace = message.traces[index];
  if (kind === 'QUESTION') trace.title = '用户确认';
  if (event.event === 'plan.step' && trace.kind === 'PLAN' && typeof data.title === 'string' && data.title.trim()) {
    trace.title = data.title.trim();
  }
  if (
    specificTitle &&
    ['mcp_call', 'mcp_poll_until', 'script_exec', 'subagent_delegate', 'file_presign', 'mcp_fetch_file'].includes(trace.title.trim().toLowerCase())
  )
    trace.title = specificTitle;
  trace.meta = { ...trace.meta, ...data, ...data.meta };
  trace.agentType = data.agentType || data.type || trace.agentType;
  trace.protocol = data.protocol || trace.protocol;
  trace.command = data.command || trace.command;
  trace.input =
    data.input != null
      ? traceText(data.input)
      : traceText(data.arguments ?? data.inputSummary ?? data.prompt ?? data.task) || trace.input;
  if (event.event === 'script.output')
    trace.output = ((trace.output || '') + (data.stream === 'stderr' ? '[stderr] ' : '') + (data.chunk || '')).slice(
      -200000
    );
  else if (data.output != null || data.result != null || data.outputSummary != null || data.textPreview != null) {
    const output = traceText(data.output ?? data.result ?? data.outputSummary ?? data.textPreview);
    // 流式 stdout 比网关的截断摘要完整，结束事件不能覆盖已经收到的终端日志。
    if (kind !== 'SCRIPT' || !trace.output) trace.output = output;
    if (data.outputSummary) trace.summary = data.outputSummary;
  }
  if (data.summary) trace.summary = data.summary;
  if (data.exitCode != null) trace.exitCode = data.exitCode;
  if ((data.startedAtMs ?? data.startedAt) != null) trace.startedAtMs = data.startedAtMs ?? data.startedAt;
  if (data.durationMs != null) trace.durationMs = data.durationMs;
  if (
    /completed|finished$/.test(event.event) ||
    [
      'context.injected',
      'context.compacted',
      'skill.loaded',
      'todo.updated',
      'memory.updated',
      'session.steered'
    ].includes(event.event)
  ) {
    trace.status =
      event.event === 'context.compacted' ? 'SUCCESS' : data.status || (data.exitCode ? 'FAILED' : 'SUCCESS');
    trace.durationMs ??= Math.max(0, now - (trace.startedAtMs || now));
  }
  if (event.event === 'plan.step' && (data.status || data.completedAt != null)) trace.status = data.status || 'SUCCESS';
  if (kind === 'MODEL') message.stepCount = message.traces.filter(item => item.kind === 'MODEL').length;
  normalizeContextTrace(
    trace,
    traceText(data.summary ?? data.outputSummary ?? trace.meta?.summary ?? trace.meta?.outputSummary)
  );
  return true;
}

/** 每轮由用户输入、上下文、模型步骤与工具 span 组成；缺少旧版细粒度记录时保留助手回退节点。 */
export function projectTrajectory(messages: WorkspaceMessage[], now?: number): TrajectoryRecord[] {
  const records: TrajectoryRecord[] = [];
  let turn = 0;
  for (const message of messages) {
    if (message.role.toUpperCase() === 'USER') {
      turn++;
      records.push({
        id: `user:${message.id}`,
        turn,
        lane: 0,
        kind: 'user',
        depth: 0,
        title: message.content || '用户输入',
        messageId: String(message.id),
        input: message.content,
        startedAtMs: message.startedAtMs ?? (Date.parse((message.createTime || '').replace(' ', 'T')) || undefined),
        durationMs: 0
      });
      continue;
    }
    if (message.role.toUpperCase() !== 'ASSISTANT') continue;
    turn ||= 1;
    const modelTraces = message.traces.filter(trace => trace.kind === 'MODEL');
    const base = `${message.traceId || message.id}`;
    if (!modelTraces.length)
      records.push({
        id: `model:${base}`,
        turn,
        lane: 1,
        kind: 'model',
        depth: 0,
        title: '助手',
        messageId: String(message.id),
        input: undefined,
        output: message.content,
        thinking: message.thinking,
        status: message.status,
        startedAtMs: message.startedAtMs ?? (Date.parse((message.createTime || '').replace(' ', 'T')) || undefined),
        durationMs: message.llmMs,
        promptTokens: message.promptTokens,
        completionTokens: message.completionTokens,
        ttftMs: message.ttftMs,
        meta: { ...message, traces: undefined }
      });
    const spanIds = new Map(
      message.traces.filter(trace => trace.spanId).map(trace => [trace.spanId, `trace:${base}:${trace.key}`])
    );
    let latestModel: string | undefined;
    for (const trace of message.traces) {
      const model = trace.kind === 'MODEL',
        tool = ['TOOL', 'MCP', 'SCRIPT', 'SUBAGENT', 'FILE'].includes(trace.kind);
      const parent = trace.parentSpanId
        ? spanIds.get(trace.parentSpanId)
        : tool
          ? latestModel || (!modelTraces.length ? `model:${base}` : undefined)
          : undefined;
      if (model) latestModel = `trace:${base}:${trace.key}`;
      const meta = trace.meta || {};
      records.push({
        id: `trace:${base}:${trace.key}`,
        turn,
        lane: model ? 1 : tool ? 2 : 0,
        kind: model ? 'model' : tool ? 'tool' : 'context',
        depth: parent ? 1 : 0,
        parentId: parent,
        title: trace.title,
        traceKey: trace.key,
        messageId: String(message.id),
        startedAtMs: trace.startedAtMs,
        durationMs:
          trace.durationMs ??
          (trace.status === 'RUNNING' && now != null && trace.startedAtMs != null
            ? Math.max(0, now - trace.startedAtMs)
            : undefined),
        status: trace.status,
        input: trace.input ?? meta.input,
        output:
          (['CONTEXT', 'COMPACTION'].includes(trace.kind)
            ? trace.summary || trace.output
            : trace.output || trace.summary) ||
          (model && trace === modelTraces.at(-1) ? message.content : meta.output),
        thinking: model
          ? traceText(meta.thinking) ||
            (trace === modelTraces.at(-1) ? message.thinking : undefined) ||
            traceText(meta.thinkingPreview)
          : undefined,
        meta: { ...meta, spanType: trace.kind, agentType: trace.agentType, protocol: trace.protocol },
        promptTokens: Number.isFinite(meta.promptTokens) ? Number(meta.promptTokens) : undefined,
        completionTokens: Number.isFinite(meta.completionTokens) ? Number(meta.completionTokens) : undefined,
        ttftMs: Number.isFinite(meta.ttftMs) ? Number(meta.ttftMs) : undefined
      });
    }
  }
  const byId = new Map(records.map(record => [record.id, record]));
  for (const record of records) {
    let parent = record.parentId,
      depth = 0;
    const seen = new Set([record.id]);
    while (parent && !seen.has(parent)) {
      seen.add(parent);
      const ancestor = byId.get(parent);
      if (ancestor?.kind === 'model' || ancestor?.kind === 'tool') depth++;
      parent = ancestor?.parentId;
    }
    record.depth = depth;
  }
  return records;
}

export function projectTimeline(records: TrajectoryRecord[], duration: boolean): TimelineProjection {
  if (!duration)
    return {
      start: 0,
      end: Math.max(1, records.length),
      spans: records.map((record, index) => ({
        record,
        start: index,
        end: index + 1,
        measured: record.startedAtMs != null && record.durationMs != null
      }))
    };
  const hasRelative = records.some(record => record.startedAtMs != null && record.startedAtMs < 100000000000);
  let cursor = hasRelative
    ? 0
    : Math.min(...records.flatMap(record => (record.startedAtMs != null ? [record.startedAtMs] : [])));
  if (!Number.isFinite(cursor)) cursor = 0;
  const spans = records.map(record => {
    const compatible = record.startedAtMs != null && (!hasRelative || record.startedAtMs < 100000000000);
    const start = compatible ? record.startedAtMs! : cursor,
      end = start + Math.max(1, record.durationMs || 0);
    cursor = Math.max(cursor, end);
    return { record, start, end, measured: compatible && record.durationMs != null };
  });
  // DSH duration 投影压缩无活动间隔，保留模型/工具真实重叠关系。
  let removed = 0,
    covered: number | undefined;
  for (const span of spans.toSorted((a, b) => a.start - b.start || a.end - b.end)) {
    const start = span.start,
      end = span.end;
    if (covered != null && start > covered) removed += start - covered;
    span.start -= removed;
    span.end -= removed;
    covered = Math.max(covered ?? end, end);
  }
  const start = spans.length ? Math.min(...spans.map(span => span.start)) : 0;
  return { start, end: spans.length ? Math.max(start + 1, ...spans.map(span => span.end)) : 1, spans };
}
export function trajectoryMatches(record: TrajectoryRecord, query: string) {
  return (
    !query.trim() ||
    [record.kind, record.title, record.input, record.output, record.thinking, record.meta]
      .map(traceText)
      .join(' ')
      .toLowerCase()
      .includes(query.trim().toLowerCase())
  );
}

/** 台账只显示业务摘要；完整协议元数据保留在详情，避免重复问题和 span JSON 淹没内容。 */
export function trajectorySummary(record: TrajectoryRecord): string {
  const meta = record.meta || {};
  const title = record.title.replace(/\s+/g, ' ').trim();
  const statusWord = /^(recorded|ok|done|success|completed)$/i;
  if (
    record.kind === 'context' &&
    (meta.spanType === 'COMPACTION' || meta.historyCount != null || typeof meta.hasCompactedSummary === 'boolean') &&
    typeof record.output === 'string' &&
    record.output.trim()
  )
    return record.output.replace(/\s+/g, ' ').trim().slice(0, 240);
  if (record.kind === 'context' && title && !/^(context|上下文)$/i.test(title) && !statusWord.test(title)) {
    return title.slice(0, 240);
  }
  if (record.kind === 'tool') {
    for (let value of [record.output, meta.outputSummary, record.input]) {
      if (typeof value === 'string') {
        const raw = value;
        try {
          value = JSON.parse(raw);
        } catch {
          if (/^\s*\{\s*"exitCode"\s*:|"(?:stderr|stdout|error)"\s*:/.test(raw)) {
            const fragments = new Map(
              [...raw.matchAll(/"(stderr|error|stdout)"\s*:\s*"((?:\\[\s\S]|[^"\\])*)/g)].map(match => [
                match[1],
                match[2]
              ])
            );
            for (const field of ['stderr', 'error', 'stdout']) {
              const text = fragments
                .get(field)
                ?.replace(
                  /\\(["\\nrt])/g,
                  (_, escaped: string) => ({ n: '\n', r: '\r', t: '\t', '"': '"', '\\': '\\' })[escaped]
                );
              const line = text
                ?.split(/\r?\n/)
                .map(part => part.trim())
                .find(Boolean);
              if (line && !statusWord.test(line)) return line.slice(0, 240);
            }
            const exitCode = raw.match(/"exitCode"\s*:\s*(-?\d+)/)?.[1];
            if (exitCode != null) return '退出码 ' + exitCode;
          }
          continue;
        }
      }
      if (!value || typeof value !== 'object') continue;
      const result = value as Record<string, unknown>;
      for (let detail of [result.stderr, result.error, result.stdout]) {
        if (detail && typeof detail === 'object') detail = (detail as Record<string, unknown>).message;
        if (typeof detail !== 'string') continue;
        const line = detail
          .split(/\r?\n/)
          .map(part => part.trim())
          .find(Boolean);
        if (line && !statusWord.test(line)) return line.slice(0, 240);
      }
      if (result.exitCode != null && Number.isFinite(Number(result.exitCode))) return '退出码 ' + result.exitCode;
    }
  }
  const candidates =
    record.kind === 'context'
      ? [meta.summary, record.output, record.input]
      : record.kind === 'model'
        ? [
            meta.textPreview,
            record.output,
            [
              meta.toolCallCount != null ? meta.toolCallCount + ' 个工具调用' : '',
              record.completionTokens != null ? record.completionTokens + ' tok' : ''
            ]
              .filter(Boolean)
              .join(' · ')
          ]
        : record.kind === 'tool'
          ? [meta.command, record.input, meta.summary, meta.outputSummary, record.output]
          : [record.input, record.output];
  for (let value of candidates) {
    if (typeof value === 'string' && /^[{["]/.test(value.trim())) {
      try {
        value = JSON.parse(value);
      } catch {
        if (/"(spanId|timestampMs|parentSpanId|exitCode|stderr|stdout|error)"\s*:/.test(String(value))) continue;
      }
    }
    if (value && typeof value === 'object') {
      const source = value as Record<string, unknown>;
      value =
        source.summary ||
        source.textPreview ||
        source.command ||
        source.path ||
        source.prompt ||
        source.task ||
        source.fileName ||
        (Array.isArray(source.argv) ? source.argv.join(' ') : '') ||
        source.toolName;
    }
    if (typeof value !== 'string') continue;
    const summary = value.replace(/\s+/g, ' ').trim();
    if (summary && summary !== title && !statusWord.test(summary)) return summary.slice(0, 240);
  }
  if (record.kind === 'context') {
    const parts = [
      meta.skillCount != null ? meta.skillCount + ' 个技能' : '',
      meta.mcpCount != null ? meta.mcpCount + ' 个 MCP 服务' : '',
      Array.isArray(meta.inputFiles) ? meta.inputFiles.length + ' 个附件' : ''
    ].filter(Boolean);
    return parts.length ? '已注入系统指令、' + parts.join('、') : '已注入会话上下文';
  }
  return '';
}
