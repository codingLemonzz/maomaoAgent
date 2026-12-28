export type FeedbackRating = 'UP' | 'DOWN' | 'NONE';
export type FeedbackStatus = 'OPEN' | 'RESOLVED' | 'IGNORED';

export interface FeedbackRecord {
  id: string;
  sessionId: string;
  sessionTitle?: string;
  messageId: string;
  userId: string;
  userName?: string;
  nickName?: string;
  deptName?: string;
  rating: 'UP' | 'DOWN';
  reasonTags: string[];
  comment: string;
  status: FeedbackStatus;
  handleNote: string;
  handledBy?: string;
  handlerNickName?: string;
  handledTime?: string;
  userQuestion?: string;
  assistantContent?: string;
  createTime: string;
  updateTime?: string;
}

export const BADCASE_REASON_TAGS = [
  '事实错误',
  '回答不完整',
  '未理解意图',
  '工具/技能失败',
  '格式或排版问题',
  '响应偏慢'
] as const;
