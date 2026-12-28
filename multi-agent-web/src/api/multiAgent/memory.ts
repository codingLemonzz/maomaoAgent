import type { AxiosPromise } from '@/utils/api-types';
import request from '@/utils/request';
import type { Audit, Flag, Id } from './types';

export type MemoryCategory = 'PROFILE' | 'PREFERENCE' | 'PROJECT' | 'RULE' | 'FACT';
export type MemoryTier = 'CORE' | 'ARCHIVAL';
export type MemorySource = 'MANUAL' | 'AGENT_TOOL' | 'AUTO_EXTRACT' | 'ROLLBACK';
export interface UserMemory extends Audit {
  id: Id;
  category: MemoryCategory;
  tier: MemoryTier;
  content: string;
  keywords?: string;
  confidence?: number;
  sourceType?: MemorySource;
  sourceSessionId?: Id;
  pinned: Flag;
  status: Flag;
  hitCount?: number;
  lastUsedTime?: string;
}
export type UserMemoryForm = Pick<UserMemory, 'content' | 'category' | 'tier' | 'keywords' | 'pinned' | 'status'> & {
  id?: Id;
};
export interface UserMemoryQuery {
  category?: MemoryCategory;
  tier?: MemoryTier;
  keyword?: string;
  status?: Flag;
}
export interface UserMemorySetting {
  memoryEnabled: Flag;
  autoExtractEnabled: Flag;
  maxCoreItems: number;
}
export interface UserMemoryAudit {
  id: Id;
  memoryId?: Id;
  action: 'ADD' | 'UPDATE' | 'DELETE' | 'ROLLBACK';
  sourceType?: MemorySource;
  sourceSessionId?: Id;
  beforeContent?: string;
  afterContent?: string;
  beforeCategory?: MemoryCategory;
  afterCategory?: MemoryCategory;
  beforeTier?: MemoryTier;
  afterTier?: MemoryTier;
  reason?: string;
  createTime?: string;
}

export function list(query?: UserMemoryQuery): AxiosPromise<UserMemory[]> {
  return request({ url: '/multiAgent/memory/list', method: 'get', params: query });
}
export function add(data: UserMemoryForm): AxiosPromise<UserMemoryAudit> {
  return request({ url: '/multiAgent/memory', method: 'post', data, headers: { repeatSubmit: false } });
}
export function update(data: UserMemoryForm): AxiosPromise<UserMemoryAudit> {
  return request({ url: '/multiAgent/memory', method: 'put', data, headers: { repeatSubmit: false } });
}
export function pin(id: Id): AxiosPromise<UserMemoryAudit> {
  return request({ url: `/multiAgent/memory/${id}/pin`, method: 'put' });
}
export function remove(id: Id): AxiosPromise<UserMemoryAudit> {
  return request({ url: `/multiAgent/memory/${id}`, method: 'delete' });
}
export function clear(): AxiosPromise<number> {
  return request({ url: '/multiAgent/memory/clear', method: 'delete' });
}
export function getSetting(): AxiosPromise<UserMemorySetting> {
  return request({ url: '/multiAgent/memory/setting', method: 'get' });
}
export function updateSetting(data: UserMemorySetting): AxiosPromise<UserMemorySetting> {
  return request({ url: '/multiAgent/memory/setting', method: 'put', data });
}
export function audits(): AxiosPromise<UserMemoryAudit[]> {
  return request({ url: '/multiAgent/memory/audits', method: 'get' });
}
export function rollback(auditId: Id): AxiosPromise<UserMemoryAudit> {
  return request({
    url: `/multiAgent/memory/audits/${auditId}/rollback`,
    method: 'post',
    headers: { repeatSubmit: false }
  });
}
