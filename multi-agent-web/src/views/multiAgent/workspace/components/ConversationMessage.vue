<script setup lang="ts">
import { ElMessage } from 'element-plus';
import { computed, onBeforeUnmount, ref } from 'vue';
import type { Id, SessionCapabilities, SessionFile, TodoItem, UserQuestionAnswer, UserQuestionItem } from '@/api/multiAgent/types';
import { BADCASE_REASON_TAGS, type FeedbackRating, type FeedbackRecord } from '@/api/multiAgent/feedbackConstants';
import { downloadFile } from '@/api/multiAgent/session';
import { saveBlob } from '@/utils/save';
import type { AnsweredQuestionRecord, WorkspaceMessage, WorkspaceTrace } from '../types';
import ArtifactCard from '../../components/ArtifactCard.vue';
import MessageContent from '../../components/MessageContent.vue';
import { compactTokens, messageStepCount } from '../metrics';
import { copyTextToClipboard } from '../browserCompat';
import { formatFileSize } from '../presentation';
import { parseUserMessageContent, type UserMentionItem } from '../userMentions';
import { usePopoverDismiss } from '../usePopoverDismiss';
import ReasoningRow from './ReasoningRow.vue';
import QuestionSummaryCard from './QuestionSummaryCard.vue';
import TodoPanel from './TodoPanel.vue';
import ToolRow from './ToolRow.vue';
import WorkspaceIcon from './WorkspaceIcon.vue';
const props = defineProps<{
  message: WorkspaceMessage;
  artifacts: SessionFile[];
  disabled: boolean;
  readonly?: boolean;
  fileDownloader?: (fileId: Id, signal?: AbortSignal) => Promise<Blob>;
  modelName?: string;
  nowMs?: number;
  capabilities?: SessionCapabilities;
  sessionFiles?: SessionFile[];
  pairedTraces?: WorkspaceTrace[];
  feedback?: FeedbackRecord;
}>();
const emit = defineEmits<{
  attach: [file: SessionFile];
  preview: [file: SessionFile];
  inspect: [message: WorkspaceMessage, trace?: WorkspaceTrace];
  editResend: [message: WorkspaceMessage];
  regenerate: [message: WorkspaceMessage];
  fork: [message: WorkspaceMessage];
  feedback: [payload: { messageId: Id; rating: FeedbackRating; reasonTags?: string[]; comment?: string }];
  memory: [];
}>();
const isImageFile = (file: SessionFile) =>
  Boolean(file.contentType?.startsWith('image/') || /\.(png|jpe?g|webp|gif|avif)$/i.test(file.fileName));
const isPersistedMessage = computed(() => /^\d+$/.test(String(props.message.id)));
const user = computed(() => props.message.role.toUpperCase() === 'USER');
const parsedUser = computed(() => {
  if (!user.value) {
    return { segments: [], hasMentions: false };
  }
  const files = [...(props.message.attachments || []), ...(props.sessionFiles || [])];
  return parseUserMessageContent(props.message.content, {
    capabilities: props.capabilities,
    files,
    traces: props.pairedTraces
  });
});
function mentionIcon(kind: UserMentionItem['kind']): string {
  if (kind === 'skill') return 'skill';
  if (kind === 'agent') return 'agent';
  if (kind === 'command') return 'plan';
  return 'file';
}
function mentionKindLabel(kind: UserMentionItem['kind']): string {
  if (kind === 'skill') return '技能';
  if (kind === 'agent') return '子 Agent';
  if (kind === 'command') return '指令';
  return '文件';
}
function mentionTitle(item: UserMentionItem): string {
  const head = `${mentionKindLabel(item.kind)} · ${item.label} (${item.code})`;
  return item.description ? `${head}\n${item.description}` : head;
}
const manualExpanded = ref<boolean>();
const expanded = computed(() => manualExpanded.value ?? props.message.status === 'RUNNING');
const copied = ref(false),
  usageOpen = ref(false),
  usageAnchor = ref<HTMLElement>(),
  dislikeOpen = ref(false),
  dislikeAnchor = ref<HTMLElement>(),
  dislikeTags = ref<string[]>([]),
  dislikeComment = ref('');
let copyTimer: ReturnType<typeof setTimeout>;
usePopoverDismiss(usageAnchor, () => {
  usageOpen.value = false;
});
usePopoverDismiss(dislikeAnchor, () => {
  dislikeOpen.value = false;
});
function toggleThumbUp() {
  if (!isPersistedMessage.value) return;
  dislikeOpen.value = false;
  const next: FeedbackRating = props.feedback?.rating === 'UP' ? 'NONE' : 'UP';
  emit('feedback', { messageId: props.message.id, rating: next });
}
function openDislikePopover() {
  if (!isPersistedMessage.value) return;
  if (props.feedback?.rating === 'DOWN' && !dislikeOpen.value) {
    dislikeTags.value = [...(props.feedback.reasonTags || [])];
    dislikeComment.value = props.feedback.comment || '';
  } else if (!dislikeOpen.value) {
    dislikeTags.value = [];
    dislikeComment.value = '';
  }
  dislikeOpen.value = !dislikeOpen.value;
}
function toggleDislikeTag(tag: string) {
  if (dislikeTags.value.includes(tag)) {
    dislikeTags.value = dislikeTags.value.filter(t => t !== tag);
  } else {
    dislikeTags.value = [...dislikeTags.value, tag];
  }
}
function submitDislike() {
  emit('feedback', {
    messageId: props.message.id,
    rating: 'DOWN',
    reasonTags: dislikeTags.value,
    comment: dislikeComment.value.trim()
  });
  dislikeOpen.value = false;
}
function clearDislike() {
  emit('feedback', { messageId: props.message.id, rating: 'NONE' });
  dislikeOpen.value = false;
}
onBeforeUnmount(() => clearTimeout(copyTimer));
const stamp = computed(
  () =>
    props.message.createTime ||
    (props.message.startedAtMs != null
      ? new Date(props.message.startedAtMs).toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })
      : '')
);
const totalTokens = computed(() => (props.message.promptTokens || 0) + (props.message.completionTokens || 0));
const resolvedModelName = computed(
  () => props.modelName || props.message.traces.find(trace => trace.kind === 'MODEL')?.meta?.model || '当前模型'
);
const inputRatioPercent = computed(() => {
  if (!totalTokens.value) return 0;
  return Math.min(100, Math.max(0, Math.round(((props.message.promptTokens || 0) / totalTokens.value) * 100)));
});
const cacheHitPercent = computed(() => {
  const prompt = props.message.promptTokens || 0;
  const cached = props.message.cacheReadTokens || 0;
  return prompt > 0 ? Math.min(100, Math.round((cached / prompt) * 100)) : 0;
});
const cacheUnreported = computed(() => {
  if ((props.message.cacheReadTokens || 0) > 0) return false;
  const models = props.message.traces.filter(trace => trace.kind === 'MODEL');
  return models.some(trace => trace.meta?.cacheReadReported === false) && !models.some(trace => trace.meta?.cacheReadReported === true);
});
function formatCount(value?: number): string {
  return value == null ? '—' : value.toLocaleString('en-US');
}
const messageTodos = computed<TodoItem[]>(() => {
  const latest = props.message.traces.findLast(
    trace => (trace.kind === 'TODO' || trace.title === 'todo_write') && Array.isArray(trace.meta?.todos)
  );
  return Array.isArray(latest?.meta?.todos) ? (latest!.meta!.todos as TodoItem[]) : [];
});
const memoryTraces = computed(() =>
  props.message.traces.filter(trace => trace.kind === 'MEMORY' && trace.status === 'SUCCESS')
);
interface ActiveAsyncTask {
  key: string;
  title: string;
  subtitle?: string;
  stage: string;
  percent?: number;
  polls?: number;
  elapsedSeconds: number;
}
const activeAsyncTasks = computed<ActiveAsyncTask[]>(() => {
  if (props.message.status !== 'RUNNING') return [];
  const subagents = props.capabilities?.subagents || [];
  const items: ActiveAsyncTask[] = [];
  for (const trace of props.message.traces) {
    if (trace.status !== 'RUNNING') continue;
    const raw = trace.meta?.taskProgress as
      | {
          label?: string;
          stage?: string;
          percent?: number;
          polls?: number;
          elapsedSeconds?: number;
          active?: boolean;
        }
      | undefined;
    if (!raw || raw.active !== true) continue;
    const agentCode = typeof trace.meta?.agentCode === 'string' ? trace.meta.agentCode : undefined;
    const matchedAgent = agentCode ? subagents.find(a => a.agentCode === agentCode) : undefined;
    const rawLabel = raw.label?.trim() || trace.title || '异步任务';
    const title = matchedAgent?.agentName || rawLabel;
    const subtitle = matchedAgent?.agentName && rawLabel !== matchedAgent.agentName ? rawLabel : undefined;
    const liveFromStart =
      props.nowMs != null && trace.startedAtMs != null
        ? Math.max(0, Math.floor((props.nowMs - trace.startedAtMs) / 1000))
        : 0;
    const elapsedSeconds = Math.max(
      typeof raw.elapsedSeconds === 'number' && Number.isFinite(raw.elapsedSeconds) ? Math.floor(raw.elapsedSeconds) : 0,
      liveFromStart
    );
    const percent =
      typeof raw.percent === 'number' && Number.isFinite(raw.percent)
        ? Math.min(100, Math.max(0, Math.round(raw.percent)))
        : undefined;
    items.push({
      key: trace.key,
      title,
      subtitle,
      stage: (raw.stage || trace.summary || '正在处理中').trim(),
      percent,
      polls: typeof raw.polls === 'number' && raw.polls > 0 ? raw.polls : undefined,
      elapsedSeconds
    });
  }
  return items;
});
const answeredQuestions = computed<AnsweredQuestionRecord[]>(() =>
  props.message.traces
    .filter(
      trace =>
        (trace.kind === 'QUESTION' || trace.title === 'ask_user_question') &&
        trace.status !== 'RUNNING' &&
        (trace.meta?.skipped === true || Array.isArray(trace.meta?.answers))
    )
    .map(trace => {
      const rawOffset = trace.meta?.contentOffset;
      const contentOffset =
        typeof rawOffset === 'number' && Number.isFinite(rawOffset) && rawOffset >= 0 ? Math.floor(rawOffset) : undefined;
      return {
        key: trace.key,
        questions: Array.isArray(trace.meta?.questions) ? (trace.meta.questions as UserQuestionItem[]) : [],
        answers: Array.isArray(trace.meta?.answers) ? (trace.meta.answers as UserQuestionAnswer[]) : [],
        skipped: trace.meta?.skipped === true,
        status: trace.status,
        contentOffset
      };
    })
);
type AssistantBodySegment =
  | { type: 'text'; key: string; content: string }
  | { type: 'question'; key: string; record: AnsweredQuestionRecord };
const assistantBodySegments = computed<AssistantBodySegment[]>(() => {
  const fullText = props.message.content || '';
  const questions = answeredQuestions.value;
  if (!questions.length) {
    return fullText ? [{ type: 'text', key: 'text-0', content: fullText }] : [];
  }
  const anchored = questions
    .map((record, index) => ({
      record,
      index,
      offset: record.contentOffset != null ? Math.min(record.contentOffset, fullText.length) : 0
    }))
    .toSorted((a, b) => a.offset - b.offset || a.index - b.index);
  const segments: AssistantBodySegment[] = [];
  let cursor = 0;
  for (const item of anchored) {
    if (item.offset > cursor) {
      const chunk = fullText.slice(cursor, item.offset).trim();
      if (chunk) segments.push({ type: 'text', key: `text-${cursor}-${item.offset}`, content: chunk });
    }
    segments.push({ type: 'question', key: `question-${item.record.key}`, record: item.record });
    cursor = Math.max(cursor, item.offset);
  }
  if (cursor < fullText.length) {
    const tail = fullText.slice(cursor).trim();
    if (tail) segments.push({ type: 'text', key: `text-${cursor}-end`, content: tail });
  }
  return segments;
});
const visibleTraces = computed(() =>
  props.message.traces.filter(
    trace =>
      trace.kind !== 'MEMORY' &&
      !answeredQuestions.value.some(record => record.key === trace.key) &&
      !(
        messageTodos.value.length &&
        (trace.kind === 'TODO' || (trace.title === 'todo_write' && Array.isArray(trace.meta?.todos)))
      )
  )
);
const liveElapsedSeconds = computed(() => {
  if (props.message.status !== 'RUNNING') return undefined;
  const start =
    props.message.startedAtMs ??
    (props.message.createTime ? Date.parse(props.message.createTime.replace(' ', 'T')) : undefined);
  if (!start || !Number.isFinite(start) || props.nowMs == null) return undefined;
  return Math.max(0, (props.nowMs - start) / 1000);
});
function formatSecondsLabel(seconds: number): string {
  if (seconds >= 60) {
    return `${Math.floor(seconds / 60)} 分 ${Math.floor(seconds % 60)} 秒`;
  }
  return `${seconds.toFixed(props.message.status === 'RUNNING' ? 0 : 1)} 秒`;
}
const processLabel = computed(() => {
  const status =
    props.message.status === 'RUNNING'
      ? '正在执行'
      : props.message.status === 'CANCELLED'
        ? '已停止'
        : ['FAILED', 'ERROR'].includes(props.message.status || '')
          ? '执行未完成'
          : '已完成';
  if (props.message.status === 'RUNNING' && liveElapsedSeconds.value != null) {
    return `${status} · 已用时 ${formatSecondsLabel(liveElapsedSeconds.value)} · 共 ${messageStepCount(props.message)} 步`;
  }
  const seconds = (props.message.costMs || 0) / 1000;
  return seconds
    ? `${status}，用时 ${formatSecondsLabel(seconds)}`
    : `${status}，共 ${messageStepCount(props.message)} 步`;
});
async function copy() {
  try {
    await copyTextToClipboard(props.message.content || '');
    copied.value = true;
    clearTimeout(copyTimer);
    copyTimer = setTimeout(() => {
      copied.value = false;
    }, 1800);
  } catch {
    ElMessage.error('复制失败，请检查剪贴板权限');
  }
}
async function download(file: SessionFile) {
  try {
    const fetchBlob = props.fileDownloader || downloadFile;
    saveBlob(await fetchBlob(file.id), file.fileName);
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '下载失败');
  }
}
</script>
<template>
  <article class="dsh-message" :class="user ? 'dsh-user-row' : 'dsh-assistant-row'">
    <template v-if="user">
      <div v-if="message.attachments?.length" class="dsh-user-attachments">
        <div v-for="file in message.attachments" :key="file.id" class="dsh-user-file">
          <button class="dsh-user-file-open" :aria-label="'预览 ' + file.fileName" @click="emit('preview', file)">
            <WorkspaceIcon :name="isImageFile(file) ? 'image' : 'file'" :size="24" />
            <span>
              <strong>{{ file.fileName }}</strong>
              <small>{{ formatFileSize(file.fileSize) }}</small>
            </span>
          </button>
          <button
            class="dsh-icon-button"
            :aria-label="'下载 ' + file.fileName"
            title="下载"
            @click="download(file)"
          >
            <WorkspaceIcon name="download" :size="14" />
          </button>
          <button
            v-if="!readonly"
            class="dsh-icon-button"
            :disabled="disabled"
            :aria-label="'将 ' + file.fileName + ' 用于本轮'"
            @click="emit('attach', file)"
          >
            <WorkspaceIcon name="plus" :size="14" />
          </button>
        </div>
      </div>
      <div class="dsh-user-bubble">
        <template v-for="(segment, idx) in parsedUser.segments" :key="idx">
          <template v-if="segment.type === 'text'">{{ segment.text }}</template>
          <span
            v-else
            class="dsh-bubble-token"
            :class="`is-${segment.mention.kind}`"
            :title="mentionTitle(segment.mention)"
          >
            <WorkspaceIcon :name="mentionIcon(segment.mention.kind)" :size="14" />
            <span>{{ segment.mention.label }}</span>
          </span>
        </template>
      </div>
      <div class="dsh-user-actions">
        <time :title="stamp">{{ stamp.slice(-8) }}</time>
        <button
          class="dsh-icon-button dsh-tip-btn"
          :class="{ 'is-copied': copied }"
          aria-label="复制提问"
          :title="copied ? '已复制' : '复制'"
          :data-tip="copied ? '已复制' : '复制提问'"
          @click="copy"
        >
          <WorkspaceIcon :name="copied ? 'check' : 'copy'" :size="14" />
        </button>
        <button
          v-if="isPersistedMessage && !disabled"
          class="dsh-icon-button dsh-tip-btn"
          aria-label="编辑并重发"
          title="编辑并重发（将回退此轮及之后对话）"
          data-tip="编辑并重发"
          @click="emit('editResend', message)"
        >
          <WorkspaceIcon name="edit" :size="14" />
        </button>
        <button
          v-if="isPersistedMessage && !disabled"
          class="dsh-icon-button dsh-tip-btn"
          aria-label="从此分支"
          title="从此消息分支出新会话"
          data-tip="从此分支新会话"
          @click="emit('fork', message)"
        >
          <WorkspaceIcon name="fork" :size="14" />
        </button>
      </div>
    </template>
    <template v-else>
      <div v-if="message.thinking || visibleTraces.length" class="dsh-turn-process">
        <button class="dsh-turn-process-toggle" :aria-expanded="expanded" @click="manualExpanded = !expanded">
          <span v-if="message.status === 'RUNNING'" class="dsh-agy-spinner" aria-hidden="true">
            <svg width="15" height="15" viewBox="0 0 16 16" fill="none">
              <circle cx="8" cy="8" r="6" stroke="currentColor" stroke-opacity="0.2" stroke-width="2" />
              <path d="M8 2a6 6 0 0 1 6 6" stroke="currentColor" stroke-width="2" stroke-linecap="round" />
            </svg>
          </span>
          <WorkspaceIcon v-else name="check" :size="15" />
          <span class="dsh-turn-process-label">{{ processLabel }}</span>
          <WorkspaceIcon name="chevron" :size="12" :class="{ expanded }" />
        </button>
        <Transition name="dsh-process">
          <div v-if="expanded" class="dsh-process-flow">
            <ReasoningRow
              v-if="message.thinking"
              :content="message.thinking"
              :running="message.status === 'RUNNING'"
              @inspect="emit('inspect', message)"
            />
            <ToolRow
              v-for="trace in visibleTraces"
              :key="trace.key"
              :trace="trace"
              @inspect="emit('inspect', message, trace)"
            />
          </div>
        </Transition>
      </div>
      <TodoPanel
        v-if="messageTodos.length"
        :todos="messageTodos"
        :running="message.status === 'RUNNING'"
        class="dsh-turn-todo"
      />
      <div v-if="activeAsyncTasks.length" class="dsh-async-progress-list" aria-live="polite">
        <div v-for="task in activeAsyncTasks" :key="task.key" class="dsh-async-progress-card">
          <div class="dsh-async-progress-head">
            <div class="dsh-async-progress-title">
              <span class="dsh-agy-spinner" aria-hidden="true">
                <svg width="15" height="15" viewBox="0 0 16 16" fill="none">
                  <circle cx="8" cy="8" r="6" stroke="currentColor" stroke-opacity="0.2" stroke-width="2" />
                  <path d="M8 2a6 6 0 0 1 6 6" stroke="currentColor" stroke-width="2" stroke-linecap="round" />
                </svg>
              </span>
              <strong>{{ task.title }}</strong>
              <span v-if="task.subtitle" class="dsh-async-progress-sub" :title="task.subtitle">{{ task.subtitle }}</span>
            </div>
            <div class="dsh-async-progress-meta">
              <span v-if="task.percent != null" class="dsh-async-progress-pct">{{ task.percent }}%</span>
              <span class="dsh-running-timer">已用时 {{ formatSecondsLabel(task.elapsedSeconds) }}</span>
            </div>
          </div>
          <div class="dsh-async-progress-track" role="progressbar" :aria-valuenow="task.percent" aria-valuemin="0" aria-valuemax="100">
            <div
              v-if="task.percent != null"
              class="dsh-async-progress-fill"
              :style="{ width: `${Math.max(4, task.percent)}%` }"
            />
            <div v-else class="dsh-async-progress-fill is-indeterminate" />
          </div>
          <div class="dsh-async-progress-foot">
            <span class="dsh-async-progress-stage" :title="task.stage">
              {{ task.stage }}<template v-if="task.polls"> · 第 {{ task.polls }} 次同步</template>
            </span>
            <span class="dsh-async-progress-hint">后台持续执行，可切走处理其他会话</span>
          </div>
        </div>
      </div>
      <template v-for="segment in assistantBodySegments" :key="segment.key">
        <MessageContent
          v-if="segment.type === 'text'"
          :content="segment.content"
          :files="[...artifacts, ...(sessionFiles || [])]"
          :file-downloader="fileDownloader"
          @preview="emit('preview', $event)"
        />
        <QuestionSummaryCard v-else :records="[segment.record]" class="dsh-turn-question-record" />
      </template>
      <div v-if="memoryTraces.length" class="dsh-memory-notices" aria-label="个人记忆变更">
        <button
          v-for="trace in memoryTraces"
          :key="trace.key"
          class="dsh-memory-capsule"
          :disabled="readonly"
          :title="readonly ? '该轮触发的个人记忆变更' : '打开个人记忆，查看或撤销变更'"
          @click="!readonly && emit('memory')"
        >
          <WorkspaceIcon name="brain" :size="14" />
          <span>
            {{
              trace.meta?.action === 'DELETE' ? '已遗忘' : trace.meta?.action === 'UPDATE' ? '已更新记忆' : '已记住'
            }}：{{ trace.meta?.content || '个人记忆' }}
          </span>
          <WorkspaceIcon v-if="!readonly" name="chevron" :size="12" />
        </button>
      </div>
      <div v-if="artifacts.length" class="dsh-turn-deliverables" :class="{ single: artifacts.length === 1 }">
        <ArtifactCard
          v-for="file in artifacts"
          :key="file.id"
          :file="file"
          :disabled="disabled"
          :readonly="readonly"
          :downloader="fileDownloader"
          @attach="emit('attach', file)"
          @preview="emit('preview', file)"
        />
      </div>
      <div
        v-if="message.errorMsg"
        class="dsh-turn-error"
        :class="{ 'is-cancelled': message.status === 'CANCELLED', 'is-warning': message.status === 'DONE' }"
      >
        <span class="dsh-error-dot" />
        <div>
          <strong>{{
            message.status === 'CANCELLED'
              ? '生成已停止'
              : message.status === 'DONE'
                ? '部分产物保存异常'
                : '执行未完成'
          }}</strong>
          <span>{{ message.errorMsg }}</span>
        </div>
      </div>
      <div v-if="message.status !== 'RUNNING'" class="dsh-turn-actions">
        <div class="dsh-turn-action-group">
          <button
            class="dsh-icon-button dsh-tip-btn is-align-start"
            :class="{ 'is-copied': copied }"
            aria-label="复制回答"
            :title="copied ? '已复制' : '复制回答'"
            :data-tip="copied ? '已复制' : '复制回答'"
            :disabled="!message.content"
            @click="copy"
          >
            <WorkspaceIcon :name="copied ? 'check' : 'copy'" :size="14" />
          </button>
          <button
            v-if="isPersistedMessage && !disabled"
            class="dsh-icon-button dsh-tip-btn"
            aria-label="重新生成"
            title="重新生成此回答"
            data-tip="重新生成"
            @click="emit('regenerate', message)"
          >
            <WorkspaceIcon name="refresh" :size="14" />
          </button>
          <button
            v-if="isPersistedMessage && !disabled"
            class="dsh-icon-button dsh-tip-btn"
            aria-label="从此分支"
            title="从此消息分支出新会话"
            data-tip="从此分支新会话"
            @click="emit('fork', message)"
          >
            <WorkspaceIcon name="fork" :size="14" />
          </button>
          <span v-if="isPersistedMessage && !readonly" class="dsh-feedback-divider" aria-hidden="true" />
          <button
            v-if="isPersistedMessage && !readonly"
            class="dsh-icon-button dsh-tip-btn dsh-feedback-btn"
            :class="{ 'is-up': feedback?.rating === 'UP' }"
            :aria-pressed="feedback?.rating === 'UP'"
            aria-label="有帮助"
            :title="feedback?.rating === 'UP' ? '已点赞（再次点击取消）' : '回答有帮助'"
            :data-tip="feedback?.rating === 'UP' ? '已点赞 · 点击取消' : '有帮助'"
            @click="toggleThumbUp"
          >
            <WorkspaceIcon :name="feedback?.rating === 'UP' ? 'thumb-up-filled' : 'thumb-up'" :size="14" />
          </button>
          <div v-if="isPersistedMessage && !readonly" ref="dislikeAnchor" class="dsh-dislike-wrap">
            <button
              class="dsh-icon-button dsh-tip-btn dsh-feedback-btn"
              :class="{ 'is-down': feedback?.rating === 'DOWN' }"
              :aria-pressed="feedback?.rating === 'DOWN'"
              aria-label="需改进"
              :aria-expanded="dislikeOpen"
              :title="feedback?.rating === 'DOWN' ? '已点踩 · 点击查看或修改反馈' : '回答需改进'"
              :data-tip="feedback?.rating === 'DOWN' ? '已点踩 · 点击修改' : '需改进'"
              @click="openDislikePopover"
            >
              <WorkspaceIcon :name="feedback?.rating === 'DOWN' ? 'thumb-down-filled' : 'thumb-down'" :size="14" />
            </button>
            <div v-if="dislikeOpen" class="dsh-glass-popover dsh-dislike-popover" role="dialog" aria-label="反馈回答问题">
              <div class="dsh-dislike-head">
                <strong>告诉我们哪里可以更好</strong>
                <button type="button" class="dsh-icon-button" aria-label="关闭" @click="dislikeOpen = false">
                  <WorkspaceIcon name="close" :size="12" />
                </button>
              </div>
              <div class="dsh-dislike-tags">
                <button
                  v-for="tag in BADCASE_REASON_TAGS"
                  :key="tag"
                  type="button"
                  class="dsh-dislike-tag"
                  :class="{ active: dislikeTags.includes(tag) }"
                  @click="toggleDislikeTag(tag)"
                >
                  {{ tag }}
                </button>
              </div>
              <textarea
                v-model="dislikeComment"
                class="dsh-dislike-textarea"
                rows="2"
                maxlength="500"
                placeholder="补充具体问题（选填），将同步至后台协助持续优化…"
              />
              <div class="dsh-dislike-foot">
                <button
                  v-if="feedback?.rating === 'DOWN'"
                  type="button"
                  class="dsh-dislike-cancel"
                  @click="clearDislike"
                >
                  撤销点踩
                </button>
                <span v-else />
                <button type="button" class="dsh-dislike-submit" @click="submitDislike">提交反馈</button>
              </div>
            </div>
          </div>
        </div>
        <div ref="usageAnchor" class="dsh-turn-usage">
          <button
            v-if="totalTokens"
            class="dsh-usage-trigger"
            :class="{ 'is-open': usageOpen }"
            :aria-expanded="usageOpen"
            title="点击查看本轮用量详情"
            @click="usageOpen = !usageOpen"
          >
            用量 {{ compactTokens(totalTokens) }} tok
          </button>
          <time :title="stamp">{{ stamp.slice(-8) }}</time>
          <div v-if="usageOpen" class="dsh-glass-popover dsh-usage-popover" role="dialog" aria-label="回合用量">
            <div class="dsh-pop-header">
              <strong>本轮用量</strong>
              <span class="dsh-pop-badge is-normal">{{ resolvedModelName }}</span>
            </div>
            <div class="dsh-pop-kpi-grid">
              <div class="dsh-pop-kpi">
                <span>总计 Token</span>
                <strong>{{ formatCount(totalTokens) }}<small>tok</small></strong>
              </div>
              <div class="dsh-pop-kpi">
                <span>本轮耗时</span>
                <strong>
                  {{ message.costMs != null ? (message.costMs / 1000).toFixed(2) : '—' }}
                  <small v-if="message.costMs != null">s</small>
                </strong>
              </div>
            </div>
            <div class="dsh-usage-bar" aria-hidden="true">
              <span class="is-input" :style="{ width: `${inputRatioPercent}%` }" />
              <span class="is-output" :style="{ width: `${100 - inputRatioPercent}%` }" />
            </div>
            <div class="dsh-pop-section">
              <div class="dsh-pop-section-title">Token 明细</div>
              <dl class="dsh-pop-kv">
                <dt><i class="dsh-usage-dot is-input" />输入 Token</dt>
                <dd>{{ formatCount(message.promptTokens) }}</dd>
                <dt><i class="dsh-usage-dot is-cache" />缓存读取</dt>
                <dd :title="cacheUnreported ? '当前模型接口未返回缓存命中字段（如 prompt_tokens_details.cached_tokens）' : undefined">
                  <template v-if="cacheUnreported">模型未上报</template>
                  <template v-else>
                    {{ formatCount(message.cacheReadTokens) }}
                    <small v-if="message.promptTokens">{{ cacheHitPercent }}% 命中</small>
                  </template>
                </dd>
                <dt><i class="dsh-usage-dot is-output" />输出 Token</dt>
                <dd>{{ formatCount(message.completionTokens) }}</dd>
              </dl>
            </div>
            <div class="dsh-pop-section">
              <div class="dsh-pop-section-title">响应速度</div>
              <dl class="dsh-pop-kv">
                <dt>首字延迟 (TTFT)</dt>
                <dd>{{ message.ttftMs != null ? `${formatCount(message.ttftMs)} ms` : '—' }}</dd>
                <dt>总耗时</dt>
                <dd>{{ message.costMs != null ? `${(message.costMs / 1000).toFixed(2)}s` : '—' }}</dd>
              </dl>
            </div>
          </div>
        </div>
      </div>
    </template>
  </article>
</template>
