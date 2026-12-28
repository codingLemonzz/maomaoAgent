export interface UserClaims {
  userId: string | number;
  deptId: string | number | null;
  roleIds: (string | number)[];
  sessionId: string;
  traceId: string;
  iat: number;
  exp: number;
  iss: string;
  scope?: string;
}
export type InternalUserClaims = UserClaims;
export interface InputFile { fileId?: string; fileName: string; downloadUrl: string; targetPath?: string }
export interface AuthorizedSkill {
  skillKey: string; skillName?: string; description?: string; whenToUse?: string; skillMd: string; packageUrl?: string;
  packageSha256?: string; hasScripts?: boolean; fileCount?: number; allowWebFetch?: boolean; riskLevel?: 'LOW' | 'MEDIUM' | 'HIGH';
}
export interface OutboundAuth {
  authType?: 'NONE' | 'BEARER' | 'API_KEY' | 'INTERNAL_JWT';
  authHeader?: string; authSecret?: string; passUserJwt?: boolean;
}
export interface McpServer extends OutboundAuth {
  mcpCode: string; endpoint: string; transport?: 'STREAMABLE_HTTP' | 'SSE';
  tools?: { name: string; description?: string; inputSchema?: Record<string, unknown> }[];
}
export interface SubagentConfig extends OutboundAuth {
  agentCode: string; type: 'CONFIG' | 'EXTERNAL'; description?: string; systemPrompt?: string;
  model?: string; shareSandbox?: boolean; skillKeys?: string[]; mcpCodes?: string[];
  modelProvider?: string; baseUrl?: string; apiKey?: string; contextWindow?: number;
  allowedTools?: string[]; protocol?: 'A2A' | 'MCP' | 'HTTP_SSE'; endpoint?: string;
  mcpCode?: string; toolName?: string; transport?: 'STREAMABLE_HTTP' | 'SSE';
}
export interface HistoryMessage {
  messageId?: string;
  role: 'user' | 'assistant';
  content: string;
  toolSummary?: string;
}
export interface UserQuestionOption { label: string; description?: string }
export interface UserQuestionItem {
  id: string;
  question: string;
  header?: string;
  options?: UserQuestionOption[];
  multi_select?: boolean;
}
export interface UserQuestionAnswer { id: string; selected: string[]; custom?: string }
export interface UserQuestionResponse { answers: UserQuestionAnswer[]; skipped?: boolean }
export interface TodoItem { content: string; status: 'pending' | 'in_progress' | 'completed' }
export interface CompactRequest {
  mainAgent: ChatRequest['mainAgent'];
  compactedSummary?: string;
  history: HistoryMessage[];
}
export interface CompactResult {
  compacted: boolean;
  summary?: string;
  compactedUntilMessageId?: string;
  originalTokens: number;
  compactedTokens: number;
  compactedMessages: number;
  retainedMessages: number;
  reason?: string;
  model?: string;
  promptTokens?: number;
  completionTokens?: number;
  cacheReadTokens?: number;
  costMs?: number;
}
export interface UsageBreakdownItem {
  source: 'SUBAGENT' | 'COMPACT';
  sourceCode?: string;
  model?: string;
  promptTokens: number;
  completionTokens: number;
  cacheReadTokens?: number;
  steps?: number;
  costMs?: number;
}
export interface FailedArtifact {
  fileName: string;
  sandboxPath?: string;
  error: string;
}
export interface UserMemory {
  id: string; category: string; tier: string; content: string; pinned?: boolean;
}
export interface MemoryExtractRequest {
  mainAgent: ChatRequest['mainAgent'];
  userPrompt: string; assistantReply: string; existingMemories: UserMemory[];
}
export interface MemoryExtractOperation {
  action: 'ADD' | 'UPDATE' | 'DELETE' | 'NOOP';
  memoryId?: string; content?: string; category?: string; tier?: string;
  keywords?: string; confidence?: number; reason?: string;
}
export interface ChatRequest {
  prompt: string; inputFiles: InputFile[];
  restoreFiles?: InputFile[];
  compactedSummary?: string;
  history?: HistoryMessage[];
  executionMode?: 'WORKSPACE_WRITE' | 'READ_ONLY';
  mainAgent: {
    model?: string; provider?: string; systemPrompt?: string;
    baseUrl?: string; apiKey?: string; contextWindow?: number; mcpCodes?: string[];
  };
  authorizedSkills: AuthorizedSkill[]; authorizedMcpServers: McpServer[]; authorizedSubagents: SubagentConfig[];
  webFetchAllowed?: boolean;
  outputUploadCallback?: string; filePresignCallback?: string;
  memoryEnabled?: boolean; userMemories?: UserMemory[]; memoryCallback?: string;
}
export type EventType = 'session.started' | 'thinking.delta' | 'plan.step' | 'skill.loaded' | 'script.started' |
  'script.output' | 'subagent.started' | 'subagent.finished' | 'file.output' | 'assistant.delta' | 'session.completed' | 'session.error' |
  'context.injected' | 'context.compacted' | 'context.metrics' | 'model.step.started' | 'model.step.completed' |
  'tool.started' | 'tool.completed' | 'todo.updated' | 'user.question' | 'session.steered' | 'memory.updated';
export interface TraceSpan { spanId: string; parentSpanId?: string; startedAt: number }
export type Emit = (event: EventType, data: Record<string, unknown>) => void;
export class HttpError extends Error {
  constructor(public readonly status: number, message: string) { super(message); }
}
export function errorMessage(error: unknown): string { return error instanceof Error ? error.message : String(error); }
export function httpUrl(value: string): URL {
  const url = new URL(value);
  if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password) throw new HttpError(400, 'Only HTTP(S) URLs without credentials are supported');
  return url;
}
