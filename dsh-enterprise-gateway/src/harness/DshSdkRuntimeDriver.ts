import { spawn } from 'node:child_process';
import { createInterface } from 'node:readline';
import { mkdir, mkdtemp, rm, writeFile } from 'node:fs/promises';
import { join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { createEnterpriseBridge } from './enterpriseBridge.js';
import { EmbeddedOrchestratorDriver } from './EmbeddedOrchestratorDriver.js';
import { errorMessage } from '../types.js';
import type { HarnessRuntimeDriver, RunContext, RunResult } from './HarnessRuntimeDriver.js';

export interface DshOptions { command?: string; args?: string[]; runtimeRoot?: string; timeoutMs?: number; env?: Record<string, string> }
/** Wire-compatible with @deepseek-ai/dsh-sdk-protocol, without importing the read-only monorepo. */
export class DshSdkRuntimeDriver implements HarnessRuntimeDriver {
  readonly mode = 'sdk';
  constructor(private readonly options: DshOptions = {}) {}
  async run(context: RunContext): Promise<RunResult> {
    context.signal.throwIfAborted();
    const root = resolve(this.options.runtimeRoot ?? '.runtime');
    await mkdir(root, { recursive: true, mode: 0o700 });
    const directory = await mkdtemp(join(root, 'sdk-'));
    const bridge = await createEnterpriseBridge(context, new EmbeddedOrchestratorDriver());
    const config = { endpoint: bridge.endpoint, capability: bridge.capability };
    const plugin = (file: string): string => fileURLToPath(new URL(`../../plugins/cordis-enterprise-bridge/${file}.js`, import.meta.url));
    const patchPath = join(directory, 'enterprise.patch.yml');
    const disabled = ['skill-filesystem', 'subagent-spawn-in-process', 'subagent-fork-in-process', 'tool-subagent', 'tool-subagent-fork',
      'tool-plugin-manager', 'tool-agent-team', 'tool-subagent-control', 'tool-jobs', 'tool-pwsh', 'tool-workflow', 'tool-web', 'tool-cordis',
      'tool-document', 'tool-schedule', 'tool-fs-search', 'tool-bash', 'tool-ask-user', 'workspace-dependencies', 'mcp-manager', 'upstream-skills',
      'skill-office', 'creation-recommendations', 'plugin-recommendations', 'schedule', 'agent-instructions'];
    // JSON is valid YAML. Replacing the provider row prevents duplicate Cordis fs/subprocess services.
    const patch: unknown[] = [
      ...disabled.map(id => ({ id, disabled: true })),
      { id: 'fs-sandbox', name: plugin('fs'), config },
      { id: 'subprocess', name: plugin('subprocess'), config },
      { id: 'system-prompt', config: { personaPrefix: context.request.mainAgent.systemPrompt ?? '你是企业智能主脑，使用授权工具完成任务。' } },
      { id: 'sdk-jsonrpc-server', config: { maxTokensAsSuccess: false } },
      { insert: [
        { id: 'enterprise-skills', name: plugin('skills'), config },
        { id: 'enterprise-tools', name: plugin('tools'), config: { ...config, mcpCodes: context.request.authorizedMcpServers.map(server => server.mcpCode) } },
        { id: 'enterprise-subagents', name: plugin('subagents'), config: { ...config, agentCodes: context.request.authorizedSubagents.map(agent => agent.agentCode) } },
        ...context.request.authorizedSubagents.map((agent, index) => ({ id: `enterprise-delegate-${index}`, name: '@deepseek-ai/dsh-tool-subagent',
          config: { provider: `enterprise-${agent.agentCode}`, toolName: `delegate_${agent.agentCode.replace(/-/g, '_')}`, maxDepth: 'provider-managed' } }))
      ] }
    ];
    await writeFile(patchPath, JSON.stringify(patch), { mode: 0o600 });
    const child = spawn(this.options.command ?? process.env.DSH_COMMAND ?? 'dsh', [...(this.options.args ?? []), '--profile', 'sdk', '--patch', patchPath], {
      cwd: context.sandbox.workspacePath, stdio: ['pipe', 'pipe', 'pipe'], detached: process.platform !== 'win32',
      env: { PATH: '/usr/local/bin:/usr/bin:/bin:/opt/homebrew/bin', HOME: directory, DSH_HOME: join(directory, 'dsh-home'),
        DEEPSEEK_API_KEY: process.env.LLM_API_KEY ?? process.env.DEEPSEEK_API_KEY, ...this.options.env }
    });
    const pending = new Map<number, { resolve: (value: unknown) => void; reject: (error: Error) => void }>();
    let nextId = 0;
    let text = '';
    let stderr = '';
    let protocolBytes = 0;
    let turnFailure: string | undefined;
    const fail = (error: Error): void => { for (const item of pending.values()) item.reject(error); pending.clear(); };
    const kill = (): void => { try { if (child.pid && process.platform !== 'win32') process.kill(-child.pid, 'SIGKILL'); else child.kill('SIGKILL'); } catch { /* Already exited. */ } };
    const abort = (): void => { fail(new Error('SDK run aborted')); kill(); };
    const configuredTimeout = Number(process.env.DSH_RUN_TIMEOUT_MS ?? process.env.GATEWAY_RUN_TIMEOUT_MS);
    const timeoutMs = this.options.timeoutMs ?? (Number.isSafeInteger(configuredTimeout) && configuredTimeout > 0 && configuredTimeout <= 2_147_483_647 ? configuredTimeout : 1_800_000);
    const timer = setTimeout(() => { fail(new Error('SDK runtime timed out')); kill(); }, timeoutMs);
    context.signal.addEventListener('abort', abort, { once: true });
    child.stderr.on('data', (data: Buffer) => { stderr = (stderr + data.toString()).slice(-8192); });
    const closed = new Promise<void>(resolve => child.once('close', () => { fail(new Error(`SDK runtime closed${stderr ? ': ' + stderr : ''}`)); resolve(); }));
    child.once('error', error => fail(error));
    child.stdin.on('error', error => fail(error));
    const lines = createInterface({ input: child.stdout });
    child.stdout.on('data', (data: Buffer) => { protocolBytes += data.length; if (protocolBytes > 32 * 1024 * 1024) { fail(new Error('SDK protocol output exceeded limit')); kill(); } });
    lines.on('line', line => {
      try {
        const message = JSON.parse(line) as { jsonrpc: string; id?: number | string; method?: string; result?: unknown; error?: unknown; params?: Record<string, unknown> };
        if (message.jsonrpc !== '2.0') throw new Error('Invalid SDK JSON-RPC version');
        if (message.id !== undefined && !message.method) {
          const item = pending.get(Number(message.id)); if (!item) return;
          pending.delete(Number(message.id));
          if (message.error) item.reject(new Error(`SDK RPC failed: ${JSON.stringify(message.error)}`)); else item.resolve(message.result);
        } else if (message.method && message.id !== undefined) {
          // Unsupported interactive host calls are explicitly refused, never auto-approved.
          child.stdin.write(JSON.stringify({ jsonrpc: '2.0', id: message.id, error: { code: -32601, message: 'Interactive host requests are unavailable' } }) + '\n');
        } else if (message.method === 'session.event' && message.params?.sessionId === context.sessionId) {
          const event = message.params.event as { type?: string; data?: Record<string, unknown> };
          if (event.type === 'assistant/message') {
            const content = (event.data?.message as { content?: { type: string; text?: string }[] })?.content;
            if (!Array.isArray(content)) throw new Error('Malformed SDK assistant message');
            const delta = content.filter(block => block.type === 'text').map(block => block.text ?? '').join('');
            text += delta; if (delta) context.emit('assistant.delta', { delta });
          } else if (event.type === 'turn/end') {
            const reason = event.data?.reason as { kind?: string };
            const value = reason?.kind;
            if (value && value !== 'completed') turnFailure = value;
          } else if (event.type === 'step/start') context.emit('plan.step', { title: 'Harness 执行步骤', ...event.data });
        } else if (message.method === 'subagent.started') context.emit('subagent.started', message.params ?? {});
        else if (message.method === 'subagent.finished') context.emit('subagent.finished', message.params ?? {});
      } catch (error) { fail(new Error(`Invalid SDK transport: ${errorMessage(error)}`)); kill(); }
    });
    const rpc = (method: string, params?: unknown): Promise<unknown> => new Promise((resolve, reject) => {
      if (context.signal.aborted || child.exitCode !== null || child.killed) { reject(new Error('SDK runtime unavailable')); return; }
      const id = ++nextId; pending.set(id, { resolve, reject });
      child.stdin.write(JSON.stringify({ jsonrpc: '2.0', id, method, params }) + '\n');
    });
    try {
      const initialized = await rpc('initialize', { cwd: '/workspace', provider: context.request.mainAgent.provider ?? 'deepseek', model: context.request.mainAgent.model ?? 'deepseek-chat' }) as { serverInfo?: { name?: string } };
      if (initialized.serverInfo?.name !== 'deepseek-harness-sdk-runtime') throw new Error('Unexpected SDK runtime identity');
      await rpc('session/prompt', { sessionId: context.sessionId, contentBlocks: [{ type: 'text', text: `${context.request.prompt}\n附件：${JSON.stringify(context.request.inputFiles.map(file => file.targetPath ?? '/workspace/uploads/' + file.fileName))}\n授权技能：${context.request.authorizedSkills.map(skill => skill.skillKey).join(', ')}。产物请写入 /workspace/outputs/。` }] });
      await rpc('session/wait', { sessionId: context.sessionId });
      if (turnFailure) throw new Error(`Harness turn ended: ${turnFailure}`);
      return { text, promptTokens: 0, completionTokens: 0 };
    } finally {
      clearTimeout(timer); context.signal.removeEventListener('abort', abort);
      child.stdin.end(); kill(); await closed; lines.close();
      await bridge.close(); await rm(directory, { recursive: true, force: true });
    }
  }
}
