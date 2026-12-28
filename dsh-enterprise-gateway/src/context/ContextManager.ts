export type ContextContentPart =
  | { type: 'text'; text: string }
  | { type: 'image_url'; image_url: { url: string } };
export interface ContextMessage {
  role: 'system' | 'user' | 'assistant' | 'tool';
  content: string | ContextContentPart[] | null;
  tool_calls?: { id: string; type: 'function'; function: { name: string; arguments: string } }[];
  tool_call_id?: string;
}
export interface PruneOptions { thresholdChars?: number; headChars?: number; tailChars?: number }
export interface ContextMetrics {
  usedTokens: number;
  contextWindow: number;
  systemTokens: number;
  toolsTokens: number;
  messageTokens: number;
  percent: number;
}

export const IMAGE_OFFLOAD_PLACEHOLDER = '[历史图片附件已卸载以节省上下文，原文件仍保存在工作区 uploads/ 目录中]';
export const IMAGE_TOKEN_ESTIMATE = 1000;

export const PRUNE_MARKER = '\n\n[... 工具输出中间部分已自动裁剪，完整内容可在工作区或执行轨迹中查看 ...]\n\n';
export const COMPACTION_INSTRUCTION = `请简洁思考并仅输出用于后续接续任务的结构化检查点交接文本（正文尽量控制在 800 字以内），不要调用工具或添加其他说明。务必保留：
1. 当前进度与已确认的关键结论。
2. 用户的约束、偏好与核心需求。
3. 关键数据、数字、人名/负责人、文件名、代码标识及网页 URL / 工具数据来源引用。
4. 未完成事项与下一步计划。
如果早期对话中已包含 <compacted-summary>，请将其中仍有效的早期事实与较新对话合并，避免重复或丢失。`;

export function estimateTextTokens(text: string): number {
  let cjk = 0;
  let other = 0;
  for (const char of text) {
    if (/[\u3400-\u9FFF\uF900-\uFAFF\u3000-\u303F\uFF00-\uFFEF]/u.test(char)) cjk++;
    else other++;
  }
  return Math.ceil(cjk * 0.75 + other * 0.28);
}

export function extractMessageText(content: ContextMessage['content']): string {
  if (typeof content === 'string') return content;
  if (!Array.isArray(content)) return '';
  return content.map(part => part.type === 'text' ? part.text : IMAGE_OFFLOAD_PLACEHOLDER).join('\n');
}

export function estimateContentTokens(content: ContextMessage['content']): number {
  if (typeof content === 'string') return estimateTextTokens(content);
  if (!Array.isArray(content)) return 0;
  return content.reduce((sum, part) => sum + (part.type === 'text' ? estimateTextTokens(part.text) : IMAGE_TOKEN_ESTIMATE), 0);
}

export function estimateMessageTokens(message: ContextMessage): number {
  return 6 + estimateContentTokens(message.content) + (message.tool_calls ? estimateTextTokens(JSON.stringify(message.tool_calls)) : 0);
}

export function estimateMessagesTokens(messages: readonly ContextMessage[], tools?: readonly unknown[]): number {
  return messages.reduce((sum, message) => sum + estimateMessageTokens(message), 0) + (tools?.length ? estimateTextTokens(JSON.stringify(tools)) : 0);
}

/** 对齐原生 DSH ContextMeter：拆分系统指令、工具定义与对话消息三部分 Token 占用。 */
export function computeContextMetrics(
  messages: readonly ContextMessage[],
  tools: readonly unknown[] | undefined,
  contextWindow: number,
  observedPromptTokens = 0
): ContextMetrics {
  const systemTokens = messages[0]?.role === 'system' ? estimateMessageTokens(messages[0]) : 0;
  const toolsTokens = tools?.length ? estimateTextTokens(JSON.stringify(tools)) : 0;
  const messageTokens = messages.slice(messages[0]?.role === 'system' ? 1 : 0).reduce((sum, message) => sum + estimateMessageTokens(message), 0);
  const heuristicTotal = systemTokens + toolsTokens + messageTokens;
  const usedTokens = observedPromptTokens > 0 ? Math.max(observedPromptTokens, Math.floor(heuristicTotal * 0.5)) : heuristicTotal;
  const safeWindow = Math.max(1, contextWindow);
  const percent = Math.min(100, Math.max(0, Math.round((usedTokens / safeWindow) * 100)));
  return { usedTokens, contextWindow: safeWindow, systemTokens, toolsTokens, messageTokens, percent };
}

/** 对齐原生 DSH compaction-image-offload：压缩或溢出恢复前将旧消息里的图片块卸载为轻量占位。 */
export function offloadImagesInMessages(messages: ContextMessage[], protectRecentCount = 0): number {
  let offloaded = 0;
  const limit = Math.max(0, messages.length - Math.max(0, protectRecentCount));
  for (let index = 0; index < limit; index++) {
    const message = messages[index]!;
    if (!Array.isArray(message.content)) continue;
    let changed = false;
    const next: ContextContentPart[] = message.content.map(part => {
      if (part.type === 'image_url') {
        offloaded++;
        changed = true;
        return { type: 'text', text: IMAGE_OFFLOAD_PLACEHOLDER };
      }
      return part;
    });
    if (changed) message.content = next.map(part => part.type === 'text' ? part.text : IMAGE_OFFLOAD_PLACEHOLDER).join('\n');
  }
  return offloaded;
}

export function resolveCompactionPolicy(contextWindow: number) {
  const threshold = Number(process.env.COMPACTION_THRESHOLD_RATIO);
  const thresholdRatio = Number.isFinite(threshold) && threshold > 0.2 && threshold <= 0.95 ? threshold : 0.8;
  const retain = Number(process.env.COMPACTION_RETAIN_RATIO);
  const retainRatio = Number.isFinite(retain) && retain > 0.05 && retain <= 0.5 && retain < thresholdRatio ? retain : 0.16;
  const outputReserve = Math.min(8192, Math.max(512, Math.floor(contextWindow * 0.15)));
  const messageBudget = Math.max(1024, contextWindow - outputReserve);
  const thresholdTokens = Math.max(768, Math.floor(Math.min(contextWindow * thresholdRatio, messageBudget)));
  const retainTokens = Math.min(Math.floor(thresholdTokens * 0.5), Math.max(256, Math.floor(messageBudget * retainRatio)));
  return { thresholdRatio, retainRatio, outputReserve, messageBudget, thresholdTokens, retainTokens };
}

export function pruneTextByCodePoints(text: string, opts: PruneOptions = {}) {
  const { thresholdChars = 8192, headChars = 4096, tailChars = 1024 } = opts;
  const chars = Array.from(text);
  if (chars.length <= thresholdChars) return { text, pruned: false, charsRemoved: 0 };
  const pruned = chars.slice(0, headChars).join('') + PRUNE_MARKER + (tailChars > 0 ? chars.slice(-tailChars).join('') : '');
  const charsRemoved = chars.length - Array.from(pruned).length;
  return charsRemoved > 0 ? { text: pruned, pruned: true, charsRemoved } : { text, pruned: false, charsRemoved: 0 };
}

export function pruneOlderToolMessages(messages: ContextMessage[], protectRecentCount = 2, opts?: PruneOptions) {
  let charsRemoved = 0;
  let prunedCount = 0;
  for (let index = 0; index < messages.length - Math.max(0, protectRecentCount); index++) {
    const message = messages[index]!;
    if (message.role !== 'tool' || typeof message.content !== 'string' || !message.content) continue;
    const result = pruneTextByCodePoints(message.content, opts);
    if (result.pruned) { message.content = result.text; charsRemoved += result.charsRemoved; prunedCount++; }
  }
  return { charsRemoved, prunedCount };
}

export function foldOversizedMessage(text: string, maxChars: number): string {
  const chars = Array.from(text);
  const limit = Math.max(0, Math.floor(maxChars));
  if (chars.length <= limit) return text;
  const markerLength = Array.from(PRUNE_MARKER).length;
  if (limit <= markerLength) return chars.slice(0, limit).join('');
  const head = Math.min(Math.floor(limit * 0.65), limit - markerLength);
  const tail = Math.min(Math.floor(limit * 0.25), limit - markerLength - head);
  return chars.slice(0, head).join('') + PRUNE_MARKER + (tail ? chars.slice(-tail).join('') : '');
}

export function selectCompactablePrefix(messages: readonly ContextMessage[], retainTokens: number): { startIdx: 1; endIdx: number } | null {
  const blocks: { start: number; tokens: number }[] = [];
  let newestUser = messages.length - 1;
  for (let index = 1; index < messages.length; index++) {
    const start = index;
    const message = messages[index]!;
    if (message.role === 'user') newestUser = index;
    if (message.role === 'assistant' && message.tool_calls?.length) {
      const ids = new Set(message.tool_calls.map(call => call.id));
      while (messages[index + 1]?.role === 'tool' && ids.has(messages[index + 1]!.tool_call_id ?? '')) index++;
    }
    blocks.push({ start, tokens: estimateMessagesTokens(messages.slice(start, index + 1)) });
  }
  let retainedTokens = 0;
  let endIdx = 0;
  for (let index = blocks.length - 1; index >= 0; index--) {
    const block = blocks[index]!;
    retainedTokens += block.tokens;
    endIdx = block.start - 1;
    // Keep the entire active turn, even when one tool result exceeds the tail budget.
    if (retainedTokens >= retainTokens && block.start <= newestUser) break;
  }
  if (endIdx < 2 || estimateMessagesTokens(messages.slice(1, endIdx + 1)) <= Math.min(256, retainTokens / 2)) return null;
  return { startIdx: 1, endIdx };
}

export function buildCompactionCheckpointMessage(summary: string): ContextMessage {
  return { role: 'user', content: `以下是系统自动生成的早期对话检查点摘要，用于释放上下文空间。请将其中记录的事实、结论与来源视为已确认的背景信息，直接基于后续对话继续完成任务，无需重复复述本检查点。\n\n<compacted-summary>\n${summary}\n</compacted-summary>` };
}

const overflowPattern = /context.{0,20}(length|window|limit)|maximum context|too many tokens|token limit|prompt is too long|exceeds.*(limit|maximum|context)/i;

export function isContextOverflowError(status: number, bodyText: string): boolean {
  return status === 413 || overflowPattern.test(bodyText);
}
