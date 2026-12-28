import { existsSync, statSync } from 'node:fs';
import { mkdir } from 'node:fs/promises';
import { dirname, join, resolve } from 'node:path';
import { HttpError } from '../types.js';
import { runProcess } from '../sandbox/process.js';

export interface PythonPackage { name: string; version: string }
export interface PythonEnvOptions {
  venvDir?: string; basePython?: string; indexUrl?: string; runner?: typeof runProcess;
  dockerImage?: string; dockerUser?: string; dockerCommand?: string; packagesDir?: string;
}
const protectedPackages = new Set(['pip', 'setuptools', 'wheel']);
const specPattern = /^[A-Za-z0-9](?:[A-Za-z0-9._-]*[A-Za-z0-9])?(?:\[[A-Za-z0-9,._-]+\])?(?:(?:===|==|!=|<=|>=|~=|<|>)[A-Za-z0-9.*+_!-]+(?:,(?:===|==|!=|<=|>=|~=|<|>)[A-Za-z0-9.*+_!-]+)*)?$/;
const namePattern = /^[A-Za-z0-9](?:[A-Za-z0-9._-]*[A-Za-z0-9])?$/;
const dockerHostEnv = { PATH: '/usr/local/bin:/usr/bin:/bin:/opt/homebrew/bin' };
const dockerUninstallScript = `
import importlib.metadata as md, os, pathlib, re, shutil, sys
root = pathlib.Path('/opt/skill-packages').resolve()
targets = {re.sub(r'[-_.]+', '-', name).lower() for name in sys.argv[1:]}
removed, missing = [], []
by_norm = {}
for dist in md.distributions(path=[str(root)]):
    name = dist.metadata.get('Name') or ''
    if name:
        by_norm.setdefault(re.sub(r'[-_.]+', '-', name).lower(), []).append(dist)
for target in sorted(targets):
    dists = by_norm.get(target)
    if not dists:
        missing.append(target)
        continue
    for dist in dists:
        files = list(dist.files or [])
        for rel in files:
            p = (root / str(rel)).resolve()
            if root in p.parents and p.exists():
                if p.is_dir() and not p.is_symlink():
                    shutil.rmtree(p, ignore_errors=True)
                else:
                    p.unlink(missing_ok=True)
        dist_path = getattr(dist, '_path', None)
        if dist_path:
            dp = pathlib.Path(dist_path).resolve()
            if root in dp.parents and dp.exists():
                shutil.rmtree(dp, ignore_errors=True)
    removed.append(target)
for dirpath, dirnames, filenames in os.walk(root, topdown=False):
    cur = pathlib.Path(dirpath)
    if cur != root and not dirnames and not filenames:
        cur.rmdir()
if removed:
    print('Removed from /opt/skill-packages:', ', '.join(removed))
if missing:
    print('Not found in dynamic package directory (base image packages cannot be removed):', ', '.join(missing), file=sys.stderr)
    sys.exit(1 if not removed else 0)
`.trim();

export class PythonEnvManager {
  readonly venvDir: string;
  readonly indexUrl: string | undefined;
  readonly dockerImage: string | undefined;
  readonly packagesDir: string | undefined;
  private readonly dockerUser: string;
  private readonly dockerCommand: string;
  private readonly basePython: string;
  private readonly runner: typeof runProcess;
  private creating?: Promise<void>;
  private busy = false;
  constructor(options: PythonEnvOptions = {}) {
    this.venvDir = resolve(options.venvDir || process.env.SANDBOX_PYTHON_VENV || '.runtime/python-venv');
    this.basePython = options.basePython || process.env.SANDBOX_PYTHON_BASE || 'python3';
    this.indexUrl = (options.indexUrl ?? process.env.SANDBOX_PIP_INDEX_URL)?.trim() || undefined;
    this.dockerImage = options.dockerImage?.trim() || undefined;
    this.packagesDir = options.packagesDir?.trim() ? resolve(options.packagesDir.trim()) : undefined;
    this.dockerUser = options.dockerUser?.trim() || '1000:1000';
    this.dockerCommand = options.dockerCommand?.trim() || 'docker';
    this.runner = options.runner ?? runProcess;
  }
  private isDockerMode(): boolean {
    return Boolean(this.dockerImage && this.packagesDir);
  }
  async ensureVenv(): Promise<void> {
    if (this.isDockerMode()) {
      await mkdir(this.packagesDir!, { recursive: true, mode: 0o755 });
      return;
    }
    if (this.creating) return this.creating;
    if (existsSync(join(this.venvDir, 'bin/python'))) return;
    this.creating = (async () => {
      await mkdir(dirname(this.venvDir), { recursive: true, mode: 0o700 });
      const result = await this.runner([this.basePython, '-m', 'venv', this.venvDir], process.cwd(), { ...process.env } as Record<string, string>, { timeoutMs: 120_000 });
      if (result.exitCode !== 0) throw new Error('Python virtual environment creation failed: ' + result.stderr);
    })();
    try { await this.creating; } finally { this.creating = undefined; }
  }
  getEnvOverlay(): Record<string, string> {
    if (!existsSync(this.venvDir) || !statSync(this.venvDir).isDirectory()) return {};
    const env: Record<string, string> = { PATH: `${join(this.venvDir, 'bin')}:/usr/local/bin:/usr/bin:/bin`, VIRTUAL_ENV: this.venvDir, PIP_DISABLE_PIP_VERSION_CHECK: '1' };
    if (!process.env.SSL_CERT_FILE && existsSync('/etc/ssl/cert.pem')) {
      env.SSL_CERT_FILE = '/etc/ssl/cert.pem';
      if (!process.env.PIP_CERT) env.PIP_CERT = '/etc/ssl/cert.pem';
      if (!process.env.REQUESTS_CA_BUNDLE) env.REQUESTS_CA_BUNDLE = '/etc/ssl/cert.pem';
    }
    return env;
  }
  async listPackages(): Promise<{ pythonVersion: string; venvPath: string; indexUrl?: string; ready: true; packages: PythonPackage[] }> {
    await this.ensureVenv();
    if (this.isDockerMode()) {
      const baseArgs = [this.dockerCommand, 'run', '--rm', '--user', this.dockerUser, '--network=none',
        '--mount', `type=bind,src=${this.packagesDir!},dst=/opt/skill-packages,readonly`,
        '--env', 'PYTHONPATH=/opt/skill-packages', this.dockerImage!];
      const version = await this.runner([...baseArgs, 'python3', '--version'], process.cwd(), dockerHostEnv, { timeoutMs: 30_000 });
      const result = await this.runner([...baseArgs, 'python3', '-m', 'pip', 'list', '--format=json'], process.cwd(), dockerHostEnv, { timeoutMs: 30_000 });
      if (version.exitCode !== 0 || result.exitCode !== 0 || result.truncated) throw new Error('Cannot list Python environment packages');
      const packages: unknown = JSON.parse(result.stdout);
      if (!Array.isArray(packages) || packages.some(pkg => !pkg || typeof pkg.name !== 'string' || typeof pkg.version !== 'string')) throw new Error('Invalid pip package list');
      return { pythonVersion: (version.stdout || version.stderr).trim(), venvPath: this.packagesDir!, indexUrl: this.indexUrl, ready: true, packages };
    }
    const python = join(this.venvDir, 'bin/python');
    const env = { ...process.env, ...this.getEnvOverlay() } as Record<string, string>;
    const version = await this.runner([python, '--version'], process.cwd(), env, { timeoutMs: 30_000 });
    const result = await this.runner([python, '-m', 'pip', 'list', '--format=json'], process.cwd(), env, { timeoutMs: 30_000 });
    if (version.exitCode !== 0 || result.exitCode !== 0 || result.truncated) throw new Error('Cannot list Python environment packages');
    const packages: unknown = JSON.parse(result.stdout);
    if (!Array.isArray(packages) || packages.some(pkg => !pkg || typeof pkg.name !== 'string' || typeof pkg.version !== 'string')) throw new Error('Invalid pip package list');
    return { pythonVersion: (version.stdout || version.stderr).trim(), venvPath: this.venvDir, indexUrl: this.indexUrl, ready: true, packages };
  }
  async installPackages(specs: string[], signal?: AbortSignal) {
    if (!Array.isArray(specs) || !specs.length || specs.length > 50) throw new HttpError(400, 'Expected 1 to 50 Python package specs');
    const validated = specs.map(spec => {
      if (typeof spec !== 'string') throw new HttpError(400, 'Invalid Python package spec');
      const value = spec.trim();
      if (value.length > 200 || /[\s;&|`$@:\\\x00/]/.test(value) || !specPattern.test(value)) throw new HttpError(400, 'Invalid Python package spec');
      return value;
    });
    if (this.busy) throw new HttpError(409, 'Python 依赖操作正在进行中，请稍后重试');
    this.busy = true;
    try {
      signal?.throwIfAborted();
      await this.ensureVenv();
      const result = this.isDockerMode()
        ? await this.runner([this.dockerCommand, 'run', '--rm', '--user', this.dockerUser,
            '--mount', `type=bind,src=${this.packagesDir!},dst=/opt/skill-packages`,
            '--env', 'HOME=/tmp', '--env', 'PIP_CACHE_DIR=/tmp/pip-cache', '--env', 'PIP_DISABLE_PIP_VERSION_CHECK=1',
            this.dockerImage!, 'python3', '-m', 'pip', 'install', '--no-input', '--target', '/opt/skill-packages', '--upgrade',
            ...(this.indexUrl ? ['--index-url', this.indexUrl] : []), '--', ...validated],
          process.cwd(), dockerHostEnv, { timeoutMs: 300_000, signal })
        : await this.runner([join(this.venvDir, 'bin/python'), '-m', 'pip', 'install', '--no-input',
            ...(this.indexUrl ? ['--index-url', this.indexUrl] : []), '--', ...validated], process.cwd(),
          { ...process.env, ...this.getEnvOverlay() } as Record<string, string>, { timeoutMs: 300_000, signal });
      const { packages } = await this.listPackages();
      return { ok: result.exitCode === 0, exitCode: result.exitCode, installedSpecs: validated, stdout: result.stdout, stderr: result.stderr, packages };
    } finally { this.busy = false; }
  }
  async uninstallPackages(packages: string[], signal?: AbortSignal) {
    if (!Array.isArray(packages) || !packages.length || packages.length > 50) throw new HttpError(400, 'Expected 1 to 50 Python package names');
    const validated = packages.map(name => {
      if (typeof name !== 'string' || name.trim().length > 200 || !namePattern.test(name.trim())) throw new HttpError(400, 'Invalid Python package name');
      const value = name.trim();
      if (protectedPackages.has(value.toLowerCase())) throw new HttpError(400, 'Cannot uninstall protected Python package: ' + value);
      return value;
    });
    if (this.busy) throw new HttpError(409, 'Python 依赖操作正在进行中，请稍后重试');
    this.busy = true;
    try {
      signal?.throwIfAborted();
      await this.ensureVenv();
      const result = this.isDockerMode()
        ? await this.runner([this.dockerCommand, 'run', '--rm', '--user', this.dockerUser, '--network=none',
            '--mount', `type=bind,src=${this.packagesDir!},dst=/opt/skill-packages`,
            this.dockerImage!, 'python3', '-c', dockerUninstallScript, ...validated],
          process.cwd(), dockerHostEnv, { timeoutMs: 120_000, signal })
        : await this.runner([join(this.venvDir, 'bin/python'), '-m', 'pip', 'uninstall', '-y', '--no-input', '--', ...validated], process.cwd(),
          { ...process.env, ...this.getEnvOverlay() } as Record<string, string>, { timeoutMs: 120_000, signal });
      const { packages: remaining } = await this.listPackages();
      return { ok: result.exitCode === 0, exitCode: result.exitCode, removedPackages: validated, stdout: result.stdout, stderr: result.stderr, packages: remaining };
    } finally { this.busy = false; }
  }
}

export const pythonEnv = new PythonEnvManager();
