import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import test from 'node:test';
import { verifyInternalJwt } from '../src/auth/internalJwt.js';
import { EmbeddedOrchestratorDriver } from '../src/harness/EmbeddedOrchestratorDriver.js';
import { LocalIsolatedSandboxProvider } from '../src/sandbox/LocalIsolatedSandboxProvider.js';
import { issuer, jwtSecret, temporaryDirectory, token } from './helpers.js';

test('sandbox restoreWorkspaceFiles: restores absent uploads/outputs without re-emitting unchanged outputs', async () => {
  const temp = await temporaryDirectory();
  const provider = new LocalIsolatedSandboxProvider({ root: temp.root });
  const fileServer = createServer((req, res) => {
    if (req.url === '/f1') { res.end('restored-upload-content'); return; }
    if (req.url === '/f2') { res.end('restored-output-content'); return; }
    res.statusCode = 404; res.end();
  });
  await new Promise<void>(resolve => fileServer.listen(0, '127.0.0.1', resolve));
  const port = (fileServer.address() as { port: number }).port;
  try {
    const sandbox = await provider.create('u1', 's1');
    await sandbox.writeFile('/workspace/uploads/already.txt', 'keep-local');
    const restored = await sandbox.restoreWorkspaceFiles!([
      { fileId: '1', fileName: 'already.txt', downloadUrl: `http://127.0.0.1:${port}/f1`, targetPath: '/workspace/uploads/already.txt' },
      { fileId: '2', fileName: 'prev_in.txt', downloadUrl: `http://127.0.0.1:${port}/f1`, targetPath: '/workspace/uploads/prev_in.txt' },
      { fileId: '3', fileName: 'prev_out.txt', downloadUrl: `http://127.0.0.1:${port}/f2`, targetPath: '/workspace/outputs/prev_out.txt' }
    ]);
    assert.equal(restored, 2);
    assert.equal((await sandbox.readFile('/workspace/uploads/already.txt')).toString('utf8'), 'keep-local');
    assert.equal((await sandbox.readFile('/workspace/uploads/prev_in.txt')).toString('utf8'), 'restored-upload-content');
    assert.equal((await sandbox.readFile('/workspace/outputs/prev_out.txt')).toString('utf8'), 'restored-output-content');
    // Restored outputs must NOT be emitted as brand-new outputs unless modified.
    const outputs = await sandbox.collectOutputFiles();
    assert.equal(outputs.length, 0);
    await sandbox.writeFile('/workspace/outputs/prev_out.txt', 'modified-output-content');
    const modifiedOutputs = await sandbox.collectOutputFiles();
    assert.equal(modifiedOutputs.length, 1);
    assert.equal(modifiedOutputs[0]!.fileName, 'prev_out.txt');
  } finally {
    await new Promise<void>(resolve => fileServer.close(() => resolve()));
    await provider.close();
    await temp.cleanup();
  }
});

test('high-risk skill approval: pauses via askUser and respects approve/deny', async t => {
  const temp = await temporaryDirectory();
  const provider = new LocalIsolatedSandboxProvider({ root: temp.root });
  const sandbox = await provider.create('101', 'risk');
  const jwt = token('risk');
  try {
    for (const decision of ['拒绝执行', '允许本次执行'] as const) {
      let step = 0;
      let asked = 0;
      let loadedSkillEvent = false;
      const mock = t.mock.method(globalThis, 'fetch', async (_url: unknown, init: RequestInit) => {
        const payload = JSON.parse(String(init.body));
        step++;
        if (step === 2) {
          const toolMsg = String(payload.messages.at(-1).content);
          if (decision === '拒绝执行') assert.match(toolMsg, /用户已拒绝高风险技能确认/);
          else assert.match(toolMsg, /# danger/);
        }
        return new Response(
          `data: ${JSON.stringify({
            choices: [{
              delta: step === 1
                ? { tool_calls: [{ index: 0, id: 'call-1', function: { name: 'skill_load', arguments: '{"skillKey":"danger-op"}' } }] }
                : { content: 'finished' },
              finish_reason: step === 1 ? 'tool_calls' : 'stop'
            }]
          })}\n\ndata: [DONE]\n\n`
        );
      });
      await new EmbeddedOrchestratorDriver({ apiKey: 'fixture-key' }).run({
        sessionId: 'risk',
        jwt,
        claims: verifyInternalJwt(jwt, 'risk', { secret: jwtSecret, issuer }),
        sandbox,
        sandboxProvider: provider,
        signal: new AbortController().signal,
        emit: (event) => { if (event === 'skill.loaded') loadedSkillEvent = true; },
        askUser: async (questions) => {
          asked++;
          assert.equal(questions[0]!.header, '高风险技能确认');
          return { answers: [{ id: questions[0]!.id, selected: [decision] }], skipped: false };
        },
        request: {
          prompt: 'run danger skill',
          mainAgent: {},
          inputFiles: [],
          authorizedSkills: [{ skillKey: 'danger-op', skillName: '高危操作技能', skillMd: '# danger', riskLevel: 'HIGH' }],
          authorizedMcpServers: [],
          authorizedSubagents: []
        }
      });
      assert.equal(asked, 1);
      assert.equal(loadedSkillEvent, decision === '允许本次执行');
      mock.mock.restore();
    }
  } finally {
    await provider.close();
    await temp.cleanup();
  }
});
