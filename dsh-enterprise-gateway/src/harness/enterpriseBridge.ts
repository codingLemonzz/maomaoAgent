import { createServer } from 'node:http';
import { randomBytes, randomUUID } from 'node:crypto';
import { posix } from 'node:path';
import { once } from 'node:events';
import { DynamicSkillRegistry } from '../skills/DynamicSkillRegistry.js';
import { DynamicMcpClient } from '../mcp/DynamicMcpClient.js';
import { SubagentRouter } from '../subagents/SubagentRouter.js';
import { virtualPath } from '../../plugins/cordis-enterprise-bridge/fs.js';
import { errorMessage } from '../types.js';
import type { HarnessRuntimeDriver, RunContext } from './HarnessRuntimeDriver.js';
import type { FileEntry } from '../sandbox/types.js';

export async function createEnterpriseBridge(context: RunContext, configDriver: HarnessRuntimeDriver): Promise<{ endpoint: string; capability: string; close(): Promise<void> }> {
  const capability = randomBytes(32).toString('hex');
  const skills = new DynamicSkillRegistry(context.request.authorizedSkills, context.emit);
  const subagents = new SubagentRouter(context, configDriver);
  const mcp = new DynamicMcpClient(context.request.authorizedMcpServers, context.jwt);
  let mutationTail: Promise<unknown> = Promise.resolve();
  const info = async (path: string): Promise<FileEntry | undefined> => {
    if (path === '/workspace') return { path, name: 'workspace', type: 'directory', size: 0, version: 'workspace' };
    try { return (await context.sandbox.listFiles(posix.dirname(path))).find(entry => entry.path === path); }
    catch (error) { if ((error as NodeJS.ErrnoException).code === 'ENOENT') return undefined; throw error; }
  };
  const server = createServer(async (req, res) => {
    const localAbort = new AbortController();
    res.on('close', () => { if (!res.writableEnded) localAbort.abort(); });
    const signal = AbortSignal.any([context.signal, localAbort.signal]);
    try {
      if (req.method !== 'POST' || req.url !== '/bridge' || req.headers.authorization !== `Bearer ${capability}`) { res.writeHead(401).end(); return; }
      let size = 0;
      const chunks: Buffer[] = [];
      for await (const chunk of req) { const bytes = Buffer.from(chunk as Uint8Array); size += bytes.length; if (size > 48 * 1024 * 1024) throw new Error('Bridge body too large'); chunks.push(bytes); }
      const { method, params: p = {} } = JSON.parse(Buffer.concat(chunks).toString()) as { method: string; params: Record<string, unknown> };
      signal.throwIfAborted();
      let result: unknown;
      const path = p.path !== undefined ? virtualPath(String(p.path), typeof p.cwd === 'string' ? p.cwd : '/workspace') : '/workspace';
      switch (method) {
        case 'skill.list': result = skills.catalog(); break;
        case 'skill.get': result = skills.load(String(p.skillKey)); break;
        case 'subagent.dispatch': result = await subagents.dispatch(String(p.agentCode), String(p.prompt), signal); break;
        case 'mcp.call': result = await mcp.call(String(p.mcpCode), String(p.toolName), p.arguments as Record<string, unknown>, signal); break;
        case 'mcp.list': result = await mcp.listTools(String(p.mcpCode), signal); break;
        case 'fs.resolve': await info(path); result = { targetKey: path, displayPath: path }; break;
        case 'fs.stat': { const entry = await info(path); result = entry ? { type: entry.type, version: entry.version, size: entry.size } : null; break; }
        case 'fs.list': result = (await context.sandbox.listFiles(path)).map(entry => ({ ...entry, target: { targetKey: entry.path, displayPath: entry.path } })); break;
        case 'fs.read': {
          let bytes = await context.sandbox.readFile(path);
          if (p.range) {
            const { offset, length } = p.range as { offset: number; length: number };
            if (!Number.isSafeInteger(offset) || !Number.isSafeInteger(length) || offset < 0 || length < 0 || length > 32 * 1024 * 1024) throw new Error('Invalid byte range');
            bytes = bytes.subarray(offset, offset + length);
          } else if (bytes.length > Number(p.maxBytes ?? 32 * 1024 * 1024)) throw Object.assign(new Error('Read limit exceeded'), { code: 'FS_TOO_LARGE' });
          result = bytes.toString('base64'); break;
        }
        case 'fs.mutate': {
          const mutation = mutationTail.catch(() => undefined).then(async () => {
            signal.throwIfAborted();
            const current = await info(path);
            const expected = p.expected as { kind?: string; version?: string } | undefined;
            const check = (entry: FileEntry | undefined, guard: typeof expected): void => {
              if (guard?.kind === 'createIfAbsent' && entry) throw Object.assign(new Error('Target already exists'), { code: 'FS_NOT_OBSERVED' });
              if (guard?.version !== undefined && guard.version !== entry?.version) throw Object.assign(new Error('Stale file version'), { code: 'FS_STALE_VERSION' });
            };
            check(current, expected);
            const operation = String(p.operation);
            if (current?.type === 'directory') throw Object.assign(new Error('Target is a directory'), { code: 'FS_NOT_REGULAR_FILE' });
            let before = current ? (await context.sandbox.readFile(path)).toString('utf8').replace(/\r\n/g, '\n') : null;
            if (operation === 'delete') { if (!current) throw new Error('File not found'); await context.sandbox.removeFile(path); return { before }; }
            let after = String(p.content ?? '').replace(/\r\n/g, '\n');
            if (operation === 'edit') {
              if (before === null) throw new Error('File not found');
              const edit = p.edit as { oldString: string; newString: string; replaceAll: boolean };
              if (!edit.oldString || !before.includes(edit.oldString)) throw Object.assign(new Error('Edit text not found'), { code: 'FS_EDIT_NOT_FOUND' });
              if (!edit.replaceAll && before.indexOf(edit.oldString) !== before.lastIndexOf(edit.oldString)) throw Object.assign(new Error('Ambiguous edit'), { code: 'FS_AMBIGUOUS_EDIT' });
              after = edit.replaceAll ? before.split(edit.oldString).join(edit.newString) : before.replace(edit.oldString, edit.newString);
            }
            if (operation === 'patch' || operation === 'move') {
              if (before === null) throw new Error('File not found');
              after = before;
              const move = p.options as { hunks?: { context?: string; oldLines: string[]; newLines: string[]; isEndOfFile: boolean }[]; expectedSource?: typeof expected; expectedDestination?: typeof expected } | undefined;
              if (operation === 'move') check(current, move?.expectedSource);
              const hunks = (operation === 'move' ? move?.hunks ?? [] : p.hunks) as { context?: string; oldLines: string[]; newLines: string[]; isEndOfFile: boolean }[];
              let cursor = 0;
              for (const hunk of hunks) {
                if (hunk.context) { const at = after.indexOf(hunk.context, cursor); if (at < 0) throw Object.assign(new Error('Patch anchor not found'), { code: 'FS_PATCH_MISMATCH' }); cursor = at + hunk.context.length; }
                const old = hunk.oldLines.join('\n');
                const next = hunk.newLines.join('\n');
                const at = old ? (hunk.isEndOfFile ? after.lastIndexOf(old) : after.indexOf(old, cursor)) : after.length;
                if (at < cursor || (hunk.isEndOfFile && after.slice(at + old.length).trim() !== '')) throw Object.assign(new Error('Patch did not match'), { code: 'FS_PATCH_MISMATCH' });
                after = after.slice(0, at) + next + after.slice(at + old.length); cursor = at + next.length;
              }
              if (operation === 'move') {
                const destination = virtualPath(String(p.destination));
                if (path === destination) throw Object.assign(new Error('Source equals destination'), { code: 'FS_SAME_TARGET' });
                const target = await info(destination); check(target, move?.expectedDestination);
                await context.sandbox.writeFile(destination, after);
                const destinationOutcome = { operation: target ? 'update' : 'create', version: (await info(destination))!.version, before: null, after };
                try { await context.sandbox.removeFile(path); return { sourceBefore: before, destination: destinationOutcome, sourceDeleted: true }; }
                catch { return { sourceBefore: before, destination: destinationOutcome, sourceDeleted: false, sourceFailure: { code: 'FS_IO_ERROR', message: 'Source removal failed' } }; }
              }
            }
            await context.sandbox.writeFile(path, operation === 'bytes' ? Buffer.from(String(p.content), 'base64') : after);
            return { operation: current ? 'update' : 'create', version: (await info(path))!.version, before, after };
          });
          mutationTail = mutation;
          result = await mutation; break;
        }
        case 'process.resolve': {
          const command = String(p.command);
          if (!/^(?:\/[A-Za-z0-9_./-]+|[A-Za-z0-9_.-]+)$/.test(command)) throw new Error('Invalid executable');
          const checked = await context.sandbox.exec(['/bin/sh', '-c', 'command -v -- "$1"', 'sh', command], { signal, maxOutputBytes: 4096 });
          if (checked.exitCode !== 0) throw new Error('Executable unavailable');
          result = checked.stdout.trim(); break;
        }
        case 'process.exec': {
          if (!Array.isArray(p.argv) || !p.argv.length || p.argv.some(arg => typeof arg !== 'string')) throw new Error('Invalid argv');
          const spanId = randomUUID();
          context.emit('script.started', { spanId, command: p.argv.join(' '), cwd: p.cwd });
          result = await context.sandbox.exec(p.argv as string[], { cwd: String(p.cwd ?? '/workspace'), signal, env: p.env as Record<string, string> | undefined,
            stdin: typeof p.stdin === 'string' ? p.stdin : undefined, onOutput: (stream, chunk) => context.emit('script.output', { spanId, stream, chunk }) });
          break;
        }
        default: throw new Error('Unknown enterprise bridge method');
      }
      res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify({ result: result ?? null }));
    } catch (error) { res.writeHead(400, { 'Content-Type': 'application/json' }).end(JSON.stringify({ error: { message: errorMessage(error), code: (error as { code?: string }).code } })); }
  });
  server.listen(0, '127.0.0.1'); await once(server, 'listening');
  const address = server.address();
  if (!address || typeof address === 'string') throw new Error('Bridge listener unavailable');
  return { endpoint: `http://127.0.0.1:${address.port}/bridge`, capability, async close() { server.closeAllConnections(); await new Promise<void>(resolve => server.close(() => resolve())); } };
}
