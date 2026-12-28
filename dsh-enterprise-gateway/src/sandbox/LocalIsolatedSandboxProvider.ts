import { constants, createReadStream, existsSync, lstatSync, mkdirSync, openAsBlob, openSync, closeSync, readFileSync, writeFileSync, readdirSync, realpathSync, rmSync, statSync, fstatSync, renameSync, chmodSync } from 'node:fs';
import { dirname, join, relative, resolve, sep, posix } from 'node:path';
import { createHash, randomUUID } from 'node:crypto';
import { httpUrl, type InputFile } from '../types.js';
import { runProcess } from './process.js';
import type { ExecOptions, ExecResult, FileEntry, OutputFile, SandboxInstance, SandboxProvider } from './types.js';
import { pythonEnv, type PythonEnvManager } from '../runtime/PythonEnvManager.js';

export interface LocalSandboxOptions { root: string; timeoutMs?: number; maxOutputBytes?: number; maxFileBytes?: number; pythonEnv?: PythonEnvManager }

function makeDirectoriesWritable(root: string): void {
  const queue = [root];
  while (queue.length) {
    const directory = queue.pop()!;
    let info;
    try { info = lstatSync(directory); } catch (error) { if ((error as NodeJS.ErrnoException).code === 'ENOENT') continue; throw error; }
    if (!info.isDirectory() || info.isSymbolicLink()) continue;
    chmodSync(directory, 0o700);
    for (const entry of readdirSync(directory, { withFileTypes: true })) if (entry.isDirectory() && !entry.isSymbolicLink()) queue.push(join(directory, entry.name));
  }
}
export class LocalIsolatedSandboxProvider implements SandboxProvider {
  protected readonly instances = new Map<string, LocalSandboxInstance>();
  readonly options: LocalSandboxOptions;
  constructor(options: LocalSandboxOptions) {
    mkdirSync(options.root, { recursive: true, mode: 0o700 });
    this.options = { ...options, root: realpathSync(options.root) };
  }
  async create(userId: string, sessionId: string): Promise<SandboxInstance> {
    for (const id of [userId, sessionId]) if (!/^[A-Za-z0-9_-]{1,128}$/.test(id)) throw new Error('Invalid sandbox owner/session ID');
    const key = `${userId}/${sessionId}`;
    const existing = this.instances.get(key);
    if (existing) return existing;
    // Check every owner component before mkdir so a pre-existing link cannot redirect creation.
    let current = this.options.root;
    for (const part of [userId, sessionId, 'workspace', 'uploads', '..', 'outputs']) {
      current = resolve(current, part);
      if (!current.startsWith(this.options.root + sep)) throw new Error('Sandbox path escaped root');
      if (existsSync(current)) { if (lstatSync(current).isSymbolicLink() || !statSync(current).isDirectory()) throw new Error('Sandbox directory is not a real directory'); }
      else mkdirSync(current, { mode: 0o700 });
    }
    const instance = new LocalSandboxInstance(key, join(this.options.root, userId, sessionId, 'workspace'), this.options);
    this.instances.set(key, instance);
    return instance;
  }
  async destroy(userId: string, sessionId: string): Promise<void> {
    const instance = this.instances.get(`${userId}/${sessionId}`);
    if (instance) { await instance.destroy(); this.instances.delete(`${userId}/${sessionId}`); }
  }
  async close(): Promise<void> {
    await Promise.all([...this.instances.values()].map(instance => instance.destroy()));
    this.instances.clear();
  }
}

export class LocalSandboxInstance implements SandboxInstance {
  readonly mode: 'local' | 'docker' = 'local';
  private destroyed = false;
  private readonly outputHashes = new Map<string, string>();
  private readonly running = new Set<AbortController>();
  private readonly pending = new Set<Promise<ExecResult>>();
  constructor(readonly id: string, readonly workspacePath: string, protected readonly options: LocalSandboxOptions) {}

  /** All file operations use this same lexical + realpath boundary, including absent targets. */
  resolvePath(path: string): string {
    if (this.destroyed) throw new Error('Sandbox has been destroyed');
    if (path.includes('\0') || path.includes('\\') || path.split('/').includes('..')) throw new Error('Sandbox path traversal denied');
    const suffix = path === '/workspace' ? '' : path.startsWith('/workspace/') ? path.slice(11) : path;
    if (suffix.startsWith('/')) throw new Error('Absolute path outside /workspace denied');
    const target = resolve(this.workspacePath, suffix);
    if (target !== this.workspacePath && !target.startsWith(this.workspacePath + sep)) throw new Error('Sandbox path traversal denied');
    // Reject all symbolic links, even internal links, to avoid link retargeting and artifact exfiltration.
    let current = this.workspacePath;
    if (lstatSync(current).isSymbolicLink()) throw new Error('Sandbox symlink denied');
    for (const part of relative(this.workspacePath, target).split(sep).filter(Boolean)) {
      current = join(current, part);
      try {
        if (lstatSync(current).isSymbolicLink()) throw new Error('Sandbox symlink denied');
      } catch (error) { if ((error as NodeJS.ErrnoException).code !== 'ENOENT') throw error; }
    }
    let ancestor = target;
    while (!existsSync(ancestor)) ancestor = dirname(ancestor);
    const canonical = realpathSync(ancestor);
    if (canonical !== this.workspacePath && !canonical.startsWith(this.workspacePath + sep)) throw new Error('Sandbox realpath containment denied');
    return target;
  }
  async readFile(path: string): Promise<Buffer> {
    const target = this.resolvePath(path);
    const fd = openSync(target, constants.O_RDONLY | constants.O_NOFOLLOW);
    try {
      if (!fstatSync(fd).isFile() || fstatSync(fd).size > (this.options.maxFileBytes ?? 100 * 1024 * 1024)) throw new Error('Not a regular file or file too large');
      return readFileSync(fd);
    } finally { closeSync(fd); }
  }
  async openFileBlob(path: string): Promise<Blob> {
    const target = this.resolvePath(path);
    const info = lstatSync(target);
    if (info.isSymbolicLink() || !info.isFile() || info.size > (this.options.maxFileBytes ?? 100 * 1024 * 1024)) {
      throw new Error('Not a regular file or file too large');
    }
    return await openAsBlob(target);
  }
  async writeFile(path: string, content: string | Uint8Array): Promise<void> {
    if (Buffer.byteLength(content) > (this.options.maxFileBytes ?? 100 * 1024 * 1024)) throw new Error('File too large');
    const target = this.resolvePath(path);
    const relativePath = relative(this.workspacePath, target).split(sep).join('/');
    if (relativePath === '.skills' || relativePath.startsWith('.skills/')) throw new Error('Cannot modify read-only skill directory');
    mkdirSync(dirname(target), { recursive: true, mode: 0o700 });
    this.resolvePath(path);
    const temporary = join(dirname(target), '.write-' + randomUUID());
    const fd = openSync(temporary, constants.O_WRONLY | constants.O_CREAT | constants.O_EXCL | constants.O_NOFOLLOW, 0o600);
    try { writeFileSync(fd, content); closeSync(fd); this.resolvePath(path); renameSync(temporary, target); }
    catch (error) { try { closeSync(fd); } catch { /* Already closed. */ } rmSync(temporary, { force: true }); throw error; }
  }
  async listFiles(path = '/workspace'): Promise<FileEntry[]> {
    const target = this.resolvePath(path);
    return readdirSync(target).sort().map(name => {
      const full = this.resolvePath(posix.join('/workspace', relative(this.workspacePath, target).split(sep).join('/'), name));
      const info = statSync(full);
      if (!info.isFile() && !info.isDirectory()) throw new Error('Special files are not allowed');
      return { path: '/workspace/' + relative(this.workspacePath, full).split(sep).join('/'), name,
        type: info.isDirectory() ? 'directory' : 'file', size: info.size, version: `${info.ino}:${info.mtimeMs}:${info.ctimeMs}:${info.size}` };
    });
  }
  async removeFile(path: string): Promise<void> {
    const target = this.resolvePath(path);
    const relativePath = relative(this.workspacePath, target).split(sep).join('/');
    if (relativePath === '.skills' || relativePath.startsWith('.skills/')) throw new Error('Cannot modify read-only skill directory');
    if (!statSync(target).isFile()) throw new Error('Only regular files can be removed');
    rmSync(target);
  }
  async mountSkillFiles(skillKey: string, sourceDir: string): Promise<string[]> {
    if (!/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(skillKey)) throw new Error('Invalid skill key');
    if (lstatSync(sourceDir).isSymbolicLink() || !lstatSync(sourceDir).isDirectory()) throw new Error('Invalid skill source directory');
    const basePath = `.skills/${skillKey}`;
    const destination = this.resolvePath(basePath);
    makeDirectoriesWritable(destination);
    rmSync(destination, { recursive: true, force: true });
    mkdirSync(destination, { recursive: true, mode: 0o700 });
    const queue = [''];
    const directories = [destination];
    const files: string[] = [];
    while (queue.length) {
      const directory = queue.shift()!;
      for (const entry of readdirSync(join(sourceDir, directory), { withFileTypes: true })) {
        if (entry.name === '.ready' || entry.isSymbolicLink()) continue;
        const path = posix.join(directory, entry.name);
        const target = this.resolvePath(posix.join(basePath, path));
        const source = join(sourceDir, path);
        if (entry.isDirectory()) {
          mkdirSync(target, { mode: 0o700 }); directories.push(target); queue.push(path);
        } else if (entry.isFile()) {
          const fd = openSync(source, constants.O_RDONLY | constants.O_NOFOLLOW);
          try {
            if (!fstatSync(fd).isFile()) throw new Error('Invalid skill source file');
            writeFileSync(target, readFileSync(fd), { flag: 'wx', mode: 0o444 });
            chmodSync(target, 0o444); files.push(path);
          } finally { closeSync(fd); }
        }
      }
    }
    for (const directory of directories.reverse()) chmodSync(directory, 0o555);
    return files.sort();
  }
  async exec(argv: readonly string[], options: ExecOptions = {}): Promise<ExecResult> {
    const controller = new AbortController();
    const signal = options.signal ? AbortSignal.any([options.signal, controller.signal]) : controller.signal;
    const cwd = this.resolvePath(options.cwd ?? '/workspace');
    // Ambient credentials, proxies, NODE_OPTIONS, PYTHONPATH and HOME never reach scripts.
    const env: Record<string, string> = { PATH: '/usr/local/bin:/usr/bin:/bin', HOME: this.workspacePath, TMPDIR: this.workspacePath,
      LANG: 'C.UTF-8', WORKSPACE: this.workspacePath, ...(this.options.pythonEnv ?? pythonEnv).getEnvOverlay() };
    for (const [key, value] of Object.entries(options.env ?? {})) {
      if (!['LANG', 'LC_ALL', 'TZ', 'PYTHONUNBUFFERED'].includes(key)) throw new Error(`Sandbox environment key denied: ${key}`);
      env[key] = value;
    }
    this.running.add(controller);
    const promise = runProcess(argv, cwd, env, { ...options, signal,
      timeoutMs: Math.min(options.timeoutMs ?? this.options.timeoutMs ?? 120_000, this.options.timeoutMs ?? 120_000),
      maxOutputBytes: Math.min(options.maxOutputBytes ?? this.options.maxOutputBytes ?? 1024 * 1024, this.options.maxOutputBytes ?? 1024 * 1024) });
    this.pending.add(promise);
    try { return await promise; } finally { this.running.delete(controller); this.pending.delete(promise); }
  }
  async injectInputFiles(files: readonly InputFile[], signal?: AbortSignal, authHeaders?: Record<string, string>): Promise<void> {
    for (const file of files) {
      signal?.throwIfAborted();
      if (!file.fileName || file.fileName.includes('/') || file.fileName.includes('\\') || ['.', '..'].includes(file.fileName)) throw new Error('Invalid input file name');
      const target = file.targetPath ?? `/workspace/uploads/${file.fileName}`;
      if (!target.startsWith('/workspace/uploads/')) throw new Error('Input files must be under /workspace/uploads/');
      this.resolvePath(target);
      const response = await fetch(httpUrl(file.downloadUrl), { headers: authHeaders, signal: signal ? AbortSignal.any([signal, AbortSignal.timeout(120_000)]) : AbortSignal.timeout(120_000), redirect: 'error' });
      if (!response.ok) throw new Error(`Input download failed: HTTP ${response.status}`);
      const chunks: Uint8Array[] = [];
      let size = 0;
      for await (const chunk of response.body ?? []) {
        size += chunk.length;
        if (size > (this.options.maxFileBytes ?? 100 * 1024 * 1024)) { await response.body?.cancel().catch(() => undefined); throw new Error('Input file too large'); }
        chunks.push(chunk);
      }
      await this.writeFile(target, Buffer.concat(chunks));
    }
  }
  async restoreWorkspaceFiles(files: readonly InputFile[], signal?: AbortSignal, authHeaders?: Record<string, string>): Promise<number> {
    let restored = 0;
    for (const file of files) {
      signal?.throwIfAborted();
      if (!file.fileName || file.fileName.includes('/') || file.fileName.includes('\\') || ['.', '..'].includes(file.fileName)) continue;
      const target = file.targetPath ?? `/workspace/uploads/${file.fileName}`;
      if (!target.startsWith('/workspace/uploads/') && !target.startsWith('/workspace/outputs/')) continue;
      let resolved: string;
      try { resolved = this.resolvePath(target); } catch { continue; }
      if (existsSync(resolved)) continue;
      try {
        const response = await fetch(httpUrl(file.downloadUrl), {
          headers: authHeaders,
          signal: signal ? AbortSignal.any([signal, AbortSignal.timeout(120_000)]) : AbortSignal.timeout(120_000),
          redirect: 'error'
        });
        if (!response.ok) continue;
        const chunks: Uint8Array[] = [];
        let size = 0;
        let tooLarge = false;
        for await (const chunk of response.body ?? []) {
          size += chunk.length;
          if (size > (this.options.maxFileBytes ?? 100 * 1024 * 1024)) {
            await response.body?.cancel().catch(() => undefined);
            tooLarge = true;
            break;
          }
          chunks.push(chunk);
        }
        if (tooLarge) continue;
        const buffer = Buffer.concat(chunks);
        await this.writeFile(target, buffer);
        if (target.startsWith('/workspace/outputs/')) {
          this.outputHashes.set(target, createHash('sha256').update(buffer).digest('hex'));
        }
        restored++;
      } catch (error) {
        if (signal?.aborted) throw error;
      }
    }
    return restored;
  }
  private async hashFile(path: string): Promise<{ size: number; sha256: string }> {
    const target = this.resolvePath(path);
    const fd = openSync(target, constants.O_RDONLY | constants.O_NOFOLLOW);
    try {
      const info = fstatSync(fd);
      if (!info.isFile() || info.size > (this.options.maxFileBytes ?? 100 * 1024 * 1024)) {
        closeSync(fd);
        throw new Error('Not a regular file or file too large');
      }
      const hash = createHash('sha256');
      await new Promise<void>((resolveHash, rejectHash) => {
        const stream = createReadStream('', { fd, autoClose: true });
        stream.on('data', chunk => hash.update(chunk));
        stream.on('error', rejectHash);
        stream.on('end', () => resolveHash());
      });
      return { size: info.size, sha256: hash.digest('hex') };
    } catch (error) {
      try { closeSync(fd); } catch { /* Already closed by stream or earlier closeSync. */ }
      throw error;
    }
  }
  async collectOutputFiles(onError?: (path: string, error: unknown) => void): Promise<OutputFile[]> {
    const files: OutputFile[] = [];
    const queue = ['/workspace/outputs'];
    while (queue.length) {
      const directory = queue.shift()!;
      let names: string[];
      try { names = readdirSync(this.resolvePath(directory)).sort(); }
      catch (error) { onError?.(directory, error); continue; }
      for (const name of names) {
        const path = posix.join(directory, name);
        try {
          const info = statSync(this.resolvePath(path));
          if (info.isDirectory()) { queue.push(path); continue; }
          if (!info.isFile()) throw new Error('Special files are not allowed');
          const { size, sha256: hash } = await this.hashFile(path);
          if (this.outputHashes.get(path) !== hash) {
            files.push({ fileName: name, sandboxPath: path, size, sha256: hash });
            this.outputHashes.set(path, hash);
          }
        } catch (error) { onError?.(path, error); }
      }
    }
    return files;
  }
  async destroy(): Promise<void> {
    if (this.destroyed) return;
    for (const controller of this.running) controller.abort();
    await Promise.allSettled(this.pending);
    this.resolvePath('/workspace');
    this.destroyed = true;
    makeDirectoriesWritable(join(this.workspacePath, '.skills'));
    rmSync(dirname(this.workspacePath), { recursive: true, force: true });
  }
}
