import type { PageResult } from '@/api/types';
import type { AxiosPromise } from '@/utils/api-types';
import { getToken } from '@/utils/auth';
import request from '@/utils/request';
import type { ExecutionTrace, Flag, Id, Message, SessionFile } from './types';

export interface AdminSessionItem {
  id: Id;
  sessionKey: string;
  userId: Id;
  userName?: string;
  nickName?: string;
  deptId?: Id;
  mainAgentId?: Id;
  mainAgentName?: string;
  title?: string;
  groupName?: string;
  incognito?: Flag;
  sandboxStatus?: string;
  messageCount?: number;
  promptTokens?: number;
  completionTokens?: number;
  totalTokens?: number;
  lastActiveTime?: string;
  createTime?: string;
}

export interface AdminSessionUserGroup {
  userId: Id;
  userName?: string;
  nickName?: string;
  sessionCount: number;
  lastActiveTime?: string;
  matchedByUser?: boolean;
}

export interface AdminSessionQuery {
  pageNum: number;
  pageSize: number;
  userId?: Id;
  keyword?: string;
  userKeyword?: string;
  sandboxStatus?: string;
  incognito?: Flag;
  beginTime?: string;
  endTime?: string;
}

export interface AdminSessionUserQuery {
  pageNum: number;
  pageSize: number;
  keyword?: string;
}

export interface AdminSessionDetail {
  session: AdminSessionItem;
  messages: Message[];
  traces: ExecutionTrace[];
  files: SessionFile[];
}

export function listAdminSessions(query: AdminSessionQuery): AxiosPromise<PageResult<AdminSessionItem>> {
  return request({ url: '/multiAgent/admin/session/list', method: 'get', params: query });
}

export function listAdminSessionUsers(query: AdminSessionUserQuery): AxiosPromise<PageResult<AdminSessionUserGroup>> {
  return request({ url: '/multiAgent/admin/session/users', method: 'get', params: query });
}

export function getAdminSessionDetail(id: Id): AxiosPromise<AdminSessionDetail> {
  return request({ url: `/multiAgent/admin/session/${id}/detail`, method: 'get' });
}

export async function downloadAdminSessionFile(fileId: Id, signal?: AbortSignal): Promise<Blob> {
  const response = await fetch(`${import.meta.env.VITE_APP_BASE_API}/multiAgent/admin/session/file/${fileId}/download`, {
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

export async function previewAdminSessionFilePdf(fileId: Id, signal?: AbortSignal): Promise<Blob> {
  const response = await fetch(
    `${import.meta.env.VITE_APP_BASE_API}/multiAgent/admin/session/file/${fileId}/preview-pdf`,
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

export function removeAdminSessions(ids: Id | Id[]): AxiosPromise<void> {
  const path = Array.isArray(ids) ? ids.join(',') : String(ids);
  return request({ url: `/multiAgent/admin/session/${path}`, method: 'delete' });
}
