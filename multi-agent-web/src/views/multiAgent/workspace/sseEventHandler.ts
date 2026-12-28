import type { Id, SseEvent } from '@/api/multiAgent/types';
import type { SessionRunState, WorkspaceMessage } from './types';
import { applyExecutionEvent } from './trajectory';

export interface WorkspaceSseCallbacks {
  sessionId: Id;
  run: SessionRunState;
  reply: WorkspaceMessage;
  userMessage?: WorkspaceMessage;
  isCurrentSession: () => boolean;
  isNarrow: () => boolean;
  onOpenPanel: () => void;
  onMemoryUpdated: () => void;
  onScrollBottom: () => void;
  onIdle?: () => void;
}

/**
 * 工作台发送流（send）与断线续接流（reconnect）共享的 SSE 事件归约函数，
 * 确保两条链路对正文、思考、轨迹、产物、用量与部分产物失败告警的处理完全一致。
 */
export function applyWorkspaceSseEvent(event: SseEvent, ctx: WorkspaceSseCallbacks): void {
  const { sessionId, run, reply, userMessage } = ctx;
  if (event.event === 'session.idle') {
    ctx.onIdle?.();
    return;
  }
  if (event.event === 'context.metrics') {
    run.liveContext = {
      usedTokens: Number(event.data.usedTokens) || 0,
      contextWindow: Number(event.data.contextWindow) || 131072,
      systemTokens: Number(event.data.systemTokens) || 0,
      toolsTokens: Number(event.data.toolsTokens) || 0,
      messageTokens: Number(event.data.messageTokens) || 0,
      percent: Number(event.data.percent) || 0
    };
    return;
  }
  if (event.event === 'todo.updated') {
    run.todos = Array.isArray(event.data.todos) ? [...event.data.todos] : [];
  }
  if (event.event === 'user.question') {
    run.pendingQuestion = {
      questionId: String(event.data.questionId || ''),
      spanId: event.data.spanId,
      questions: Array.isArray(event.data.questions) ? event.data.questions : [],
      timeoutSeconds: event.data.timeoutSeconds
    };
    run.stage = '等待你的确认…';
  }
  if (event.event === 'session.steered') {
    run.stage = '已接收运行中补充指令，继续执行…';
  }
  if (event.event === 'memory.updated') {
    ctx.onMemoryUpdated();
  }
  if (applyExecutionEvent(reply, event)) {
    if (
      event.event !== 'user.question' &&
      event.event !== 'session.steered' &&
      event.event !== 'memory.updated'
    ) {
      const taskProgress =
        event.event === 'plan.step'
          ? (event.data.taskProgress as { label?: string; stage?: string; percent?: number; active?: boolean } | undefined)
          : undefined;
      if (taskProgress?.active) {
        const stageText = (taskProgress.stage || taskProgress.label || '异步任务处理中').trim().slice(0, 48);
        run.stage = taskProgress.percent != null ? `${stageText}（${taskProgress.percent}%）` : `${stageText}…`;
      } else {
        run.stage = event.event.startsWith('context.')
          ? '正在准备上下文…'
          : event.event.startsWith('model.')
            ? '正在调用模型…'
            : event.event.startsWith('script.') || event.event.startsWith('tool.')
              ? '正在执行工具…'
              : event.event.startsWith('subagent.')
                ? '正在调用子 Agent…'
                : event.event === 'todo.updated'
                  ? '已更新任务清单…'
                  : '正在规划任务…';
      }
    }
    if (ctx.isCurrentSession()) ctx.onScrollBottom();
    return;
  }
  switch (event.event) {
    case 'session.started':
      reply.traceId = event.data.traceId;
      if (userMessage) userMessage.traceId = event.data.traceId;
      break;
    case 'assistant.delta':
      reply.content += event.data.delta || '';
      run.stage = '正在整理回答…';
      break;
    case 'thinking.delta':
      reply.thinking += event.data.delta || '';
      run.stage = '正在思考…';
      break;
    case 'file.output': {
      const data = event.data;
      const id = data.fileId ?? data.id;
      if (id != null && !run.files.some(file => String(file.id) === String(id))) {
        run.files.push({
          id,
          sessionId,
          messageId: data.messageId || reply.id,
          fileName: data.fileName,
          fileSize: data.fileSize ?? data.size,
          contentType: data.contentType,
          sandboxPath: data.sandboxPath,
          direction: 'OUTPUT'
        });
      }
      if (ctx.isCurrentSession() && !ctx.isNarrow()) ctx.onOpenPanel();
      run.stage = '正在生成交付物…';
      break;
    }
    case 'session.completed': {
      const oldId = reply.id;
      if (event.data.messageId) reply.id = event.data.messageId;
      run.files.forEach(file => {
        if (String(file.messageId) === String(oldId)) file.messageId = reply.id;
      });
      reply.status = event.data.status || 'DONE';
      reply.promptTokens = event.data.promptTokens;
      reply.completionTokens = event.data.completionTokens;
      reply.costMs = event.data.costMs;
      for (const field of [
        'stepCount',
        'ttftMs',
        'llmMs',
        'toolMs',
        'cacheReadTokens',
        'contextWindow'
      ] as const) {
        if (event.data[field] != null) reply[field] = event.data[field];
      }
      reply.stepCount = event.data.stepCount ?? event.data.steps ?? reply.stepCount;
      if (!reply.content && event.data.content) reply.content = event.data.content;
      if (event.data.message && typeof event.data.message === 'string') {
        reply.errorMsg = event.data.message;
      } else if (Array.isArray(event.data.failedArtifacts) && event.data.failedArtifacts.length > 0) {
        const names = event.data.failedArtifacts
          .slice(0, 3)
          .map((item: { fileName?: string; error?: string }) =>
            `${item.fileName || '未命名产物'}（${item.error || '保存失败'}）`
          )
          .join('；');
        reply.errorMsg = `部分产物保存失败（${event.data.failedArtifacts.length} 个）：${names}`;
      }
      reply.traces.forEach(trace => {
        if (trace.status === 'RUNNING') {
          trace.status = reply.status === 'CANCELLED' ? 'CANCELLED' : 'SUCCESS';
          trace.durationMs ??= Math.max(0, Date.now() - (trace.startedAtMs || Date.now()));
        }
      });
      break;
    }
    case 'session.error': {
      if (event.data.messageId) {
        const oldId = reply.id;
        reply.id = event.data.messageId;
        run.files.forEach(file => {
          if (String(file.messageId) === String(oldId)) file.messageId = reply.id;
        });
      }
      reply.status =
        event.data.code === 'CANCELLED' || event.data.status === 'CANCELLED' ? 'CANCELLED' : 'FAILED';
      reply.errorMsg = event.data.message || event.data.error || event.data.errorMsg || '本轮执行失败';
      reply.traces.forEach(trace => {
        if (trace.status === 'RUNNING') trace.status = reply.status;
      });
      break;
    }
  }
  if (ctx.isCurrentSession()) ctx.onScrollBottom();
}
