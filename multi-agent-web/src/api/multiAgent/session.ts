import type { PageResult } from '@/api/types';
import type { AxiosPromise } from '@/utils/api-types';
import { getToken } from '@/utils/auth';
import request from '@/utils/request';
import type {
  ChatStreamRequest,
  CompactResponse,
  ExecutionTrace,
  Id,
  Message,
  Session,
  SessionFile,
  SessionForm,
  SessionQuery,
  SessionCapabilities,
  SseEvent,
  UserQuestionAnswer
} from './types';

export function list(query: SessionQuery): AxiosPromise<PageResult<Session>> {
  return request({ url: '/multiAgent/session/list', method: 'get', params: query });
}
export function getCapabilities(): AxiosPromise<SessionCapabilities> {
  return request({ url: '/multiAgent/session/capabilities', method: 'get' });
}
export function get(id: Id): AxiosPromise<Session> {
  return request({ url: `/multiAgent/session/${id}`, method: 'get' });
}
export function add(data: SessionForm): AxiosPromise<Session> {
  return request({ url: '/multiAgent/session', method: 'post', data });
}
export function update(data: SessionForm): AxiosPromise<void> {
  return request({ url: '/multiAgent/session', method: 'put', data });
}
export function remove(id: Id): AxiosPromise<void> {
  return request({ url: `/multiAgent/session/${id}`, method: 'delete' });
}
export function listMessages(id: Id): AxiosPromise<Message[]> {
  return request({ url: `/multiAgent/session/${id}/messages`, method: 'get' });
}
export function listTraces(id: Id): AxiosPromise<ExecutionTrace[]> {
  return request({ url: `/multiAgent/session/${id}/traces`, method: 'get' });
}
export function listFiles(id: Id): AxiosPromise<SessionFile[]> {
  return request({ url: `/multiAgent/session/${id}/files`, method: 'get' });
}
export interface UploadProgressInfo {
  loaded: number;
  total: number;
  percent: number;
}
export function uploadFile(
  sessionId: Id,
  file: File,
  options?: { onProgress?: (progress: UploadProgressInfo) => void; signal?: AbortSignal }
): AxiosPromise<SessionFile> {
  const data = new FormData();
  data.append('sessionId', String(sessionId));
  data.append('file', file);
  return request({
    url: '/multiAgent/file/upload',
    method: 'post',
    data,
    timeout: 600_000,
    signal: options?.signal,
    headers: { repeatSubmit: false },
    onUploadProgress: (event: { loaded?: number; total?: number }) => {
      const total = event.total || file.size || 0;
      const loaded = Math.min(event.loaded || 0, total || (event.loaded || 0));
      const percent = total > 0 ? Math.min(100, Math.round((loaded / total) * 100)) : 0;
      options?.onProgress?.({ loaded, total, percent });
    }
  });
}
export async function downloadFile(fileId: Id, signal?: AbortSignal): Promise<Blob> {
  const response = await fetch(`${import.meta.env.VITE_APP_BASE_API}/multiAgent/file/download/${fileId}`, {
    headers: { Authorization: `Bearer ${getToken()}`, clientid: import.meta.env.VITE_APP_CLIENT_ID },
    signal
  });
  if (!response.ok) throw new Error(`下载失败（${response.status}）`);
  const blob = await response.blob();
  if (blob.type.includes('application/json') && !response.headers.get('content-disposition')?.includes('attachment')) {
    const body = await blob.text();
    try {
      const result = JSON.parse(body);
      if (typeof result.code === 'number' && result.code !== 200) throw new Error(result.msg || '下载失败');
    } catch (error) {
      if (error instanceof Error && !(error instanceof SyntaxError)) throw error;
    }
  }
  return blob;
}
export async function previewFilePdf(fileId: Id, signal?: AbortSignal): Promise<Blob> {
  const response = await fetch(`${import.meta.env.VITE_APP_BASE_API}/multiAgent/file/preview-pdf/${fileId}`, {
    headers: { Authorization: `Bearer ${getToken()}`, clientid: import.meta.env.VITE_APP_CLIENT_ID },
    signal
  });
  if (!response.ok) {
    let message = `高保真预览不可用（${response.status}）`;
    try {
      const body = await response.json();
      if (body?.msg) message = body.msg;
    } catch {
      /* 非 JSON 错误体 */
    }
    throw new Error(message);
  }
  const blob = await response.blob();
  if (blob.type.includes('application/json')) {
    const body = await blob.text();
    try {
      const result = JSON.parse(body);
      if (typeof result.code === 'number' && result.code !== 200) throw new Error(result.msg || '高保真预览转换失败');
    } catch (error) {
      if (error instanceof Error && !(error instanceof SyntaxError)) throw error;
    }
  }
  return blob;
}
export function cancel(sessionId: Id): AxiosPromise<void> {
  return request({ url: `/multiAgent/chat/cancel/${sessionId}`, method: 'post' });
}
export function answerQuestion(data: {
  sessionId: Id;
  questionId: string;
  answers?: UserQuestionAnswer[];
  skipped?: boolean;
}): AxiosPromise<{ status: string; questionId: string }> {
  return request({ url: '/multiAgent/chat/answer', method: 'post', data, headers: { repeatSubmit: false } });
}
export function steer(sessionId: Id, prompt: string): AxiosPromise<{ status: string; pending: number }> {
  return request({ url: '/multiAgent/chat/steer', method: 'post', data: { sessionId, prompt }, headers: { repeatSubmit: false } });
}
export function compactSession(sessionId: Id, modelName?: string): AxiosPromise<CompactResponse> {
  return request({
    url: '/multiAgent/chat/compact',
    method: 'post',
    data: { sessionId, modelName },
    timeout: 185000,
    headers: { repeatSubmit: false }
  });
}
export function forkSession(sessionId: Id, data?: { upToMessageId?: Id; title?: string }): AxiosPromise<Session> {
  return request({ url: `/multiAgent/session/${sessionId}/fork`, method: 'post', data: data || {}, headers: { repeatSubmit: false } });
}
export function truncateSession(sessionId: Id, fromMessageId: Id): AxiosPromise<{ deletedMessages: number }> {
  return request({
    url: `/multiAgent/session/${sessionId}/truncate`,
    method: 'post',
    data: { fromMessageId },
    headers: { repeatSubmit: false }
  });
}

async function consumeSseResponse(
  response: Response,
  onEvent: (event: SseEvent) => void,
  allowIdle = false
): Promise<void> {
  if (!response.ok || !response.headers.get('content-type')?.includes('text/event-stream')) {
    const body = await response.text();
    let message = `对话请求失败（${response.status}）`;
    try {
      message = JSON.parse(body).msg || message;
    } catch {
      /* 非 JSON 错误页 */
    }
    throw new Error(message);
  }
  if (!response.body) throw new Error('浏览器不支持流式响应');
  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  let event = '';
  let id: string | undefined;
  let lines: string[] = [];
  let terminal = false;
  try {
    while (true) {
      const { done, value } = await reader.read();
      buffer += done ? decoder.decode() : decoder.decode(value, { stream: true });
      let match: RegExpExecArray | null;
      while ((match = /\r\n|\r|\n/.exec(buffer))) {
        if (!done && match[0] === '\r' && match.index === buffer.length - 1) break;
        const line = buffer.slice(0, match.index);
        buffer = buffer.slice(match.index + match[0].length);
        if (line === '') {
          if (lines.length) {
            const raw = lines.join('\n');
            if (raw !== '[DONE]') {
              let payload: Record<string, unknown>;
              try {
                payload = JSON.parse(raw);
                if (!payload || typeof payload !== 'object' || Array.isArray(payload)) throw new Error('无效事件');
              } catch {
                throw new Error('服务端返回了无效的 SSE 数据');
              }
              const type = event && event !== 'message' ? event : String(payload.event || payload.type || 'message');
              if (payload.data && typeof payload.data === 'object' && !Array.isArray(payload.data)) {
                payload = { ...payload, ...payload.data };
              }
              terminal ||= type === 'session.completed' || type === 'session.error' || (allowIdle && type === 'session.idle');
              onEvent({ event: type, id, data: payload } as SseEvent);
            }
          }
          event = '';
          lines = [];
          id = undefined;
        } else if (!line.startsWith(':')) {
          const colon = line.indexOf(':');
          const field = colon < 0 ? line : line.slice(0, colon);
          const content = colon < 0 ? '' : line.slice(colon + 1).replace(/^ /, '');
          if (field === 'event') event = content;
          if (field === 'data') lines.push(content);
          if (field === 'id') id = content;
        }
      }
      if (terminal) break;
      if (done) throw new Error('连接已中断，服务端未返回完成状态，请查看会话记录后重试');
    }
  } finally {
    await reader.cancel().catch(() => undefined);
    reader.releaseLock();
  }
}

/** 按行解析 SSE，覆盖 CR/LF 分片、UTF-8 分片、注释心跳和多行 data。 */
export async function chatStream(
  data: ChatStreamRequest,
  onEvent: (event: SseEvent) => void,
  signal: AbortSignal
): Promise<void> {
  const response = await fetch(`${import.meta.env.VITE_APP_BASE_API}/multiAgent/chat/stream`, {
    method: 'POST',
    signal,
    headers: {
      'Content-Type': 'application/json',
      Accept: 'text/event-stream',
      Authorization: `Bearer ${getToken()}`,
      clientid: import.meta.env.VITE_APP_CLIENT_ID
    },
    body: JSON.stringify(data)
  });
  await consumeSseResponse(response, onEvent, false);
}

/** 刷新页面或重新打开运行中会话时，订阅后台持续运行的实时事件流。 */
export async function subscribeStream(
  sessionId: Id,
  onEvent: (event: SseEvent) => void,
  signal: AbortSignal
): Promise<void> {
  const response = await fetch(`${import.meta.env.VITE_APP_BASE_API}/multiAgent/chat/subscribe/${sessionId}`, {
    method: 'GET',
    signal,
    headers: {
      Accept: 'text/event-stream',
      Authorization: `Bearer ${getToken()}`,
      clientid: import.meta.env.VITE_APP_CLIENT_ID
    }
  });
  await consumeSseResponse(response, onEvent, true);
}
