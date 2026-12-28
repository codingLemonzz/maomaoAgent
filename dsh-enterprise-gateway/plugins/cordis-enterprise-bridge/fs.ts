import { posix } from 'node:path';
import { BridgeClient, type BridgeConfig } from './client.js';
export const name = 'enterprise-sandbox-fs';
interface Target { targetKey: string; displayPath: string }
interface Intent { kind: 'createIfAbsent' | 'replaceIfVersion'; version?: string }
interface Hunk { context?: string; oldLines: string[]; newLines: string[]; isEndOfFile: boolean }
/** Structural Cordis service: no vendored dsh classes or replacement of upstream source files. */
export class EnterpriseFileSystem {
  readonly sandboxMode = 'workspace-write';
  constructor(private readonly client: BridgeClient) {}
  async resolve(path: string, opts?: { cwd?: string; signal?: AbortSignal }): Promise<Target> {
    return this.client.call('fs.resolve', { path, cwd: opts?.cwd ?? '/workspace' }, opts?.signal);
  }
  processPath(target: Target): string { return target.displayPath; }
  processPathFromHostPath(): undefined { return undefined; }
  fileUrl(target: Target): string { return 'file://' + target.displayPath.split('/').map(encodeURIComponent).join('/'); }
  contains(parent: Target, child: Target): boolean { return parent.targetKey === child.targetKey || child.targetKey.startsWith(parent.targetKey + '/'); }
  async stat(target: Target, signal?: AbortSignal): Promise<unknown> { return (await this.client.call('fs.stat', { path: target.targetKey }, signal)) ?? undefined; }
  async lstat(path: string, opts?: { cwd?: string }, signal?: AbortSignal): Promise<unknown> { return this.stat(await this.resolve(path, opts), signal); }
  async readBytes(target: Target, signal: AbortSignal | undefined, maxBytes: number): Promise<Uint8Array> {
    const data = Buffer.from(await this.client.call<string>('fs.read', { path: target.targetKey, maxBytes }, signal), 'base64');
    if (data.length > maxBytes) throw Object.assign(new Error('File exceeds read limit'), { code: 'FS_TOO_LARGE' });
    return data;
  }
  async readText(target: Target, signal?: AbortSignal): Promise<string> {
    const bytes = await this.readBytes(target, signal, 32 * 1024 * 1024);
    if (bytes.includes(0)) throw Object.assign(new Error('File is not text'), { code: 'FS_NOT_TEXT' });
    return new TextDecoder('utf-8', { fatal: true }).decode(bytes);
  }
  async streamText(target: Target, signal?: AbortSignal): Promise<AsyncIterable<string>> {
    const text = await this.readText(target, signal);
    return (async function* () { yield text; })();
  }
  async readByteRange(target: Target, range: { offset: number; length: number }, signal?: AbortSignal): Promise<Uint8Array> {
    return Buffer.from(await this.client.call<string>('fs.read', { path: target.targetKey, range }, signal), 'base64');
  }
  async listDir(target: Target, signal?: AbortSignal): Promise<unknown> { return this.client.call('fs.list', { path: target.targetKey }, signal); }
  async writeText(target: Target, content: string, expected?: Intent, signal?: AbortSignal): Promise<unknown> {
    return this.client.call('fs.mutate', { operation: 'write', path: target.targetKey, content, expected }, signal);
  }
  async writeBytes(target: Target, data: Uint8Array, expected?: Intent, signal?: AbortSignal): Promise<unknown> {
    return this.client.call('fs.mutate', { operation: 'bytes', path: target.targetKey, content: Buffer.from(data).toString('base64'), expected }, signal);
  }
  async editText(target: Target, edit: { oldString: string; newString: string; replaceAll: boolean }, expected?: { version: string }, signal?: AbortSignal): Promise<unknown> {
    return this.client.call('fs.mutate', { operation: 'edit', path: target.targetKey, edit, expected }, signal);
  }
  async patchText(target: Target, hunks: Hunk[], expected?: { version: string }, signal?: AbortSignal): Promise<unknown> {
    return this.client.call('fs.mutate', { operation: 'patch', path: target.targetKey, hunks, expected }, signal);
  }
  async deleteFile(target: Target, expected?: { version: string }, signal?: AbortSignal): Promise<unknown> {
    return this.client.call('fs.mutate', { operation: 'delete', path: target.targetKey, expected }, signal);
  }
  async moveFile(source: Target, destination: Target, options: Record<string, unknown>, signal?: AbortSignal): Promise<unknown> {
    return this.client.call('fs.mutate', { operation: 'move', path: source.targetKey, destination: destination.targetKey, options }, signal);
  }
  async watch(): Promise<never> { throw new Error('Filesystem watching is unavailable for enterprise sandbox'); }
}
export function apply(ctx: { provide(name: string, service: unknown): void }, config: BridgeConfig): void { ctx.provide('fs', new EnterpriseFileSystem(new BridgeClient(config))); }
export function virtualPath(path: string, cwd = '/workspace'): string {
  if (path.split('/').includes('..') || path.includes('\\') || path.includes('\0')) throw new Error('Sandbox path traversal denied');
  const normalized = posix.resolve(cwd, path);
  if (normalized !== '/workspace' && !normalized.startsWith('/workspace/')) throw new Error('Path outside /workspace');
  return normalized;
}
