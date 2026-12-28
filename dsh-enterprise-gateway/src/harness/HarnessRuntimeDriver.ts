import type { ChatRequest, CompactRequest, CompactResult, Emit, UsageBreakdownItem, UserClaims, UserQuestionItem, UserQuestionResponse } from '../types.js';
import type { SandboxInstance, SandboxProvider } from '../sandbox/types.js';
export interface RunContext {
  sessionId: string; claims: UserClaims; jwt: string; request: ChatRequest;
  sandbox: SandboxInstance; sandboxProvider: SandboxProvider; signal: AbortSignal; emit: Emit;
  depth?: number; allowedTools?: string[];
  askUser?: (questions: UserQuestionItem[], spanId: string, signal: AbortSignal) => Promise<UserQuestionResponse>;
  drainSteering?: () => string[];
  onUsage?: (item: UsageBreakdownItem) => void;
}
export interface RunResult {
  text: string; promptTokens: number; completionTokens: number;
  // Legacy SDK/custom drivers may omit telemetry; the HTTP gateway supplies compatible defaults.
  status?: 'SUCCESS' | 'FAILED'; content?: string;
  steps?: number; llmMs?: number; toolMs?: number; ttftMs?: number; decodeMs?: number;
  cacheReadTokens?: number; cacheReadReported?: boolean; contextWindow?: number;
  usageBreakdown?: UsageBreakdownItem[];
}
export interface HarnessRuntimeDriver {
  readonly mode: string;
  run(context: RunContext): Promise<RunResult>;
  compact?(request: CompactRequest, signal: AbortSignal): Promise<CompactResult>;
}
