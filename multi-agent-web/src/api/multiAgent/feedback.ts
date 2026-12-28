import type { PageResult } from '@/api/types';
import type { AxiosPromise } from '@/utils/api-types';
import request from '@/utils/request';
import type { Id } from './types';
import {
  BADCASE_REASON_TAGS,
  type FeedbackRating,
  type FeedbackRecord,
  type FeedbackStatus
} from './feedbackConstants';

export { BADCASE_REASON_TAGS, type FeedbackRating, type FeedbackRecord, type FeedbackStatus };

export interface FeedbackStats {
  totalCount: number;
  totalUp: number;
  totalDown: number;
  openBadcase: number;
  resolvedBadcase: number;
  ignoredBadcase: number;
  satisfactionRate: number;
  topReasons: Array<{ tag: string; count: number }>;
}

export interface FeedbackQuery {
  pageNum?: number;
  pageSize?: number;
  rating?: string;
  status?: string;
  reasonTag?: string;
  userId?: Id;
  userKeyword?: string;
  beginDate?: string;
  endDate?: string;
}

export function submitFeedback(data: {
  messageId: Id;
  rating: FeedbackRating;
  reasonTags?: string[];
  comment?: string;
}): AxiosPromise<FeedbackRecord | null> {
  return request({
    url: '/multiAgent/feedback',
    method: 'post',
    data,
    headers: { repeatSubmit: false }
  });
}

export function listSessionFeedback(sessionId: Id): AxiosPromise<FeedbackRecord[]> {
  return request({
    url: `/multiAgent/feedback/session/${sessionId}`,
    method: 'get'
  });
}

export function getFeedbackStats(params?: FeedbackQuery): AxiosPromise<FeedbackStats> {
  return request({
    url: '/multiAgent/feedback/stats',
    method: 'get',
    params
  });
}

export function listFeedbackAdmin(params?: FeedbackQuery): AxiosPromise<PageResult<FeedbackRecord>> {
  return request({
    url: '/multiAgent/feedback/list',
    method: 'get',
    params
  });
}

export function handleFeedback(
  id: Id,
  data: { status: FeedbackStatus; handleNote?: string }
): AxiosPromise<FeedbackRecord> {
  return request({
    url: `/multiAgent/feedback/${id}/handle`,
    method: 'put',
    data,
    headers: { repeatSubmit: false }
  });
}
