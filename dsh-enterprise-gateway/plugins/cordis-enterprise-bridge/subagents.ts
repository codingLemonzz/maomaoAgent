import { randomUUID } from 'node:crypto';
import { BridgeClient, type BridgeConfig } from './client.js';
export const name = 'enterprise-subagent-router';
export const inject = ['subagents'];
interface Request { prompt: { type: string; text?: string }[]; signal: AbortSignal }
export function apply(ctx: { subagents: { registerProvider(provider: { name: string; capabilities: Record<string, boolean>; inheritsParentContext: boolean;
  start(request: Request): Promise<{ id: string; result: Promise<unknown>; dispose(): Promise<void> }> }): () => void } }, config: BridgeConfig & { agentCodes: string[] }): void {
  const client = new BridgeClient(config);
  for (const agentCode of config.agentCodes) ctx.subagents.registerProvider({ name: `enterprise-${agentCode}`,
    capabilities: { agentOptions: false, agentPreset: false, outputSchema: false, depthLimit: false }, inheritsParentContext: false,
    async start(request) {
      request.signal.throwIfAborted();
      const controller = new AbortController();
      const result = client.call<string>('subagent.dispatch', { agentCode, prompt: request.prompt.filter(part => part.type === 'text').map(part => part.text ?? '').join('\n') },
        AbortSignal.any([request.signal, controller.signal])).then(output => ({ output: [{ type: 'text', text: output }], stopReason: 'completed' }),
        () => ({ output: [], stopReason: controller.signal.aborted || request.signal.aborted ? 'aborted' : 'error' }));
      return { id: randomUUID(), result, async dispose() { controller.abort(); await result; } };
    }
  });
}
