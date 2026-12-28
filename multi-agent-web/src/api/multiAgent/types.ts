/** Java Long 主键不转换为 Number，保留后端返回的 Snowflake 字符串。 */
export type Id = string | number;
export type Flag = '0' | '1';
export type ScopeType = 'ALL' | 'DEPT' | 'ROLE' | 'PRIVATE';
export type AuthType = 'NONE' | 'BEARER' | 'API_KEY' | 'INTERNAL_JWT';
export type HealthStatus = 'UP' | 'DOWN' | 'UNKNOWN';
export type AgentType = 'CONFIG' | 'EXTERNAL';
export type AgentProtocol = 'NATIVE' | 'A2A' | 'MCP' | 'HTTP_SSE';
export type ResourceType = 'AGENT' | 'SKILL' | 'MCP' | 'MODEL';

export interface Audit {
  createDept?: Id;
  createBy?: Id;
  createTime?: string;
  updateBy?: Id;
  updateTime?: string;
}

export interface Agent extends Audit {
  isDefault?: boolean;
  publishEnabled?: string;
  publishProtocols?: string[];
  id: Id;
  agentCode: string;
  agentName: string;
  agentRole?: 'MAIN' | 'SUB';
  agentType?: AgentType;
  protocol?: AgentProtocol;
  description?: string;
  modelProvider?: string;
  modelName?: string;
  systemPrompt?: string;
  endpointUrl?: string;
  agentCardJson?: string;
  authType?: AuthType;
  authHeader?: string;
  passUserJwt?: Flag;
  shareSandbox?: Flag;
  enableSandbox?: Flag;
  scopeType?: ScopeType;
  healthStatus?: HealthStatus;
  lastCheckTime?: string;
  status?: Flag;
  remark?: string;
}
export interface AgentForm extends Omit<Agent, 'id' | keyof Audit> {
  id?: Id;
  /** 与 MaAgentBo 一致，详情接口不返回密钥。 */
  authSecretEnc?: string;
  authGrants?: ResourceAuth[];
  params?: Record<string, unknown>;
}
export interface AgentQuery extends PageQuery, Partial<AgentForm> {}

export interface Skill extends Audit {
  id: Id;
  skillKey: string;
  skillName: string;
  description?: string;
  whenToUse?: string;
  skillMdContent: string;
  packageOssId?: Id;
  packageSha256?: string;
  packageSize?: number;
  hasScripts?: Flag;
  allowWebFetch?: Flag;
  fileManifestJson?: string;
  version?: string;
  riskLevel?: 'LOW' | 'MEDIUM' | 'HIGH';
  scopeType?: ScopeType;
  status?: Flag;
  remark?: string;
}
export interface SkillForm extends Omit<Skill, 'id' | keyof Audit> {
  id?: Id;
  authGrants?: ResourceAuth[];
  params?: Record<string, unknown>;
}
export interface SkillQuery extends PageQuery, Partial<SkillForm> {}

export interface SkillFileEntry {
  path: string;
  size: number;
  directory: boolean;
  text: boolean;
  script: boolean;
  mimeType?: string;
}
export interface SkillPackageInspect {
  skillKey: string;
  skillName: string;
  version: string;
  description: string;
  whenToUse: string;
  skillMdContent: string;
  suggestedRiskLevel: 'LOW' | 'MEDIUM' | 'HIGH';
  hasScripts: boolean;
  packageSize: number;
  packageSha256: string;
  existingSkillId?: Id | null;
  existingVersion?: string | null;
  requirements: string[];
  files: SkillFileEntry[];
}
export interface SkillFileTree {
  skillId: Id;
  skillKey: string;
  packageSha256?: string;
  packageSize?: number;
  hasScripts?: Flag;
  requirements: string[];
  files: SkillFileEntry[];
}
export interface SkillFileContent {
  path: string;
  size: number;
  text: boolean;
  binary: boolean;
  mimeType?: string;
  content?: string | null;
  base64Preview?: string | null;
  packageSha256?: string;
}
export interface PythonPackage {
  name: string;
  version: string;
}
export interface PythonEnvInfo {
  pythonVersion: string;
  venvPath: string;
  indexUrl?: string | null;
  ready: boolean;
  packages: PythonPackage[];
}
export interface PythonExecResult {
  ok: boolean;
  exitCode: number;
  stdout: string;
  stderr: string;
  packages: PythonPackage[];
  installedSpecs?: string[];
  removedPackages?: string[];
}

export interface McpServer extends Audit {
  id: Id;
  mcpCode: string;
  mcpName: string;
  transport?: 'STREAMABLE_HTTP' | 'SSE';
  endpointUrl: string;
  authType?: AuthType;
  authHeader?: string;
  passUserJwt?: Flag;
  toolsCacheJson?: string;
  scopeType?: ScopeType;
  healthStatus?: HealthStatus;
  lastCheckTime?: string;
  status?: Flag;
  remark?: string;
}
export interface McpServerForm extends Omit<McpServer, 'id' | keyof Audit> {
  id?: Id;
  authSecretEnc?: string;
  authGrants?: ResourceAuth[];
  params?: Record<string, unknown>;
}
export interface McpQuery extends PageQuery, Partial<McpServerForm> {}

export interface ModelOption {
  id?: Id;
  modelCode: string;
  modelName: string;
  provider?: string;
  contextWindow?: number;
  isDefault?: string;
}
export interface ModelConfig extends ModelOption, Pick<Audit, 'createTime' | 'updateTime'> {
  id: Id;
  baseUrl?: string;
  hasApiKey?: boolean;
  inputPricePerMillion?: number;
  outputPricePerMillion?: number;
  cacheReadPricePerMillion?: number;
  currency?: string;
  sortOrder?: number;
  scopeType?: ScopeType;
  status?: Flag;
  remark?: string;
}
export interface ModelForm extends Omit<ModelConfig, 'id' | 'hasApiKey' | keyof Audit> {
  id?: Id;
  apiKeyEnc?: string;
  clearApiKey?: boolean;
  authGrants?: ResourceAuth[];
}
export interface ModelQuery extends PageQuery {
  modelName?: string;
  modelCode?: string;
  provider?: string;
  scopeType?: ScopeType;
  status?: string;
}

export interface AgentBinding extends Pick<Audit, 'createDept' | 'createBy' | 'createTime'> {
  id?: Id;
  agentId?: Id;
  bindType: 'SKILL' | 'MCP' | 'SUBAGENT';
  targetId: Id;
}
export interface ResourceAuth extends Pick<Audit, 'createDept' | 'createBy' | 'createTime'> {
  id?: Id;
  resourceType?: ResourceType;
  resourceId?: Id;
  targetType: 'DEPT' | 'ROLE' | 'USER';
  targetId: Id;
}

export interface Session extends Audit {
  id: Id;
  sessionKey?: string;
  userId?: Id;
  deptId?: Id;
  mainAgentId: Id;
  title?: string;
  groupName?: string;
  pinned?: Flag;
  incognito?: '0' | '1';
  sandboxId?: string;
  sandboxMode?: string;
  sandboxStatus?: string;
  dshLogOssId?: Id;
  lastActiveTime?: string;
}
export interface SessionForm {
  id?: Id;
  mainAgentId?: Id;
  title?: string;
  groupName?: string;
  pinned?: Flag;
  incognito?: '0' | '1';
  params?: Record<string, unknown>;
}
export interface SessionQuery extends PageQuery, SessionForm {}

export interface Message extends Audit {
  id: Id;
  sessionId: Id;
  userId?: Id;
  role: string;
  content?: string;
  thinking?: string;
  traceId?: string;
  promptTokens?: number;
  completionTokens?: number;
  costMs?: number;
  status?: string;
  errorMsg?: string;
  stepCount?: number;
  ttftMs?: number;
  llmMs?: number;
  toolMs?: number;
  cacheReadTokens?: number;
  contextWindow?: number;
}
export interface ExecutionTrace {
  id: Id;
  sessionId: Id;
  messageId?: Id;
  userId?: Id;
  traceId?: string;
  spanId?: string;
  parentSpanId?: string;
  spanType?: string;
  targetName?: string;
  inputJson?: string;
  outputSummary?: string;
  status?: string;
  durationMs?: number;
  createTime?: string;
  startedAtMs?: number;
  metaJson?: string;
}
export interface SessionFile extends Pick<Audit, 'createDept' | 'createBy' | 'createTime'> {
  id: Id;
  sessionId: Id;
  messageId?: Id;
  userId?: Id;
  deptId?: Id;
  ossId?: Id;
  fileName: string;
  contentType?: string;
  fileSize?: number;
  sandboxPath?: string;
  direction: 'INPUT' | 'OUTPUT';
}

/** 探测接口使用明文输入，注册保存使用 Java BO 的 authSecretEnc。 */
export interface DiscoverRequest {
  endpointUrl: string;
  protocol: Exclude<AgentProtocol, 'NATIVE'>;
  authType?: AuthType;
  authHeader?: string;
  authSecret?: string;
}
export interface McpTool {
  name: string;
  description?: string;
  inputSchema?: Record<string, unknown>;
  [key: string]: unknown;
}
export interface DiscoverVo {
  agentName?: string;
  description?: string;
  agentCardJson?: string;
  tools?: McpTool[];
  reachable: boolean;
  healthStatus?: HealthStatus;
  lastCheckTime?: string;
}
export interface ChatStreamRequest {
  sessionId: Id;
  prompt: string;
  fileIds?: Id[];
  executionMode?: 'WORKSPACE_WRITE' | 'READ_ONLY';
  modelName?: string;
}

export interface SessionCapabilities {
  models?: string[];
  modelItems?: ModelOption[];
  skills: Pick<Skill, 'id' | 'skillKey' | 'skillName' | 'description' | 'whenToUse'>[];
  subagents: Pick<Agent, 'id' | 'agentCode' | 'agentName' | 'description' | 'agentType' | 'protocol'>[];
}
export interface TraceEventPayload {
  spanId?: string;
  parentSpanId?: string;
  startedAtMs?: number;
  startedAt?: number;
  timestampMs?: number;
  completedAt?: number;
  durationMs?: number;
  status?: string;
  step?: number;
  stepIndex?: number;
  model?: string;
  toolName?: string;
  title?: string;
  input?: unknown;
  inputSummary?: string;
  arguments?: unknown;
  output?: unknown;
  outputSummary?: string;
  textPreview?: string;
  thinkingPreview?: string;
  decodeMs?: number;
  summary?: string;
  ttftMs?: number;
  promptTokens?: number;
  completionTokens?: number;
  cacheReadTokens?: number;
  contextWindow?: number;
  systemTokens?: number;
  toolsTokens?: number;
  messageTokens?: number;
  totalTokens?: number;
  compactedMessages?: number;
  originalTokens?: number;
  compactedTokens?: number;
  historyCount?: number;
  hasCompactedSummary?: boolean;
  sections?: { name?: string; type?: string; tokens?: number; content?: string }[];
  [key: string]: unknown;
}

export interface TodoItem {
  content: string;
  status: 'pending' | 'in_progress' | 'completed';
}
export interface UserQuestionOption {
  label: string;
  description?: string;
}
export interface UserQuestionItem {
  id: string;
  question: string;
  header?: string;
  options?: UserQuestionOption[];
  multi_select?: boolean;
}
export interface UserQuestionAnswer {
  id: string;
  selected: string[];
  custom?: string;
}
export interface PendingUserQuestion {
  questionId: string;
  spanId?: string;
  questions: UserQuestionItem[];
  timeoutSeconds?: number;
}
export interface ContextMetricsSnapshot {
  usedTokens: number;
  contextWindow: number;
  systemTokens: number;
  toolsTokens: number;
  messageTokens: number;
  percent: number;
}
export interface CompactResponse {
  compacted: boolean;
  originalTokens: number;
  compactedTokens: number;
  compactedMessages: number;
  retainedMessages: number;
  compactedUntilMessageId?: string;
  reason?: string;
}

export interface SsePayloads {
  'memory.updated': TraceEventPayload & {
    action: 'ADD' | 'UPDATE' | 'DELETE';
    memoryId?: Id;
    content?: string;
    category?: string;
    tier?: string;
  };
  'context.injected': TraceEventPayload;
  'context.compacted': TraceEventPayload;
  'context.metrics': ContextMetricsSnapshot;
  'model.step.started': TraceEventPayload;
  'model.step.completed': TraceEventPayload;
  'tool.started': TraceEventPayload;
  'tool.completed': TraceEventPayload;
  'todo.updated': TraceEventPayload & {
    todos: TodoItem[];
    count?: number;
    completed?: number;
    inProgress?: number;
    pending?: number;
  };
  'user.question': PendingUserQuestion;
  'session.steered': TraceEventPayload & { prompt?: string; prompts?: string[] };
  'session.started': { sessionId?: Id; traceId?: string; sandboxId?: string; messageId?: Id };
  'thinking.delta': { delta: string };
  'plan.step': {
    spanId?: string;
    title: string;
    summary?: string;
    status?: string;
    durationMs?: number;
    taskProgress?: {
      source: 'mcp_poll' | 'subagent';
      label: string;
      stage: string;
      percent?: number;
      polls?: number;
      elapsedSeconds: number;
      status?: string;
      active: boolean;
    };
  };
  'skill.loaded': { spanId?: string; skillKey: string };
  'script.started': { spanId?: string; command: string; cwd?: string };
  'script.output': { spanId?: string; stream?: 'stdout' | 'stderr'; chunk: string };
  'subagent.started': { spanId?: string; agentCode: string; agentType?: AgentType; type?: AgentType };
  'subagent.finished': { spanId?: string; agentCode: string; agentType?: AgentType; status?: string; summary?: string };
  'file.output': {
    fileId?: Id;
    id?: Id;
    fileName: string;
    sandboxPath?: string;
    size?: number;
    fileSize?: number;
    contentType?: string;
    messageId?: Id;
  };
  'assistant.delta': { delta: string };
  'session.completed': {
    messageId?: Id;
    promptTokens?: number;
    completionTokens?: number;
    costMs?: number;
    status?: string;
    content?: string;
    stepCount?: number;
    steps?: number;
    decodeMs?: number;
    ttftMs?: number;
    llmMs?: number;
    toolMs?: number;
    cacheReadTokens?: number;
    contextWindow?: number;
  };
  'session.error': {
    messageId?: Id;
    message?: string;
    error?: string;
    errorMsg?: string;
    code?: string;
    status?: string;
  };
  'session.idle': {
    status?: string;
    sessionId?: Id;
  };
}
export interface SseMetadata {
  event?: string;
  sessionId?: Id;
  traceId?: string;
  parentSpanId?: string;
}
export type SseEvent = {
  [K in keyof SsePayloads]: { event: K; id?: string; data: SsePayloads[K] & SseMetadata };
}[keyof SsePayloads];

export const scopeOptions: { value: ScopeType; label: string }[] = [
  { value: 'ALL', label: '全员' },
  { value: 'DEPT', label: '指定部门' },
  { value: 'ROLE', label: '指定角色' },
  { value: 'PRIVATE', label: '仅创建人' }
];
export const authTypes: AuthType[] = ['NONE', 'BEARER', 'API_KEY', 'INTERNAL_JWT'];

export type DefaultMainTargetType = 'USER' | 'ROLE' | 'DEPT' | 'GLOBAL';
export interface DefaultMainAgentBo {
  id?: Id;
  targetType: DefaultMainTargetType;
  targetId?: Id;
  agentId: Id;
  priority?: number;
  remark?: string;
}
export interface DefaultMainAgentRule extends DefaultMainAgentBo {
  id: Id;
  targetId: Id;
  targetName?: string;
  agentName?: string;
  agentCode?: string;
  priority: number;
  updateTime?: string;
  visibleWarning?: string;
}
export type PublishProtocol = 'A2A' | 'HTTP_SSE' | 'MCP';
export interface AgentPublishBo {
  enabled: string;
  protocols: PublishProtocol[];
  runAsUserId?: Id;
  rateLimitRpm?: number;
  expireTime?: string;
  remark?: string;
}
export interface AgentPublishConfig extends AgentPublishBo {
  agentId: Id;
  agentCode: string;
  agentName: string;
  agentType: AgentType;
  hasApiKey: boolean;
  apiKeyPrefix?: string;
  plainApiKey?: string;
  runAsUserName?: string;
  rateLimitRpm: number;
  endpoints?: {
    agentCard?: string;
    a2a?: string;
    httpSse?: string;
    mcp?: string;
    fileUpload?: string;
    fileDownloadTemplate?: string;
  };
}
