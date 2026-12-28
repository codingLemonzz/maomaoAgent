import type { AxiosPromise } from '@/utils/api-types';
import { getToken } from '@/utils/auth';
import request from '@/utils/request';
import type { Id, Message, SessionFile } from './types';

export interface SessionShareRecord {
  id: string;
  shareToken: string;
  sessionId: string;
  title: string;
  expireTime?: string;
  revoked: boolean;
  expired: boolean;
  viewCount: number;
  createTime: string;
}

export interface SessionShareDetail {
  share: SessionShareRecord;
  ownerNickName: string;
  agentName: string;
  messages: Message[];
  files: SessionFile[];
}

export function createSessionShare(
  sessionId: Id,
  data?: { expireDays?: number; title?: string }
): AxiosPromise<SessionShareRecord> {
  return request({
    url: `/multiAgent/session/${sessionId}/share`,
    method: 'post',
    data: data || {},
    headers: { repeatSubmit: false }
  });
}

export function listSessionShares(sessionId: Id): AxiosPromise<SessionShareRecord[]> {
  return request({
    url: `/multiAgent/session/${sessionId}/shares`,
    method: 'get'
  });
}

export function revokeSessionShare(shareId: Id): AxiosPromise<void> {
  return request({
    url: `/multiAgent/session/share/${shareId}`,
    method: 'delete'
  });
}

export function getSharedSession(token: string): AxiosPromise<SessionShareDetail> {
  return request({
    url: `/multiAgent/share/${encodeURIComponent(token)}`,
    method: 'get'
  });
}

export async function downloadSharedFile(token: string, fileId: Id, signal?: AbortSignal): Promise<Blob> {
  const response = await fetch(
    `${import.meta.env.VITE_APP_BASE_API}/multiAgent/share/${encodeURIComponent(token)}/file/${fileId}/download`,
    {
      headers: { Authorization: `Bearer ${getToken()}`, clientid: import.meta.env.VITE_APP_CLIENT_ID },
      signal
    }
  );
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

export async function previewSharedFilePdf(token: string, fileId: Id, signal?: AbortSignal): Promise<Blob> {
  const response = await fetch(
    `${import.meta.env.VITE_APP_BASE_API}/multiAgent/share/${encodeURIComponent(token)}/file/${fileId}/preview-pdf`,
    {
      headers: { Authorization: `Bearer ${getToken()}`, clientid: import.meta.env.VITE_APP_CLIENT_ID },
      signal
    }
  );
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
