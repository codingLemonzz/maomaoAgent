import type { WorkspaceMessage } from './types';

export function messageStepCount(message: WorkspaceMessage): number {
  if (Number.isFinite(message.stepCount) && message.stepCount! > 0) return message.stepCount!;
  const models = message.traces.filter(trace => trace.kind === 'MODEL');
  return Math.max(
    1,
    models.length,
    ...models.map(trace => {
      const step = Number(trace.meta?.stepIndex ?? trace.meta?.step);
      return Number.isFinite(step) && step > 0 ? Math.floor(step) : 0;
    })
  );
}

export function deriveWorkspaceStats(messages: WorkspaceMessage[]) {
  const assistants = messages.filter(message => message.role.toUpperCase() === 'ASSISTANT');
  let steps = 0,
    llmMs = 0,
    toolMs = 0,
    totalMs = 0,
    input = 0,
    output = 0,
    cached = 0,
    ttftSum = 0,
    ttftCount = 0,
    decodeMs = 0,
    decodeTokens = 0,
    sawCacheReportedTrue = false,
    sawCacheReportedFalse = false;
  const finite = (value: unknown) => typeof value === 'number' && Number.isFinite(value) && value >= 0;
  for (const message of assistants) {
    const models = message.traces.filter(trace => trace.kind === 'MODEL');
    steps += messageStepCount(message);
    input += finite(message.promptTokens)
      ? message.promptTokens!
      : models.reduce(
          (sum, trace) => sum + (finite(trace.meta?.promptTokens) ? Number(trace.meta!.promptTokens) : 0),
          0
        );
    output += finite(message.completionTokens)
      ? message.completionTokens!
      : models.reduce(
          (sum, trace) => sum + (finite(trace.meta?.completionTokens) ? Number(trace.meta!.completionTokens) : 0),
          0
        );
    cached += finite(message.cacheReadTokens)
      ? message.cacheReadTokens!
      : models.reduce(
          (sum, trace) => sum + (finite(trace.meta?.cacheReadTokens) ? Number(trace.meta!.cacheReadTokens) : 0),
          0
        );
    for (const trace of models) {
      if (trace.meta?.cacheReadReported === true) sawCacheReportedTrue = true;
      else if (trace.meta?.cacheReadReported === false) sawCacheReportedFalse = true;
    }
    totalMs += finite(message.costMs) ? message.costMs! : 0;
    const modelMs = models.reduce((sum, trace) => sum + (finite(trace.durationMs) ? trace.durationMs! : 0), 0);
    llmMs += finite(message.llmMs) ? message.llmMs! : modelMs;
    const toolTraces = message.traces.filter(trace =>
      ['TOOL', 'MCP', 'FILE', 'SCRIPT', 'SUBAGENT'].includes(trace.kind)
    );
    const toolIds = new Set(toolTraces.flatMap(trace => (trace.spanId ? [trace.spanId] : [])));
    toolMs += finite(message.toolMs)
      ? message.toolMs!
      : toolTraces
          .filter(trace => !trace.parentSpanId || !toolIds.has(trace.parentSpanId))
          .reduce((sum, trace) => sum + (finite(trace.durationMs) ? trace.durationMs! : 0), 0);
    if (models.some(trace => finite(trace.meta?.ttftMs))) {
      for (const trace of models) {
        const ttft = trace.meta?.ttftMs,
          tokens = trace.meta?.completionTokens;
        if (finite(ttft)) {
          ttftSum += Number(ttft);
          ttftCount++;
        }
        if (finite(trace.durationMs) && finite(ttft) && finite(tokens)) {
          decodeMs += finite(trace.meta?.decodeMs)
            ? Number(trace.meta!.decodeMs)
            : Math.max(0, trace.durationMs! - Number(ttft));
          decodeTokens += Number(tokens);
        }
      }
    } else if (finite(message.ttftMs)) {
      ttftSum += message.ttftMs!;
      ttftCount += messageStepCount(message);
      if (finite(message.llmMs) && finite(message.completionTokens)) {
        decodeMs += Math.max(0, message.llmMs! - message.ttftMs!);
        decodeTokens += message.completionTokens!;
      }
    }
  }
  const latest = assistants.at(-1),
    context =
      latest?.traces.findLast(
        trace =>
          trace.kind === 'CONTEXT' &&
          (finite(trace.meta?.systemTokens) ||
            finite(trace.meta?.toolsTokens) ||
            finite(trace.meta?.messageTokens) ||
            finite(trace.meta?.totalTokens) ||
            finite(trace.meta?.usedTokens))
      )?.meta ||
      latest?.traces.findLast(trace => trace.kind === 'CONTEXT')?.meta ||
      {};
  const window =
    finite(latest?.contextWindow) && latest!.contextWindow! > 0
      ? latest!.contextWindow
      : finite(context.contextWindow) && Number(context.contextWindow) > 0
        ? Number(context.contextWindow)
        : undefined;
  const system = finite(context.systemTokens) ? Number(context.systemTokens) : undefined,
    tools = finite(context.toolsTokens) ? Number(context.toolsTokens) : undefined,
    conversation = finite(context.messageTokens) ? Number(context.messageTokens) : undefined;
  const used = finite(context.totalTokens)
    ? Number(context.totalTokens)
    : finite(context.usedTokens)
      ? Number(context.usedTokens)
      : system != null && tools != null && conversation != null
        ? system + tools + conversation
        : ((latest?.traces.findLast(trace => trace.kind === 'MODEL' && finite(trace.meta?.promptTokens))?.meta
            ?.promptTokens as number | undefined) ??
          (latest && messageStepCount(latest) <= 1 ? latest.promptTokens : undefined));
  const cacheReported = cached > 0 || sawCacheReportedTrue ? true : sawCacheReportedFalse ? false : undefined;
  return {
    turns: messages.filter(message => message.role.toUpperCase() === 'USER').length,
    steps,
    llmMs,
    toolMs,
    totalMs,
    input,
    output,
    cached,
    cacheReported,
    tokens: input + output,
    cachePercent: input ? Math.min(100, (cached / input) * 100) : undefined,
    averageTtft: ttftCount ? ttftSum / ttftCount : undefined,
    speed: decodeMs > 0 ? decodeTokens / (decodeMs / 1000) : undefined,
    context: {
      window,
      used,
      percent: window && used != null ? Math.min(100, Math.max(0, (used / window) * 100)) : undefined,
      system,
      tools,
      conversation
    }
  };
}
export function compactTokens(value: number) {
  return value >= 1000000
    ? `${(value / 1000000).toFixed(1)}M`
    : value >= 1000
      ? `${(value / 1000).toFixed(1)}K`
      : String(Math.round(value));
}
