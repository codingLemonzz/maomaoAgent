import { PassThrough } from 'node:stream';
import { BridgeClient, type BridgeConfig } from './client.js';
import type { ExecResult } from '../../src/sandbox/types.js';
export const name = 'enterprise-sandbox-subprocess';
type Output = 'pipe' | 'inherit' | { maxBytes: number; spill?: { maxBytes: number } };
interface Spec { argv: string[]; cwd: string; signal?: AbortSignal; env?: Record<string, string>; graceMs: number;
  stdio: { stdin: 'ignore' | 'pipe' | { data: string }; stdout: Output; stderr: Output; control?: 'pipe' } }
export class EnterpriseSubprocess {
  private readonly active = new Set<AbortController>();
  constructor(private readonly client: BridgeClient) {}
  async resolveExecutable(command: string, _env?: unknown, signal?: AbortSignal): Promise<string> {
    return this.client.call('process.resolve', { command }, signal);
  }
  async terminalEnvironment(): Promise<{ platform: string; defaultShell: string }> { return { platform: 'posix', defaultShell: '/bin/sh' }; }
  spawn(spec: Spec): unknown {
    if (spec.stdio.control || spec.stdio.stdin === 'pipe') throw new Error('Enterprise subprocess supports batch stdin only; interactive control channels are unavailable');
    const controller = new AbortController();
    const signal = spec.signal ? AbortSignal.any([spec.signal, controller.signal]) : controller.signal;
    this.active.add(controller);
    const stdout = new PassThrough();
    const stderr = new PassThrough();
    const outputs: { stdout?: string; stderr?: string; truncated?: boolean } = {};
    const done = this.client.call<ExecResult>('process.exec', { argv: spec.argv, cwd: spec.cwd, env: spec.env,
      stdin: typeof spec.stdio.stdin === 'object' ? spec.stdio.stdin.data : undefined }, signal).then(result => {
      outputs.stdout = result.stdout; outputs.stderr = result.stderr; outputs.truncated = result.truncated;
      for (const key of ['stdout', 'stderr'] as const) {
        if (spec.stdio[key] === 'pipe') (key === 'stdout' ? stdout : stderr).end(result[key]);
        else { (key === 'stdout' ? stdout : stderr).end(); if (spec.stdio[key] === 'inherit') process.stderr.write(result[key]); }
      }
      return { exitCode: result.exitCode, signal: result.signal };
    }).finally(() => { this.active.delete(controller); stdout.end(); stderr.end(); });
    void done.catch(() => undefined);
    const collected: Record<string, unknown> = {};
    for (const key of ['stdout', 'stderr'] as const) {
      const mode = spec.stdio[key];
      if (typeof mode === 'object') collected[key] = { readFrom(offset: number) {
        const bytes = Buffer.from(outputs[key] ?? '');
        const start = Math.max(offset, bytes.length - mode.maxBytes);
        return { text: bytes.subarray(start).toString(), nextOffset: bytes.length, lossy: start > offset || outputs.truncated === true };
      } };
    }
    return { stdin: undefined, stdout: spec.stdio.stdout === 'pipe' ? stdout : undefined, stderr: spec.stdio.stderr === 'pipe' ? stderr : undefined,
      control: undefined, collected, done, terminate() { controller.abort(); }, async waitForExit(waitSignal?: AbortSignal) {
        if (waitSignal?.aborted) return false;
        return new Promise<boolean>(resolve => {
          const abort = (): void => resolve(false);
          waitSignal?.addEventListener('abort', abort, { once: true });
          void done.catch(() => undefined).then(() => { waitSignal?.removeEventListener('abort', abort); resolve(true); });
        });
      } };
  }
  async spawnTerminal(): Promise<never> { throw new Error('Enterprise sandbox does not expose PTY; use batch script tools'); }
  dispose(): void { for (const controller of this.active) controller.abort(); }
}
export function apply(ctx: { provide(name: string, service: unknown): void; on(event: string, listener: () => void): unknown }, config: BridgeConfig): void {
  const service = new EnterpriseSubprocess(new BridgeClient(config));
  ctx.provide('subprocess', service);
  ctx.on('dispose', () => service.dispose());
}
