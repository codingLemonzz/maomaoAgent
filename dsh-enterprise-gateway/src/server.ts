import { createServer, type IncomingMessage, type Server } from 'node:http';
import { randomUUID } from 'node:crypto';
import { verifyInternalJwt, type JwtOptions } from './auth/internalJwt.js';
import { buildOutboundAuthHeaders } from './auth/outboundAuth.js';
import { HttpError, errorMessage, httpUrl, type ChatRequest, type CompactRequest, type Emit, type FailedArtifact, type MemoryExtractRequest, type OutboundAuth, type UserMemory, type UserQuestionAnswer, type UserQuestionItem, type UserQuestionResponse } from './types.js';
import { MemoryExtractor } from './memory/MemoryExtractor.js';
import type { OutputFile, SandboxProvider } from './sandbox/types.js';
import type { HarnessRuntimeDriver } from './harness/HarnessRuntimeDriver.js';
import { DynamicSkillRegistry } from './skills/DynamicSkillRegistry.js';
import { readRemoteJson, redactSignedUrls } from './transport.js';
import { pythonEnv, type PythonEnvManager } from './runtime/PythonEnvManager.js';

export interface GatewayOptions {
  jwt: JwtOptions; sandboxProvider: SandboxProvider; driver: HarnessRuntimeDriver;
  sandboxMode: string; maxBodyBytes?: number; idleTtlMs?: number; runTimeoutMs?: number;
  pythonEnv?: PythonEnvManager;
}
interface PendingQuestion {
  questionId: string;
  resolve: (response: UserQuestionResponse) => void;
  reject: (error: Error) => void;
  timer: ReturnType<typeof setTimeout>;
}
type AbortReason = 'USER_CANCEL' | 'TIMEOUT' | 'BACKPRESSURE' | 'CLIENT_DISCONNECT';
interface SessionState {
  userId: string;
  controller?: AbortController;
  abortReason?: AbortReason;
  done?: Promise<void>;
  lastUsed: number;
  pendingQuestion?: PendingQuestion;
  steeringQueue: string[];
}
export async function readBody(req: IncomingMessage, limit: number): Promise<unknown> {
  const chunks: Buffer[] = [];
  let size = 0;
  for await (const chunk of req) {
    const data = Buffer.from(chunk as Uint8Array); size += data.length;
    if (size > limit) throw new HttpError(413, 'Request body too large');
    chunks.push(data);
  }
  try { return JSON.parse(Buffer.concat(chunks).toString('utf8')) as unknown; }
  catch { throw new HttpError(400, 'Invalid JSON body'); }
}
function parseMemories(value: unknown, field: string, maxItems: number): UserMemory[] {
  if (!Array.isArray(value) || value.length > maxItems) throw new HttpError(400, `Invalid ${field}`);
  const seen = new Set<string>();
  return value.map(item => {
    if (!item || typeof item !== 'object' || Array.isArray(item)) throw new HttpError(400, `Invalid ${field} item`);
    for (const [key, limit] of [['id', 128], ['category', 32], ['tier', 16], ['content', 1000]] as const) {
      if (typeof item[key] !== 'string' || !item[key].trim() || item[key].length > limit) throw new HttpError(400, `Invalid ${field}.${key}`);
    }
    if (seen.has(item.id) || /[\r\n\0]/.test(item.id + item.category + item.tier) ||
      (item.pinned !== undefined && typeof item.pinned !== 'boolean')) throw new HttpError(400, `Invalid ${field} item`);
    seen.add(item.id);
    return { id: item.id, category: item.category, tier: item.tier, content: item.content,
      ...(item.pinned !== undefined ? { pinned: item.pinned } : {}) };
  });
}
export function parseChatRequest(body: unknown): ChatRequest {
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw new HttpError(400, 'Request must be an object');
  const data = body as Record<string, unknown>;
  const string = (value: unknown, field: string): string => {
    if (typeof value !== 'string' || !value.trim()) throw new HttpError(400, `Missing or invalid ${field}`);
    return value;
  };
  const array = (key: string): Record<string, unknown>[] => {
    const value = data[key] ?? [];
    if (!Array.isArray(value) || value.length > 100 || value.some(item => !item || typeof item !== 'object' || Array.isArray(item))) throw new HttpError(400, `Invalid ${key}`);
    return value as Record<string, unknown>[];
  };
  const prompt = string(data.prompt, 'prompt');
  if (prompt.length > 200_000) throw new HttpError(400, 'Prompt too large');
  if (data.compactedSummary !== undefined && (typeof data.compactedSummary !== 'string' || data.compactedSummary.length > 200_000)) throw new HttpError(400, 'Invalid compactedSummary');
  if (data.history !== undefined) {
    if (!Array.isArray(data.history) || data.history.length > 200) throw new HttpError(400, 'Invalid history');
    for (const item of data.history) {
      if (!item || typeof item !== 'object' || Array.isArray(item) || !['user', 'assistant'].includes(item.role) ||
        typeof item.content !== 'string' || item.content.length > 500_000 ||
        (item.messageId !== undefined && (typeof item.messageId !== 'string' || item.messageId.length > 64)) ||
        (item.toolSummary !== undefined && (typeof item.toolSummary !== 'string' || item.toolSummary.length > 8_000))) throw new HttpError(400, 'Invalid history message');
    }
  }
  if (data.executionMode !== undefined && data.executionMode !== 'WORKSPACE_WRITE' && data.executionMode !== 'READ_ONLY') throw new HttpError(400, 'Invalid executionMode');
  const mainAgent = data.mainAgent ?? {};
  if (!mainAgent || typeof mainAgent !== 'object' || Array.isArray(mainAgent)) throw new HttpError(400, 'Invalid mainAgent');
  for (const [key, value] of Object.entries(mainAgent)) {
    if (['model', 'provider', 'systemPrompt', 'baseUrl', 'apiKey'].includes(key) && typeof value !== 'string') throw new HttpError(400, `Invalid mainAgent.${key}`);
    if (key === 'baseUrl' && value.trim()) httpUrl(value.trim());
    if (key === 'contextWindow' && (!Number.isSafeInteger(value) || value <= 0)) throw new HttpError(400, 'Invalid mainAgent.contextWindow');
    if (key === 'mcpCodes' && value !== undefined && (!Array.isArray(value) || value.some(code => typeof code !== 'string'))) throw new HttpError(400, 'Invalid mainAgent.mcpCodes');
  }
  const inputFiles = array('inputFiles');
  for (const file of inputFiles) {
    if (file.fileId !== undefined) string(file.fileId, 'inputFiles.fileId');
    const fileName = string(file.fileName, 'inputFiles.fileName');
    if (fileName.includes('/') || fileName.includes('\\') || fileName.includes('\0') || ['.', '..'].includes(fileName)) throw new HttpError(400, 'Invalid input filename');
    httpUrl(string(file.downloadUrl, 'inputFiles.downloadUrl'));
    if (file.targetPath !== undefined && (typeof file.targetPath !== 'string' || !file.targetPath.startsWith('/workspace/uploads/') || file.targetPath.split('/').includes('..'))) throw new HttpError(400, 'Invalid input targetPath');
  }
  const restoreFiles = array('restoreFiles');
  for (const file of restoreFiles) {
    if (file.fileId !== undefined) string(file.fileId, 'restoreFiles.fileId');
    const fileName = string(file.fileName, 'restoreFiles.fileName');
    if (fileName.includes('/') || fileName.includes('\\') || fileName.includes('\0') || ['.', '..'].includes(fileName)) throw new HttpError(400, 'Invalid restore filename');
    httpUrl(string(file.downloadUrl, 'restoreFiles.downloadUrl'));
    if (file.targetPath !== undefined && (typeof file.targetPath !== 'string'
      || (!file.targetPath.startsWith('/workspace/uploads/') && !file.targetPath.startsWith('/workspace/outputs/'))
      || file.targetPath.split('/').includes('..'))) throw new HttpError(400, 'Invalid restore targetPath');
  }
  const authorizedSkills = array('authorizedSkills');
  for (const skill of authorizedSkills) {
    string(skill.skillKey, 'skillKey'); string(skill.skillMd, 'skillMd');
    for (const key of ['skillName', 'description', 'whenToUse']) if (skill[key] !== undefined && typeof skill[key] !== 'string') throw new HttpError(400, `Invalid skill.${key}`);
    if (skill.riskLevel !== undefined && !['LOW', 'MEDIUM', 'HIGH'].includes(String(skill.riskLevel))) throw new HttpError(400, 'Invalid skill.riskLevel');
    if (skill.packageUrl !== undefined) httpUrl(string(skill.packageUrl, 'packageUrl'));
    if (skill.packageSha256 !== undefined && (typeof skill.packageSha256 !== 'string' || !/^[a-f0-9]{64}$/.test(skill.packageSha256))) throw new HttpError(400, 'Invalid skill.packageSha256');
    if (skill.hasScripts !== undefined && typeof skill.hasScripts !== 'boolean') throw new HttpError(400, 'Invalid skill.hasScripts');
    if (skill.allowWebFetch !== undefined && typeof skill.allowWebFetch !== 'boolean') throw new HttpError(400, 'Invalid skill.allowWebFetch');
    if (skill.fileCount !== undefined && (!Number.isSafeInteger(skill.fileCount) || Number(skill.fileCount) < 0)) throw new HttpError(400, 'Invalid skill.fileCount');
  }
  try { new DynamicSkillRegistry(authorizedSkills as unknown as ChatRequest['authorizedSkills'], () => undefined); }
  catch (error) { throw new HttpError(400, errorMessage(error)); }
  const authorizedMcpServers = array('authorizedMcpServers').map(server => ({ ...server }));
  const authorizedSubagents = array('authorizedSubagents');
  for (const [resources, key] of [[authorizedMcpServers, 'mcpCode'], [authorizedSubagents, 'agentCode']] as const) {
    const seen = new Set<string>();
    for (const item of resources) {
      const code = string(item[key], key);
      if (!/^[A-Za-z0-9_-]{1,100}$/.test(code) || seen.has(code)) throw new HttpError(400, `Invalid or duplicate ${key}`);
      seen.add(code);
      buildOutboundAuthHeaders(item as OutboundAuth, 'validation-only');
    }
  }
  for (const server of authorizedMcpServers) {
    httpUrl(string(server.endpoint, 'MCP endpoint'));
    if (server.transport !== undefined && !['SSE', 'STREAMABLE_HTTP'].includes(String(server.transport))) throw new HttpError(400, 'Invalid MCP transport');
    if (server.tools !== undefined) {
      if (!Array.isArray(server.tools)) throw new HttpError(400, 'Invalid MCP tools');
      server.tools = server.tools.flatMap(tool => {
        if (!tool || typeof tool !== 'object' || Array.isArray(tool) || typeof tool.name !== 'string' || !tool.name.trim()) return [];
        const { name, description, inputSchema } = tool;
        return [{ name: name.trim(), ...(typeof description === 'string' ? { description } : {}),
          ...(inputSchema && typeof inputSchema === 'object' && !Array.isArray(inputSchema) ? { inputSchema } : {}) }];
      });
    }
  }
  for (const agent of authorizedSubagents) {
    if (!['CONFIG', 'EXTERNAL'].includes(String(agent.type))) throw new HttpError(400, 'Invalid subagent type');
    if (agent.type === 'EXTERNAL') {
      if (!['A2A', 'MCP', 'HTTP_SSE'].includes(String(agent.protocol))) throw new HttpError(400, 'Invalid external protocol');
      if (agent.protocol !== 'MCP' || agent.endpoint !== undefined) httpUrl(string(agent.endpoint, 'Subagent endpoint'));
      else if (!authorizedMcpServers.some(server => server.mcpCode === agent.mcpCode) || typeof agent.toolName !== 'string' || !agent.toolName.trim()) throw new HttpError(400, 'MCP subagent requires an endpoint or an authorized mcpCode and toolName');
      if (agent.toolName !== undefined) string(agent.toolName, 'Subagent toolName');
      if (agent.transport !== undefined && !['SSE', 'STREAMABLE_HTTP'].includes(String(agent.transport))) throw new HttpError(400, 'Invalid subagent MCP transport');
    }
    if (agent.shareSandbox !== undefined && typeof agent.shareSandbox !== 'boolean') throw new HttpError(400, 'Invalid shareSandbox');
    for (const key of ['skillKeys', 'mcpCodes', 'allowedTools']) if (agent[key] !== undefined && (!Array.isArray(agent[key]) || (agent[key] as unknown[]).some(value => typeof value !== 'string'))) throw new HttpError(400, `Invalid subagent ${key}`);
    for (const key of ['systemPrompt', 'model', 'description', 'modelProvider', 'baseUrl', 'apiKey']) if (agent[key] !== undefined && typeof agent[key] !== 'string') throw new HttpError(400, `Invalid subagent ${key}`);
    if (typeof agent.baseUrl === 'string' && agent.baseUrl.trim()) httpUrl(agent.baseUrl.trim());
    if (agent.contextWindow !== undefined && (!Number.isSafeInteger(agent.contextWindow) || Number(agent.contextWindow) <= 0)) throw new HttpError(400, 'Invalid subagent contextWindow');
  }
  if (data.filePresignCallback !== undefined) httpUrl(string(data.filePresignCallback, 'filePresignCallback'));
  if (data.outputUploadCallback !== undefined) httpUrl(string(data.outputUploadCallback, 'outputUploadCallback'));
  if (data.memoryEnabled !== undefined && typeof data.memoryEnabled !== 'boolean') throw new HttpError(400, 'Invalid memoryEnabled');
  if (data.webFetchAllowed !== undefined && typeof data.webFetchAllowed !== 'boolean') throw new HttpError(400, 'Invalid webFetchAllowed');
  if (data.memoryCallback !== undefined) httpUrl(string(data.memoryCallback, 'memoryCallback'));
  const userMemories = data.userMemories === undefined ? undefined : parseMemories(data.userMemories, 'userMemories', 100);
  return { prompt, inputFiles, restoreFiles, mainAgent, authorizedSkills, authorizedMcpServers, authorizedSubagents, history: data.history, compactedSummary: data.compactedSummary,
    executionMode: data.executionMode ?? 'WORKSPACE_WRITE', webFetchAllowed: data.webFetchAllowed, outputUploadCallback: data.outputUploadCallback, filePresignCallback: data.filePresignCallback,
    memoryEnabled: data.memoryEnabled, memoryCallback: data.memoryCallback, userMemories } as unknown as ChatRequest;
}

export function parseMemoryExtractRequest(body: unknown): MemoryExtractRequest {
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw new HttpError(400, 'Request must be an object');
  const data = body as Record<string, unknown>;
  for (const key of ['userPrompt', 'assistantReply'] as const) {
    if (typeof data[key] !== 'string' || !data[key].trim() || data[key].length > 500_000) throw new HttpError(400, `Invalid ${key}`);
  }
  const { mainAgent } = parseChatRequest({ prompt: 'extract-memory', mainAgent: data.mainAgent });
  return { mainAgent, userPrompt: data.userPrompt as string, assistantReply: data.assistantReply as string,
    existingMemories: data.existingMemories === undefined ? [] : parseMemories(data.existingMemories, 'existingMemories', 60) };
}

export function parseAnswerRequest(body: unknown): { questionId: string; response: UserQuestionResponse } {
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw new HttpError(400, 'Request must be an object');
  const data = body as Record<string, unknown>;
  if (typeof data.questionId !== 'string' || !data.questionId.trim() || data.questionId.length > 128) throw new HttpError(400, 'Invalid questionId');
  const skipped = data.skipped === true;
  const answers: UserQuestionAnswer[] = [];
  if (data.answers !== undefined) {
    if (!Array.isArray(data.answers) || data.answers.length > 10) throw new HttpError(400, 'Invalid answers');
    for (const item of data.answers) {
      if (!item || typeof item !== 'object' || Array.isArray(item)) throw new HttpError(400, 'Invalid answer entry');
      const rec = item as Record<string, unknown>;
      if (typeof rec.id !== 'string' || !rec.id.trim() || rec.id.length > 128) throw new HttpError(400, 'Invalid answer id');
      const selected: string[] = [];
      if (rec.selected !== undefined) {
        if (!Array.isArray(rec.selected) || rec.selected.length > 50 || rec.selected.some(v => typeof v !== 'string' || v.length > 2_000)) {
          throw new HttpError(400, 'Invalid answer selected');
        }
        selected.push(...(rec.selected as string[]));
      }
      if (rec.custom !== undefined && (typeof rec.custom !== 'string' || rec.custom.length > 10_000)) {
        throw new HttpError(400, 'Invalid answer custom');
      }
      answers.push({ id: rec.id.trim(), selected, ...(typeof rec.custom === 'string' && rec.custom.trim() ? { custom: rec.custom.trim() } : {}) });
    }
  }
  return { questionId: data.questionId.trim(), response: { answers, ...(skipped ? { skipped: true } : {}) } };
}

export function parseSteerRequest(body: unknown): { prompt: string } {
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw new HttpError(400, 'Request must be an object');
  const data = body as Record<string, unknown>;
  if (typeof data.prompt !== 'string' || !data.prompt.trim()) throw new HttpError(400, 'Missing or invalid prompt');
  if (data.prompt.length > 20_000) throw new HttpError(400, 'Steer prompt too large');
  return { prompt: data.prompt.trim() };
}

export function parseCompactRequest(body: unknown): CompactRequest {
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw new HttpError(400, 'Request must be an object');
  const data = body as Record<string, unknown>;
  if (data.compactedSummary !== undefined && (typeof data.compactedSummary !== 'string' || data.compactedSummary.length > 200_000)) throw new HttpError(400, 'Invalid compactedSummary');
  if (data.history !== undefined) {
    if (!Array.isArray(data.history) || data.history.length > 200) throw new HttpError(400, 'Invalid history');
    for (const item of data.history) {
      if (!item || typeof item !== 'object' || Array.isArray(item) || !['user', 'assistant'].includes(item.role) ||
        typeof item.content !== 'string' || item.content.length > 500_000 ||
        (item.messageId !== undefined && (typeof item.messageId !== 'string' || item.messageId.length > 64)) ||
        (item.toolSummary !== undefined && (typeof item.toolSummary !== 'string' || item.toolSummary.length > 8_000))) throw new HttpError(400, 'Invalid history message');
    }
  }
  const mainAgent = data.mainAgent ?? {};
  if (!mainAgent || typeof mainAgent !== 'object' || Array.isArray(mainAgent)) throw new HttpError(400, 'Invalid mainAgent');
  for (const [key, value] of Object.entries(mainAgent)) {
    if (['model', 'provider', 'systemPrompt', 'baseUrl', 'apiKey'].includes(key) && typeof value !== 'string') throw new HttpError(400, `Invalid mainAgent.${key}`);
    if (key === 'baseUrl' && typeof value === 'string' && value.trim()) httpUrl(value.trim());
    if (key === 'contextWindow' && (!Number.isSafeInteger(value) || Number(value) <= 0)) throw new HttpError(400, 'Invalid mainAgent.contextWindow');
  }
  return {
    history: data.history as CompactRequest['history'],
    compactedSummary: data.compactedSummary as string | undefined,
    mainAgent: mainAgent as CompactRequest['mainAgent']
  };
}

export function createGateway(options: GatewayOptions): { server: Server; close(): Promise<void> } {
  if (Buffer.byteLength(options.jwt.secret) < 32 || !options.jwt.issuer) throw new Error('Set a >=32-byte internal JWT secret and issuer');
  const sessions = new Map<string, SessionState>();
  const python = options.pythonEnv ?? pythonEnv;
  const adminRuns = new Map<AbortController, Promise<unknown>>();
  const extractor = new MemoryExtractor({ mode: options.driver.mode === 'mock' ? 'mock' : 'embedded' });
  const extractionRuns = new Map<AbortController, Promise<unknown>>();
  const server = createServer(async (req, res) => {
    try {
      const path = new URL(req.url ?? '/', 'http://localhost').pathname;
      if (path === '/health' && req.method === 'GET') {
        res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify({ status: 'ok', runtimeMode: options.driver.mode, sandboxMode: options.sandboxMode })); return;
      }
      const admin = /^\/internal\/runtime\/python\/(packages|install|uninstall)$/.exec(path);
      if (admin) {
        const token = req.headers['x-internal-user-token'];
        const claims = verifyInternalJwt(typeof token === 'string' ? token : undefined, 'admin-python-deps', options.jwt);
        if (claims.scope !== 'admin:python-deps') throw new HttpError(403, 'Required scope: admin:python-deps');
        const action = admin[1];
        if (req.method !== (action === 'packages' ? 'GET' : 'POST')) throw new HttpError(405, 'Method not allowed');
        let values: string[] = [];
        if (action !== 'packages') {
          if (!req.headers['content-type']?.startsWith('application/json')) throw new HttpError(415, 'Expected application/json');
          const body = await readBody(req, options.maxBodyBytes ?? 6 * 1024 * 1024);
          const key = action === 'install' ? 'specs' : 'packages';
          if (!body || typeof body !== 'object' || Array.isArray(body) || Object.keys(body).some(field => field !== key) ||
            !Array.isArray((body as Record<string, unknown>)[key])) throw new HttpError(400, `Expected { ${key}: string[] }`);
          values = (body as Record<string, string[]>)[key]!;
        }
        const controller = new AbortController();
        res.on('close', () => { if (!res.writableEnded) controller.abort(); });
        const operation = action === 'packages' ? python.listPackages() : action === 'install' ? python.installPackages(values, controller.signal) : python.uninstallPackages(values, controller.signal);
        adminRuns.set(controller, operation);
        try {
          const result = await operation;
          res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify(result));
        } finally { adminRuns.delete(controller); }
        return;
      }
      // Keep the established internal prefix and expose the design's extraction URL as an alias.
      const match = /^\/internal\/v1\/sessions\/([A-Za-z0-9_-]{1,128})(?:\/(chat|cancel|answer|steer|compact|extract-memory))?$/.exec(path) ??
        /^\/v1\/sessions\/([A-Za-z0-9_-]{1,128})\/(extract-memory)$/.exec(path);
      if (!match) throw new HttpError(404, 'Not found');
      const sessionId = match[1]!;
      const token = req.headers['x-internal-user-token'];
      const jwt = typeof token === 'string' ? token : undefined;
      const claims = verifyInternalJwt(jwt, sessionId, options.jwt);
      const owner = String(claims.userId);
      let state = sessions.get(sessionId);
      if (state && state.userId !== owner) throw new HttpError(403, 'Session belongs to another user');
      if (req.method === 'POST' && match[2] === 'extract-memory') {
        if (!req.headers['content-type']?.startsWith('application/json')) throw new HttpError(415, 'Expected application/json');
        const request = parseMemoryExtractRequest(await readBody(req, options.maxBodyBytes ?? 6 * 1024 * 1024));
        state = sessions.get(sessionId);
        if (state && state.userId !== owner) throw new HttpError(403, 'Session belongs to another user');
        state ??= { userId: owner, lastUsed: Date.now(), steeringQueue: [] };
        state.lastUsed = Date.now();
        sessions.set(sessionId, state);
        // Independent of the chat controller: extraction cannot reserve or block the main response.
        const controller = new AbortController();
        res.on('close', () => { if (!res.writableEnded) controller.abort(); });
        const operation = extractor.extract(request, controller.signal);
        extractionRuns.set(controller, operation);
        try {
          const result = await operation;
          if (!res.destroyed) res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify(result));
        } finally { extractionRuns.delete(controller); }
        return;
      }
      if (req.method === 'POST' && match[2] === 'cancel') {
        if (state?.pendingQuestion) {
          clearTimeout(state.pendingQuestion.timer);
          state.pendingQuestion.reject(new Error('Session cancelled'));
          state.pendingQuestion = undefined;
        }
        if (state?.controller) {
          state.abortReason ??= 'USER_CANCEL';
          state.controller.abort();
        }
        res.writeHead(202, { 'Content-Type': 'application/json' }).end(JSON.stringify({ status: state?.controller ? 'cancelling' : 'idle' })); return;
      }
      if (req.method === 'POST' && match[2] === 'answer') {
        if (!req.headers['content-type']?.startsWith('application/json')) throw new HttpError(415, 'Expected application/json');
        const { questionId, response: answerResponse } = parseAnswerRequest(await readBody(req, options.maxBodyBytes ?? 6 * 1024 * 1024));
        const live = sessions.get(sessionId);
        if (!live?.pendingQuestion || live.pendingQuestion.questionId !== questionId) {
          throw new HttpError(409, 'No matching pending question for this session');
        }
        live.pendingQuestion.resolve(answerResponse);
        res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify({ status: 'answered', questionId })); return;
      }
      if (req.method === 'POST' && match[2] === 'steer') {
        if (!req.headers['content-type']?.startsWith('application/json')) throw new HttpError(415, 'Expected application/json');
        const { prompt } = parseSteerRequest(await readBody(req, options.maxBodyBytes ?? 6 * 1024 * 1024));
        const live = sessions.get(sessionId);
        if (!live?.controller) throw new HttpError(409, 'Session does not have an active run to steer');
        if (live.steeringQueue.length >= 20) throw new HttpError(429, 'Too many pending steering messages');
        live.steeringQueue.push(prompt);
        res.writeHead(202, { 'Content-Type': 'application/json' }).end(JSON.stringify({ status: 'queued', pending: live.steeringQueue.length })); return;
      }
      if (req.method === 'POST' && match[2] === 'compact') {
        if (!req.headers['content-type']?.startsWith('application/json')) throw new HttpError(415, 'Expected application/json');
        if (!options.driver.compact) throw new HttpError(501, 'Driver does not support manual compaction');
        if (state?.controller) throw new HttpError(409, 'Cannot compact while session has an active run');
        const compactReq = parseCompactRequest(await readBody(req, options.maxBodyBytes ?? 6 * 1024 * 1024));
        state = sessions.get(sessionId);
        if (state?.controller) throw new HttpError(409, 'Cannot compact while session has an active run');
        if (state && state.userId !== owner) throw new HttpError(403, 'Session belongs to another user');
        state ??= { userId: owner, lastUsed: Date.now(), steeringQueue: [] };
        sessions.set(sessionId, state);
        const compactController = new AbortController();
        state.controller = compactController;
        res.on('close', () => { if (!res.writableEnded) compactController.abort(); });
        const compactPromise = (async () => {
          try {
            const result = await options.driver.compact!(compactReq, compactController.signal);
            if (!res.writableEnded) res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify(result));
          } finally {
            state!.controller = undefined;
            state!.lastUsed = Date.now();
          }
        })();
        state.done = compactPromise.catch(() => {});
        await compactPromise;
        return;
      }
      if (req.method === 'DELETE' && !match[2]) {
        if (state?.pendingQuestion) {
          clearTimeout(state.pendingQuestion.timer);
          state.pendingQuestion.reject(new Error('Session deleted'));
          state.pendingQuestion = undefined;
        }
        if (state?.controller) {
          state.abortReason ??= 'USER_CANCEL';
          state.controller.abort();
        }
        await state?.done;
        await options.sandboxProvider.destroy(owner, sessionId); sessions.delete(sessionId);
        res.writeHead(204).end(); return;
      }
      if (req.method !== 'POST' || match[2] !== 'chat') throw new HttpError(405, 'Method not allowed');
      if (!req.headers['content-type']?.startsWith('application/json')) throw new HttpError(415, 'Expected application/json');
      if (state?.controller) throw new HttpError(409, 'Session already has an active run');
      const request = parseChatRequest(await readBody(req, options.maxBodyBytes ?? 6 * 1024 * 1024));
      // The body may arrive concurrently: reserve the session only after rechecking the live map.
      state = sessions.get(sessionId);
      if (state?.controller) throw new HttpError(409, 'Session already has an active run');
      if (state && state.userId !== owner) throw new HttpError(403, 'Session belongs to another user');
      state ??= { userId: owner, lastUsed: Date.now(), steeringQueue: [] };
      state.steeringQueue = [];
      sessions.set(sessionId, state);
      const controller = new AbortController(); state.controller = controller; state.abortReason = undefined;
      const triggerAbort = (reason: AbortReason): void => {
        if (!state!.abortReason) state!.abortReason = reason;
        controller.abort();
      };
      res.writeHead(200, { 'Content-Type': 'text/event-stream; charset=utf-8', 'Cache-Control': 'no-cache', Connection: 'keep-alive', 'X-Accel-Buffering': 'no' }); res.flushHeaders();
      let sequence = 0;
      const emit: Emit = (event, data) => {
        if (res.destroyed || res.writableEnded) return;
        if (res.writableLength > 1024 * 1024) { triggerAbort('BACKPRESSURE'); res.destroy(); return; }
        res.write(`id: ${++sequence}\nevent: ${event}\ndata: ${JSON.stringify({ ...data, event, sessionId, traceId: claims.traceId })}\n\n`);
      };
      res.on('close', () => { if (!res.writableEnded) triggerAbort('CLIENT_DISCONNECT'); });
      const heartbeat = setInterval(() => { if (!res.destroyed && !res.writableEnded) res.write(': keep-alive\n\n'); }, 15_000);
      const configuredTimeout = Number(process.env.GATEWAY_RUN_TIMEOUT_MS);
      const runTimeoutMs = options.runTimeoutMs ?? (Number.isSafeInteger(configuredTimeout) && configuredTimeout > 0 && configuredTimeout <= 2_147_483_647 ? configuredTimeout : 1_800_000);
      const deadline = setTimeout(() => triggerAbort('TIMEOUT'), runTimeoutMs);
      const started = Date.now();
      const current = state;
      const run = (async () => {
        let releaseSandbox: (() => void) | undefined;
        try {
          const sandbox = await options.sandboxProvider.create(owner, sessionId);
          releaseSandbox = sandbox.retain?.();
          controller.signal.throwIfAborted();
          emit('session.started', { sandboxId: sandbox.id });
          if (request.restoreFiles?.length && sandbox.restoreWorkspaceFiles) {
            await sandbox.restoreWorkspaceFiles(request.restoreFiles, controller.signal, { 'X-Internal-User-Token': jwt! });
          }
          await sandbox.injectInputFiles(request.inputFiles, controller.signal, { 'X-Internal-User-Token': jwt! });
          const askUser = async (questions: UserQuestionItem[], spanId: string, signal: AbortSignal): Promise<UserQuestionResponse> => {
            signal.throwIfAborted();
            if (current.pendingQuestion) {
              clearTimeout(current.pendingQuestion.timer);
              current.pendingQuestion.reject(new Error('Superseded by a new question'));
              current.pendingQuestion = undefined;
            }
            const questionId = randomUUID();
            const timeoutMs = 300_000;
            emit('user.question', {
              questionId,
              spanId,
              questions,
              timeoutSeconds: Math.round(timeoutMs / 1000)
            });
            return await new Promise<UserQuestionResponse>((resolve, reject) => {
              const onAbort = (): void => {
                const pending = current.pendingQuestion;
                if (pending?.questionId === questionId) {
                  clearTimeout(pending.timer);
                  current.pendingQuestion = undefined;
                }
                reject(new Error('Session cancelled while waiting for user answer'));
              };
              const timer = setTimeout(() => {
                signal.removeEventListener('abort', onAbort);
                if (current.pendingQuestion?.questionId === questionId) {
                  current.pendingQuestion = undefined;
                }
                resolve({ answers: [], skipped: true });
              }, timeoutMs);
              timer.unref?.();
              signal.addEventListener('abort', onAbort, { once: true });
              current.pendingQuestion = {
                questionId,
                timer,
                resolve: answer => {
                  clearTimeout(timer);
                  signal.removeEventListener('abort', onAbort);
                  current.pendingQuestion = undefined;
                  resolve(answer);
                },
                reject: err => {
                  clearTimeout(timer);
                  signal.removeEventListener('abort', onAbort);
                  current.pendingQuestion = undefined;
                  reject(err);
                }
              };
            });
          };
          const drainSteering = (): string[] => {
            if (!current.steeringQueue.length) return [];
            return current.steeringQueue.splice(0, current.steeringQueue.length);
          };
          const result = await options.driver.run({ sessionId, claims, jwt: jwt!, request, sandbox, sandboxProvider: options.sandboxProvider, signal: controller.signal, emit, askUser, drainSteering });
          controller.signal.throwIfAborted();
          const failedArtifacts: FailedArtifact[] = [];
          const reportOutputError = (title: string, error: unknown, fileName?: string, sandboxPath?: string): void => {
            // JSON parse errors can quote callback response bytes. Never log the raw error or credentials.
            let message = error instanceof SyntaxError ? 'Invalid output callback JSON' : errorMessage(error);
            const secrets = [jwt, options.jwt.secret, request.mainAgent.apiKey, process.env.LLM_API_KEY, process.env.DEEPSEEK_API_KEY,
              ...request.authorizedMcpServers.map(server => server.authSecret),
              ...request.authorizedSubagents.flatMap(agent => [agent.authSecret, agent.apiKey])];
            for (const secret of secrets) if (secret?.trim()) {
              message = message.split(secret.trim()).join('[redacted]');
              title = title.split(secret.trim()).join('[redacted]');
            }
            message = redactSignedUrls(message);
            console.error('Output artifact failed:', { sessionId, error: message });
            failedArtifacts.push({ fileName: fileName || title, ...(sandboxPath ? { sandboxPath } : {}), error: message });
            emit('plan.step', { title, status: 'FAILED', error: message });
          };
          let outputFiles: OutputFile[] = [];
          try {
            outputFiles = await sandbox.collectOutputFiles((path, error) => {
              const name = path.split('/').at(-1) || path;
              reportOutputError('产物读取失败：' + name, error, name, path);
            });
          } catch (error) { reportOutputError('产物收集失败', error, 'outputs', '/workspace/outputs'); }
          for (const file of outputFiles) {
            controller.signal.throwIfAborted();
            try {
              let uploaded: unknown;
              if (request.outputUploadCallback) {
                const blob = sandbox.openFileBlob
                  ? await sandbox.openFileBlob(file.sandboxPath)
                  : new Blob([new Uint8Array(await sandbox.readFile(file.sandboxPath))]);
                const form = new FormData();
                form.set('sessionId', sessionId);
                form.set('userId', String(claims.userId));
                form.set('traceId', claims.traceId);
                form.set('fileName', file.fileName);
                form.set('sandboxPath', file.sandboxPath);
                form.set('size', String(file.size));
                form.set('sha256', file.sha256);
                form.set('file', blob, file.fileName);
                const response = await fetch(httpUrl(request.outputUploadCallback), {
                  method: 'POST',
                  headers: { 'X-Internal-User-Token': jwt! },
                  body: form,
                  signal: AbortSignal.any([controller.signal, AbortSignal.timeout(120_000)]),
                  redirect: 'error'
                });
                uploaded = await readRemoteJson(response);
              }
              const callback = uploaded as { code?: number | string; success?: boolean; msg?: string; message?: string; fileId?: string | number; data?: { fileId?: string | number } } | undefined;
              let resolvedFileId: string | number | undefined = file.sha256;
              if (request.outputUploadCallback) {
                const rawId = callback?.fileId ?? callback?.data?.fileId;
                const badCode = callback?.code !== undefined && ![0, 200, '0', '200'].includes(callback.code);
                if (badCode || callback?.success === false || rawId === undefined || rawId === null || String(rawId).trim() === '') {
                  throw new Error(callback?.msg || callback?.message || 'Output callback did not return a valid fileId');
                }
                resolvedFileId = rawId;
              }
              emit('file.output', { ...file, fileId: resolvedFileId, ...(uploaded ? { upload: uploaded } : {}) });
            } catch (error) { reportOutputError('产物回传失败：' + file.fileName, error, file.fileName, file.sandboxPath); }
          }
          controller.signal.throwIfAborted();
          const configuredWindow = Number(process.env.LLM_CONTEXT_WINDOW ?? 131072);
          emit('session.completed', { messageId: randomUUID(), promptTokens: result.promptTokens, completionTokens: result.completionTokens,
            status: result.status ?? 'SUCCESS', content: result.content ?? result.text,
            steps: result.steps ?? 0, llmMs: result.llmMs ?? 0, toolMs: result.toolMs ?? 0,
            ttftMs: result.ttftMs ?? 0, decodeMs: result.decodeMs ?? 0, cacheReadTokens: result.cacheReadTokens ?? 0,
            cacheReadReported: result.cacheReadReported === true,
            contextWindow: result.contextWindow ?? (Number.isSafeInteger(configuredWindow) && configuredWindow > 0 ? configuredWindow : 131072),
            ...(result.usageBreakdown?.length ? { usageBreakdown: result.usageBreakdown } : {}),
            ...(failedArtifacts.length ? { failedArtifacts } : {}),
            costMs: Date.now() - started });
        } catch (error) {
          const reason = current.abortReason;
          const code = !controller.signal.aborted
            ? 'EXECUTION_ERROR'
            : reason === 'TIMEOUT'
              ? 'TIMEOUT'
              : reason === 'BACKPRESSURE'
                ? 'BACKPRESSURE'
                : 'CANCELLED';
          const message = !controller.signal.aborted
            ? errorMessage(error)
            : reason === 'TIMEOUT'
              ? `任务执行超时（已达到 ${Math.round(runTimeoutMs / 1000)} 秒上限）`
              : reason === 'BACKPRESSURE'
                ? '流式输出积压超限，连接已断开'
                : 'Session cancelled';
          emit('session.error', { code, ...(reason ? { reason } : {}), message });
        }
        finally {
          if (current.pendingQuestion) {
            clearTimeout(current.pendingQuestion.timer);
            current.pendingQuestion.reject(new Error('Session ended'));
            current.pendingQuestion = undefined;
          }
          current.steeringQueue = [];
          current.abortReason = undefined;
          releaseSandbox?.(); clearTimeout(deadline); clearInterval(heartbeat); current.controller = undefined; current.lastUsed = Date.now(); res.end();
        }
      })();
      current.done = run; await run;
    } catch (error) {
      if (res.headersSent) { res.end(); return; }
      const status = error instanceof HttpError ? error.status : error instanceof TypeError ? 400 : 500;
      res.writeHead(status, { 'Content-Type': 'application/json' }).end(JSON.stringify({ error: status === 500 ? 'Internal gateway error' : errorMessage(error) }));
    }
  });
  const cleanup = setInterval(() => {
    for (const [sessionId, state] of sessions) if (!state.controller && Date.now() - state.lastUsed >= (options.idleTtlMs ?? 900_000)) {
      // Reserve during asynchronous cleanup so another request cannot reuse a disappearing sandbox.
      state.controller = new AbortController();
      state.done = options.sandboxProvider.destroy(state.userId, sessionId).then(() => { sessions.delete(sessionId); }, error => { state.controller = undefined; console.error('Sandbox cleanup failed:', errorMessage(error)); });
    }
  }, Math.min(options.idleTtlMs ?? 900_000, 60_000)); cleanup.unref();
  return { server, async close() {
    clearInterval(cleanup);
    for (const state of sessions.values()) state.controller?.abort();
    for (const controller of adminRuns.keys()) controller.abort();
    for (const controller of extractionRuns.keys()) controller.abort();
    await Promise.allSettled(adminRuns.values());
    await Promise.allSettled(extractionRuns.values());
    await Promise.allSettled([...sessions.values()].flatMap(state => state.done ? [state.done] : []));
    server.closeAllConnections();
    await new Promise<void>(resolve => server.close(() => resolve()));
    await options.sandboxProvider.close(); sessions.clear();
  } };
}
