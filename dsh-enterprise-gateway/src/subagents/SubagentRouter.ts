import { randomUUID } from 'node:crypto';
import { errorMessage, httpUrl, type TraceSpan } from '../types.js';
import { postRpc, readRemoteJson, redactSignedUrls, sseMessages } from '../transport.js';
import { DynamicMcpClient } from '../mcp/DynamicMcpClient.js';
import { buildOutboundAuthHeaders } from '../auth/outboundAuth.js';
import { extractMcpProgress } from '../tools/mcpPollUntil.js';
import type { HarnessRuntimeDriver, RunContext } from '../harness/HarnessRuntimeDriver.js';

export class SubagentRouter {
  constructor(private readonly context: RunContext, private readonly driver: HarnessRuntimeDriver) {}
  async dispatch(agentCode: string, prompt: string, signal = this.context.signal, trace?: TraceSpan): Promise<string> {
    const agent = this.context.request.authorizedSubagents.find(item => item.agentCode === agentCode);
    if (!agent) throw new Error(`Subagent is not authorized: ${agentCode}`);
    if ((this.context.depth ?? 0) >= 4) throw new Error('Subagent delegation depth exceeded');
    const spanId = trace?.spanId ?? randomUUID();
    const startedAt = trace?.startedAt ?? Date.now();
    const inputSummary = redactSignedUrls(prompt).slice(0, 500);
    const emit = this.context.emit;
    emit('subagent.started', { spanId, parentSpanId: trace?.parentSpanId, agentCode, agentType: agent.type, startedAt, inputSummary });
    try {
      let summary: string;
      if (agent.type === 'CONFIG') {
        const sessionId = 'sub-' + randomUUID();
        const sandbox = agent.shareSandbox ? this.context.sandbox : await this.context.sandboxProvider.create(String(this.context.claims.userId), sessionId);
        const releaseSandbox = agent.shareSandbox ? undefined : sandbox.retain?.();
        try {
          // Construct a fresh request: personal memories and their callback are main-agent-only.
          // New message history, no sibling agents and intersection-only capabilities.
          const { mainAgent } = this.context.request;
          const model = agent.model?.trim() || mainAgent.model;
          const baseUrl = agent.baseUrl?.trim();
          const inheritModel = !baseUrl || model === mainAgent.model;
          const inputFiles = agent.shareSandbox ? this.context.request.inputFiles : [];
          const authorizedMcpServers = this.context.request.authorizedMcpServers.filter(mcp => agent.mcpCodes?.includes(mcp.mcpCode));
          const authorizedSkills = this.context.request.authorizedSkills.filter(skill => (agent.skillKeys ?? []).includes(skill.skillKey));
          const webFetchAllowed = this.context.request.webFetchAllowed !== undefined
            ? authorizedSkills.some(skill => skill.allowWebFetch === true)
            : undefined;
          const filePresignCallback = inputFiles.length && authorizedMcpServers.length ? this.context.request.filePresignCallback : undefined;
          const result = await this.driver.run({ ...this.context, sessionId, sandbox, signal, depth: (this.context.depth ?? 0) + 1,
            allowedTools: (agent.allowedTools ?? ['skill_load', 'file_read', 'file_write', 'file_list', 'script_exec', 'mcp_call', 'mcp_poll_until', 'file_presign', 'mcp_fetch_file', 'web_fetch'])
              .filter(tool => (!this.context.allowedTools || this.context.allowedTools.includes(tool)) &&
                (tool !== 'file_presign' || filePresignCallback) &&
                (tool !== 'mcp_fetch_file' || authorizedMcpServers.length > 0) &&
                (tool !== 'mcp_poll_until' || authorizedMcpServers.length > 0)),
            request: { prompt, inputFiles, filePresignCallback, executionMode: this.context.request.executionMode, history: undefined, compactedSummary: undefined,
              webFetchAllowed,
              mainAgent: { model, systemPrompt: agent.systemPrompt, baseUrl: baseUrl || mainAgent.baseUrl, mcpCodes: authorizedMcpServers.map(server => server.mcpCode),
                provider: agent.modelProvider?.trim() || (inheritModel ? mainAgent.provider : undefined),
                apiKey: agent.apiKey?.trim() || (inheritModel ? mainAgent.apiKey : undefined),
                contextWindow: agent.contextWindow ?? (inheritModel ? mainAgent.contextWindow : undefined) },
              authorizedSkills,
              authorizedMcpServers, authorizedSubagents: [] },
            emit: (event, data) => { if (event !== 'assistant.delta') emit(event, { ...data, parentSpanId: data.parentSpanId ?? spanId, agentCode }); } });
          if (result.promptTokens > 0 || result.completionTokens > 0) {
            this.context.onUsage?.({
              source: 'SUBAGENT',
              sourceCode: agentCode,
              model: model || undefined,
              promptTokens: result.promptTokens,
              completionTokens: result.completionTokens,
              cacheReadTokens: result.cacheReadTokens ?? 0,
              steps: result.steps ?? 0,
              costMs: Math.max(0, Date.now() - startedAt)
            });
          }
          summary = result.text;
        } finally { releaseSandbox?.(); if (!agent.shareSandbox) await this.context.sandboxProvider.destroy(String(this.context.claims.userId), sessionId); }
      } else {
        const remoteSignal = AbortSignal.any([signal, AbortSignal.timeout(120_000)]);
        const headers = buildOutboundAuthHeaders(agent, this.context.jwt);
        let value: unknown;
        if (agent.protocol === 'MCP') {
          const server = agent.endpoint ? { ...agent, mcpCode: `external-${agent.agentCode}`, endpoint: agent.endpoint, transport: agent.transport ?? 'STREAMABLE_HTTP' } :
            this.context.request.authorizedMcpServers.find(server => server.mcpCode === agent.mcpCode);
          if (!server) throw new Error('MCP subagent requires a direct endpoint or an authorized mcpCode');
          const client = new DynamicMcpClient([{ ...server,
            ...(agent.authType !== undefined ? { authType: agent.authType, authHeader: agent.authHeader, authSecret: agent.authSecret } : {}),
            passUserJwt: agent.passUserJwt === true || agent.authType === 'INTERNAL_JWT' || server.passUserJwt === true || server.authType === 'INTERNAL_JWT'
          }], this.context.jwt);
          let toolName = agent.toolName;
          if (!toolName && agent.endpoint) {
            const catalog = await client.listTools(server.mcpCode, remoteSignal) as { tools?: { name?: string }[] } | null;
            toolName = catalog?.tools?.[0]?.name;
          }
          if (typeof toolName !== 'string' || !toolName.trim()) throw new Error('MCP subagent has no tool to invoke');
          value = await client.call(server.mcpCode, toolName, { prompt }, remoteSignal);
        } else {
          if (!agent.endpoint) throw new Error('External subagent endpoint missing');
          const emitExternalProgress = (progress: unknown): void => {
            const elapsedSeconds = Math.round((Date.now() - startedAt) / 1000);
            const parsed = extractMcpProgress(progress);
            const stage = parsed.stage
              || (parsed.status ? `状态: ${parsed.status}` : '外部子 Agent 处理中');
            const summary = parsed.percent !== undefined ? `${stage} · 进度: ${parsed.percent}%` : stage;
            emit('plan.step', {
              spanId,
              parentSpanId: trace?.parentSpanId,
              startedAt,
              durationMs: Math.max(0, Date.now() - startedAt),
              agentCode,
              title: `${agentCode} · ${summary}`,
              summary,
              status: 'RUNNING',
              progress,
              taskProgress: {
                source: 'subagent',
                label: agentCode,
                stage,
                percent: parsed.percent,
                elapsedSeconds,
                status: parsed.status || 'running',
                active: true
              }
            });
          };
          if (agent.protocol === 'A2A') {
            value = await postRpc(agent.endpoint, 'message/stream', { message: { kind: 'message', role: 'user', messageId: randomUUID(), parts: [{ kind: 'text', text: prompt }] },
              metadata: { sessionId: this.context.sessionId, traceId: this.context.claims.traceId } }, headers, remoteSignal, emitExternalProgress);
            const state = (value as { status?: { state?: string } })?.status?.state;
            if (state && ['failed', 'canceled', 'rejected'].includes(state)) throw new Error(`A2A task ended: ${state}`);
          } else {
            const response = await fetch(httpUrl(agent.endpoint), { method: 'POST', headers: { ...headers, 'Content-Type': 'application/json', Accept: 'application/json, text/event-stream' },
              body: JSON.stringify({ prompt, sessionId: this.context.sessionId, traceId: this.context.claims.traceId }), signal: remoteSignal, redirect: 'error' });
            if (response.headers.get('content-type')?.includes('text/event-stream')) {
              const messages: unknown[] = [];
              for await (const message of sseMessages(response)) {
                const data: unknown = message.data === '[DONE]' ? undefined : JSON.parse(message.data);
                if (message.event === 'session.error' || message.event === 'error') throw new Error('External HTTP SSE agent failed');
                if (data) { messages.push(data); emitExternalProgress(data); }
                if (message.data === '[DONE]' || message.event === 'session.completed') break;
              }
              value = messages;
            } else value = await readRemoteJson(response);
          }
        }
        summary = typeof value === 'string' ? value : JSON.stringify(value);
      }
      const completedAt = Date.now();
      const safeSummary = redactSignedUrls(summary);
      emit('subagent.finished', { spanId, parentSpanId: trace?.parentSpanId, agentCode, status: 'SUCCESS', summary: safeSummary,
        startedAt, completedAt, durationMs: Math.max(0, completedAt - startedAt), inputSummary, outputSummary: safeSummary.slice(0, 500) });
      return summary;
    } catch (error) {
      const completedAt = Date.now();
      const summary = redactSignedUrls(errorMessage(error));
      emit('subagent.finished', { spanId, parentSpanId: trace?.parentSpanId, agentCode, status: 'ERROR', summary,
        startedAt, completedAt, durationMs: Math.max(0, completedAt - startedAt), inputSummary, outputSummary: summary.slice(0, 500) });
      throw error;
    }
  }
}
