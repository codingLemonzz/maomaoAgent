<script setup lang="ts">
import { useIntervalFn, useMediaQuery, useNow, usePreferredDark, useStorage, useWindowSize } from '@vueuse/core';
import { ElMessage, ElMessageBox } from 'element-plus';
import { computed, defineAsyncComponent, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { onBeforeRouteLeave, useRouter } from 'vue-router';
import { createRandomId } from './browserCompat';
import type {
  Agent,
  ContextMetricsSnapshot,
  Id,
  Session,
  SessionFile,
  SessionQuery,
  SseEvent,
  SessionCapabilities,
  TodoItem,
  UserQuestionAnswer
} from '@/api/multiAgent/types';
import { listAvailableMain } from '@/api/multiAgent/agent';
import type { FeedbackRating, FeedbackRecord } from '@/api/multiAgent/feedbackConstants';
import * as memoryApi from '@/api/multiAgent/memory';
import * as api from '@/api/multiAgent/session';
import { useBrandStore } from '@/store/modules/branding';
import { usePermissionStore } from '@/store/modules/permission';
import { useUserStore } from '@/store/modules/user';
import { saveBlob } from '@/utils/save';
import type {
  WorkspaceMessage,
  WorkspaceTrace,
  TrajectoryRecord,
  SessionDraft,
  SessionRunState,
  QueuedTurn
} from './types';
import ComposerStatsDock from './components/ComposerStatsDock.vue';
import ConversationMessage from './components/ConversationMessage.vue';
import DshSelect from './components/DshSelect.vue';
import HarnessMark from './components/HarnessMark.vue';
import InputBar from './components/InputBar.vue';
import MemoryDrawer from './components/MemoryDrawer.vue';
import ProfileModal from './components/ProfileModal.vue';
import QuestionCard from './components/QuestionCard.vue';
import QueueDock from './components/QueueDock.vue';
import SessionSidePanel from './components/SessionSidePanel.vue';
import TrajectoryView from './components/TrajectoryView.vue';
import TurnNavigator from './components/TurnNavigator.vue';
import WorkspaceIcon from './components/WorkspaceIcon.vue';
import WorkspaceSidebar from './components/WorkspaceSidebar.vue';
import { exportSessionToPdf, exportSessionToWord } from './exportDoc';

const ShareSessionDialog = defineAsyncComponent(() => import('./components/ShareSessionDialog.vue'));
import { canAccessManagement, getAuthorizedModels } from './presentation';
import { applyWorkspaceSseEvent } from './sseEventHandler';
import { historyTrace, projectTrajectory } from './trajectory';
import { WorkspaceScrollFollow } from './scrollFollow';
import { usePopoverDismiss } from './usePopoverDismiss';
import './dsh-theme.css';

defineOptions({ name: 'MultiAgentWorkspace' });
const router = useRouter();
const brandStore = useBrandStore();
const userStore = useUserStore();
const permissionStore = usePermissionStore();
const allowed = computed(
  () => userStore.permissions.includes('*:*:*') || userStore.permissions.includes('multiAgent:session:use')
);
const canManage = computed(
  () => canAccessManagement(userStore.roles, userStore.permissions, permissionStore.topbarRouters)
);
const nickname = computed(() => userStore.nickname || '企业员工');
const theme = useStorage<'system' | 'light' | 'dark'>('dsh-workspace-theme', 'system');
const systemDark = usePreferredDark();
const dark = computed(() => theme.value === 'dark' || (theme.value === 'system' && systemDark.value));
const narrow = useMediaQuery('(max-width: 760px)');
const panelDrawer = useMediaQuery('(max-width: 1150px)');
const collapsed = ref(false);
const mobileSidebar = ref(false);
const panelOpen = ref(false);
const profileOpen = ref(false);
const shareOpen = ref(false);
const feedbackMap = reactive(new Map<string, FeedbackRecord>());
const memoryOpen = ref(false),
  memoryCount = ref<number>(),
  memoryRevision = ref(0);
const draftIncognito = ref(false);
let memoryCountVersion = 0;
async function refreshMemoryCount() {
  const version = ++memoryCountVersion;
  try {
    const { data } = await memoryApi.list();
    if (!disposed && version === memoryCountVersion) memoryCount.value = (data || []).length;
  } catch {
    // 不阻断会话；抽屉内提供明确错误和重试入口。
    if (version === memoryCountVersion) memoryCount.value = undefined;
  }
}
const panelTab = ref('files');
const panelFullscreen = ref(false);
const sidePanel = ref<InstanceType<typeof SessionSidePanel>>();
const workspaceRoot = ref<HTMLElement>(),
  sessionActionsAnchor = ref<HTMLElement>();
usePopoverDismiss(sessionActionsAnchor, () => {
  sessionActionsAnchor.value?.removeAttribute('open');
});
const sidebarWidth = useStorage('dsh-workspace-sidebar-width', 280);
const panelWidth = useStorage('dsh-workspace-panel-width', 520);
const { width: viewportWidth } = useWindowSize();
const dragging = ref<'left' | 'right'>();
const effectiveSidebarWidth = computed(() =>
  collapsed.value && !narrow.value ? 56 : Math.max(220, Math.min(400, Number(sidebarWidth.value) || 280))
);
const effectivePanelWidth = computed(() =>
  Math.min(
    Math.max(360, Math.min(720, Number(panelWidth.value) || 520)),
    Math.max(360, viewportWidth.value - effectiveSidebarWidth.value - 420)
  )
);
let resizeCleanup: (() => void) | undefined;
function beginResize(side: 'left' | 'right', event: PointerEvent) {
  if (event.button !== 0) return;
  event.preventDefault();
  resizeCleanup?.();
  dragging.value = side;
  const move = (pointer: PointerEvent) => {
    const bounds = workspaceRoot.value!.getBoundingClientRect();
    if (side === 'left') sidebarWidth.value = Math.max(220, Math.min(400, pointer.clientX - bounds.left));
    else panelWidth.value = Math.max(360, Math.min(720, bounds.right - pointer.clientX));
  };
  const finish = () => {
    dragging.value = undefined;
    resizeCleanup?.();
  };
  resizeCleanup = () => {
    window.removeEventListener('pointermove', move);
    window.removeEventListener('pointerup', finish);
    window.removeEventListener('pointercancel', finish);
    resizeCleanup = undefined;
  };
  window.addEventListener('pointermove', move);
  window.addEventListener('pointerup', finish);
  window.addEventListener('pointercancel', finish);
}
async function previewFile(file: SessionFile) {
  panelOpen.value = true;
  mobileSidebar.value = false;
  await nextTick();
  sidePanel.value?.openFile(file);
}
const activeView = ref<'chat' | 'trajectory'>('chat');
const selectedNodeId = ref<string>();
const activeTurnId = ref<string>();
const selectedGroup = ref('');
const localGroups = useStorage<string[]>(`dsh-workspace-groups:${userStore.userId || 'anonymous'}`, []);
const capabilities = ref<SessionCapabilities>();
const capabilitiesLoading = ref(true);
const authorizedModels = computed(() => getAuthorizedModels(capabilities.value));
const executionMode = ref<'WORKSPACE_WRITE' | 'READ_ONLY'>('WORKSPACE_WRITE');
const sessions = ref<Session[]>([]);
const sessionTotal = ref(0);
const sessionLoading = ref(false);
const sessionQuery = reactive<SessionQuery>({ pageNum: 1, pageSize: 20, title: '' });
const agents = ref<Agent[]>([]);
const selectedAgentId = ref<Id>();
const defaultMainAgentId = computed(() => agents.value.find(item => item.isDefault)?.id ?? agents.value[0]?.id);
const selectedModel = ref('');
const modelReady = computed(
  () => !capabilitiesLoading.value && authorizedModels.value.some(item => item.modelCode === selectedModel.value)
);
const current = ref<Session>();
const loadedMessages = ref<WorkspaceMessage[]>([]);
const loadedFiles = ref<SessionFile[]>([]);
const loadedTodos = ref<TodoItem[]>([]);
const loadedContext = ref<ContextMetricsSnapshot>();
const compacting = ref(false);
const answeringQuestion = ref(false);
const activeRuns = reactive(new Map<string, SessionRunState>());
const currentRun = computed(() => current.value && activeRuns.get(String(current.value.id)));
const visibleRun = computed(() => {
  const run = currentRun.value;
  return run && (run.streaming || run.uploading > 0) ? run : undefined;
});
const activeQuestion = computed(() => visibleRun.value?.pendingQuestion);
const activeLiveContext = computed(() => visibleRun.value?.liveContext ?? loadedContext.value);
const activeQueue = computed(() => currentRun.value?.queuedTurns || []);
const activeElapsedText = computed(() => {
  if (!streaming.value) return '';
  const runningMsg = messages.value.findLast(m => m.role.toUpperCase() === 'ASSISTANT' && m.status === 'RUNNING');
  const start =
    runningMsg?.startedAtMs ??
    (runningMsg?.createTime ? Date.parse(runningMsg.createTime.replace(' ', 'T')) : undefined);
  if (!start || !Number.isFinite(start)) return '';
  const totalSec = Math.max(0, Math.floor((runningClock.value.getTime() - start) / 1000));
  const mins = Math.floor(totalSec / 60);
  const secs = totalSec % 60;
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
});
const messages = computed({
  get: () => visibleRun.value?.messages || loadedMessages.value,
  set: value => {
    loadedMessages.value = value;
  }
});
const files = computed({
  get: () => visibleRun.value?.files || loadedFiles.value,
  set: value => {
    loadedFiles.value = value;
  }
});
const drafts = new Map<string, SessionDraft>();
const draft = ref<SessionDraft>({ prompt: '', files: [], localFiles: [], creating: false });
const prompt = computed({
  get: () => draft.value.prompt,
  set: value => {
    draft.value.prompt = value;
  }
});
const pendingFiles = computed({
  get: () => draft.value.files,
  set: value => {
    draft.value.files = value;
  }
});
const draftFiles = computed(() => draft.value.localFiles);
const attachments = computed(() => [...pendingFiles.value, ...draftFiles.value]);
const chatLoading = ref(false);
const streaming = computed(() => visibleRun.value?.streaming || false);
const stopping = computed(() => currentRun.value?.stopping || false);
const uploading = computed(() => visibleRun.value?.uploading || 0);
const creating = computed(() => draft.value.creating);
const runningIds = computed(
  () =>
    new Set([
      ...[...activeRuns].filter(([, run]) => run.streaming || run.uploading > 0 || run.stopping).map(([id]) => id),
      ...sessions.value.filter(s => s.sandboxStatus === 'RUNNING').map(s => String(s.id))
    ])
);
const activeSessionKey = computed(() => `dsh-workspace-active-session:${userStore.userId || 'anonymous'}`);
function rememberActiveSession(id?: Id) {
  try {
    if (id != null) sessionStorage.setItem(activeSessionKey.value, String(id));
    else sessionStorage.removeItem(activeSessionKey.value);
  } catch {
    /* 忽略受限环境下的存储错误 */
  }
}
function readRememberedSession(): string | null {
  try {
    return sessionStorage.getItem(activeSessionKey.value);
  } catch {
    return null;
  }
}
const unreadIds = computed(() => new Set([...activeRuns].filter(([, run]) => run.unreadCompleted).map(([id]) => id)));
const chatBody = ref<HTMLElement>();
const scrollFollow = new WorkspaceScrollFollow();
const followOutput = ref(true);
let scrollFrame: number | undefined;
const viewError = ref('');
const errorText = computed({
  get: () => currentRun.value?.errorText || viewError.value,
  set: value => {
    viewError.value = value;
    if (currentRun.value) currentRun.value.errorText = value;
  }
});
const stage = computed(() => visibleRun.value?.stage || '正在思考…');
const locked = computed(
  () => streaming.value || stopping.value || uploading.value > 0 || chatLoading.value || creating.value
);
const hero = computed(() => !messages.value.length && !chatLoading.value);
const currentAgent = computed(() =>
  agents.value.find(agent => String(agent.id) === String(current.value?.mainAgentId ?? selectedAgentId.value))
);
watch([() => currentAgent.value?.id, authorizedModels], ([id, models], [previousId]) => {
  if (id === previousId && models.some(item => item.modelCode === selectedModel.value)) return;
  selectedModel.value =
    models.find(item => item.modelCode === currentAgent.value?.modelName)?.modelCode ||
    models.find(item => item.isDefault === '1')?.modelCode ||
    models[0]?.modelCode ||
    '';
});
const agentOptions = computed(() =>
  agents.value.map(agent => ({
    value: agent.id,
    label: agent.isDefault ? `${agent.agentName}（默认）` : agent.agentName,
    icon: 'agent'
  }))
);
const plans = computed(() => messages.value.flatMap(message => message.traces.filter(trace => trace.kind === 'PLAN')));
const messageFiles = computed(() => {
  const map = new Map<string, SessionFile[]>();
  const lastAssistant = messages.value.toReversed().find(message => message.role.toUpperCase() === 'ASSISTANT');
  for (const file of files.value.filter(file => file.direction === 'OUTPUT')) {
    const id = String(file.messageId ?? lastAssistant?.id ?? '');
    map.set(id, [...(map.get(id) || []), file]);
  }
  return map;
});
const groupNames = computed(() => [
  ...new Set(
    [...localGroups.value, ...sessions.value.map(session => session.groupName || ''), selectedGroup.value].filter(
      Boolean
    )
  )
]);
const groupOptions = computed(() => [
  { value: '', label: '未分组', icon: 'folder' },
  ...groupNames.value.map(name => ({ value: name, label: name, icon: 'folder' })),
  { value: '__new__', label: '新建工作区', icon: 'folder-plus', separatorBefore: true }
]);
const taskMenuOpen = ref(false),
  taskAnchor = ref<HTMLElement>();
usePopoverDismiss(taskAnchor, () => {
  taskMenuOpen.value = false;
});
const runningClock = useNow({ scheduler: callback => useIntervalFn(callback, 1000) });
const trajectory = computed(() =>
  projectTrajectory(messages.value, streaming.value ? runningClock.value.getTime() : undefined)
);
const executionTasks = computed(() =>
  trajectory.value.filter(record => record.kind === 'tool' && record.meta?.spanType !== 'FILE')
);
const userTurns = computed(() => messages.value.filter(message => message.role.toUpperCase() === 'USER'));
const quickTasks = ['分析上传的数据文件', '拆解研发需求并协同子 Agent', '运行 Python 生成统计报告'];
let sessionVersion = 0;
let listVersion = 0;
let disposed = false;
let searchTimer: ReturnType<typeof setTimeout> | undefined;
watch(narrow, () => {
  mobileSidebar.value = false;
});

async function getSessions(append = false) {
  const version = ++listVersion;
  if (!append) sessionQuery.pageNum = 1;
  sessionLoading.value = true;
  try {
    const { data } = await api.list({ ...sessionQuery });
    if (version !== listVersion || disposed) return;
    const items = data?.rows || [];
    sessions.value = append
      ? [
          ...sessions.value,
          ...items.filter(item => !sessions.value.some(existing => String(existing.id) === String(item.id)))
        ]
      : items;
    sessionTotal.value = data?.total || 0;
  } catch {
    if (version === listVersion) {
      if (append) sessionQuery.pageNum--;
      errorText.value = '会话列表加载失败，请稍后重试';
    }
  } finally {
    if (version === listVersion) sessionLoading.value = false;
  }
}
function searchSessions(value: string) {
  sessionQuery.title = value;
  clearTimeout(searchTimer);
  cancelPendingScroll();
  searchTimer = setTimeout(() => {
    void getSessions();
  }, 300);
}
function cancelPendingScroll() {
  if (scrollFrame != null) {
    cancelAnimationFrame(scrollFrame);
    scrollFrame = undefined;
  }
}
function detachFollow() {
  cancelPendingScroll();
  followOutput.value = scrollFollow.detach(chatBody.value);
}
function engageFollow(smooth = false) {
  followOutput.value = scrollFollow.engage(chatBody.value);
  void scrollBottom(smooth);
}
function onChatWheel(event: WheelEvent) {
  if (event.deltaY < 0) detachFollow();
}
function onChatTouchStart(event: TouchEvent) {
  scrollFollow.onTouchStart(event.touches[0]?.clientY);
}
function onChatTouchMove(event: TouchEvent) {
  const prev = followOutput.value;
  followOutput.value = scrollFollow.onTouchMove(event.touches[0]?.clientY, chatBody.value);
  if (prev && !followOutput.value) cancelPendingScroll();
}
function onChatTouchEnd() {
  scrollFollow.onTouchEnd();
}
function onChatPointerDown() {
  scrollFollow.onPointerDown(chatBody.value);
}
function onChatKeydown(event: KeyboardEvent) {
  const target = event.target as HTMLElement | null;
  if (target && ['INPUT', 'TEXTAREA'].includes(target.tagName)) return;
  const prev = followOutput.value;
  followOutput.value = scrollFollow.onKeydown(event.key, chatBody.value);
  if (prev && !followOutput.value) cancelPendingScroll();
}
async function scrollBottom(smooth = false) {
  if (!followOutput.value) return;
  if (smooth) {
    cancelPendingScroll();
    await nextTick();
    if (followOutput.value && chatBody.value) scrollFollow.scrollToBottom(chatBody.value, true);
    return;
  }
  if (scrollFrame != null) return;
  await nextTick();
  if (!followOutput.value || !chatBody.value) return;
  if (typeof requestAnimationFrame === 'function') {
    scrollFrame = requestAnimationFrame(() => {
      scrollFrame = undefined;
      if (followOutput.value && chatBody.value) scrollFollow.scrollToBottom(chatBody.value, false);
    });
  } else {
    scrollFollow.scrollToBottom(chatBody.value, false);
  }
}
function trackScroll() {
  const body = chatBody.value;
  if (body) {
    followOutput.value = scrollFollow.onScroll(body);
    if (!followOutput.value) cancelPendingScroll();
    const top = body.getBoundingClientRect().top;
    const visibleTurn = userTurns.value
      .toReversed()
      .find(
        turn =>
          [...body.querySelectorAll<HTMLElement>('[data-message-id]')]
            .find(element => element.dataset.messageId === String(turn.id))
            ?.getBoundingClientRect().top <=
          top + 80
      );
    activeTurnId.value = String(visibleTurn?.id || userTurns.value[0]?.id || '');
  }
}
function locateTurn(id: string) {
  detachFollow();
  activeTurnId.value = id;
  [...(chatBody.value?.querySelectorAll<HTMLElement>('[data-message-id]') || [])]
    .find(element => element.dataset.messageId === id)
    ?.scrollIntoView?.({ behavior: 'smooth', block: 'start' });
}
function inspectRecord(record: TrajectoryRecord) {
  selectedNodeId.value = record.id;
  activeView.value = 'trajectory';
}
function inspectMessage(message: WorkspaceMessage, trace?: WorkspaceTrace) {
  const record = trajectory.value.find(
    item => item.messageId === String(message.id) && (trace ? item.traceKey === trace.key : item.kind === 'model')
  );
  if (record) inspectRecord(record);
}
async function createGroup() {
  try {
    const result = await ElMessageBox.prompt('工作区分组名称', '新建工作区', {
      appendTo: document.querySelector('.dsh-workspace-root') as HTMLElement,
      customClass: 'dsh-session-modal',
      inputValidator: (value: string) => Boolean(value?.trim() && value.trim().length <= 64) || '名称须为 1–64 个字符'
    });
    const name = result.value.trim();
    if (name === '未分组') {
      errorText.value = '请使用其他分组名称';
      return;
    }
    if (!localGroups.value.includes(name)) localGroups.value.push(name);
    selectedGroup.value = name;
    if (current.value && !messages.value.length) await moveSession(current.value, name);
  } catch (error) {
    if (error !== 'cancel' && error !== 'close') errorText.value = '创建工作区失败';
  }
}
async function moveSession(session: Session, groupName: string) {
  if (runningIds.value.has(String(session.id))) return;
  try {
    await api.update({ id: session.id, groupName });
    session.groupName = groupName;
    if (String(current.value?.id) === String(session.id)) {
      current.value!.groupName = groupName;
      selectedGroup.value = groupName;
    }
    await getSessions();
  } catch {
    errorText.value = '移动工作区失败，请重试';
  }
}
async function pinSession(session: Session) {
  try {
    const pinned = session.pinned === '1' ? '0' : '1';
    await api.update({ id: session.id, pinned });
    session.pinned = pinned;
    await getSessions();
  } catch {
    errorText.value = '置顶设置失败，请重试';
  }
}
function chooseGroup(value: string) {
  if (value === '__new__') {
    void createGroup();
    return;
  }
  selectedGroup.value = value;
  if (current.value) void moveSession(current.value, value);
}
function exportMarkdown() {
  const text =
    `# ${current.value?.title || '会话'}\n\n` +
    messages.value
      .map(message => `## ${message.role.toUpperCase() === 'USER' ? '用户' : '助手'}\n\n${message.content || ''}\n`)
      .join('\n');
  saveBlob(
    new Blob([text], { type: 'text/markdown;charset=utf-8' }),
    `${(current.value?.title || '会话').replace(/[\\/:*?"<>|]/g, '_')}.md`
  );
}
function exportWord() {
  exportSessionToWord({
    title: current.value?.title || `${brandStore.siteName}报告`,
    brandName: brandStore.siteName,
    agentName: currentAgent.value?.agentName,
    ownerName: nickname.value,
    messages: messages.value
  });
}
function exportPdf() {
  const ok = exportSessionToPdf({
    title: current.value?.title || `${brandStore.siteName}报告`,
    brandName: brandStore.siteName,
    agentName: currentAgent.value?.agentName,
    ownerName: nickname.value,
    messages: messages.value
  });
  if (!ok) ElMessage.warning('浏览器拦截了打印窗口，请允许弹窗后重试');
}
async function loadSessionFeedback(sessionId: Id, expectedVersion: number) {
  try {
    const { listSessionFeedback } = await import('@/api/multiAgent/feedback');
    const { data } = await listSessionFeedback(sessionId);
    if (expectedVersion !== sessionVersion || disposed) return;
    feedbackMap.clear();
    for (const item of data || []) {
      feedbackMap.set(String(item.messageId), item);
    }
  } catch {
    /* 反馈加载失败不影响主对话 */
  }
}
async function submitMessageFeedback(payload: {
  messageId: Id;
  rating: FeedbackRating;
  reasonTags?: string[];
  comment?: string;
}) {
  try {
    const { submitFeedback } = await import('@/api/multiAgent/feedback');
    const { data } = await submitFeedback(payload);
    const key = String(payload.messageId);
    if (payload.rating === 'NONE' || !data) {
      feedbackMap.delete(key);
    } else {
      feedbackMap.set(key, data);
      ElMessage.success(payload.rating === 'UP' ? '感谢认可！' : '感谢反馈，已记录用于持续优化');
    }
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '评价提交失败，请重试');
  }
}
async function selectSession(session: Session) {
  const version = ++sessionVersion;
  current.value = session;
  rememberActiveSession(session.id);
  selectedGroup.value = session.groupName || '';
  activeView.value = 'chat';
  selectedNodeId.value = undefined;
  selectedAgentId.value = session.mainAgentId;
  messages.value = [];
  files.value = [];
  feedbackMap.clear();
  loadedTodos.value = [];
  loadedContext.value = undefined;
  let selectedDraft = drafts.get(String(session.id));
  if (!selectedDraft) {
    selectedDraft = reactive({ prompt: '', files: [], localFiles: [], creating: false });
    drafts.set(String(session.id), selectedDraft);
  }
  draft.value = selectedDraft;
  viewError.value = '';
  followOutput.value = scrollFollow.engage(chatBody.value);
  mobileSidebar.value = false;
  panelOpen.value = false;
  panelFullscreen.value = false;
  const run = activeRuns.get(String(session.id));
  if (run) {
    run.unreadCompleted = false;
    viewError.value = run.errorText;
    messages.value = run.messages;
    files.value = run.files;
    loadedTodos.value = [...run.todos];
    loadedContext.value = run.liveContext;
    chatLoading.value = false;
    if (!run.streaming && !run.uploading && !run.stopping) activeRuns.delete(String(session.id));
    await scrollBottom();
    return;
  }
  chatLoading.value = true;
  try {
    const [history, traces, attachments] = await Promise.all([
      api.listMessages(session.id),
      api.listTraces(session.id),
      api.listFiles(session.id)
    ]);
    if (version !== sessionVersion || disposed) return;
    files.value = attachments.data || [];
    panelTab.value = 'files';
    messages.value = (history.data || []).map(message => ({
      ...message,
      attachments: files.value.filter(
        file => file.direction === 'INPUT' && file.messageId != null && String(file.messageId) === String(message.id)
      ),
      traces: (traces.data || [])
        .filter(
          trace =>
            String(trace.messageId) === String(message.id) ||
            (!trace.messageId &&
              trace.traceId &&
              trace.traceId === message.traceId &&
              message.role.toUpperCase() === 'ASSISTANT')
        )
        .map(historyTrace)
    }));
    const latestTodoTrace = messages.value
      .flatMap(msg => msg.traces)
      .findLast(trace => trace.kind === 'TODO' && Array.isArray(trace.meta?.todos));
    loadedTodos.value = Array.isArray(latestTodoTrace?.meta?.todos)
      ? (latestTodoTrace!.meta!.todos as TodoItem[])
      : [];
    await scrollBottom();
    void loadSessionFeedback(session.id, version);
    const lastAssistant = messages.value.findLast(m => m.role.toUpperCase() === 'ASSISTANT');
    if (
      (session.sandboxStatus === 'RUNNING' || lastAssistant?.status === 'RUNNING') &&
      typeof api.subscribeStream === 'function'
    ) {
      void attachRunningSession(session, lastAssistant);
    }
  } catch (error) {
    if (version === sessionVersion)
      errorText.value = error instanceof Error ? error.message : '加载会话失败，请重新选择会话';
  } finally {
    if (version === sessionVersion) {
      chatLoading.value = false;
      await scrollBottom();
      trackScroll();
    }
  }
}
function newSession(agentId?: Id) {
  ++sessionVersion;
  chatLoading.value = false;
  activeView.value = 'chat';
  selectedNodeId.value = undefined;
  panelTab.value = 'files';
  current.value = undefined;
  draftIncognito.value = false;
  rememberActiveSession(undefined);
  messages.value = [];
  files.value = [];
  feedbackMap.clear();
  loadedTodos.value = [];
  loadedContext.value = undefined;
  draft.value = { prompt: '', files: [], localFiles: [], creating: false };
  errorText.value = '';
  shareOpen.value = false;
  panelOpen.value = false;
  panelFullscreen.value = false;
  mobileSidebar.value = false;
  selectedAgentId.value = agentId ?? defaultMainAgentId.value;
}
function changeAgent(id: Id) {
  if (locked.value || String(id) === String(selectedAgentId.value)) return;
  const draft = prompt.value;
  const incognito = current.value?.incognito === '1' || (!current.value && draftIncognito.value);
  const hadAttachments = attachments.value.length > 0;
  newSession(id);
  draftIncognito.value = incognito;
  prompt.value = draft;
  if (hadAttachments) errorText.value = '已切换主脑，原附件保留在原会话；请为新会话重新选择附件';
}
async function ensureSession(): Promise<Session> {
  if (current.value) return current.value;
  if (selectedAgentId.value == null) throw new Error('暂无可用主脑，请联系管理员授权');
  const version = sessionVersion;
  const sendingDraft = draft.value;
  sendingDraft.creating = true;
  try {
    const { data } = await api.add({
      mainAgentId: selectedAgentId.value,
      title: prompt.value.trim().slice(0, 36) || '新会话',
      groupName: selectedGroup.value,
      pinned: '0',
      incognito: draftIncognito.value ? '1' : '0'
    });
    if (!data) throw new Error('服务端未返回会话信息');
    drafts.set(String(data.id), sendingDraft);
    if (!disposed) {
      if (version === sessionVersion) {
        current.value = data;
        rememberActiveSession(data.id);
      }
      sessionQuery.title = '';
      void getSessions();
    }
    return data;
  } finally {
    sendingDraft.creating = false;
  }
}
async function renameSession(session: Session) {
  if (runningIds.value.has(String(session.id))) return;
  try {
    const result = await ElMessageBox.prompt('请输入会话名称', '重命名会话', {
      appendTo: document.querySelector('.dsh-workspace-root') as HTMLElement,
      customClass: 'dsh-session-modal',
      inputValue: session.title || '',
      inputValidator: (value: string) =>
        Boolean(value?.trim() && value.length <= 255) || '名称不能为空且不能超过 255 个字符'
    });
    if (runningIds.value.has(String(session.id))) return;
    await api.update({ id: session.id, title: result.value.trim() });
    if (String(current.value?.id) === String(session.id)) current.value!.title = result.value.trim();
    await getSessions();
  } catch (error) {
    if (error !== 'cancel' && error !== 'close') errorText.value = '重命名未成功，请重试';
  }
}
async function deleteSession(session: Session) {
  if (runningIds.value.has(String(session.id))) return;
  try {
    await ElMessageBox.confirm(`确认删除会话「${session.title || '未命名会话'}」及其记录？`, '删除会话', {
      appendTo: document.querySelector('.dsh-workspace-root') as HTMLElement,
      customClass: 'dsh-session-modal',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
      type: 'warning'
    });
    if (runningIds.value.has(String(session.id))) return;
    await api.remove(session.id);
    activeRuns.delete(String(session.id));
    drafts.delete(String(session.id));
    if (String(current.value?.id) === String(session.id)) newSession();
    await getSessions();
  } catch (error) {
    if (error !== 'cancel' && error !== 'close') errorText.value = '删除未成功，请重试';
  }
}
function attachFile(file: SessionFile) {
  if (locked.value || pendingFiles.value.some(item => String(item.id) === String(file.id))) return;
  if (attachments.value.length >= 100 || attachments.value.some(item => item.fileName === file.fileName)) {
    errorText.value = '本轮附件最多 100 个且不能同名';
    return;
  }
  pendingFiles.value.push(file);
}
function uploadFiles(selected: File[]) {
  if (locked.value || !selected.length) return;
  if (attachments.value.length + selected.length > 100) {
    errorText.value = '每轮最多选择 100 个附件';
    return;
  }
  const names = new Set(attachments.value.map(file => file.fileName));
  for (const file of selected) {
    if (!file.size || file.size > 100 * 1024 * 1024) {
      errorText.value = `${file.name}：单个附件须非空且不超过 100 MB`;
      return;
    }
    if (names.has(file.name)) {
      errorText.value = `${file.name}：本轮附件不能同名`;
      return;
    }
    names.add(file.name);
  }
  draftFiles.value.push(
    ...selected.map(file => ({
      localId: createRandomId(),
      file,
      fileName: file.name,
      fileSize: file.size,
      status: 'pending' as const
    }))
  );
}
async function send() {
  if (!allowed.value || locked.value || !modelReady.value || !prompt.value.trim()) return;
  const sendingDraft = draft.value;
  const content = prompt.value.trim();
  const modelName = selectedModel.value;
  const mode = executionMode.value;
  const runMessages = messages.value;
  const runFiles = files.value;
  let session: Session;
  try {
    session = await ensureSession();
  } catch (error) {
    if (draft.value === sendingDraft) errorText.value = error instanceof Error ? error.message : '创建会话失败';
    return;
  }
  if (disposed) return;
  const sessionId = session.id,
    sid = String(sessionId),
    turn = `local-${createRandomId()}`;
  const run = reactive<SessionRunState>({
    sessionId,
    messages: runMessages,
    files: runFiles,
    streaming: false,
    stopping: false,
    uploading: sendingDraft.localFiles.length,
    stage: '正在上传附件…',
    errorText: '',
    controller: new AbortController(),
    todos: [...loadedTodos.value],
    liveContext: loadedContext.value,
    queuedTurns: []
  });
  activeRuns.set(sid, run);
  const activeController = run.controller!;
  let assistant: WorkspaceMessage | undefined;
  let selected = [...sendingDraft.files];
  try {
    for (const file of sendingDraft.localFiles) {
      file.status = 'uploading';
      file.progress = 0;
      file.loadedBytes = 0;
      file.saving = false;
      file.error = undefined;
    }
    for (const file of sendingDraft.localFiles) {
      if (activeController.signal.aborted || disposed) return;
      try {
        const { data } = await api.uploadFile(sessionId, file.file, {
          signal: activeController.signal,
          onProgress: ({ loaded, total, percent }) => {
            if (activeController.signal.aborted || disposed) return;
            file.loadedBytes = loaded;
            file.progress = percent;
            file.saving = total > 0 && loaded >= total;
            run.stage = file.saving ? '正在写入存储…' : `正在上传附件（${percent}%）…`;
          }
        });
        if (!data) throw new Error('上传接口未返回文件信息');
        run.files.push(data);
        sendingDraft.files.push(data);
        sendingDraft.localFiles = sendingDraft.localFiles.filter(item => item.localId !== file.localId);
        run.uploading--;
      } catch (error) {
        if (activeController.signal.aborted || disposed) {
          for (const item of sendingDraft.localFiles) {
            if (item.status === 'uploading') {
              item.status = 'pending';
              item.progress = undefined;
              item.loadedBytes = undefined;
              item.saving = false;
            }
          }
          if (!disposed) ElMessage?.info?.('已取消上传，已保留当前输入内容和待发送附件');
          return;
        }
        file.status = 'error';
        file.saving = false;
        file.error = error instanceof Error ? error.message : '上传失败';
        for (const item of sendingDraft.localFiles) {
          if (item.localId !== file.localId && item.status === 'uploading') {
            item.status = 'pending';
            item.progress = undefined;
            item.loadedBytes = undefined;
            item.saving = false;
          }
        }
        run.errorText = `${file.fileName}：${file.error}`;
        return;
      }
    }
    if (activeController.signal.aborted || disposed) return;
    selected = [...sendingDraft.files];
    run.streaming = true;
    run.stage = '正在思考…';
    run.messages.push({
      id: `${turn}-user`,
      sessionId,
      role: 'USER',
      content,
      attachments: selected,
      startedAtMs: Date.now(),
      traces: []
    });
    run.messages.push({
      id: `${turn}-assistant`,
      sessionId,
      role: 'ASSISTANT',
      content: '',
      thinking: '',
      startedAtMs: Date.now(),
      status: 'RUNNING',
      traces: []
    });
    const reply = run.messages[run.messages.length - 1];
    assistant = reply;
    const userMessage = run.messages[run.messages.length - 2];
    sendingDraft.prompt = '';
    sendingDraft.files = [];
    if (String(current.value?.id) === sid) {
      viewError.value = '';
      followOutput.value = scrollFollow.engage(chatBody.value);
      await scrollBottom();
    }
    await api.chatStream(
      {
        sessionId,
        prompt: content,
        fileIds: selected.map(file => file.id),
        executionMode: mode,
        modelName
      },
      (event: SseEvent) => {
        if (disposed) return;
        applyWorkspaceSseEvent(event, {
          sessionId,
          run,
          reply,
          userMessage,
          isCurrentSession: () => String(current.value?.id) === sid,
          isNarrow: () => narrow.value,
          onOpenPanel: () => {
            panelOpen.value = true;
          },
          onMemoryUpdated: () => {
            memoryRevision.value++;
            void refreshMemoryCount();
          },
          onScrollBottom: () => {
            void scrollBottom();
          }
        });
      },
      activeController.signal
    );
  } catch (error) {
    if (assistant) {
      assistant.status = activeController.signal.aborted ? 'CANCELLED' : 'FAILED';
      assistant.errorMsg = activeController.signal.aborted
        ? '已收到的内容和产物保留在当前会话'
        : error instanceof Error
          ? error.message
          : '对话连接失败';
      if (!activeController.signal.aborted) {
        sendingDraft.prompt = content;
        sendingDraft.files = selected;
      }
      assistant.traces.forEach(trace => {
        if (trace.status === 'RUNNING') trace.status = assistant!.status;
      });
    } else {
      run.errorText = error instanceof Error ? error.message : '上传失败';
    }
  } finally {
    for (const file of sendingDraft.localFiles) {
      if (file.status === 'uploading') file.status = 'pending';
    }
    try {
      if (!disposed) {
        try {
          const [fileResp, msgResp] = await Promise.all([api.listFiles(sessionId), api.listMessages(sessionId)]);
          if (!disposed && fileResp.data) run.files = fileResp.data;
          if (!disposed && msgResp.data?.length) {
            const persisted = msgResp.data;
            const lastPersistedUser = persisted.findLast(m => m.role.toUpperCase() === 'USER');
            const lastPersistedAssistant = persisted.findLast(m => m.role.toUpperCase() === 'ASSISTANT');
            const localUser = run.messages.findLast(m => m.role.toUpperCase() === 'USER' && String(m.id).startsWith('local-'));
            if (localUser && lastPersistedUser) localUser.id = lastPersistedUser.id;
            if (assistant && lastPersistedAssistant && String(assistant.id).startsWith('local-')) {
              assistant.id = lastPersistedAssistant.id;
            }
          }
        } catch {
          /* 保留已显示的产物 */
        }
        await getSessions();
      }
    } finally {
      const nextQueued =
        !disposed &&
        !activeController.signal.aborted &&
        assistant?.status === 'DONE' &&
        run.queuedTurns.length > 0
          ? run.queuedTurns.shift()
          : undefined;
      const remainingQueue = [...run.queuedTurns];
      run.pendingQuestion = undefined;
      run.streaming = false;
      run.uploading = 0;
      run.controller = undefined;
      if (!disposed && String(current.value?.id) === sid) {
        messages.value = run.messages;
        files.value = run.files;
        loadedTodos.value = [...run.todos];
        loadedContext.value = run.liveContext;
        viewError.value = run.errorText;
        if (!run.stopping) activeRuns.delete(sid);
      } else if (!disposed) {
        run.unreadCompleted = true;
      }
      if (nextQueued && !disposed && String(current.value?.id) === sid) {
        const previousDraft = sendingDraft.prompt;
        sendingDraft.prompt = nextQueued.prompt;
        void nextTick().then(async () => {
          await send();
          const newRun = activeRuns.get(sid);
          if (newRun && remainingQueue.length) newRun.queuedTurns.push(...remainingQueue);
          if (previousDraft && !sendingDraft.prompt) sendingDraft.prompt = previousDraft;
        });
      }
    }
  }
}
async function submitQuestionAnswer(payload: { questionId: string; answers: UserQuestionAnswer[]; skipped?: boolean }) {
  const run = visibleRun.value;
  if (!run || answeringQuestion.value) return;
  answeringQuestion.value = true;
  try {
    await api.answerQuestion({
      sessionId: run.sessionId,
      questionId: payload.questionId,
      answers: payload.answers,
      skipped: payload.skipped
    });
    run.pendingQuestion = undefined;
    run.stage = payload.skipped ? '已跳过确认，按默认方案继续…' : '已收到回复，继续执行…';
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '提交回复失败');
  } finally {
    answeringQuestion.value = false;
  }
}
function enqueuePrompt() {
  const run = visibleRun.value;
  const text = prompt.value.trim();
  if (!run || !text) return;
  if (run.queuedTurns.length >= 10) {
    ElMessage.warning('待发送队列最多保留 10 条消息');
    return;
  }
  run.queuedTurns.push({ id: createRandomId(), prompt: text, createdAt: Date.now() });
  prompt.value = '';
}
async function steerPrompt(overrideText?: string) {
  const run = visibleRun.value;
  const text = (overrideText ?? prompt.value).trim();
  if (!run || !text) return;
  try {
    await api.steer(run.sessionId, text);
    if (overrideText == null) prompt.value = '';
    ElMessage.success('已向当前运行注入补充指令');
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '插话指令发送失败');
  }
}
function promoteQueuedToSteer(item: QueuedTurn) {
  const run = currentRun.value;
  if (!run) return;
  run.queuedTurns = run.queuedTurns.filter(q => q.id !== item.id);
  void steerPrompt(item.prompt);
}
function editQueuedItem(item: QueuedTurn) {
  const run = currentRun.value;
  if (!run) return;
  run.queuedTurns = run.queuedTurns.filter(q => q.id !== item.id);
  prompt.value = item.prompt;
}
function removeQueuedItem(id: string) {
  const run = currentRun.value;
  if (!run) return;
  run.queuedTurns = run.queuedTurns.filter(q => q.id !== id);
}
async function compactCurrentSession() {
  if (!current.value || locked.value || compacting.value) return;
  compacting.value = true;
  try {
    const { data } = await api.compactSession(current.value.id, selectedModel.value || undefined);
    if (data?.compacted) {
      ElMessage.success(
        `上下文已压缩：约 ${data.originalTokens} → ${data.compactedTokens} tokens（压缩 ${data.compactedMessages} 条历史消息）`
      );
      if (loadedContext.value) {
        const nextUsed = Math.max(
          0,
          loadedContext.value.usedTokens - Math.max(0, data.originalTokens - data.compactedTokens)
        );
        loadedContext.value = {
          ...loadedContext.value,
          usedTokens: nextUsed,
          messageTokens: Math.max(0, nextUsed - loadedContext.value.systemTokens - loadedContext.value.toolsTokens),
          percent: Math.min(100, Math.round((nextUsed / Math.max(1, loadedContext.value.contextWindow)) * 100))
        };
      }
    } else {
      ElMessage.info(data?.reason || '当前会话历史较短，暂无需压缩');
    }
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '上下文压缩失败');
  } finally {
    compacting.value = false;
  }
}
async function forkFromMessage(message: WorkspaceMessage) {
  if (!current.value || locked.value) return;
  try {
    const { data } = await api.forkSession(current.value.id, { upToMessageId: message.id });
    if (!data) throw new Error('分支创建失败');
    await getSessions();
    await selectSession(data);
    ElMessage.success(`已创建分支会话「${data.title || '新分支'}」`);
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '分支会话失败');
  }
}
async function editAndResend(message: WorkspaceMessage) {
  if (!current.value || locked.value) return;
  try {
    await ElMessageBox.confirm('编辑并重发将移除本条消息及之后的对话轮次，是否继续？', '编辑并重发', {
      appendTo: document.querySelector('.dsh-workspace-root') as HTMLElement,
      customClass: 'dsh-session-modal',
      confirmButtonText: '继续编辑',
      cancelButtonText: '取消',
      type: 'warning'
    });
    const text = message.content || '';
    await api.truncateSession(current.value.id, message.id);
    await selectSession(current.value);
    prompt.value = text;
  } catch (error) {
    if (error !== 'cancel' && error !== 'close') {
      ElMessage.error(error instanceof Error ? error.message : '回退历史失败');
    }
  }
}
async function regenerateAssistant(message: WorkspaceMessage) {
  if (!current.value || locked.value) return;
  const idx = messages.value.findIndex(item => String(item.id) === String(message.id));
  const prevUser = idx > 0 ? messages.value.slice(0, idx).findLast(item => item.role.toUpperCase() === 'USER') : undefined;
  if (!prevUser || !/^\d+$/.test(String(prevUser.id))) {
    ElMessage.warning('未找到对应的用户提问，请刷新会话后重试');
    return;
  }
  const text = prevUser.content || '';
  if (!text.trim()) return;
  try {
    await api.truncateSession(current.value.id, prevUser.id);
    await selectSession(current.value);
    prompt.value = text;
    await nextTick();
    void send();
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '重新生成失败');
  }
}
async function attachRunningSession(session: Session, existingReply?: WorkspaceMessage) {
  const sessionId = session.id;
  const sid = String(sessionId);
  if (activeRuns.has(sid) || disposed) return;
  const runMessages = messages.value;
  const runFiles = files.value;
  let reply = existingReply;
  if (!reply || reply.status !== 'RUNNING') {
    reply = {
      id: `reconnect-${createRandomId()}-assistant`,
      sessionId,
      role: 'ASSISTANT',
      content: '',
      thinking: '',
      startedAtMs: Date.now(),
      status: 'RUNNING',
      traces: []
    };
    runMessages.push(reply);
  } else {
    // 重连重放会重新投递完整缓冲，先重置临时流式正文与轨迹避免重复拼接。
    if (!reply.startedAtMs && reply.createTime) {
      const parsed = Date.parse(reply.createTime.replace(' ', 'T'));
      if (Number.isFinite(parsed)) reply.startedAtMs = parsed;
    }
    reply.content = '';
    reply.thinking = '';
    reply.traces = [];
  }
  const userMessage = runMessages.findLast(m => m.role.toUpperCase() === 'USER');
  const run = reactive<SessionRunState>({
    sessionId,
    messages: runMessages,
    files: runFiles,
    streaming: true,
    stopping: false,
    uploading: 0,
    stage: '正在续接后台任务…',
    errorText: '',
    controller: new AbortController(),
    todos: [...loadedTodos.value],
    liveContext: loadedContext.value,
    queuedTurns: []
  });
  activeRuns.set(sid, run);
  const activeController = run.controller!;
  let sawIdle = false;
  try {
    await api.subscribeStream(
      sessionId,
      (event: SseEvent) => {
        if (disposed) return;
        applyWorkspaceSseEvent(event, {
          sessionId,
          run,
          reply: reply!,
          userMessage,
          isCurrentSession: () => String(current.value?.id) === sid,
          isNarrow: () => narrow.value,
          onOpenPanel: () => {
            panelOpen.value = true;
          },
          onMemoryUpdated: () => {
            memoryRevision.value++;
            void refreshMemoryCount();
          },
          onScrollBottom: () => {
            void scrollBottom();
          },
          onIdle: () => {
            sawIdle = true;
          }
        });
      },
      activeController.signal
    );
  } catch {
    /* 仅前端重连中断时不标记服务端失败，重新加载历史即可 */
  } finally {
    run.pendingQuestion = undefined;
    run.streaming = false;
    run.controller = undefined;
    activeRuns.delete(sid);
    if (!disposed) {
      await getSessions();
      if (String(current.value?.id) === sid && (sawIdle || reply?.status !== 'DONE')) {
        const refreshed = sessions.value.find(s => String(s.id) === sid) || { ...session, sandboxStatus: 'IDLE' };
        await selectSession({ ...refreshed, sandboxStatus: 'IDLE' });
      } else if (String(current.value?.id) === sid) {
        try {
          const { data } = await api.listFiles(sessionId);
          if (!disposed && data) run.files = data;
        } catch {
          /* 忽略 */
        }
        messages.value = run.messages;
        files.value = run.files;
        loadedTodos.value = [...run.todos];
        loadedContext.value = run.liveContext;
      }
    }
  }
}

async function stop() {
  const run = currentRun.value;
  if (!run || run.stopping || (!run.streaming && !run.uploading)) return;
  run.stopping = true;
  run.controller?.abort();
  try {
    await api.cancel(run.sessionId);
  } catch {
    run.errorText = '停止请求未得到服务端确认，请稍后重新打开会话查看状态';
  } finally {
    run.stopping = false;
    if (!run.streaming && !run.uploading && String(current.value?.id) === String(run.sessionId)) {
      messages.value = run.messages;
      files.value = run.files;
      viewError.value = run.errorText;
      activeRuns.delete(String(run.sessionId));
    }
  }
}
async function logout() {
  if (streaming.value) await stop();
  await userStore.logout();
  await router.replace({ path: '/login', query: { redirect: '/workspace' } });
}
onBeforeRouteLeave(() => {
  // 切换路由或刷新页面仅断开当前前端读取器，后台任务继续执行直至完成。
  for (const run of activeRuns.values()) run.controller?.abort();
  return true;
});
onBeforeUnmount(() => {
  resizeCleanup?.();
  disposed = true;
  ++sessionVersion;
  ++listVersion;
  clearTimeout(searchTimer);
  cancelPendingScroll();
  for (const run of activeRuns.values()) {
    run.controller?.abort();
  }
});
onMounted(async () => {
  document.title = brandStore.siteName;
  if (!allowed.value) return;
  void refreshMemoryCount();
  const [, available, discovered] = await Promise.all([
    getSessions(),
    listAvailableMain().catch(() => undefined),
    api.getCapabilities().catch(() => undefined)
  ]);
  if (disposed) return;
  capabilities.value = discovered?.data;
  capabilitiesLoading.value = false;
  if (!available) errorText.value = '可用主脑加载失败，请刷新页面重试';
  agents.value = available?.data || [];
  selectedAgentId.value = defaultMainAgentId.value;
  const savedSessionId = readRememberedSession();
  if (savedSessionId && !current.value) {
    const matched = sessions.value.find(item => String(item.id) === savedSessionId);
    if (matched) {
      void selectSession(matched);
    } else if (typeof api.get === 'function') {
      try {
        const { data } = await api.get(savedSessionId);
        if (!disposed && !current.value && data) void selectSession(data);
      } catch {
        rememberActiveSession(undefined);
      }
    }
  }
});
</script>

<template>
  <div
    ref="workspaceRoot"
    class="dsh-workspace-root"
    :style="{ '--dsh-sidebar-width': effectiveSidebarWidth + 'px', '--dsh-panel-width': effectivePanelWidth + 'px' }"
    :data-dragging="dragging || undefined"
    :data-ds-dark-theme="dark ? '' : undefined"
    :class="{
      'sidebar-collapsed': collapsed,
      'sidebar-open': mobileSidebar,
      'panel-open': panelOpen,
      'panel-fullscreen': panelFullscreen
    }"
  >
    <div v-if="!allowed" class="dsh-access-denied">
      <WorkspaceIcon name="lock" :size="40" />
      <h1>暂未开通智能问答工作台</h1>
      <p>当前账号没有工作台使用权限，请联系管理员授权。</p>
      <div>
        <button class="dsh-primary-button" @click="router.push('/index')">返回首页</button>
        <button class="dsh-text-button" @click="logout">退出登录</button>
      </div>
    </div>
    <template v-else>
      <button
        v-if="narrow && mobileSidebar"
        class="dsh-drawer-mask"
        aria-label="关闭侧边栏"
        @click="mobileSidebar = false"
      />
      <WorkspaceSidebar
        :sessions="sessions"
        :total="sessionTotal"
        :loading="sessionLoading"
        :current-id="current?.id"
        :search="sessionQuery.title || ''"
        :collapsed="collapsed && !narrow"
        :running-ids="runningIds"
        :unread-ids="unreadIds"
        :nickname="nickname"
        :avatar="userStore.avatar"
        :dark="dark"
        :theme="theme"
        :can-manage="canManage"
        :group-names="groupNames"
        :memory-count="memoryCount"
        @profile="
          profileOpen = true;
          mobileSidebar = false;
        "
        @memory="
          memoryOpen = true;
          mobileSidebar = false;
        "
        @toggle="narrow ? (mobileSidebar = false) : (collapsed = !collapsed)"
        @new="newSession()"
        @select="selectSession"
        @rename="renameSession"
        @delete="deleteSession"
        @search="searchSessions"
        @load-more="
          sessionQuery.pageNum++;
          getSessions(true);
        "
        @theme="theme = $event"
        @management="router.push('/index')"
        @logout="logout"
        @new-group="createGroup"
        @pin="pinSession"
        @move="moveSession"
      />
      <main class="dsh-conversation" :class="{ 'is-hero': hero }">
        <header class="dsh-conversation-header dsh-session-header" :class="{ 'is-blank': hero }">
          <div class="dsh-session-title-line">
            <div class="dsh-header-leading">
              <span v-if="current ? current.incognito === '1' : draftIncognito" class="dsh-incognito-label">
                <WorkspaceIcon name="shield" :size="13" />
                无痕模式 · 不使用个人记忆
              </span>
              <button
                v-if="narrow"
                class="dsh-icon-button"
                aria-label="展开侧边栏"
                @click="narrow ? (mobileSidebar = true) : (collapsed = false)"
              >
                <WorkspaceIcon name="menu" :size="19" />
              </button>
              <template v-if="!hero">
                <button
                  class="dsh-session-title"
                  :disabled="locked"
                  title="点击重命名会话"
                  @click="current && renameSession(current)"
                >
                  {{ current?.title || '新会话' }}
                </button>
                <DshSelect
                  class="dsh-header-agent-control"
                  :model-value="selectedAgentId"
                  :options="agentOptions"
                  :placeholder="currentAgent?.agentName || '当前主脑'"
                  :disabled="locked || !agents.length"
                  label="切换当前主 Agent"
                  @change="changeAgent"
                />
                <div v-if="executionTasks.length" ref="taskAnchor" class="dsh-task-summary">
                  <button
                    class="dsh-task-trigger"
                    :aria-expanded="taskMenuOpen"
                    aria-label="执行任务"
                    @click="taskMenuOpen = !taskMenuOpen"
                  >
                    <span>{{ executionTasks.length }} 个执行任务</span>
                    <WorkspaceIcon name="down" :size="12" />
                  </button>
                  <div v-if="taskMenuOpen" class="dsh-task-popover dsh-glass-popover">
                    <button
                      v-for="task in executionTasks"
                      :key="task.id"
                      @click="
                        inspectRecord(task);
                        taskMenuOpen = false;
                      "
                    >
                      <span>{{ task.title }}</span>
                      <small>{{ task.status }}</small>
                    </button>
                  </div>
                </div>
              </template>
            </div>
            <div class="dsh-header-trailing">
              <details
                v-if="current && !hero"
                ref="sessionActionsAnchor"
                class="dsh-session-actions"
                name="dsh-header-menu"
              >
                <summary aria-label="当前会话操作"><WorkspaceIcon name="more" :size="18" /></summary>
                <div
                  class="dsh-header-popover dsh-glass-popover"
                  @click="
                    !($event.target as HTMLElement).closest('.dsh-select') &&
                    ($event.target as HTMLElement).closest('button') &&
                    ($event.currentTarget as HTMLElement).closest('details')?.removeAttribute('open')
                  "
                >
                  <button :disabled="locked" @click="renameSession(current)">重命名</button>
                  <label>
                    移动分组
                    <DshSelect
                      :model-value="current.groupName || ''"
                      :options="groupOptions"
                      :disabled="locked"
                      label="当前会话分组"
                      align="right"
                      @change="chooseGroup(String($event))"
                    />
                  </label>
                  <button :disabled="locked" @click="shareOpen = true">企业内只读分享</button>
                  <button @click="exportWord">导出 Word (.doc)</button>
                  <button @click="exportPdf">导出 / 打印 PDF</button>
                  <button @click="exportMarkdown">导出 Markdown</button>
                  <button class="is-danger" :disabled="locked" @click="deleteSession(current)">删除会话</button>
                </div>
              </details>
              <button
                class="dsh-icon-button dsh-panel-toggle"
                :class="{ active: panelOpen }"
                :aria-expanded="panelOpen"
                aria-label="会话面板与交付物"
                title="会话面板与交付物"
                @click="
                  panelOpen = !panelOpen;
                  if (!panelOpen) panelFullscreen = false;
                "
              >
                <WorkspaceIcon name="panel" :size="18" />
                <span v-if="files.length" class="dsh-count-badge">{{ files.length }}</span>
              </button>
            </div>
          </div>
          <nav v-if="!hero" class="dsh-view-tabs" role="tablist" aria-label="会话视图">
            <button role="tab" :aria-selected="activeView === 'chat'" @click="activeView = 'chat'">对话</button>
            <button role="tab" :aria-selected="activeView === 'trajectory'" @click="activeView = 'trajectory'">
              轨迹
            </button>
          </nav>
        </header>
        <div v-if="chatLoading" class="dsh-chat-loading" role="status">正在加载个人会话…</div>
        <div v-else-if="!hero" class="dsh-view-body">
          <div v-show="activeView === 'chat'" class="dsh-chat-frame">
            <div
              ref="chatBody"
              class="dsh-chat-scroll"
              role="log"
              aria-label="会话消息"
              tabindex="0"
              @scroll="trackScroll"
              @wheel.passive="onChatWheel"
              @touchstart.passive="onChatTouchStart"
              @touchmove.passive="onChatTouchMove"
              @touchend.passive="onChatTouchEnd"
              @pointerdown="onChatPointerDown"
              @keydown="onChatKeydown"
            >
              <div class="dsh-chat-column">
                <ConversationMessage
                  v-for="(message, index) in messages"
                  :key="message.id"
                  :data-message-id="String(message.id)"
                  :message="message"
                  :artifacts="messageFiles.get(String(message.id)) || []"
                  :disabled="locked"
                  :model-name="selectedModel || currentAgent?.modelName"
                  :now-ms="streaming ? runningClock.getTime() : undefined"
                  :capabilities="capabilities"
                  :session-files="files"
                  :paired-traces="
                    message.role.toUpperCase() === 'USER' && messages[index + 1]?.role.toUpperCase() === 'ASSISTANT'
                      ? messages[index + 1].traces
                      : undefined
                  "
                  :feedback="feedbackMap.get(String(message.id))"
                  @attach="attachFile"
                  @preview="previewFile"
                  @inspect="inspectMessage"
                  @edit-resend="editAndResend"
                  @regenerate="regenerateAssistant"
                  @fork="forkFromMessage"
                  @feedback="submitMessageFeedback"
                  @memory="memoryOpen = true"
                />
                <div v-if="streaming" class="dsh-running" role="status">
                  <span class="dsh-agy-spinner" aria-hidden="true">
                    <svg width="14" height="14" viewBox="0 0 16 16" fill="none">
                      <circle cx="8" cy="8" r="5.8" stroke="currentColor" stroke-opacity="0.22" stroke-width="2" />
                      <path d="M8 2.2a5.8 5.8 0 0 1 5.8 5.8" stroke="currentColor" stroke-width="2" stroke-linecap="round" />
                    </svg>
                  </span>
                  <span>{{ stopping ? '正在停止…' : stage }}</span>
                  <span v-if="activeElapsedText" class="dsh-running-timer" aria-label="当前执行总时间">
                    {{ activeElapsedText }}
                  </span>
                </div>
              </div>
            </div>
            <TurnNavigator :turns="userTurns" :messages="messages" :active-id="activeTurnId" @select="locateTurn" />
            <button
              v-if="!followOutput"
              class="dsh-to-bottom"
              aria-label="返回底部"
              @click="engageFollow(true)"
            >
              <WorkspaceIcon name="send" :size="18" class="dsh-arrow-down" />
            </button>
          </div>
          <TrajectoryView
            v-show="activeView === 'trajectory'"
            :records="trajectory"
            :selected-id="selectedNodeId"
            @select="inspectRecord"
          />
        </div>
        <div class="dsh-composer-seat" :class="{ 'is-hero': hero }">
          <div class="dsh-composer-stack">
            <div v-if="hero" class="dsh-hero-headline">
              <HarnessMark :size="34" />
              <div>
                <span>智能工作台</span>
                <small>企业版</small>
              </div>
            </div>
            <div v-if="hero" class="dsh-hero-accessory">
              <DshSelect
                :model-value="selectedGroup"
                :options="groupOptions"
                icon="folder"
                :disabled="locked"
                label="新会话工作区"
                @change="chooseGroup(String($event))"
              />
              <DshSelect
                :model-value="selectedAgentId"
                :options="agentOptions"
                :placeholder="agents.length ? '选择主脑' : '暂无可用主脑'"
                :disabled="locked || !agents.length"
                label="选择主 Agent"
                @change="changeAgent"
              />
            </div>
            <div v-if="errorText" class="dsh-workspace-notice" role="alert">
              <span>{{ errorText }}</span>
              <button class="dsh-icon-button" aria-label="关闭提示" @click="errorText = ''">
                <WorkspaceIcon name="close" :size="12" />
              </button>
            </div>
            <div v-if="!capabilitiesLoading && !agents.length && !chatLoading" class="dsh-workspace-notice">
              暂无可用主脑，请联系管理员启用并授权。
            </div>
            <div v-if="!capabilitiesLoading && !authorizedModels.length" class="dsh-workspace-notice" role="alert">
              {{
                capabilities ? '暂无可用模型，请联系管理员在「模型管理」中授权。' : '模型权限加载失败，请刷新页面重试。'
              }}
            </div>
            <QuestionCard
              v-if="activeQuestion"
              :question="activeQuestion"
              :submitting="answeringQuestion"
              @submit="submitQuestionAnswer"
            />
            <QueueDock
              v-if="activeQueue.length"
              :items="activeQueue"
              :running="streaming"
              @steer="promoteQueuedToSteer"
              @edit="editQueuedItem"
              @remove="removeQueuedItem"
            />
            <InputBar
              v-model="prompt"
              v-model:execution-mode="executionMode"
              v-model:incognito="draftIncognito"
              :can-set-incognito="!current"
              :agents="agents"
              :agent-id="selectedAgentId"
              :current-agent-name="currentAgent?.agentName"
              :model-name="selectedModel"
              :capabilities="capabilities"
              :capabilities-loading="capabilitiesLoading"
              :session-files="files"
              :attachments="attachments"
              :disabled="locked || !agents.length || !modelReady"
              :running="streaming || uploading > 0"
              :stopping="stopping"
              :uploading="uploading"
              :hero="hero"
              @agent="changeAgent"
              @model="selectedModel = $event"
              @files="uploadFiles"
              @reference="attachFile"
              @remove="
                'localId' in $event
                  ? (draft.localFiles = draftFiles.filter(file => file.localId !== $event.localId))
                  : (pendingFiles = pendingFiles.filter(file => String(file.id) !== String($event.id)))
              "
              @send="send"
              @queue="enqueuePrompt"
              @steer="steerPrompt()"
              @stop="stop"
            >
              <template v-if="!hero" #metrics>
                <ComposerStatsDock
                  inline
                  :messages="messages"
                  :live-context="activeLiveContext"
                  :can-compact="Boolean(current) && !locked && messages.length >= 2"
                  :compacting="compacting"
                  @compact="compactCurrentSession"
                />
              </template>
            </InputBar>
            <div v-if="hero" class="dsh-quick-tasks">
              <button v-for="task in quickTasks" :key="task" :disabled="locked" @click="prompt = task">
                {{ task }}
              </button>
            </div>
          </div>
        </div>
      </main>
      <ProfileModal v-if="profileOpen" @close="profileOpen = false" />
      <ShareSessionDialog
        v-if="shareOpen && current"
        :session-id="current.id"
        :session-title="current.title || 'AI 工作台对话'"
        @close="shareOpen = false"
      />
      <MemoryDrawer
        v-if="memoryOpen"
        :revision="memoryRevision"
        @count="memoryCount = $event"
        @close="memoryOpen = false"
      />
      <button
        v-if="panelOpen && panelDrawer && !panelFullscreen"
        class="dsh-drawer-mask dsh-right-mask"
        aria-label="关闭会话面板"
        @click="panelOpen = false"
      />
      <div
        v-if="!collapsed && !narrow"
        class="dsh-column-resizer dsh-left-resizer"
        role="separator"
        aria-label="调整左侧栏宽度"
        aria-orientation="vertical"
        @pointerdown="beginResize('left', $event)"
      />
      <div
        v-if="panelOpen && !panelDrawer && !panelFullscreen"
        class="dsh-column-resizer dsh-right-resizer"
        role="separator"
        aria-label="调整右侧面板宽度"
        aria-orientation="vertical"
        @pointerdown="beginResize('right', $event)"
      />
      <div class="dsh-right-column" :inert="!panelOpen">
        <SessionSidePanel
          ref="sidePanel"
          v-model:fullscreen="panelFullscreen"
          v-model:tab="panelTab"
          :session="current"
          :agent="currentAgent"
          :nickname="nickname"
          :files="files"
          :messages="messages"
          :plans="plans"
          :records="trajectory"
          :disabled="locked"
          @close="
            panelOpen = false;
            panelFullscreen = false;
          "
          @attach="attachFile"
          @inspect="inspectRecord"
          @locate-turn="locateTurn"
        />
      </div>
    </template>
  </div>
</template>
