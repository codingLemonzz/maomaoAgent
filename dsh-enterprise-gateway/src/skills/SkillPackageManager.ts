import { createHash, randomUUID } from 'node:crypto';
import { lstat, mkdir, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { join, resolve } from 'node:path';
import { httpUrl, type AuthorizedSkill } from '../types.js';
import type { SandboxInstance } from '../sandbox/types.js';
import { extractZipToDirectory } from './zipExtract.js';

export class SkillPackageManager {
  private readonly downloaded = new Map<string, string>();
  constructor(readonly cacheRoot = process.env.SKILL_CACHE_DIR || resolve('.runtime/skill-cache')) {}

  async ensureCached(skill: AuthorizedSkill, jwt: string, signal: AbortSignal): Promise<{ cacheDir: string; files: string[] }> {
    signal.throwIfAborted();
    if (!skill.packageUrl) throw new Error('Skill package URL is required');
    if (skill.packageSha256 !== undefined && !/^[a-f0-9]{64}$/.test(skill.packageSha256)) throw new Error('Invalid skill package SHA-256');
    let cacheKey = skill.packageSha256 ?? this.downloaded.get(skill.packageUrl);
    if (cacheKey) {
      const cacheDir = join(this.cacheRoot, cacheKey);
      try {
        if ((await lstat(cacheDir)).isSymbolicLink() || !(await lstat(join(cacheDir, '.ready'))).isFile()) throw new Error('Unsafe skill cache');
        const files: unknown = JSON.parse(await readFile(join(cacheDir, '.ready'), 'utf8'));
        if (!Array.isArray(files) || files.some(file => typeof file !== 'string')) throw new Error('Invalid skill cache manifest');
        return { cacheDir, files: files as string[] };
      } catch (error) { if ((error as NodeJS.ErrnoException).code !== 'ENOENT') throw error; }
    }
    const downloadSignal = AbortSignal.any([signal, AbortSignal.timeout(30_000)]);
    const response = await fetch(httpUrl(skill.packageUrl), { headers: { 'X-Internal-User-Token': jwt }, redirect: 'error', signal: downloadSignal });
    const maximum = 20 * 1024 * 1024;
    if (!response.ok || Number(response.headers.get('content-length')) > maximum) {
      await response.body?.cancel();
      throw new Error(response.ok ? 'Skill package exceeds 20 MB limit' : `Skill package download failed: HTTP ${response.status}`);
    }
    const chunks: Uint8Array[] = [];
    let size = 0;
    const reader = response.body?.getReader();
    try {
      if (reader) while (true) {
        downloadSignal.throwIfAborted();
        const { done, value } = await reader.read(); if (done) break;
        size += value.length;
        if (size > maximum) throw new Error('Skill package exceeds 20 MB limit');
        chunks.push(value);
      }
    } finally { await reader?.cancel().catch(() => undefined); reader?.releaseLock(); }
    const buffer = Buffer.concat(chunks);
    cacheKey = createHash('sha256').update(buffer).digest('hex');
    if (skill.packageSha256 && skill.packageSha256 !== cacheKey) throw new Error('Skill package SHA-256 mismatch');
    signal.throwIfAborted();
    await mkdir(this.cacheRoot, { recursive: true, mode: 0o700 });
    const temporary = join(this.cacheRoot, '.tmp-' + randomUUID());
    const cacheDir = join(this.cacheRoot, cacheKey);
    try {
      await mkdir(temporary, { mode: 0o700 });
      const files = extractZipToDirectory(buffer, temporary);
      signal.throwIfAborted();
      await writeFile(join(temporary, '.ready'), JSON.stringify(files), { mode: 0o600 });
      try { await rename(temporary, cacheDir); }
      catch (error) {
        if (!['EEXIST', 'ENOTEMPTY'].includes((error as NodeJS.ErrnoException).code ?? '') || !(await lstat(join(cacheDir, '.ready'))).isFile()) throw error;
      }
      this.downloaded.set(skill.packageUrl, cacheKey);
      return { cacheDir, files };
    } finally { await rm(temporary, { recursive: true, force: true }); }
  }

  async materializeToSandbox(sandbox: SandboxInstance, skill: AuthorizedSkill, jwt: string, signal: AbortSignal): Promise<{ baseDir: string; files: string[] }> {
    const { cacheDir } = await this.ensureCached(skill, jwt, signal);
    signal.throwIfAborted();
    const files = await sandbox.mountSkillFiles(skill.skillKey, cacheDir);
    return { baseDir: '/workspace/.skills/' + skill.skillKey, files };
  }
}
