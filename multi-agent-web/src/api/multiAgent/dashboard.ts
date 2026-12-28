import type { AxiosPromise } from '@/utils/api-types';
import request from '@/utils/request';
import type { Id } from './types';

export interface DeptUsageRank {
  deptId: Id;
  deptName: string;
  userCount: number;
  sessionCount: number;
  requestCount: number;
  promptTokens: number;
  completionTokens: number;
  totalTokens: number;
  estimatedCost: number;
}

export interface UserUsageRank {
  userId: Id;
  userName?: string;
  nickName?: string;
  deptId: Id;
  deptName: string;
  sessionCount: number;
  requestCount: number;
  promptTokens: number;
  completionTokens: number;
  totalTokens: number;
  estimatedCost: number;
}

export interface DashboardOverview {
  summary: {
    totalSessions: number;
    todaySessions: number;
    totalMessages: number;
    todayMessages: number;
    activeUsers7d: number;
    totalPromptTokens: number;
    totalCompletionTokens: number;
    totalCacheReadTokens: number;
    cacheHitRate: number;
    avgCostMs: number;
    agentCount: number;
    skillCount: number;
    mcpCount: number;
    modelCount: number;
    memoryCount: number;
    totalEstimatedCost?: number;
    periodEstimatedCost?: number;
  };
  dailyTrend: { date: string; sessions: number; messages: number; promptTokens: number; completionTokens: number }[];
  modelDistribution: {
    modelName: string;
    calls: number;
    promptTokens: number;
    completionTokens: number;
    totalTokens: number;
  }[];
  toolUsageTop: { name: string; spanType: string; calls: number; successRate: number; avgDurationMs: number }[];
  recentSessions: {
    id: Id;
    title: string;
    userId: Id;
    nickName?: string;
    userName?: string;
    sandboxStatus: string;
    lastActiveTime: string;
  }[];
  deptUsageTop?: DeptUsageRank[];
  userUsageTop?: UserUsageRank[];
}

export function getDashboardOverview(days = 14): AxiosPromise<DashboardOverview> {
  return request({ url: '/multiAgent/dashboard/overview', method: 'get', params: { days } });
}
