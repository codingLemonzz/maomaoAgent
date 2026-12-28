import test from 'node:test';
import assert from 'node:assert/strict';
import { symlink, writeFile, stat } from 'node:fs/promises';
import { join } from 'node:path';
import { LocalIsolatedSandboxProvider } from '../src/sandbox/LocalIsolatedSandboxProvider.js';
import { DockerSandboxProvider, dockerCreateArgs } from '../src/sandbox/DockerSandboxProvider.js';
import { httpFixture, temporaryDirectory } from './helpers.js';

test('local sandbox: blocks lexical traversal, absolute host paths and symlink escape', async () => {
  const temp = await temporaryDirectory(); const provider = new LocalIsolatedSandboxProvider({ root: temp.root });
  try {
    const sandbox = await provider.create('u1', 's1');
    for (const path of ['../other', '/etc/passwd', '/workspace/../other', 'uploads/../../secret', 'uploads\\..\\secret']) await assert.rejects(sandbox.readFile(path), /denied/);
    await symlink(temp.root, join(sandbox.workspacePath, 'link'));
    await assert.rejects(sandbox.writeFile('/workspace/link/escaped', 'no'), /symlink/);
    await assert.rejects(sandbox.readFile('/workspace/link/secret'), /symlink/);
  } finally { await provider.close(); await temp.cleanup(); }
});
test('local sandbox: real uploaded CSV -> Node script -> new output artifact with stable dedup', async () => {
  const temp = await temporaryDirectory(); const provider = new LocalIsolatedSandboxProvider({ root: temp.root });
  const upstream = await httpFixture((_req, res) => res.end('amount\n10\n20\n'));
  try {
    const sandbox = await provider.create('u1', 's1');
    await sandbox.injectInputFiles([{ fileName: 'sales.csv', downloadUrl: upstream.url }]);
    const executed = await sandbox.exec([process.execPath, '-e', "const fs=require('fs');const csv=fs.readFileSync('uploads/sales.csv','utf8');const sum=csv.trim().split('\\n').slice(1).reduce((n,v)=>n+Number(v),0);fs.writeFileSync('outputs/total.txt',String(sum));console.log('sum='+sum)"]);
    assert.equal(executed.exitCode, 0); assert.equal(executed.stdout, 'sum=30\n');
    const files = await sandbox.collectOutputFiles(); assert.equal(files[0]?.sandboxPath, '/workspace/outputs/total.txt');
    assert.equal((await sandbox.readFile(files[0]!.sandboxPath)).toString(), '30');
    assert.deepEqual(await sandbox.collectOutputFiles(), []);
    await sandbox.writeFile('/workspace/outputs/total.txt', '40'); assert.equal((await sandbox.collectOutputFiles()).length, 1);
  } finally { await provider.close(); await upstream.close(); await temp.cleanup(); }
});
test('local sandbox: enforces execution timeout and kills the process group', async () => {
  const temp = await temporaryDirectory(); const provider = new LocalIsolatedSandboxProvider({ root: temp.root, timeoutMs: 80 });
  try { const sandbox = await provider.create('u', 's'); await assert.rejects(sandbox.exec([process.execPath, '-e', 'setInterval(()=>{},1000)']), /timed out/); }
  finally { await provider.close(); await temp.cleanup(); }
});
test('local sandbox: stdout/stderr are bounded and host secrets/environment injection are stripped', async () => {
  const temp = await temporaryDirectory(); const provider = new LocalIsolatedSandboxProvider({ root: temp.root, maxOutputBytes: 128 });
  const prior = process.env.GATEWAY_TEST_SECRET; process.env.GATEWAY_TEST_SECRET = 'must-not-appear';
  try {
    const sandbox = await provider.create('u', 's');
    const output = await sandbox.exec([process.execPath, '-e', "console.log(process.env.GATEWAY_TEST_SECRET??'scrubbed');process.stdout.write('x'.repeat(10000));process.stderr.write('y'.repeat(10000));"]);
    assert.match(output.stdout, /scrubbed/); assert.equal(output.truncated, true); assert.ok(Buffer.byteLength(output.stdout + output.stderr) <= 128);
    const unicode = await sandbox.exec([process.execPath, '-e', "process.stdout.write('好'.repeat(1000))"], { maxOutputBytes: 127 });
    assert.equal(unicode.truncated, true); assert.ok(Buffer.byteLength(unicode.stdout) <= 127); assert.ok(!unicode.stdout.includes('\uFFFD'));
    await assert.rejects(sandbox.exec([process.execPath, '-e', ''], { env: { NODE_OPTIONS: '--inspect' } }), /denied/);
  } finally { if (prior === undefined) delete process.env.GATEWAY_TEST_SECRET; else process.env.GATEWAY_TEST_SECRET = prior; await provider.close(); await temp.cleanup(); }
});
test('local sandbox: cross-user directory isolation, unsafe owner IDs and lifecycle cleanup', async () => {
  const temp = await temporaryDirectory(); const provider = new LocalIsolatedSandboxProvider({ root: temp.root });
  try {
    const a = await provider.create('alice', 'same'); const b = await provider.create('bob', 'same');
    assert.notEqual(a.workspacePath, b.workspacePath); await a.writeFile('private.txt', 'alice');
    await assert.rejects(b.readFile('private.txt'), /ENOENT/); await assert.rejects(provider.create('../escape', 's'), /Invalid/);
    await provider.destroy('alice', 'same'); await assert.rejects(stat(a.workspacePath), /ENOENT/);
    await assert.rejects(a.readFile('private.txt'), /destroyed/); await b.writeFile('private.txt', 'bob');
  } finally { await provider.close(); await temp.cleanup(); }
});
test('Docker: hardened container arguments use non-root, no network, resource caps and dedicated mount', () => {
  const args = dockerCreateArgs('sandbox', '/safe/session/workspace', { root: '/safe', cpus: 1.5, memory: '512m', pidsLimit: 64 });
  for (const flag of ['--network=none', '--cap-drop=ALL', '--security-opt=no-new-privileges', '--read-only', '--init']) assert.ok(args.includes(flag));
  assert.equal(args[args.indexOf('--user') + 1], '1000:1000'); assert.equal(args[args.indexOf('--cpus') + 1], '1.5');
  assert.equal(args[args.indexOf('--memory') + 1], '512m'); assert.equal(args[args.indexOf('--pids-limit') + 1], '64');
  assert.ok(args.includes('type=bind,src=/safe/session/workspace,dst=/workspace'));
  assert.throws(() => dockerCreateArgs('s', '/tmp', { root: '/tmp', user: '0:0' }), /non-root/);
});
test('Docker: pool adapter allocates, executes, reuses and reclaims idle containers via injected CLI', async () => {
  const temp = await temporaryDirectory(); const command = join(temp.root, 'docker-fixture');
  await writeFile(command, '#!/bin/sh\ncase "$1" in\nrun) echo fixture-container ;;\nexec) echo fixture-output ;;\nrm) echo removed ;;\nesac\n', { mode: 0o700 });
  const provider = new DockerSandboxProvider({ root: join(temp.root, 'pool'), command, idleTtlMs: 1000 });
  try {
    const instance = await provider.create('u', 's'); assert.equal(instance.mode, 'docker');
    assert.equal(await provider.create('u', 's'), instance);
    assert.equal((await instance.exec(['node', '-v'])).stdout, 'fixture-output\n');
    const release = instance.retain!();
    await provider.cleanupIdle(Date.now() + 31 * 60_000);
    assert.equal((await stat(instance.workspacePath)).isDirectory(), true);
    release(); release(); // Releasing twice must not corrupt the busy count or prevent future cleanup.
    await provider.cleanupIdle(Date.now() + 2000); await assert.rejects(stat(instance.workspacePath), /ENOENT/);
  } finally { await provider.close(); await temp.cleanup(); }
});

test('Docker sandbox: mounts shared pythonPackagesDir read-only and rejects unsafe mount paths', async () => {
  const args = dockerCreateArgs('dsh-ent-py', '/tmp/ws', {
    root: '/tmp',
    image: 'multi-agent-sandbox:latest',
    pythonPackagesDir: '/data/multi-agent-service/runtime/python-packages'
  });
  assert.ok(args.includes('type=bind,src=/data/multi-agent-service/runtime/python-packages,dst=/opt/skill-packages,readonly'));
  assert.ok(args.includes('PYTHONPATH=/opt/skill-packages'));
  assert.ok(args.includes('multi-agent-sandbox:latest'));
  assert.throws(() => dockerCreateArgs('dsh-ent-bad', '/tmp/ws', { root: '/tmp', pythonPackagesDir: 'relative/path' }), /Invalid Docker pythonPackagesDir/);
  assert.throws(() => dockerCreateArgs('dsh-ent-bad2', '/tmp/ws', { root: '/tmp', pythonPackagesDir: '/tmp/a,readonly=false' }), /Invalid Docker pythonPackagesDir/);
});

test('PythonEnvManager: docker mode runs pip list/install/uninstall via ephemeral containers against shared packagesDir', async () => {
  const { PythonEnvManager } = await import('../src/runtime/PythonEnvManager.js');
  const temp = await temporaryDirectory();
  const calls: string[][] = [];
  const manager = new PythonEnvManager({
    dockerImage: 'multi-agent-sandbox:latest',
    dockerUser: '1000:1000',
    packagesDir: join(temp.root, 'py-pkgs'),
    indexUrl: 'https://pypi.tuna.tsinghua.edu.cn/simple',
    runner: async argv => {
      calls.push([...argv]);
      if (argv.includes('--version')) return { exitCode: 0, signal: null, stdout: 'Python 3.12.9\n', stderr: '', truncated: false };
      if (argv.includes('--format=json')) return { exitCode: 0, signal: null, stdout: JSON.stringify([{ name: 'pypdf', version: '5.1.0' }]), stderr: '', truncated: false };
      return { exitCode: 0, signal: null, stdout: 'Successfully installed pypdf\n', stderr: '', truncated: false };
    }
  });
  try {
    const listed = await manager.listPackages();
    assert.equal(listed.pythonVersion, 'Python 3.12.9');
    assert.equal(listed.packages[0]?.name, 'pypdf');
    assert.ok(calls[0]?.includes('--network=none'));
    assert.ok(calls[0]?.some(arg => arg.endsWith('dst=/opt/skill-packages,readonly')));

    const installed = await manager.installPackages(['pypdf==5.1.0']);
    assert.equal(installed.ok, true);
    const installCall = calls.find(call => call.includes('install'))!;
    assert.ok(!installCall.includes('--network=none'));
    assert.ok(installCall.includes('--target'));
    assert.ok(installCall.includes('/opt/skill-packages'));
    assert.ok(installCall.includes('https://pypi.tuna.tsinghua.edu.cn/simple'));

    const removed = await manager.uninstallPackages(['pypdf']);
    assert.equal(removed.ok, true);
    const uninstallCall = calls.find(call => call.includes('-c'))!;
    assert.ok(uninstallCall.includes('--network=none'));
    assert.ok(uninstallCall.includes('pypdf'));
  } finally { await temp.cleanup(); }
});

test('Docker: timed-out exec kills runaway container without deleting /workspace and auto-recreates container on next exec', async () => {
  const temp = await temporaryDirectory();
  const logFile = join(temp.root, 'docker.log');
  const command = join(temp.root, 'docker-timeout-fixture');
  await writeFile(
    command,
    `#!/bin/sh
echo "$@" >> "${logFile}"
case "$1" in
  run) echo fixture-container ;;
  rm) echo removed ;;
  exec)
    case "$*" in
      *hang*) sleep 5 ;;
      *) echo recovered-ok ;;
    esac
    ;;
esac
`,
    { mode: 0o700 }
  );
  const provider = new DockerSandboxProvider({ root: join(temp.root, 'pool'), command, idleTtlMs: 60_000 });
  try {
    const sandbox = await provider.create('u1', 's1');
    await sandbox.writeFile('/workspace/outputs/converted.pdf', 'pdf-bytes');
    await assert.rejects(sandbox.exec(['sh', '-c', 'hang'], { timeoutMs: 80 }), /timed out/i);
    // /workspace and previously generated outputs MUST survive a script timeout!
    assert.equal((await sandbox.readFile('/workspace/outputs/converted.pdf')).toString('utf8'), 'pdf-bytes');
    // Subsequent exec transparently recreates the container bound to the same /workspace!
    const next = await sandbox.exec(['echo', 'ok']);
    assert.equal(next.stdout, 'recovered-ok\n');
    const ops = (await import('node:fs/promises')).readFile(logFile, 'utf8');
    const lines = (await ops).trim().split('\n');
    assert.ok(lines.filter(line => line.startsWith('run ')).length >= 2, 'container should be recreated after timeout');
    assert.ok(lines.some(line => line.startsWith('rm --force ')), 'timed-out container should be force-removed');
  } finally {
    await provider.close();
    await temp.cleanup();
  }
});
