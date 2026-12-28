import { createInterface } from 'node:readline';
import { readFile } from 'node:fs/promises';
import { BridgeClient, type BridgeConfig } from '../../plugins/cordis-enterprise-bridge/client.js';
import { EnterpriseFileSystem } from '../../plugins/cordis-enterprise-bridge/fs.js';
import { EnterpriseSubprocess } from '../../plugins/cordis-enterprise-bridge/subprocess.js';
const patchPath = process.argv[process.argv.indexOf('--patch') + 1]!;
const patch = JSON.parse(await readFile(patchPath, 'utf8')) as { id?: string; config?: BridgeConfig }[];
const bridgeConfig = patch.find(row => row.id === 'fs-sandbox')!.config!;
const client = new BridgeClient(bridgeConfig);
const fs = new EnterpriseFileSystem(client);
const subprocess = new EnterpriseSubprocess(client);
const send = (message: unknown): void => { process.stdout.write(JSON.stringify(message) + '\n'); };
const lines = createInterface({ input: process.stdin });
lines.on('line', line => {
  void (async () => {
    const request = JSON.parse(line) as { id: number; method: string; params: { sessionId: string } };
    if (request.method === 'initialize') { send({ jsonrpc: '2.0', id: request.id, result: { serverInfo: { name: 'deepseek-harness-sdk-runtime', version: 'fixture' } } }); return; }
    if (request.method === 'session/prompt') {
      const skills = await client.call<{ skillKey: string }[]>('skill.list');
      for (const skill of skills) await client.call('skill.get', { skillKey: skill.skillKey });
      await fs.writeText(await fs.resolve('/workspace/outputs/sdk.txt'), 'sdk protocol bridge');
      const handle = subprocess.spawn({ argv: [process.execPath, '-e', "console.log('bridge-script')"], cwd: '/workspace', graceMs: 50,
        stdio: { stdin: 'ignore', stdout: { maxBytes: 1024 }, stderr: { maxBytes: 1024 } } }) as { done: Promise<unknown> };
      await handle.done;
      send({ jsonrpc: '2.0', method: 'session.event', params: { sessionId: request.params.sessionId, event: { type: 'assistant/message', data: { message: { content: [{ type: 'text', text: 'SDK bridge complete' }] } } } } });
      send({ jsonrpc: '2.0', method: 'session.event', params: { sessionId: request.params.sessionId, event: { type: 'turn/end', data: { reason: { kind: process.env.FIXTURE_FAILURE === '1' ? 'error' : 'completed' } } } } });
      send({ jsonrpc: '2.0', id: request.id, result: { messageId: 'fixture-message' } }); return;
    }
    send({ jsonrpc: '2.0', id: request.id, result: {} });
  })().catch(error => { process.stderr.write(String(error)); process.exit(1); });
});
