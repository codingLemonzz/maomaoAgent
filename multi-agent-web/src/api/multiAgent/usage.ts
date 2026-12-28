import type { PageResult } from '@/api/types';
import type { AxiosPromise } from '@/utils/api-types';
import request from '@/utils/request';
import type { Id } from './types';

export interface UsageQuery {
  beginDate?: string;
  endDate?: string;
  deptId?: Id;
  deptKeyword?: string;
  userId?: Id;
  userKeyword?: string;
  modelCode?: string;
  status?: string;
  orderBy?: 'totalTokens' | 'estimatedCost' | 'requestCount';
  pageNum?: number;
  pageSize?: number;
}

export interface DailyUsagePoint {
  date: string;
  promptTokens: number;
  completionTokens: number;
  totalTokens: number;
  requestCount: number;
  estimatedCost: number;
}

export interface ModelUsageItem {
  modelCode: string;
  modelName: string;
  requestCount: number;
  promptTokens: number;
  completionTokens: number;
  totalTokens: number;
  estimatedCost: number;
}

export interface UsageSummary {
  totalTokens: number;
  promptTokens: number;
  completionTokens: number;
  cacheReadTokens: number;
  cacheHitRate: number;
  requestCount: number;
  sessionCount: number;
  activeUsers: number;
  activeDepts: number;
  estimatedCost: number;
  dailyTrend: DailyUsagePoint[];
  modelBreakdown: ModelUsageItem[];
}

export interface DeptUsageRow {
  deptId: Id;
  deptName: string;
  userCount: number;
  sessionCount: number;
  requestCount: number;
  promptTokens: number;
  completionTokens: number;
  cacheReadTokens: number;
  totalTokens: number;
  cacheHitRate: number;
  estimatedCost: number;
}

export interface UserUsageRow {
  userId: Id;
  userName?: string;
  nickName?: string;
  deptId: Id;
  deptName: string;
  sessionCount: number;
  requestCount: number;
  promptTokens: number;
  completionTokens: number;
  cacheReadTokens: number;
  totalTokens: number;
  cacheHitRate: number;
  estimatedCost: number;
  lastActiveTime?: string;
}

export interface UsageDetailRow {
  id: Id;
  usageDate: string;
  sessionId: Id;
  sessionTitle: string;
  messageId: Id;
  userId: Id;
  userName?: string;
  nickName?: string;
  deptId: Id;
  deptName: string;
  modelCode: string;
  modelName: string;
  usageType?: string;
  sourceCode?: string;
  promptTokens: number;
  completionTokens: number;
  cacheReadTokens: number;
  totalTokens: number;
  stepCount: number;
  costMs: number;
  estimatedCost: number;
  status: string;
  createTime: string;
}

export function getUsageSummary(params?: UsageQuery): AxiosPromise<UsageSummary> {
  return request({ url: '/multiAgent/usage/summary', method: 'get', params });
}

export function listDeptUsage(params?: UsageQuery): AxiosPromise<PageResult<DeptUsageRow>> {
  return request({ url: '/multiAgent/usage/dept/list', method: 'get', params });
}

export function listUserUsage(params?: UsageQuery): AxiosPromise<PageResult<UserUsageRow>> {
  return request({ url: '/multiAgent/usage/user/list', method: 'get', params });
}

export function listUsageDetail(params?: UsageQuery): AxiosPromise<PageResult<UsageDetailRow>> {
  return request({ url: '/multiAgent/usage/detail/list', method: 'get', params });
}

export function recalculateUsageCost(data?: UsageQuery): AxiosPromise<{ updatedCount: number }> {
  return request({ url: '/multiAgent/usage/recalculate-cost', method: 'post', data });
}

export function exportUsageCsv(dimension: 'dept' | 'user' | 'detail', params?: UsageQuery): Promise<Blob> {
  return request({
    url: '/multiAgent/usage/export',
    method: 'get',
    params: { ...params, dimension },
    responseType: 'blob'
  });
}
