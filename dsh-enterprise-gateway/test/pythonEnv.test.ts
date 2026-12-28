import test from 'node:test';
import assert from 'node:assert/strict';
import { once } from 'node:events';
import fs from 'node:fs';
import { mkdir, writeFile } from 'node:fs/promises';
import { syncBuiltinESMExports } from 'node:module';
import { join } from 'node:path';
import { PythonEnvManager } from '../src/runtime/PythonEnvManager.js';
import { LocalIsolatedSandboxProvider } from '../src/sandbox/LocalIsolatedSandboxProvider.js';
import { EmbeddedOrchestratorDriver } from '../src/harness/EmbeddedOrchestratorDriver.js';
import { createGateway } from '../src/server.js';
import { verifyInternalJwt } from '../src/auth/internalJwt.js';
import type { ExecOptions } from '../src/sandbox/types.js';
import { temporaryDirectory, token, jwtSecret, issuer } from './helpers.js';

test('Python environment overlay: system CA fallback preserves configured certificate settings', async t => {
  const temp = await temporaryDirectory();
  const manager = new PythonEnvManager({ venvDir: join(temp.root, 'venv') });
  const keys = ['SSL_CERT_FILE', 'PIP_CERT', 'REQUESTS_CA_BUNDLE'] as const;
  const previous = keys.map(key => process.env[key]);
  const originalExists = fs.existsSync;
  let hasSystemCert = true;
  t.mock.method(fs, 'existsSync', (path: fs.PathLike) => path === '/etc/ssl/cert.pem' ? hasSystemCert : originalExists(path));
  syncBuiltinESMExports();
  try {
    for (const key of keys) delete process.env[key];
    assert.deepEqual(manager.getEnvOverlay(), {});
    await mkdir(manager.venvDir);
    const overlay = manager.getEnvOverlay();
    for (const key of keys) {
      assert.equal(overlay[key], '/etc/ssl/cert.pem');
      assert.equal(process.env[key], undefined);
    }
    assert.equal(overlay.VIRTUAL_ENV, manager.venvDir);
    assert.equal(overlay.PIP_DISABLE_PIP_VERSION_CHECK, '1');
    for (const key of keys) {
      process.env[key] = `/custom/${key}.pem`;
      const configured = manager.getEnvOverlay();
      assert.equal(configured[key], undefined);
      for (const other of keys.filter(other => other !== key)) assert.equal(configured[other], key === 'SSL_CERT_FILE' ? undefined : '/etc/ssl/cert.pem');
      delete process.env[key];
    }
    hasSystemCert = false;
    for (const key of keys) assert.equal(manager.getEnvOverlay()[key], undefined);
  } finally {
    keys.forEach((key, index) => { const value = previous[index]; if (value === undefined) delete process.env[key]; else process.env[key] = value; });
    t.mock.restoreAll(); syncBuiltinESMExports();
    await temp.cleanup();
  }
});

test('Python dependencies: strict PEP 508 validation, protected packages, argv and timeouts', async () => {
  const temp = await temporaryDirectory();
  const calls: { argv: readonly string[]; options: ExecOptions; env: Record<string, string> }[] = [];
  const venvDir = join(temp.root, 'venv');
  await mkdir(join(venvDir, 'bin'), { recursive: true }); await writeFile(join(venvDir, 'bin/python'), 'fixture');
  let fail = false;
  const manager = new PythonEnvManager({ venvDir, indexUrl: ' https://pypi.example/simple ', runner: async (argv, _cwd, env, options = {}) => {
    calls.push({ argv, options, env });
    return { exitCode: fail && argv.includes('install') ? 1 : 0, signal: null, stdout: argv.includes('--version') ? 'Python 3.13.3\n' : argv.includes('list') ? '[{"name":"pip","version":"25.0"}]' : 'operation output', stderr: '', truncated: false };
  } });
  try {
    for (const spec of ['-e .', 'git+https://host/repo', '--index-url https://evil', 'pkg; rm -rf /', 'pkg && whoami', 'pkg|cat',
      'pkg`id`', 'pkg$(id)', 'pkg@https://host', 'pkg/relative', 'pkg\\path', 'pkg\0x', 'pkg==1 2', 'pkg\nother', 'pkg;python_version>="3"', '', 'a'.repeat(201)]) {
      await assert.rejects(manager.installPackages([spec]), { status: 400 });
    }
    for (const specs of [[], Array(51).fill('a'), ['ok', 1], 'pip']) await assert.rejects(manager.installPackages(specs as string[]), { status: 400 });
    for (const name of ['pip', 'PIP', ' Setuptools ', 'WHEEL', '-pkg', 'pkg==1', 'pkg;id', 'pkg/name', '']) await assert.rejects(manager.uninstallPackages([name]), { status: 400 });
    assert.equal(calls.length, 0);
    const specs = [' requests>=2.31,<3 ', 'pandas==2.2.*', 'foo[extra,other]>=1.0', 'a===1!2.0+local', 'a_b-c.d!=1.0', 'a~=2.0'];
    const result = await manager.installPackages(specs);
    assert.equal(result.ok, true); assert.deepEqual(result.installedSpecs, specs.map(spec => spec.trim()));
    assert.deepEqual(result.packages, [{ name: 'pip', version: '25.0' }]);
    assert.deepEqual(calls[0]?.argv, [join(venvDir, 'bin/python'), '-m', 'pip', 'install', '--no-input', '--index-url', 'https://pypi.example/simple', '--', ...result.installedSpecs]);
    assert.equal(calls[0]?.options.timeoutMs, 300_000); assert.equal(calls[0]?.env.VIRTUAL_ENV, venvDir);
    calls.length = 0;
    const removed = await manager.uninstallPackages([' Requests ', 'foo-bar']); assert.equal(removed.ok, true);
    assert.deepEqual(calls[0]?.argv, [join(venvDir, 'bin/python'), '-m', 'pip', 'uninstall', '-y', '--no-input', '--', 'Requests', 'foo-bar']);
    assert.equal(calls[0]?.options.timeoutMs, 120_000);
    fail = true; assert.equal((await manager.installPackages(['missing-package'])).ok, false);
    await assert.rejects(manager.installPackages(['requests'], AbortSignal.abort()), /abort/i);
    fail = false; assert.equal((await manager.installPackages(['requests'])).ok, true);
  } finally { await temp.cleanup(); }
});

test('Python venv: real creation/listing and sandbox python/python3 automatically use the managed environment', async () => {
  const temp = await temporaryDirectory(); const manager = new PythonEnvManager({ venvDir: join(temp.root, 'venv') });
  const provider = new LocalIsolatedSandboxProvider({ root: join(temp.root, 'sandboxes'), pythonEnv: manager });
  try {
    assert.deepEqual(manager.getEnvOverlay(), {});
    const sandbox = await provider.create('101', 'python');
    assert.equal((await sandbox.exec([process.execPath, '-e', 'console.log("before venv")'])).exitCode, 0);
    await Promise.all([manager.ensureVenv(), manager.ensureVenv()]);
    const info = await manager.listPackages();
    assert.equal(info.ready, true); assert.equal(info.venvPath, manager.venvDir); assert.match(info.pythonVersion, /^Python 3\./);
    assert.ok(info.packages.some(pkg => pkg.name === 'pip'));
    for (const executable of ['python3', 'python']) {
      const result = await sandbox.exec([executable, '-c', 'import sys,os; print(sys.prefix); print(os.environ["VIRTUAL_ENV"]); print(os.environ["PIP_DISABLE_PIP_VERSION_CHECK"])']);
      assert.equal(result.exitCode, 0, result.stderr); assert.equal(result.stdout, `${manager.venvDir}\n${manager.venvDir}\n1\n`);
    }
    const partial = new PythonEnvManager({ venvDir: join(temp.root, 'partial') });
    await mkdir(partial.venvDir); assert.match(partial.getEnvOverlay().PATH!, /partial\/bin:/);
  } finally { await provider.close(); await temp.cleanup(); }
});

test('Python HTTP admin: JWT/scope checks, trusted configuration, operations and concurrent HTTP 409', async () => {
  const temp = await temporaryDirectory(); const venvDir = join(temp.root, 'venv');
  await mkdir(join(venvDir, 'bin'), { recursive: true }); await writeFile(join(venvDir, 'bin/python'), 'fixture');
  let release: (() => void) | undefined; let started: (() => void) | undefined;
  let blocked = false;
  const installStarted = new Promise<void>(resolve => { started = resolve; });
  const manager = new PythonEnvManager({ venvDir, runner: async argv => {
    if (argv.includes('install') && blocked) { started?.(); await new Promise<void>(resolve => { release = resolve; }); }
    return { exitCode: 0, signal: null, stdout: argv.includes('--version') ? 'Python 3.13.3' : argv.includes('list') ? '[]' : 'ok', stderr: '', truncated: false };
  } });
  const gateway = createGateway({ jwt: { secret: jwtSecret, issuer }, pythonEnv: manager,
    sandboxProvider: new LocalIsolatedSandboxProvider({ root: join(temp.root, 'sandboxes') }), driver: new EmbeddedOrchestratorDriver({ mode: 'mock' }), sandboxMode: 'local' });
  gateway.server.listen(0, '127.0.0.1'); await once(gateway.server, 'listening');
  const address = gateway.server.address(); assert.ok(address && typeof address !== 'string');
  const baseUrl = `http://127.0.0.1:${address.port}/internal/runtime/python`;
  const jwt = token('admin-python-deps', { scope: 'admin:python-deps' });
  const headers = { 'X-Internal-User-Token': jwt, 'Content-Type': 'application/json' };
  try {
    assert.equal(verifyInternalJwt(jwt, 'admin-python-deps', { secret: jwtSecret, issuer }).scope, 'admin:python-deps');
    for (const auth of [undefined, 'invalid', token('admin-python-deps', { exp: 1, iat: 0 }), token('admin-python-deps', { scope: 1 as unknown as string })]) {
      const response = await fetch(baseUrl + '/packages', { headers: auth ? { 'X-Internal-User-Token': auth } : {} });
      assert.equal(response.status, 401); await response.text();
    }
    for (const auth of [token('admin-python-deps'), token('admin-python-deps', { scope: 'admin:other' }), token('wrong-session', { scope: 'admin:python-deps' })]) {
      const response = await fetch(baseUrl + '/packages', { headers: { 'X-Internal-User-Token': auth } });
      assert.equal(response.status, 403); await response.text();
    }
    let response = await fetch(baseUrl + '/packages', { headers }); assert.equal(response.status, 200); assert.equal((await response.json()).ready, true);
    for (const body of [{ specs: ['requests'], indexUrl: 'https://evil' }, { specs: '-e .' }, { specs: ['pkg;id'] }, { specs: [1] }, []]) {
      response = await fetch(baseUrl + '/install', { method: 'POST', headers, body: JSON.stringify(body) }); assert.equal(response.status, 400); await response.text();
    }
    response = await fetch(baseUrl + '/install', { method: 'POST', headers, body: '{"specs":["requests>=2"]}' });
    assert.equal(response.status, 200); assert.deepEqual((await response.json()).installedSpecs, ['requests>=2']);
    response = await fetch(baseUrl + '/uninstall', { method: 'POST', headers, body: '{"packages":["PIP"]}' }); assert.equal(response.status, 400); await response.text();
    response = await fetch(baseUrl + '/uninstall', { method: 'POST', headers, body: '{"packages":["requests"]}' });
    assert.equal(response.status, 200); assert.deepEqual((await response.json()).removedPackages, ['requests']);
    blocked = true;
    const first = fetch(baseUrl + '/install', { method: 'POST', headers, body: '{"specs":["requests"]}' });
    await installStarted;
    for (const action of ['install', 'uninstall']) {
      response = await fetch(baseUrl + '/' + action, { method: 'POST', headers, body: JSON.stringify(action === 'install' ? { specs: ['pandas'] } : { packages: ['requests'] }) });
      assert.equal(response.status, 409); assert.equal((await response.json()).error, 'Python 依赖操作正在进行中，请稍后重试');
    }
    release?.(); response = await first; assert.equal(response.status, 200); await response.text();
    blocked = false;
    response = await fetch(baseUrl + '/uninstall', { method: 'POST', headers, body: '{"packages":["requests"]}' }); assert.equal(response.status, 200); await response.text();
  } finally { release?.(); await gateway.close(); await temp.cleanup(); }
});
