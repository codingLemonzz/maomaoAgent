import { createHash } from 'node:crypto';
import { posix } from 'node:path';
import type { McpServer, SubagentConfig } from '../types.js';
import { httpUrl } from '../types.js';
import { buildOutboundAuthHeaders } from '../auth/outboundAuth.js';
import type { SandboxInstance } from '../sandbox/types.js';

export const MAX_MCP_FETCH_BYTES = 100 * 1024 * 1024;
const MAX_PREVIEW_CHARS = 16_000;
const MAX_REDIRECTS = 3;

export interface McpFetchResult {
  ok: true;
  sandboxPath: string;
  fileName: string;
  size: number;
  contentType: string;
  sha256: string;
  previewText?: string;
  previewTruncated?: boolean;
}

function normalizeHost(rawUrl: string | undefined): string | undefined {
  if (!rawUrl?.trim()) return undefined;
  try {
    const parsed = new URL(rawUrl.trim());
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return undefined;
    return parsed.hostname.toLowerCase();
  } catch {
    return undefined;
  }
}

/**
 * 自动从当前会话已授权的 MCP 服务与外部子 Agent endpoint 推导动态主机白名单，
 * 并合并可选的环境变量 MCP_FETCH_EXTRA_HOSTS（逗号分隔，用于跨主机对象存储兜底）。
 */
export function collectAuthorizedFetchHosts(
  mcpServers: readonly McpServer[],
  subagents: readonly SubagentConfig[] = [],
  extraHostsEnv = process.env.MCP_FETCH_EXTRA_HOSTS
): Set<string> {
  const hosts = new Set<string>();
  for (const server of mcpServers) {
    const host = normalizeHost(server.endpoint);
    if (host) hosts.add(host);
  }
  for (const agent of subagents) {
    const host = normalizeHost(agent.endpoint);
    if (host) hosts.add(host);
  }
  if (extraHostsEnv?.trim()) {
    for (const entry of extraHostsEnv.split(',')) {
      const cleaned = entry.trim().toLowerCase();
      if (!cleaned) continue;
      const fromUrl = normalizeHost(cleaned);
      hosts.add(fromUrl ?? cleaned.replace(/^\[|\]$/g, ''));
    }
  }
  return hosts;
}

function safeFileNameFromUrl(rawUrl: string): string {
  try {
    const parsed = new URL(rawUrl);
    const segment = decodeURIComponent(parsed.pathname.split('/').filter(Boolean).at(-1) || '');
    const cleaned = segment.replace(/[\\/\0:\r\n]+/g, '_').trim();
    if (cleaned && cleaned !== '.' && cleaned !== '..') {
      return cleaned.slice(0, 180);
    }
  } catch {
    // 回退默认文件名
  }
  return `artifact-${Date.now()}.bin`;
}

export function normalizeOutputTargetPath(targetPath: string | undefined, sourceUrl: string): { sandboxPath: string; fileName: string } {
  const raw = targetPath?.trim();
  let rel: string;
  if (!raw) {
    rel = `outputs/${safeFileNameFromUrl(sourceUrl)}`;
  } else {
    const stripped = raw.replace(/^\/workspace\/+/, '').replace(/^\/+/, '');
    if (stripped.includes('\\') || stripped.includes('\0') || stripped.split('/').includes('..')) {
      throw new Error('targetPath contains forbidden path traversal characters');
    }
    rel = stripped.startsWith('outputs/') ? stripped : `outputs/${stripped}`;
  }
  const normalized = posix.normalize(rel);
  if (!normalized.startsWith('outputs/') || normalized === 'outputs/' || normalized.includes('..')) {
    throw new Error('mcp_fetch_file targetPath must be inside outputs/');
  }
  const fileName = normalized.split('/').at(-1) || '';
  if (!fileName || fileName === '.' || fileName === '..') {
    throw new Error('mcp_fetch_file targetPath must include a valid file name');
  }
  return { sandboxPath: `/workspace/${normalized}`, fileName };
}

function isPreviewableText(contentType: string, fileName: string): boolean {
  const lowerCt = contentType.toLowerCase();
  if (
    lowerCt.startsWith('text/') ||
    lowerCt.includes('application/json') ||
    lowerCt.includes('application/xml') ||
    lowerCt.includes('application/yaml')
  ) {
    return true;
  }
  const ext = fileName.split('.').pop()?.toLowerCase() || '';
  return ['md', 'markdown', 'txt', 'json', 'csv', 'tsv', 'yaml', 'yml', 'xml', 'log'].includes(ext);
}

function resolveMatchingOriginHeaders(
  targetUrl: URL,
  mcpServers: readonly McpServer[],
  jwt: string
): Record<string, string> {
  for (const server of mcpServers) {
    if (!server.endpoint) continue;
    try {
      const serverUrl = new URL(server.endpoint);
      if (serverUrl.origin === targetUrl.origin) {
        return buildOutboundAuthHeaders(server, jwt);
      }
    } catch {
      continue;
    }
  }
  return {};
}

export interface McpFetchOptions {
  url: string;
  targetPath?: string;
  sandbox: SandboxInstance;
  allowedHosts: ReadonlySet<string>;
  mcpServers: readonly McpServer[];
  jwt: string;
  signal: AbortSignal;
  maxBytes?: number;
  timeoutMs?: number;
  fetchImpl?: typeof fetch;
}

export async function mcpFetchFile(options: McpFetchOptions): Promise<McpFetchResult> {
  const maxBytes = options.maxBytes ?? MAX_MCP_FETCH_BYTES;
  const timeoutMs = options.timeoutMs ?? 120_000;
  const doFetch = options.fetchImpl ?? fetch;
  if (!options.allowedHosts.size) {
    throw new Error('mcp_fetch_file denied: no authorized MCP or external subagent hosts in this session');
  }

  let currentUrl = new URL(httpUrl(options.url));
  const combinedSignal = AbortSignal.any([options.signal, AbortSignal.timeout(timeoutMs)]);
  let response: Response | undefined;

  for (let hop = 0; hop <= MAX_REDIRECTS; hop++) {
    const host = currentUrl.hostname.toLowerCase();
    if (!options.allowedHosts.has(host)) {
      throw new Error(`mcp_fetch_file denied: host "${host}" is not in authorized MCP/subagent hosts`);
    }
    const headers = resolveMatchingOriginHeaders(currentUrl, options.mcpServers, options.jwt);
    const res = await doFetch(currentUrl.toString(), {
      method: 'GET',
      headers,
      signal: combinedSignal,
      redirect: 'manual'
    });
    if (res.status >= 300 && res.status < 400) {
      const location = res.headers.get('location');
      await res.body?.cancel().catch(() => undefined);
      if (!location || hop === MAX_REDIRECTS) {
        throw new Error(`mcp_fetch_file redirect failed (HTTP ${res.status})`);
      }
      currentUrl = new URL(location, currentUrl);
      if (currentUrl.protocol !== 'http:' && currentUrl.protocol !== 'https:') {
        throw new Error('mcp_fetch_file redirect protocol must be HTTP or HTTPS');
      }
      continue;
    }
    response = res;
    break;
  }

  if (!response) {
    throw new Error('mcp_fetch_file failed to receive a response');
  }
  if (!response.ok) {
    await response.body?.cancel().catch(() => undefined);
    throw new Error(`mcp_fetch_file download failed: HTTP ${response.status}`);
  }

  const contentLength = Number(response.headers.get('content-length'));
  if (Number.isFinite(contentLength) && contentLength > maxBytes) {
    await response.body?.cancel().catch(() => undefined);
    throw new Error(`mcp_fetch_file exceeds ${Math.round(maxBytes / (1024 * 1024))}MB limit`);
  }

  const chunks: Uint8Array[] = [];
  let size = 0;
  for await (const chunk of response.body ?? []) {
    size += chunk.length;
    if (size > maxBytes) {
      await response.body?.cancel().catch(() => undefined);
      throw new Error(`mcp_fetch_file exceeds ${Math.round(maxBytes / (1024 * 1024))}MB limit`);
    }
    chunks.push(chunk);
  }
  const buffer = Buffer.concat(chunks);
  const { sandboxPath, fileName } = normalizeOutputTargetPath(options.targetPath, currentUrl.toString());
  await options.sandbox.writeFile(sandboxPath, buffer);

  const contentType = response.headers.get('content-type') || 'application/octet-stream';
  const sha256 = createHash('sha256').update(buffer).digest('hex');
  const result: McpFetchResult = {
    ok: true,
    sandboxPath,
    fileName,
    size: buffer.length,
    contentType,
    sha256
  };

  if (isPreviewableText(contentType, fileName) && buffer.length > 0 && buffer.length <= 2 * 1024 * 1024) {
    const decoded = buffer.toString('utf8');
    if (decoded.length > MAX_PREVIEW_CHARS) {
      result.previewText = decoded.slice(0, MAX_PREVIEW_CHARS);
      result.previewTruncated = true;
    } else {
      result.previewText = decoded;
      result.previewTruncated = false;
    }
  }
  return result;
}
