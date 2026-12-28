import { createHash } from 'node:crypto';
import { mkdirSync } from 'node:fs';
import { isAbsolute } from 'node:path';
import { LocalIsolatedSandboxProvider } from './LocalIsolatedSandboxProvider.js';
import { runProcess } from './process.js';
import type { ExecOptions, ExecResult, SandboxInstance, SandboxProvider } from './types.js';

export interface DockerOptions { root: string; image?: string; user?: string; cpus?: number; memory?: string; pidsLimit?: number; idleTtlMs?: number; maxContainers?: number; command?: string; pythonPackagesDir?: string }
export function dockerCreateArgs(name: string, workspace: string, options: DockerOptions): string[] {
  const user = options.user ?? '1000:1000';
  if (!/^[1-9][0-9]*(?::[1-9][0-9]*)?$/.test(user)) throw new Error('Docker user must be a non-root numeric UID/GID');
  if (!Number.isFinite(options.cpus ?? 2) || (options.cpus ?? 2) <= 0 || !/^[1-9][0-9]*[mgMG]$/.test(options.memory ?? '2g') || !Number.isSafeInteger(options.pidsLimit ?? 128) || (options.pidsLimit ?? 128) < 1) throw new Error('Invalid Docker resource limits');
  const pythonPackagesDir = options.pythonPackagesDir?.trim();
  const pythonMountArgs: string[] = [];
  if (pythonPackagesDir) {
    if (!isAbsolute(pythonPackagesDir) || /[,\r\n]/.test(pythonPackagesDir)) throw new Error('Invalid Docker pythonPackagesDir');
    pythonMountArgs.push(
      '--mount', `type=bind,src=${pythonPackagesDir},dst=/opt/skill-packages,readonly`,
      '--env', 'PYTHONPATH=/opt/skill-packages',
      '--env', 'PATH=/opt/skill-packages/bin:/usr/local/bin:/usr/bin:/bin'
    );
  }
  return ['run', '--detach', '--name', name, '--user', user, '--network=none', '--cpus', String(options.cpus ?? 2),
    '--memory', options.memory ?? '2g', '--memory-swap', options.memory ?? '2g', '--pids-limit', String(options.pidsLimit ?? 128),
    '--cap-drop=ALL', '--security-opt=no-new-privileges', '--read-only', '--init', '--tmpfs', '/tmp:rw,nosuid,nodev,size=256m',
    '--mount', `type=bind,src=${workspace},dst=/workspace`, ...pythonMountArgs, '--workdir', '/workspace',
    '--env', 'HOME=/workspace', '--env', 'WORKSPACE=/workspace',
    '--env', 'XDG_CONFIG_HOME=/tmp/.config', '--env', 'XDG_CACHE_HOME=/tmp/.cache', '--env', 'MPLCONFIGDIR=/tmp/matplotlib',
    options.image ?? 'node:22-bookworm-slim', 'sleep', 'infinity'];
}
export class DockerSandboxProvider implements SandboxProvider {
  private readonly local: LocalIsolatedSandboxProvider;
  private readonly pool = new Map<string, { sandbox: SandboxInstance; lastUsed: number; busy: number }>();
  private readonly timer: NodeJS.Timeout;
  private readonly creating = new Map<string, Promise<SandboxInstance>>();
  constructor(readonly options: DockerOptions) {
    this.local = new LocalIsolatedSandboxProvider({ root: options.root });
    this.timer = setInterval(() => { void this.cleanupIdle().catch(error => console.error('Docker idle cleanup failed:', error)); }, Math.min(options.idleTtlMs ?? 900_000, 60_000));
    this.timer.unref();
  }
  async create(userId: string, sessionId: string): Promise<SandboxInstance> {
    const key = `${userId}/${sessionId}`;
    const cached = this.pool.get(key);
    if (cached) { cached.lastUsed = Date.now(); return cached.sandbox; }
    const pending = this.creating.get(key);
    if (pending) return pending;
    if (this.pool.size + this.creating.size >= (this.options.maxContainers ?? 16)) throw new Error('Sandbox container pool is full');
    const creation = this.allocate(userId, sessionId, key);
    this.creating.set(key, creation);
    try { return await creation; } finally { this.creating.delete(key); }
  }
  private async allocate(userId: string, sessionId: string, key: string): Promise<SandboxInstance> {
    const local = await this.local.create(userId, sessionId);
    const pythonPackagesDir = this.options.pythonPackagesDir?.trim();
    if (pythonPackagesDir) mkdirSync(pythonPackagesDir, { recursive: true, mode: 0o755 });
    const name = 'dsh-ent-' + createHash('sha256').update(`${this.options.root}/${key}`).digest('hex').slice(0, 24);
    const docker = this.options.command ?? 'docker';
    // The bind directory must be owned by the configured container UID on Linux; never chmod 777.
    try {
      const created = await runProcess([docker, ...dockerCreateArgs(name, local.workspacePath, this.options)], process.cwd(), { PATH: '/usr/local/bin:/usr/bin:/bin:/opt/homebrew/bin' }, { timeoutMs: 30_000 });
      if (created.exitCode !== 0) throw new Error(`Docker create failed: ${created.stderr}`);
    } catch (error) {
      // Startup can time out after the daemon accepted the request; release partial resources too.
      await runProcess([docker, 'rm', '--force', name], process.cwd(), { PATH: '/usr/local/bin:/usr/bin:/bin:/opt/homebrew/bin' }, { timeoutMs: 15_000 }).catch(() => undefined);
      await this.local.destroy(userId, sessionId);
      throw error;
    }
    const slot = {
      sandbox: undefined as unknown as SandboxInstance,
      lastUsed: Date.now(),
      busy: 0,
      containerAlive: true,
      recreating: undefined as Promise<void> | undefined
    };
    const ensureContainer = async (): Promise<void> => {
      if (slot.containerAlive) return;
      if (slot.recreating) return await slot.recreating;
      const job = (async () => {
        await runProcess([docker, 'rm', '--force', name], process.cwd(), { PATH: '/usr/local/bin:/usr/bin:/bin:/opt/homebrew/bin' }, { timeoutMs: 15_000 }).catch(() => undefined);
        const recreated = await runProcess([docker, ...dockerCreateArgs(name, local.workspacePath, this.options)], process.cwd(), { PATH: '/usr/local/bin:/usr/bin:/bin:/opt/homebrew/bin' }, { timeoutMs: 30_000 });
        if (recreated.exitCode !== 0) throw new Error(`Docker recreate failed: ${recreated.stderr}`);
        slot.containerAlive = true;
      })();
      slot.recreating = job;
      try { await job; } finally { if (slot.recreating === job) slot.recreating = undefined; }
    };
    const exec = async (argv: readonly string[], options: ExecOptions = {}): Promise<ExecResult> => {
      const cwd = options.cwd ?? '/workspace';
      if (cwd !== '/workspace' && (!cwd.startsWith('/workspace/') || cwd.split('/').includes('..') || cwd.includes('\\'))) throw new Error('Docker cwd outside workspace');
      if (Object.keys(options.env ?? {}).some(key => !['LANG', 'LC_ALL', 'TZ', 'PYTHONUNBUFFERED'].includes(key))) throw new Error('Docker environment key denied');
      slot.busy++; slot.lastUsed = Date.now();
      try {
        await ensureContainer();
        return await runProcess([docker, 'exec', '-i', '--workdir', cwd, ...Object.entries(options.env ?? {}).flatMap(([k, v]) => ['--env', `${k}=${v}`]), name, ...argv], process.cwd(),
          { PATH: '/usr/local/bin:/usr/bin:/bin:/opt/homebrew/bin' }, { ...options, timeoutMs: Math.min(options.timeoutMs ?? 120_000, 120_000), maxOutputBytes: Math.min(options.maxOutputBytes ?? 1024 * 1024, 1024 * 1024) });
      } catch (error) {
        // docker exec client termination alone cannot stop runaway container processes;
        // kill only the container so /workspace files and the sandbox handle survive for subsequent steps.
        slot.containerAlive = false;
        await runProcess([docker, 'rm', '--force', name], process.cwd(), { PATH: '/usr/local/bin:/usr/bin:/bin:/opt/homebrew/bin' }, { timeoutMs: 15_000 }).catch(() => undefined);
        throw error;
      }
      finally { slot.busy--; slot.lastUsed = Date.now(); }
    };
    slot.sandbox = {
      id: name, mode: 'docker', workspacePath: local.workspacePath,
      readFile: path => local.readFile(path),
      openFileBlob: path => local.openFileBlob ? local.openFileBlob(path) : local.readFile(path).then(buf => new Blob([new Uint8Array(buf)])),
      writeFile: (path, content) => local.writeFile(path, content),
      removeFile: path => local.removeFile(path),
      mountSkillFiles: (skillKey, sourceDir) => local.mountSkillFiles(skillKey, sourceDir),
      listFiles: path => local.listFiles(path),
      injectInputFiles: (files, signal, authHeaders) => local.injectInputFiles(files, signal, authHeaders),
      restoreWorkspaceFiles: (files, signal, authHeaders) =>
        local.restoreWorkspaceFiles
          ? local.restoreWorkspaceFiles(files, signal, authHeaders)
          : Promise.resolve(0),
      retain: () => {
        slot.busy++;
        let released = false;
        return () => { if (!released) { released = true; slot.busy--; slot.lastUsed = Date.now(); } };
      },
      collectOutputFiles: onError => local.collectOutputFiles(onError), exec, destroy: () => this.destroy(userId, sessionId)
    };
    this.pool.set(key, slot);
    return slot.sandbox;
  }
  async destroy(userId: string, sessionId: string): Promise<void> {
    const key = `${userId}/${sessionId}`;
    const slot = this.pool.get(key);
    if (!slot) return;
    const result = await runProcess([this.options.command ?? 'docker', 'rm', '--force', slot.sandbox.id], process.cwd(), { PATH: '/usr/local/bin:/usr/bin:/bin:/opt/homebrew/bin' }, { timeoutMs: 15_000 });
    if (result.exitCode !== 0 && !result.stderr.includes('No such container')) throw new Error(`Docker removal failed: ${result.stderr}`);
    this.pool.delete(key);
    await this.local.destroy(userId, sessionId);
  }
  async cleanupIdle(now = Date.now()): Promise<void> {
    for (const [key, slot] of this.pool) if (!slot.busy && now - slot.lastUsed >= (this.options.idleTtlMs ?? 900_000)) {
      const [user, session] = key.split('/') as [string, string];
      await this.destroy(user, session);
    }
  }
  async close(): Promise<void> {
    clearInterval(this.timer);
    await Promise.allSettled(this.creating.values());
    for (const key of this.pool.keys()) { const [user, session] = key.split('/') as [string, string]; await this.destroy(user, session); }
    await this.local.close();
  }
}
