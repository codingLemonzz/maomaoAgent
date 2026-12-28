import { errorMessage } from '../types.js';
import { redactSignedUrls } from '../transport.js';
import type { DynamicMcpClient } from '../mcp/DynamicMcpClient.js';

export const DEFAULT_POLL_INTERVAL_SECONDS = 20;
export const MIN_POLL_INTERVAL_SECONDS = 5;
export const MAX_POLL_INTERVAL_SECONDS = 60;
export const DEFAULT_MAX_WAIT_SECONDS = 1500; // 25 minutes
export const MIN_MAX_WAIT_SECONDS = 30;
export const MAX_MAX_WAIT_SECONDS = 1500;
export const MAX_POLL_ATTEMPTS = 100;
const MAX_CONSECUTIVE_POLL_ERRORS = 3;

const SUCCESS_STATUSES = new Set([
  'completed', 'complete', 'succeeded', 'success', 'done', 'finished'
]);
const PARTIAL_SUCCESS_STATUSES = new Set([
  'partial_success', 'partial_completed', 'partially_completed', 'partial'
]);
const FAILED_STATUSES = new Set([
  'failed', 'fail', 'error', 'errored', 'rejected'
]);
const CANCELLED_STATUSES = new Set([
  'cancelled', 'canceled', 'aborted'
]);
const TIMEOUT_STATUSES = new Set([
  'timeout', 'timed_out', 'expired'
]);
const IN_PROGRESS_STATUSES = new Set([
  'running', 'pending', 'processing', 'queued', 'in_progress', 'in-progress',
  'working', 'started', 'starting', 'submitted', 'waiting', 'initializing', 'active'
]);

const DEFAULT_TERMINAL_STATUSES = new Set([
  ...SUCCESS_STATUSES,
  ...PARTIAL_SUCCESS_STATUSES,
  ...FAILED_STATUSES,
  ...CANCELLED_STATUSES,
  ...TIMEOUT_STATUSES
]);

/** 禁止轮询的写操作/提交类动词分段，防止模型误将业务创建或修改接口放进自动轮询。 */
const FORBIDDEN_POLL_TOOL_PATTERN =
  /(?:^|[_.:-])(create|submit|start|run|exec|execute|delete|remove|cancel|abort|stop|update|modify|edit|revise|write|save|send|post|put|patch|upload|trigger|dispatch|retry|restart|reset|revoke|grant|publish|deploy|approve|reject|translate|convert)(?:$|[_.:-])/i;

/** 仅允许显式符合状态查询/只读语义的工具进入自动轮询。 */
const ALLOWED_POLL_TOOL_PATTERN =
  /(?:^|[_.:-])(get|query|list|fetch|check|poll|watch|wait|status|progress|state|result|info|detail|details|describe|inspect|read|find|lookup)(?:$|[_.:-])/i;

export type McpPollOutcome =
  | 'SUCCESS'
  | 'PARTIAL_SUCCESS'
  | 'FAILED'
  | 'CANCELLED'
  | 'TIMEOUT'
  | 'UNKNOWN_TERMINAL'
  | 'RUNNING';

export type McpPollStopReason = 'TIME_LIMIT' | 'POLL_LIMIT';

export interface McpPollParams {
  mcpCode: string;
  toolName: string;
  arguments: Record<string, unknown>;
  intervalSeconds?: number;
  maxWaitSeconds?: number;
  terminalStatuses?: string[];
}

export interface TaskProgressPayload {
  source: 'mcp_poll' | 'subagent';
  label: string;
  stage: string;
  percent?: number;
  polls?: number;
  elapsedSeconds: number;
  status?: string;
  active: boolean;
}

export interface McpPollProgress {
  polls: number;
  elapsedSeconds: number;
  status?: string;
  stage?: string;
  percent?: number;
  summary: string;
  changed: boolean;
}

export interface McpPollResult {
  done: boolean;
  timedOut: boolean;
  stopReason?: McpPollStopReason;
  outcome: McpPollOutcome;
  status: string;
  polls: number;
  elapsedSeconds: number;
  summary: string;
  result?: unknown;
  lastResult?: unknown;
  hint?: string;
}

export interface McpPollOptions {
  signal: AbortSignal;
  summarize: (result: unknown) => string | undefined;
  onProgress?: (progress: McpPollProgress) => void;
  /** 已授权 MCP 的工具清单；缺失或为空时将通过 mcp.listTools() 现场拉取校验，无法确认则拒绝轮询。 */
  authorizedTools?: readonly { name: string }[];
  /** Unit-test hooks to override millisecond/attempt bounds without changing production clamps. */
  intervalMsOverride?: number;
  maxWaitMsOverride?: number;
  maxPollsOverride?: number;
}

/** 校验目标 MCP 工具是否允许进入自动轮询（必须存在于已确认工具目录且符合只读查询语义）。 */
export function assertPollableTool(toolName: string, authorizedTools: readonly { name: string }[]): void {
  const name = toolName.trim();
  if (!name) {
    throw new Error('mcp_poll_until requires a non-empty toolName');
  }
  if (!authorizedTools || authorizedTools.length === 0) {
    throw new Error(`Tool catalog is empty; cannot verify "${name}" before polling`);
  }
  if (!authorizedTools.some(t => t.name === name)) {
    throw new Error(`Tool "${name}" is not listed in the authorized MCP server tool catalog`);
  }
  if (FORBIDDEN_POLL_TOOL_PATTERN.test(name) || !ALLOWED_POLL_TOOL_PATTERN.test(name)) {
    throw new Error(`Tool "${name}" is not a read-only status/query tool and cannot be polled with mcp_poll_until`);
  }
}

/** 将外部 MCP 返回的状态值归一化为平台统一终态分类。 */
export function classifyMcpTerminalStatus(status: string | undefined, isError: boolean): McpPollOutcome {
  if (isError) return 'FAILED';
  const normalized = status?.trim().toLowerCase();
  if (!normalized) return 'RUNNING';
  if (FAILED_STATUSES.has(normalized)) return 'FAILED';
  if (CANCELLED_STATUSES.has(normalized)) return 'CANCELLED';
  if (TIMEOUT_STATUSES.has(normalized)) return 'TIMEOUT';
  if (PARTIAL_SUCCESS_STATUSES.has(normalized)) return 'PARTIAL_SUCCESS';
  if (SUCCESS_STATUSES.has(normalized)) return 'SUCCESS';
  return 'RUNNING';
}

const STATUS_FIELD_KEYS = ['task_status', 'job_status', 'status', 'state'] as const;

function isPlainRecord(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === 'object' && !Array.isArray(value);
}

/** 按 MCP 协议优先级提取候选业务对象：structuredContent > content[].text JSON > 根对象。 */
export function extractMcpPayloadCandidates(result: unknown): Record<string, unknown>[] {
  const candidates: Record<string, unknown>[] = [];
  if (isPlainRecord(result) && isPlainRecord(result.structuredContent)) {
    candidates.push(result.structuredContent);
  }
  if (isPlainRecord(result) && Array.isArray(result.content)) {
    for (const block of result.content) {
      if (!isPlainRecord(block) || block.type !== 'text' || typeof block.text !== 'string') continue;
      try {
        const parsed: unknown = JSON.parse(block.text);
        if (isPlainRecord(parsed)) candidates.push(parsed);
      } catch { /* 非 JSON 文本继续检查外层对象 */ }
    }
  }
  if (isPlainRecord(result)) {
    candidates.push(result);
  }
  return candidates;
}

/** 在单个业务对象中优先读取内层 data 任务状态，避免外层接口壳 status=success 覆盖内层 state=running。 */
export function extractStatusFromObject(outer: Record<string, unknown>): string | undefined {
  const scopes: Record<string, unknown>[] = isPlainRecord(outer.data)
    ? [outer.data, outer]
    : [outer];
  for (const scope of scopes) {
    for (const key of STATUS_FIELD_KEYS) {
      const value = scope[key];
      if (typeof value === 'string' && value.trim()) {
        return value.trim().toLowerCase();
      }
    }
  }
  return undefined;
}

/** 从 MCP 返回结构（含 structuredContent、content[].text JSON 与 data 内层业务状态）提取标准化小写状态值。 */
export function extractMcpStatus(result: unknown): string | undefined {
  for (const candidate of extractMcpPayloadCandidates(result)) {
    const status = extractStatusFromObject(candidate);
    if (status) return status;
  }
  return undefined;
}

function parsePercentValue(value: unknown): number | undefined {
  if (typeof value === 'number' && Number.isFinite(value) && value >= 0 && value <= 100) {
    return Math.round(value);
  }
  if (typeof value !== 'string') return undefined;
  const trimmed = value.trim();
  const pctMatch = trimmed.match(/^(\d+(?:\.\d+)?)\s*%?$/);
  if (pctMatch) {
    const parsed = Number(pctMatch[1]);
    if (Number.isFinite(parsed) && parsed >= 0 && parsed <= 100) {
      return Math.round(parsed);
    }
  }
  const ratioMatch = trimmed.match(/^(\d+)\s*\/\s*(\d+)$/);
  if (ratioMatch) {
    const num = Number(ratioMatch[1]);
    const den = Number(ratioMatch[2]);
    if (den > 0 && num >= 0) {
      return Math.min(100, Math.max(0, Math.round((num / den) * 100)));
    }
  }
  return undefined;
}

/** 从通用 MCP / 外部子 Agent 返回载荷中提取标准进度字段（状态、当前阶段、0~100 百分比）。 */
export function extractMcpProgress(result: unknown): { status?: string; stage?: string; percent?: number } {
  for (const outer of extractMcpPayloadCandidates(result)) {
    const fields = isPlainRecord(outer.data) ? { ...outer, ...outer.data } : outer;
    const status = extractStatusFromObject(outer);
    let stage: string | undefined;
    for (const key of ['stage', 'phase', 'step', 'current_step', 'message'] as const) {
      const value = fields[key];
      if (typeof value === 'string' && value.trim()) {
        stage = redactSignedUrls(value.trim()).slice(0, 120);
        break;
      }
    }
    let percent: number | undefined;
    for (const key of ['progress', 'percent', 'progress_percent', 'percentage'] as const) {
      percent = parsePercentValue(fields[key]);
      if (percent !== undefined) break;
    }
    if (status !== undefined || stage !== undefined || percent !== undefined) {
      return { status, stage, percent };
    }
  }
  return {};
}

function formatWaitLimit(seconds: number): string {
  if (seconds >= 60 && seconds % 60 === 0) return `${seconds / 60} 分钟`;
  if (seconds >= 60) return `${(seconds / 60).toFixed(1)} 分钟`;
  return `${seconds} 秒`;
}

async function resolveVerifiedCatalog(
  mcp: Pick<DynamicMcpClient, 'call'> & Partial<Pick<DynamicMcpClient, 'listTools'>>,
  mcpCode: string,
  cachedTools: readonly { name: string }[] | undefined,
  signal: AbortSignal
): Promise<readonly { name: string }[]> {
  if (cachedTools && cachedTools.length > 0) {
    return cachedTools;
  }
  if (typeof mcp.listTools !== 'function') {
    throw new Error(`Tool catalog for MCP server "${mcpCode}" is unavailable; refusing unverified polling`);
  }
  const discovered = await mcp.listTools(mcpCode, AbortSignal.any([signal, AbortSignal.timeout(15_000)]));
  const rawTools = (discovered as { tools?: unknown[] } | null)?.tools;
  if (!Array.isArray(rawTools)) {
    throw new Error(`Unable to discover tools for MCP server "${mcpCode}"; refusing unverified polling`);
  }
  const normalized = rawTools.flatMap(entry => {
    if (!entry || typeof entry !== 'object') return [];
    const name = (entry as { name?: unknown }).name;
    return typeof name === 'string' && name.trim() ? [{ name: name.trim() }] : [];
  });
  if (normalized.length === 0) {
    throw new Error(`Discovered empty tool catalog for MCP server "${mcpCode}"; refusing unverified polling`);
  }
  return normalized;
}

async function sleepWithAbort(ms: number, signal: AbortSignal): Promise<void> {
  if (ms <= 0) {
    signal.throwIfAborted();
    return;
  }
  signal.throwIfAborted();
  await new Promise<void>((resolve, reject) => {
    const onAbort = (): void => {
      clearTimeout(timer);
      reject(signal.reason ?? new Error('Aborted'));
    };
    const timer = setTimeout(() => {
      signal.removeEventListener('abort', onAbort);
      resolve();
    }, ms);
    signal.addEventListener('abort', onAbort, { once: true });
  });
}

/**
 * 网关内置异步 MCP 轮询工具：代替大模型在循环中反复 sleep + mcp_call，
 * 期间零 LLM 调用、零额外 Token、不占 80 步上限，并在进度变化时实时推送给前端。
 */
export async function mcpPollUntil(
  mcp: Pick<DynamicMcpClient, 'call'> & Partial<Pick<DynamicMcpClient, 'listTools'>>,
  params: McpPollParams,
  options: McpPollOptions
): Promise<McpPollResult> {
  const { signal, summarize, onProgress } = options;
  signal.throwIfAborted();

  const verifiedTools = await resolveVerifiedCatalog(mcp, params.mcpCode, options.authorizedTools, signal);
  assertPollableTool(params.toolName, verifiedTools);

  const clampedMaxWaitSec = typeof params.maxWaitSeconds === 'number' && Number.isFinite(params.maxWaitSeconds)
    ? Math.min(MAX_MAX_WAIT_SECONDS, Math.max(MIN_MAX_WAIT_SECONDS, Math.round(params.maxWaitSeconds)))
    : DEFAULT_MAX_WAIT_SECONDS;
  const maxAllowedIntervalSec = Math.min(MAX_POLL_INTERVAL_SECONDS, Math.max(MIN_POLL_INTERVAL_SECONDS, Math.floor(clampedMaxWaitSec / 2)));
  const clampedIntervalSec = typeof params.intervalSeconds === 'number' && Number.isFinite(params.intervalSeconds)
    ? Math.min(maxAllowedIntervalSec, Math.max(MIN_POLL_INTERVAL_SECONDS, Math.round(params.intervalSeconds)))
    : Math.min(maxAllowedIntervalSec, DEFAULT_POLL_INTERVAL_SECONDS);

  const intervalMs = options.intervalMsOverride ?? clampedIntervalSec * 1000;
  const maxWaitMs = options.maxWaitMsOverride ?? clampedMaxWaitSec * 1000;
  const maxPolls = options.maxPollsOverride ?? MAX_POLL_ATTEMPTS;

  // 自定义终态作为默认终态的补充（并集），同时禁止把明确进行中状态（running/pending 等）声明为终态。
  const terminalSet = new Set([
    ...DEFAULT_TERMINAL_STATUSES,
    ...(params.terminalStatuses ?? [])
      .map(s => s.trim().toLowerCase())
      .filter(s => Boolean(s) && !IN_PROGRESS_STATUSES.has(s))
  ]);

  const startedAt = Date.now();
  const deadline = startedAt + maxWaitMs;
  const finalCallBufferMs = Math.min(2000, Math.max(1, Math.floor(maxWaitMs / 10)));
  const minNextSleepMs = Math.min(intervalMs, 1000, Math.max(1, Math.floor(intervalMs / 4)));
  const waitLimitLabel = options.maxWaitMsOverride !== undefined
    ? `${Math.max(1, Math.round(maxWaitMs / 1000))} 秒`
    : formatWaitLimit(clampedMaxWaitSec);

  let polls = 0;
  let consecutiveErrors = 0;
  let lastSummary = '';
  let lastStatus = 'running';
  let lastResult: unknown;

  const buildTimedOutResult = (reason: 'time' | 'polls'): McpPollResult => ({
    done: false,
    timedOut: true,
    stopReason: reason === 'polls' ? 'POLL_LIMIT' : 'TIME_LIMIT',
    outcome: 'RUNNING',
    status: lastStatus,
    polls,
    elapsedSeconds: Math.round((Date.now() - startedAt) / 1000),
    summary: lastSummary || `状态: ${lastStatus}`,
    lastResult,
    hint: reason === 'polls'
      ? `单次轮询已达到最大轮询次数上限（${maxPolls} 次），远端任务仍在运行中。请先将已生成的产物（如转换好的 PDF）交付给用户，并在回答中清晰告知当前的 task_id/job_id 与进度，提示用户稍后在当前会话回复“继续查询解析结果”即可接着获取。`
      : `单次轮询已达到 ${waitLimitLabel} 等待上限，远端任务仍在运行中。请先将已生成的产物（如转换好的 PDF）交付给用户，并在回答中清晰告知当前的 task_id/job_id 与进度，提示用户稍后在当前会话回复“继续查询解析结果”即可接着获取。`
  });

  while (true) {
    signal.throwIfAborted();
    if (polls > 0) {
      if (polls >= maxPolls) return buildTimedOutResult('polls');
      if (Date.now() >= deadline) return buildTimedOutResult('time');
    }

    const remainingForCall = Math.max(1, deadline - Date.now());
    const callSignal = AbortSignal.any([signal, AbortSignal.timeout(remainingForCall)]);
    polls++;
    try {
      const result = await mcp.call(params.mcpCode, params.toolName, params.arguments, callSignal);
      consecutiveErrors = 0;
      lastResult = result;
      const isError = (result as { isError?: boolean } | null)?.isError === true;
      const progressMeta = extractMcpProgress(result);
      const status = progressMeta.status ?? extractMcpStatus(result);
      if (status) lastStatus = status;
      const summary = summarize(result) ?? (status ? `状态: ${status}` : '远端任务处理中');
      const elapsedSeconds = Math.round((Date.now() - startedAt) / 1000);
      const changed = polls === 1 || summary !== lastSummary;
      lastSummary = summary;
      // 每轮均上报一次心跳（默认每 20s 一次），确保即使远端某阶段耗时较长文案未变，前端进度与计时依然保持活跃。
      onProgress?.({
        polls,
        elapsedSeconds,
        status,
        stage: progressMeta.stage,
        percent: progressMeta.percent,
        summary,
        changed
      });

      const outcome = classifyMcpTerminalStatus(status, isError);
      if (isError || (status && terminalSet.has(status))) {
        return {
          done: true,
          timedOut: false,
          outcome: outcome === 'RUNNING' ? 'UNKNOWN_TERMINAL' : outcome,
          status: status ?? (isError ? 'failed' : 'completed'),
          polls,
          elapsedSeconds,
          summary,
          result
        };
      }
    } catch (error) {
      signal.throwIfAborted();
      if (callSignal.aborted) {
        return buildTimedOutResult('time');
      }
      consecutiveErrors++;
      if (consecutiveErrors >= MAX_CONSECUTIVE_POLL_ERRORS) {
        throw error;
      }
      const elapsedSeconds = Math.round((Date.now() - startedAt) / 1000);
      const retrySummary = `轮询查询暂时异常（${redactSignedUrls(errorMessage(error)).slice(0, 80)}），第 ${consecutiveErrors} 次自动重试中`;
      onProgress?.({ polls, elapsedSeconds, status: lastStatus, stage: retrySummary, summary: retrySummary, changed: true });
    }

    if (polls >= maxPolls) {
      return buildTimedOutResult('polls');
    }
    const remainingAfter = deadline - Date.now();
    const nextSleepMs = Math.min(intervalMs, remainingAfter - finalCallBufferMs);
    if (remainingAfter <= finalCallBufferMs || nextSleepMs < minNextSleepMs) {
      return buildTimedOutResult('time');
    }

    await sleepWithAbort(nextSleepMs, signal);
  }
}
