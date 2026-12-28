import type {
  AgentProtocol,
  AgentType,
  ContextMetricsSnapshot,
  Id,
  Message,
  PendingUserQuestion,
  SessionFile,
  TodoItem,
  UserQuestionAnswer,
  UserQuestionItem
} from '@/api/multiAgent/types';

export interface QueuedTurn {
  id: string;
  prompt: string;
  createdAt: number;
}

export interface PendingDraftFile {
  localId: string;
  file: File;
  fileName: string;
  fileSize: number;
  status: 'pending' | 'uploading' | 'error';
  progress?: number;
  loadedBytes?: number;
  saving?: boolean;
  error?: string;
}

export interface SessionDraft {
  prompt: string;
  files: SessionFile[];
  localFiles: PendingDraftFile[];
  creating: boolean;
}

export interface SessionRunState {
  sessionId: Id;
  messages: WorkspaceMessage[];
  files: SessionFile[];
  streaming: boolean;
  stopping: boolean;
  uploading: number;
  stage: string;
  errorText: string;
  controller?: AbortController;
  unreadCompleted?: boolean;
  todos: TodoItem[];
  pendingQuestion?: PendingUserQuestion;
  liveContext?: ContextMetricsSnapshot;
  queuedTurns: QueuedTurn[];
}

export interface WorkspaceTrace {
  key: string;
  kind: string;
  title: string;
  status?: string;
  agentType?: AgentType;
  protocol?: AgentProtocol;
  command?: string;
  input?: string;
  output?: string;
  summary?: string;
  durationMs?: number;
  exitCode?: number;
  spanId?: string;
  parentSpanId?: string;
  startedAtMs?: number;
  meta?: Record<string, unknown>;
}
export interface WorkspaceMessage extends Message {
  traces: WorkspaceTrace[];
  attachments?: SessionFile[];
  startedAtMs?: number;
}

export interface AnsweredQuestionRecord {
  key: string;
  questions: UserQuestionItem[];
  answers: UserQuestionAnswer[];
  skipped: boolean;
  status?: string;
  contentOffset?: number;
}

export interface TrajectoryRecord {
  id: string;
  turn: number;
  kind: 'user' | 'context' | 'model' | 'tool';
  lane: 0 | 1 | 2;
  title: string;
  messageId?: string;
  traceKey?: string;
  parentId?: string;
  depth: number;
  startedAtMs?: number;
  durationMs?: number;
  status?: string;
  input?: unknown;
  output?: unknown;
  thinking?: string;
  meta?: Record<string, unknown>;
  promptTokens?: number;
  completionTokens?: number;
  ttftMs?: number;
}
export interface TimelineSpan {
  record: TrajectoryRecord;
  start: number;
  end: number;
  measured: boolean;
}
export interface TimelineProjection {
  start: number;
  end: number;
  spans: TimelineSpan[];
}
