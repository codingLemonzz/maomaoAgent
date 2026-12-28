import test from 'node:test';
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';
import { DshSdkRuntimeDriver } from '../src/harness/DshSdkRuntimeDriver.js';
import { LocalIsolatedSandboxProvider } from '../src/sandbox/LocalIsolatedSandboxProvider.js';
import { verifyInternalJwt } from '../src/auth/internalJwt.js';
import { createEnterpriseBridge } from '../src/harness/enterpriseBridge.js';
import { EmbeddedOrchestratorDriver } from '../src/harness/EmbeddedOrchestratorDriver.js';
import { EnterpriseFileSystem } from '../plugins/cordis-enterprise-bridge/fs.js';
import { BridgeClient } from '../plugins/cordis-enterprise-bridge/client.js';
import { temporaryDirectory, token, jwtSecret, issuer } from './helpers.js';
import type { RunContext } from '../src/harness/HarnessRuntimeDriver.js';

test('SDK driver: protocol fixture exercises JSON-RPC handshake/wait, enterprise fs/subprocess and skill bridge', async () => {
  const temp = await temporaryDirectory(); const provider = new LocalIsolatedSandboxProvider({ root: temp.root });
  try {
    const sandbox = await provider.create('101', 'sdk'); const jwt = token('sdk'); const events: string[] = [];
    const context: RunContext = { sessionId: 'sdk', claims: verifyInternalJwt(jwt, 'sdk', { secret: jwtSecret, issuer }), jwt, sandbox, sandboxProvider: provider,
      request: { prompt: 'Generate file', mainAgent: {}, inputFiles: [], authorizedSkills: [{ skillKey: 'sdk-skill', skillMd: '# SDK skill' }], authorizedMcpServers: [], authorizedSubagents: [] },
      emit: event => events.push(event), signal: new AbortController().signal };
    const driver = new DshSdkRuntimeDriver({ command: process.execPath, args: [fileURLToPath(new URL('./fixtures/sdkRuntime.js', import.meta.url))], runtimeRoot: temp.root, timeoutMs: 10_000 });
    const result = await driver.run(context); assert.equal(result.text, 'SDK bridge complete');
    assert.equal((await sandbox.readFile('outputs/sdk.txt')).toString(), 'sdk protocol bridge');
    for (const event of ['skill.loaded', 'script.started', 'script.output', 'assistant.delta']) assert.ok(events.includes(event));
    const failed = new DshSdkRuntimeDriver({ command: process.execPath, args: [fileURLToPath(new URL('./fixtures/sdkRuntime.js', import.meta.url))], runtimeRoot: temp.root, env: { FIXTURE_FAILURE: '1' } });
    await assert.rejects(failed.run(context), /Harness turn ended: error/);
  } finally { await provider.close(); await temp.cleanup(); }
});
test('Cordis FS adapter: virtual containment, guarded writes, literal edit, patch, move and delete', async () => {
  const temp = await temporaryDirectory(); const provider = new LocalIsolatedSandboxProvider({ root: temp.root }); const jwt = token('bridge');
  const sandbox = await provider.create('101', 'bridge');
  const context: RunContext = { sessionId: 'bridge', claims: verifyInternalJwt(jwt, 'bridge', { secret: jwtSecret, issuer }), jwt, sandbox, sandboxProvider: provider,
    request: { prompt: 'task', mainAgent: {}, inputFiles: [], authorizedSkills: [], authorizedMcpServers: [], authorizedSubagents: [] }, emit: () => undefined, signal: new AbortController().signal };
  const bridge = await createEnterpriseBridge(context, new EmbeddedOrchestratorDriver({ mode: 'mock' }));
  try {
    const fs = new EnterpriseFileSystem(new BridgeClient(bridge)); const target = await fs.resolve('outputs/data.txt');
    await assert.rejects(fs.resolve('/etc/passwd'), /outside/); await assert.rejects(fs.resolve('../other'), /traversal/);
    assert.equal(await fs.stat(target), undefined);
    const written = await fs.writeText(target, 'one\ntwo\n', { kind: 'createIfAbsent' }) as { version: string };
    await assert.rejects(fs.writeText(target, 'bad', { kind: 'createIfAbsent' }), /exists/);
    await assert.rejects(fs.writeText(target, 'bad', { kind: 'replaceIfVersion', version: 'stale' }), /Stale/);
    await fs.editText(target, { oldString: 'one', newString: 'first', replaceAll: false }, { version: written.version });
    await fs.patchText(target, [{ oldLines: ['two'], newLines: ['second'], isEndOfFile: true }]);
    assert.equal(await fs.readText(target), 'first\nsecond\n');
    const destination = await fs.resolve('outputs/moved.txt'); await fs.moveFile(target, destination, {});
    assert.equal(await fs.stat(target), undefined); assert.equal(await fs.readText(destination), 'first\nsecond\n');
    await fs.deleteFile(destination); assert.equal(await fs.stat(destination), undefined);
    const denied = await fetch(bridge.endpoint, { method: 'POST', headers: { Authorization: 'Bearer invalid' }, body: '{}' }); assert.equal(denied.status, 401);
  } finally { await bridge.close(); await provider.close(); await temp.cleanup(); }
});

test('SDK driver: 30-minute default, inherited gateway timeout, SDK override and explicit options schedule the runtime deadline', async t => {
  const previousGateway = process.env.GATEWAY_RUN_TIMEOUT_MS;
  const previousSdk = process.env.DSH_RUN_TIMEOUT_MS;
  const temp = await temporaryDirectory(); const provider = new LocalIsolatedSandboxProvider({ root: temp.root });
  try {
    const sandbox = await provider.create('101', 'sdk-deadline'); const jwt = token('sdk-deadline');
    const context: RunContext = { sessionId: 'sdk-deadline', claims: verifyInternalJwt(jwt, 'sdk-deadline', { secret: jwtSecret, issuer }), jwt, sandbox, sandboxProvider: provider,
      request: { prompt: 'task', mainAgent: {}, inputFiles: [], authorizedSkills: [], authorizedMcpServers: [], authorizedSubagents: [] }, emit: () => undefined, signal: new AbortController().signal };
    for (const [gatewayValue, sdkValue, option, expected] of [
      [undefined, undefined, undefined, 1_800_000], ['2400000', undefined, undefined, 2_400_000],
      ['2400000', '1200000', undefined, 1_200_000], [undefined, 'invalid', undefined, 1_800_000],
      [undefined, '2147483648', undefined, 1_800_000], ['2400000', '1200000', 60_000, 60_000]
    ] as const) await t.test(`${gatewayValue ?? 'default'}/${sdkValue ?? 'inherited'}/${option ?? 'env'}`, async t => {
      if (gatewayValue === undefined) delete process.env.GATEWAY_RUN_TIMEOUT_MS; else process.env.GATEWAY_RUN_TIMEOUT_MS = gatewayValue;
      if (sdkValue === undefined) delete process.env.DSH_RUN_TIMEOUT_MS; else process.env.DSH_RUN_TIMEOUT_MS = sdkValue;
      const timers = t.mock.method(globalThis, 'setTimeout');
      const driver = new DshSdkRuntimeDriver({ command: process.execPath, args: [fileURLToPath(new URL('./fixtures/sdkRuntime.js', import.meta.url))], runtimeRoot: temp.root, timeoutMs: option });
      assert.equal((await driver.run(context)).text, 'SDK bridge complete');
      assert.ok(timers.mock.calls.some(call => call.arguments[1] === expected), `SDK deadline ${expected}ms was not scheduled`);
    });
  } finally {
    if (previousGateway === undefined) delete process.env.GATEWAY_RUN_TIMEOUT_MS; else process.env.GATEWAY_RUN_TIMEOUT_MS = previousGateway;
    if (previousSdk === undefined) delete process.env.DSH_RUN_TIMEOUT_MS; else process.env.DSH_RUN_TIMEOUT_MS = previousSdk;
    await provider.close(); await temp.cleanup();
  }
});
