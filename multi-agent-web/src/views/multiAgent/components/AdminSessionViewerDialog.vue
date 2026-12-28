<script setup lang="ts">
import { ElMessage } from 'element-plus';
import { computed, nextTick, ref, useSlots } from 'vue';
import {
  downloadAdminSessionFile,
  getAdminSessionDetail,
  previewAdminSessionFilePdf,
  type AdminSessionDetail
} from '@/api/multiAgent/adminSession';
import type { Id, SessionFile } from '@/api/multiAgent/types';
import '../workspace/dsh-theme.css';
import ConversationMessage from '../workspace/components/ConversationMessage.vue';
import FilePreview from '../workspace/components/FilePreview.vue';
import WorkspaceFileExplorer from '../workspace/components/WorkspaceFileExplorer.vue';
import TrajectoryView from '../workspace/components/TrajectoryView.vue';
import TurnNavigator from '../workspace/components/TurnNavigator.vue';
import WorkspaceIcon from '../workspace/components/WorkspaceIcon.vue';
import { historyTrace, projectTrajectory } from '../workspace/trajectory';
import type { WorkspaceMessage, WorkspaceTrace } from '../workspace/types';

defineOptions({ name: 'AdminSessionViewerDialog' });

const slots = useSlots();
const hasAside = computed(() => Boolean(slots.aside));

const visible = ref(false);
const dialogOpened = ref(false);
const loading = ref(false);
const activeTab = ref<'conversation' | 'trajectory' | 'files'>('conversation');
const detail = ref<AdminSessionDetail>();
const focusMessageId = ref<string>('');
const focusTone = ref<'down' | 'up' | 'neutral'>('neutral');
const focusLabel = ref<string>('');
const selectedTrajectoryId = ref<string>();
const previewFile = ref<SessionFile>();
const chatBodyRef = ref<HTMLElement>();
const activeTurnId = ref<string>();

let requestSeq = 0;
let userScrolled = false;
let settleTimer: ReturnType<typeof setTimeout> | undefined;
const numberFmt = new Intl.NumberFormat('zh-CN');

function formatNumber(value?: number): string {
  return numberFmt.format(value || 0);
}

function userDisplay(row: { userId?: Id; userName?: string; nickName?: string }): string {
  const nick = row.nickName?.trim();
  const account = row.userName?.trim();
  if (nick && account && nick !== account) return `${nick} (${account})`;
  return nick || account || (row.userId != null ? `用户 #${row.userId}` : '—');
}

const sessionMessages = computed<WorkspaceMessage[]>(() => {
  if (!detail.value) return [];
  const files = detail.value.files || [];
  const traces = detail.value.traces || [];
  return (detail.value.messages || []).map(message => ({
    ...message,
    attachments: files.filter(
      file => file.direction === 'INPUT' && file.messageId != null && String(file.messageId) === String(message.id)
    ),
    traces: traces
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
});

const messageArtifacts = computed(() => {
  const map = new Map<string, SessionFile[]>();
  const lastAssistant = sessionMessages.value.toReversed().find(m => m.role.toUpperCase() === 'ASSISTANT');
  for (const file of (detail.value?.files || []).filter(item => item.direction === 'OUTPUT')) {
    const id = String(file.messageId ?? lastAssistant?.id ?? '');
    map.set(id, [...(map.get(id) || []), file]);
  }
  return map;
});

const trajectory = computed(() => projectTrajectory(sessionMessages.value));
const userTurns = computed(() => sessionMessages.value.filter(m => m.role.toUpperCase() === 'USER'));

function trackScroll() {
  const container = chatBodyRef.value;
  if (!container || !userTurns.value.length) return;
  const top = container.getBoundingClientRect().top;
  const elements = [...container.querySelectorAll<HTMLElement>('[data-message-id]')];
  const visibleTurn = userTurns.value.toReversed().find(turn => {
    const el = elements.find(node => node.dataset.messageId === String(turn.id));
    return el && el.getBoundingClientRect().top <= top + 80;
  });
  activeTurnId.value = String(visibleTurn?.id || userTurns.value[0]?.id || '');
}

function handleUserInteract() {
  userScrolled = true;
  clearTimeout(settleTimer);
}

function scrollElementToTop(el: HTMLElement, behavior: ScrollBehavior = 'smooth', offset = 20) {
  const container = chatBodyRef.value;
  if (!container) return;
  const containerRect = container.getBoundingClientRect();
  const targetRect = el.getBoundingClientRect();
  const nextTop = Math.max(0, container.scrollTop + (targetRect.top - containerRect.top) - offset);
  container.scrollTo({ top: nextTop, behavior });
}

function locateTurn(id: string) {
  userScrolled = true;
  clearTimeout(settleTimer);
  activeTurnId.value = id;
  const targetEl = [...(chatBodyRef.value?.querySelectorAll<HTMLElement>('[data-message-id]') || [])].find(
    el => el.dataset.messageId === id
  );
  if (targetEl) scrollElementToTop(targetEl, 'smooth', 20);
}

function scrollToFocusedMessage(behavior: ScrollBehavior = 'smooth') {
  if (!focusMessageId.value || !detail.value || activeTab.value !== 'conversation') return;
  const container = chatBodyRef.value;
  if (!container) return;
  const nodes = [...container.querySelectorAll<HTMLElement>('[data-message-id]')];
  const msgIdx = sessionMessages.value.findIndex(m => String(m.id) === focusMessageId.value);
  const answerEl = nodes.find(el => el.dataset.messageId === focusMessageId.value);
  if (!answerEl) return;

  // 若紧邻上一条是用户提问且高度适中，优先把提问与被评价回答开头一同露在顶部。
  let anchorEl: HTMLElement = answerEl;
  if (msgIdx > 0 && sessionMessages.value[msgIdx - 1]?.role.toUpperCase() === 'USER') {
    const pairedUserId = String(sessionMessages.value[msgIdx - 1].id);
    activeTurnId.value = pairedUserId;
    const userEl = nodes.find(el => el.dataset.messageId === pairedUserId);
    if (userEl && userEl.getBoundingClientRect().height <= 220) {
      anchorEl = userEl;
    }
  }
  scrollElementToTop(anchorEl, behavior, 20);
}

function scheduleInitialFocusScroll() {
  if (!focusMessageId.value || !dialogOpened.value || loading.value || !detail.value) return;
  userScrolled = false;
  clearTimeout(settleTimer);
  void nextTick(() => {
    requestAnimationFrame(() => {
      requestAnimationFrame(() => {
        if (!userScrolled) scrollToFocusedMessage('auto');
        // 公式/图表首次布局后做一次平滑微调，确保精确停在目标回答顶部。
        settleTimer = setTimeout(() => {
          if (!userScrolled) scrollToFocusedMessage('smooth');
        }, 280);
      });
    });
  });
}

function jumpToFocus() {
  userScrolled = false;
  clearTimeout(settleTimer);
  activeTab.value = 'conversation';
  void nextTick(() => {
    requestAnimationFrame(() => scrollToFocusedMessage('smooth'));
  });
}

function handleDialogOpened() {
  dialogOpened.value = true;
  scheduleInitialFocusScroll();
}

function handleDialogClosed() {
  dialogOpened.value = false;
  clearTimeout(settleTimer);
}

function openFilePreview(file: SessionFile) {
  previewFile.value = file;
  activeTab.value = 'files';
}

function selectFilesTab() {
  activeTab.value = 'files';
  if (!previewFile.value && detail.value?.files?.length) {
    previewFile.value = detail.value.files[0];
  }
}

function inspectTrace(message: WorkspaceMessage, trace?: WorkspaceTrace) {
  const record = trajectory.value.find(
    item => item.messageId === String(message.id) && (trace ? item.traceKey === trace.key : item.kind === 'model')
  );
  if (record) {
    selectedTrajectoryId.value = record.id;
    activeTab.value = 'trajectory';
  }
}

async function open(
  sessionId: Id,
  options?: { focusMessageId?: Id; focusTone?: 'down' | 'up' | 'neutral'; focusLabel?: string }
) {
  const seq = ++requestSeq;
  visible.value = true;
  loading.value = true;
  userScrolled = false;
  clearTimeout(settleTimer);
  activeTab.value = 'conversation';
  detail.value = undefined;
  previewFile.value = undefined;
  selectedTrajectoryId.value = undefined;
  focusMessageId.value = options?.focusMessageId != null ? String(options.focusMessageId) : '';
  focusTone.value = options?.focusTone || 'neutral';
  focusLabel.value = options?.focusLabel || '';
  try {
    const { data } = await getAdminSessionDetail(sessionId);
    if (seq !== requestSeq) return;
    detail.value = data;
    await nextTick();
    if (focusMessageId.value) {
      scheduleInitialFocusScroll();
    } else {
      trackScroll();
    }
  } catch (err) {
    if (seq === requestSeq) {
      ElMessage.error(err instanceof Error ? err.message : '加载原会话详情失败');
    }
  } finally {
    if (seq === requestSeq) loading.value = false;
  }
}

function close() {
  visible.value = false;
}

defineExpose({ open, close, jumpToFocus });
</script>

<template>
  <el-dialog
    v-model="visible"
    :width="hasAside ? 'min(1320px, 94vw)' : 'min(1160px, 90vw)'"
    top="4vh"
    :show-close="false"
    class="admin-audit-dialog admin-session-viewer-dialog"
    append-to-body
    destroy-on-close
    @opened="handleDialogOpened"
    @closed="handleDialogClosed"
  >
    <div class="dsh-workspace-root admin-session-viewer-shell" :class="{ 'has-aside': hasAside }">
      <main class="dsh-conversation admin-audit-main">
        <header class="dsh-conversation-header dsh-session-header admin-audit-header">
          <div class="dsh-session-title-line">
            <div class="dsh-header-leading">
              <span class="dsh-session-title admin-audit-title" :title="detail?.session?.title || '历史会话详情'">
                {{ detail?.session?.title || '历史会话详情' }}
              </span>
              <span v-if="detail?.session?.mainAgentName" class="dsh-agent-badge">
                {{ detail.session.mainAgentName }}
              </span>
              <span v-if="detail?.session?.incognito === '1'" class="dsh-incognito-label">
                <WorkspaceIcon name="shield" :size="12" />
                无痕会话
              </span>
            </div>
            <div class="dsh-header-trailing">
              <div v-if="detail?.session" class="admin-audit-meta-chips">
                <span>{{ userDisplay(detail.session) }}</span>
                <i aria-hidden="true" />
                <span>{{ formatNumber(detail.session.messageCount) }} 条消息</span>
                <i aria-hidden="true" />
                <span>{{ formatNumber(detail.session.totalTokens) }} tok</span>
              </div>
              <button
                v-if="focusMessageId && detail"
                type="button"
                class="admin-locate-btn"
                title="定位到当前被反馈的回答"
                @click="jumpToFocus"
              >
                定位到该回答
              </button>
              <span class="admin-audit-badge">只读审计</span>
              <button
                v-if="!hasAside"
                type="button"
                class="dsh-icon-button"
                aria-label="关闭弹窗"
                title="关闭"
                @click="visible = false"
              >
                <WorkspaceIcon name="close" :size="16" />
              </button>
            </div>
          </div>

          <nav class="dsh-view-tabs" role="tablist" aria-label="会话视图">
            <button
              type="button"
              role="tab"
              :aria-selected="activeTab === 'conversation'"
              @click="activeTab = 'conversation'"
            >
              对话
            </button>
            <button
              type="button"
              role="tab"
              :aria-selected="activeTab === 'trajectory'"
              @click="activeTab = 'trajectory'"
            >
              轨迹 ({{ trajectory.length }})
            </button>
            <button
              type="button"
              role="tab"
              :aria-selected="activeTab === 'files'"
              @click="selectFilesTab"
            >
              文件 ({{ detail?.files?.length || 0 }})
            </button>
          </nav>
        </header>

        <div v-if="loading" class="dsh-chat-loading" role="status">正在加载会话详情…</div>
        <div v-else-if="detail" class="dsh-view-body">
          <div v-show="activeTab === 'conversation'" class="dsh-chat-frame">
            <div
              ref="chatBodyRef"
              class="dsh-chat-scroll"
              role="log"
              aria-label="历史会话消息"
              tabindex="0"
              @scroll="trackScroll"
              @wheel.passive="handleUserInteract"
              @pointerdown="handleUserInteract"
            >
              <div v-if="sessionMessages.length" class="dsh-chat-column">
                <template v-for="(message, index) in sessionMessages" :key="message.id">
                  <div
                    :data-message-id="String(message.id)"
                    class="admin-message-slot"
                    :class="[
                      focusMessageId && String(message.id) === focusMessageId ? `is-focused-turn is-${focusTone}` : ''
                    ]"
                  >
                    <div
                      v-if="focusMessageId && String(message.id) === focusMessageId && focusLabel"
                      class="admin-focus-marker"
                      :class="`is-${focusTone}`"
                    >
                      <i class="admin-focus-dot" />
                      <span>{{ focusLabel }}</span>
                    </div>
                    <ConversationMessage
                      :message="message"
                      :artifacts="messageArtifacts.get(String(message.id)) || []"
                      :disabled="true"
                      :readonly="true"
                      :file-downloader="downloadAdminSessionFile"
                      :model-name="detail.session.mainAgentName"
                      :session-files="detail.files"
                      :paired-traces="
                        message.role.toUpperCase() === 'USER' &&
                        sessionMessages[index + 1]?.role.toUpperCase() === 'ASSISTANT'
                          ? sessionMessages[index + 1].traces
                          : undefined
                      "
                      @preview="openFilePreview"
                      @inspect="inspectTrace"
                    />
                  </div>
                </template>
              </div>
              <div v-else class="dsh-chat-loading">该会话暂无消息记录</div>
            </div>
            <TurnNavigator
              v-if="userTurns.length > 1"
              :turns="userTurns"
              :messages="sessionMessages"
              :active-id="activeTurnId"
              @select="locateTurn"
            />
          </div>

          <TrajectoryView
            v-show="activeTab === 'trajectory'"
            :records="trajectory"
            :selected-id="selectedTrajectoryId"
            @select="selectedTrajectoryId = $event.id"
          />

          <div v-show="activeTab === 'files'" class="admin-audit-files-split">
            <template v-if="detail.files.length">
              <div class="admin-audit-file-tree">
                <div class="admin-file-tree-header">工作区文件（{{ detail.files.length }}）</div>
                <div class="admin-file-tree-scroll">
                  <WorkspaceFileExplorer
                    :files="detail.files"
                    :messages="sessionMessages"
                    :selected-id="previewFile ? String(previewFile.id) : undefined"
                    can-locate
                    empty-text="该会话暂无上传文件或产物"
                    @select="previewFile = $event"
                    @locate-turn="
                      id => {
                        activeTab = 'chat';
                        locateTurn(id);
                      }
                    "
                  />
                </div>
              </div>
              <div class="admin-audit-file-preview">
                <FilePreview
                  v-if="previewFile"
                  :file="previewFile"
                  :downloader="downloadAdminSessionFile"
                  :pdf-previewer="previewAdminSessionFilePdf"
                  readonly
                />
                <div v-else class="dsh-chat-loading">从左侧选择任意上传文件或产物进行在线预览</div>
              </div>
            </template>
            <div v-else class="dsh-chat-loading">该会话暂无上传文件或产物</div>
          </div>
        </div>
      </main>

      <aside v-if="hasAside" class="admin-viewer-aside">
        <slot name="aside" :close="close" />
      </aside>
    </div>
  </el-dialog>
</template>

<style lang="scss">
.admin-session-viewer-dialog.el-dialog {
  --el-dialog-padding-primary: 0;
  height: min(88vh, 860px);
  margin-bottom: 0;
  border-radius: 16px;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  box-shadow: 0 24px 64px rgba(15, 23, 42, 0.24);
}
.admin-session-viewer-dialog .el-dialog__header {
  display: none !important;
}
.admin-session-viewer-dialog .el-dialog__body {
  flex: 1;
  min-height: 0;
  max-height: none !important;
  padding: 0 !important;
  overflow: hidden;
}
.admin-session-viewer-dialog .dsh-workspace-root.admin-session-viewer-shell {
  --dsh-chat-content-width: clamp(620px, 84%, 840px);
  position: relative;
  inset: auto;
  z-index: 1;
  display: flex;
  flex-direction: row;
  width: 100%;
  height: 100%;
  border-radius: 16px;
  overflow: hidden;
}
.admin-session-viewer-dialog .admin-audit-main {
  flex: 1;
  height: 100%;
  min-width: 0;
  min-height: 0;
}
.admin-session-viewer-dialog .admin-viewer-aside {
  width: 312px;
  flex: none;
  height: 100%;
  min-height: 0;
  border-left: 1px solid var(--dsw-alias-border-l2, #e5e7eb);
  background: #ffffff;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.admin-session-viewer-dialog .admin-audit-title {
  max-width: 340px;
  cursor: default;
}
.admin-session-viewer-dialog .admin-audit-meta-chips {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 11px;
  color: var(--dsw-alias-label-tertiary);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.admin-session-viewer-dialog .admin-audit-meta-chips i {
  display: inline-block;
  width: 3px;
  height: 3px;
  border-radius: 999px;
  background: var(--dsw-alias-border-l4);
}
.admin-session-viewer-dialog .admin-locate-btn {
  display: inline-flex;
  align-items: center;
  height: 24px;
  padding: 0 9px;
  border-radius: 7px;
  border: 1px solid var(--dsw-alias-border-l2, #e2e8f0);
  background: #ffffff;
  color: var(--dsw-alias-label-secondary, #475569);
  font-size: 11.5px;
  font-weight: 500;
  cursor: pointer;
  white-space: nowrap;
  transition: all 0.15s ease;
}
.admin-session-viewer-dialog .admin-locate-btn:hover {
  border-color: #cbd5e1;
  background: #f8fafc;
  color: #0f172a;
}
.admin-session-viewer-dialog .admin-audit-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--dsw-alias-bg-module-platform);
  border: 1px solid var(--dsw-alias-border-l2);
  color: var(--dsw-alias-label-secondary);
  font-size: 11px;
  font-weight: 500;
  white-space: nowrap;
}
.admin-session-viewer-dialog .dsh-view-body {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
  overflow: hidden;
}
.admin-session-viewer-dialog .admin-audit-files-split {
  display: flex;
  flex: 1;
  min-height: 0;
  overflow: hidden;
}
.admin-session-viewer-dialog .admin-audit-file-tree {
  display: flex;
  flex-direction: column;
  width: 240px;
  flex: none;
  min-height: 0;
  border-right: 1px solid var(--dsw-alias-border-l2);
  background: var(--dsw-alias-bg-module-platform);
}
.admin-session-viewer-dialog .admin-file-tree-header {
  flex: none;
  padding: 10px 14px;
  border-bottom: 1px solid var(--dsw-alias-border-l1);
  font-size: 12px;
  font-weight: 600;
  color: var(--dsw-alias-label-secondary);
}
.admin-session-viewer-dialog .admin-file-tree-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 8px 6px;
}
.admin-session-viewer-dialog .admin-audit-file-preview {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-width: 0;
  min-height: 0;
  overflow: hidden;
  background: var(--dsw-alias-bg-base);
}
.admin-session-viewer-dialog .admin-audit-file-preview > .dsh-file-preview {
  flex: 1;
  height: 100%;
  min-height: 0;
}
/* 极简无底色细线锚点：保持正文白底与公式/代码块纯净 */
.admin-session-viewer-dialog .admin-message-slot {
  position: relative;
}
.admin-session-viewer-dialog .admin-message-slot.is-focused-turn {
  padding-left: 14px;
  margin-left: -16px;
  border-left: 2px solid #cbd5e1;
}
.admin-session-viewer-dialog .admin-message-slot.is-focused-turn.is-down {
  border-left-color: #ef4444;
}
.admin-session-viewer-dialog .admin-message-slot.is-focused-turn.is-up {
  border-left-color: #16a34a;
}
.admin-session-viewer-dialog .admin-focus-marker {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 8px;
  padding: 2px 9px;
  border-radius: 999px;
  border: 1px solid #e5e7eb;
  background: #f8fafc;
  font-size: 11.5px;
  font-weight: 500;
  color: #475569;
}
.admin-session-viewer-dialog .admin-focus-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #94a3b8;
}
.admin-session-viewer-dialog .admin-focus-marker.is-down {
  border-color: #fecaca;
  background: #fef2f2;
  color: #b91c1c;
}
.admin-session-viewer-dialog .admin-focus-marker.is-down .admin-focus-dot {
  background: #ef4444;
}
.admin-session-viewer-dialog .admin-focus-marker.is-up {
  border-color: #bbf7d0;
  background: #f0fdf4;
  color: #15803d;
}
.admin-session-viewer-dialog .admin-focus-marker.is-up .admin-focus-dot {
  background: #16a34a;
}
@media (max-width: 1024px) {
  .admin-session-viewer-dialog .admin-viewer-aside {
    width: 268px;
  }
  .admin-session-viewer-dialog .admin-audit-meta-chips {
    display: none;
  }
}
</style>
