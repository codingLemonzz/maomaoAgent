import { spawn } from 'node:child_process';
import { StringDecoder } from 'node:string_decoder';
import type { ExecOptions, ExecResult } from './types.js';

export function runProcess(argv: readonly string[], cwd: string, env: Record<string, string>, options: ExecOptions = {}): Promise<ExecResult> {
  if (!argv[0] || argv.some(value => value.includes('\0'))) return Promise.reject(new Error('Invalid executable arguments'));
  options.signal?.throwIfAborted();
  const timeoutMs = options.timeoutMs ?? 120_000;
  const limit = options.maxOutputBytes ?? 1024 * 1024;
  if (!Number.isSafeInteger(timeoutMs) || timeoutMs < 1 || !Number.isSafeInteger(limit) || limit < 1) return Promise.reject(new Error('Invalid execution limits'));
  return new Promise((resolve, reject) => {
    const child = spawn(argv[0]!, argv.slice(1), { cwd, env, stdio: ['pipe', 'pipe', 'pipe'], detached: process.platform !== 'win32' });
    let failure: Error | undefined;
    let bytes = 0;
    let stdout = '';
    let stderr = '';
    let truncated = false;
    const kill = (): void => {
      try { if (child.pid && process.platform !== 'win32') process.kill(-child.pid, 'SIGKILL'); else child.kill('SIGKILL'); } catch { /* Already exited. */ }
    };
    const abort = (): void => { failure = new Error('Execution aborted'); kill(); };
    const timer = setTimeout(() => { failure = new Error(`Execution timed out after ${timeoutMs}ms`); kill(); }, timeoutMs);
    options.signal?.addEventListener('abort', abort, { once: true });
    for (const stream of ['stdout', 'stderr'] as const) {
      const decoder = new StringDecoder('utf8');
      child[stream].on('data', (data: Buffer) => {
        const available = Math.max(0, limit - bytes);
        const decoded = decoder.write(data);
        let chunk = Buffer.from(decoded).subarray(0, available).toString('utf8');
        while (Buffer.byteLength(chunk) > available) chunk = chunk.slice(0, -1);
        bytes += Buffer.byteLength(chunk);
        if (Buffer.byteLength(decoded) > Buffer.byteLength(chunk)) truncated = true;
        if (stream === 'stdout') stdout += chunk; else stderr += chunk;
        if (chunk) options.onOutput?.(stream, chunk);
      });
    }
    child.stdin.on('error', () => { /* A command may exit before consuming its input. */ });
    child.stdin.end(options.stdin);
    child.once('error', error => { failure = error; });
    child.once('close', (exitCode, signal) => {
      clearTimeout(timer);
      options.signal?.removeEventListener('abort', abort);
      kill(); // Also terminate descendants holding inherited descriptors or background work.
      if (failure) reject(failure); else resolve({ exitCode, signal, stdout, stderr, truncated });
    });
    if (options.signal?.aborted) abort();
  });
}
