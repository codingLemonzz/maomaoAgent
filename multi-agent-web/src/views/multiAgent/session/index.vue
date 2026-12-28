<script setup lang="ts">
import { computed, getCurrentInstance, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import animateConfig from '@/animate';
import {
  downloadAdminSessionFile,
  getAdminSessionDetail,
  listAdminSessions,
  listAdminSessionUsers,
  previewAdminSessionFilePdf,
  removeAdminSessions,
  type AdminSessionDetail,
  type AdminSessionItem,
  type AdminSessionQuery,
  type AdminSessionUserGroup
} from '@/api/multiAgent/adminSession';
import type { Id, SessionFile } from '@/api/multiAgent/types';
import '../workspace/dsh-theme.css';
import ConversationMessage from '../workspace/components/ConversationMessage.vue';
import FilePreview from '../workspace/components/FilePreview.vue';
import HarnessMark from '../workspace/components/HarnessMark.vue';
import SandboxFileTree from '../workspace/components/SandboxFileTree.vue';
import TrajectoryView from '../workspace/components/TrajectoryView.vue';
import TurnNavigator from '../workspace/components/TurnNavigator.vue';
import WorkspaceIcon from '../workspace/components/WorkspaceIcon.vue';
import { sandboxFileTree } from '../workspace/filePreview';
import { relativeSessionTime } from '../workspace/presentation';
import { historyTrace, projectTrajectory } from '../workspace/trajectory';
import type { WorkspaceMessage, WorkspaceTrace } from '../workspace/types';

defineOptions({ name: 'MultiAgentAdminSession' });
const { proxy } = getCurrentInstance()!;

const USER_PAGE_SIZE = 30;
const USER_SESSION_PAGE_SIZE = 20;

const rows = ref<AdminSessionItem[]>([]);
const total = ref(0);
const loading = ref(false);
const showSearch = ref(true);
const dateRange = ref<[string, string] | null>(null);
const selectedIds = ref<Array<string | number>>([]);

const query = reactive<AdminSessionQuery>({
  pageNum: 1,
  pageSize: 10,
  keyword: '',
  userId: undefined,
  sandboxStatus: undefined,
  incognito: undefined,
  beginTime: undefined,
  endTime: undefined
});

const detailOpen = ref(false);
const userOptions = ref<AdminSessionUserGroup[]>([]);
const userOptionsLoading = ref(false);
const userSearchKeyword = ref('');
let userOptionsRequestSeq = 0;
let userSearchTimer: ReturnType<typeof setTimeout> | undefined;

async function loadUserOptions(keyword = '') {
  clearTimeout(userSearchTimer);
  const requestSeq = ++userOptionsRequestSeq;
  userOptionsLoading.value = true;
  try {
    const { data } = await listAdminSessionUsers({ pageNum: 1, pageSize: 50, keyword: keyword.trim() || undefined });
    if (requestSeq === userOptionsRequestSeq) userOptions.value = data?.rows || [];
  } catch {
    if (requestSeq === userOptionsRequestSeq) userOptions.value = [];
  } finally {
    if (requestSeq === userOptionsRequestSeq) userOptionsLoading.value = false;
  }
}

function searchUserOptions(keyword: string) {
  userSearchKeyword.value = keyword;
  clearTimeout(userSearchTimer);
  ++userOptionsRequestSeq;
  userOptionsLoading.value = true;
  userSearchTimer = setTimeout(() => void loadUserOptions(keyword), 250);
}

const detailLoading = ref(false);
const detailTab = ref<'conversation' | 'trajectory' | 'files'>('conversation');
const detail = ref<AdminSessionDetail>();
const activeSessionId = ref<Id>();
const selectedTrajectoryId = ref<string>();
const previewFile = ref<SessionFile>();
const auditChatBody = ref<HTMLElement>();
const activeTurnId = ref<string>();

interface UserSessionBucket {
  items: AdminSessionItem[];
  total: number;
  pageNum: number;
  loading: boolean;
  loaded: boolean;
}

const userGroups = ref<AdminSessionUserGroup[]>([]);
const userTotal = ref(0);
const userPageNum = ref(1);
const usersLoading = ref(false);
const sidebarKeyword = ref('');
const expandedUsers = ref(new Set<string>());
const userBuckets = reactive<Record<string, UserSessionBucket>>({});

let detailRequestSeq = 0;
let userListRequestSeq = 0;
let sidebarSearchTimer: ReturnType<typeof setTimeout> | undefined;

const numberFmt = new Intl.NumberFormat('zh-CN');

function formatNumber(value?: number): string {
  return numberFmt.format(value || 0);
}

function userDisplay(row: { userId: Id; userName?: string; nickName?: string }): string {
  const nick = row.nickName?.trim();
  const account = row.userName?.trim();
  if (nick && account && nick !== account) return `${nick} (${account})`;
  return nick || account || String(row.userId);
}

function userKeyOf(userId: Id): string {
  return String(userId);
}

function userInitial(label: string): string {
  return (label.trim().charAt(0) || 'U').toUpperCase();
}

function statusTagType(status?: string): 'success' | 'warning' | 'info' | 'danger' {
  if (status === 'RUNNING') return 'warning';
  if (status === 'IDLE') return 'success';
  if (status === 'FAILED' || status === 'ERROR') return 'danger';
  return 'info';
}

function ensureBucket(userId: Id, expectedTotal?: number): UserSessionBucket {
  const key = userKeyOf(userId);
  if (!userBuckets[key]) {
    userBuckets[key] = {
      items: [],
      total: expectedTotal ?? 0,
      pageNum: 0,
      loading: false,
      loaded: false
    };
  }
  return userBuckets[key];
}

function resetUserBuckets() {
  for (const key of Object.keys(userBuckets)) {
    delete userBuckets[key];
  }
}

function isUserExpanded(userId: Id): boolean {
  return expandedUsers.value.has(userKeyOf(userId));
}

function toggleUserGroup(group: AdminSessionUserGroup) {
  const key = userKeyOf(group.userId);
  const next = new Set(expandedUsers.value);
  if (next.has(key)) {
    next.delete(key);
    expandedUsers.value = next;
    return;
  }
  next.add(key);
  expandedUsers.value = next;
  const bucket = ensureBucket(group.userId, group.sessionCount);
  if (!bucket.loaded && !bucket.loading) {
    void loadUserSessions(group, { append: false });
  }
}

function collapseAllUsers() {
  expandedUsers.value = new Set();
}

async function loadUserGroups(anchor?: AdminSessionItem, append = false) {
  const reqId = ++userListRequestSeq;
  usersLoading.value = true;
  try {
    const nextPage = append ? userPageNum.value + 1 : 1;
    const kw = sidebarKeyword.value.trim() || undefined;
    const { data } = await listAdminSessionUsers({
      pageNum: nextPage,
      pageSize: USER_PAGE_SIZE,
      keyword: kw
    });
    if (reqId !== userListRequestSeq) return;
    const incoming = data?.rows || [];
    userPageNum.value = nextPage;
    userTotal.value = data?.total || incoming.length;

    const merged = append ? [...userGroups.value] : [];
    const seen = new Set(merged.map(item => userKeyOf(item.userId)));
    for (const item of incoming) {
      const key = userKeyOf(item.userId);
      if (!seen.has(key)) {
        merged.push(item);
        seen.add(key);
      }
    }

    if (!append && anchor && !kw) {
      const anchorKey = userKeyOf(anchor.userId);
      const existingIdx = merged.findIndex(item => userKeyOf(item.userId) === anchorKey);
      if (existingIdx > 0) {
        const [found] = merged.splice(existingIdx, 1);
        merged.unshift(found);
      } else if (existingIdx < 0) {
        merged.unshift({
          userId: anchor.userId,
          userName: anchor.userName,
          nickName: anchor.nickName,
          sessionCount: 1,
          lastActiveTime: anchor.lastActiveTime || anchor.createTime,
          matchedByUser: false
        });
      }
    }
    userGroups.value = merged;

    if (!append && kw && merged.length > 0) {
      const firstGroup = merged[0];
      expandedUsers.value = new Set([userKeyOf(firstGroup.userId)]);
      void loadUserSessions(firstGroup, { append: false });
    }
  } finally {
    if (reqId === userListRequestSeq) {
      usersLoading.value = false;
    }
  }
}

async function loadUserSessions(
  group: Pick<AdminSessionUserGroup, 'userId' | 'sessionCount' | 'matchedByUser'>,
  options: { anchor?: AdminSessionItem; append: boolean }
) {
  const bucket = ensureBucket(group.userId, group.sessionCount);
  if (bucket.loading) return;
  bucket.loading = true;
  try {
    const nextPage = options.append ? bucket.pageNum + 1 : 1;
    const kw = sidebarKeyword.value.trim();
    const { data } = await listAdminSessions({
      pageNum: nextPage,
      pageSize: USER_SESSION_PAGE_SIZE,
      userId: group.userId,
      keyword: kw && !group.matchedByUser ? kw : undefined
    });
    const incoming = data?.rows || [];
    bucket.pageNum = nextPage;
    bucket.total = data?.total ?? incoming.length;
    bucket.loaded = true;

    const merged = options.append ? [...bucket.items] : [];
    const seen = new Set(merged.map(item => String(item.id)));
    for (const item of incoming) {
      if (!seen.has(String(item.id))) {
        merged.push(item);
        seen.add(String(item.id));
      }
    }
    if (!options.append && options.anchor && !seen.has(String(options.anchor.id))) {
      merged.unshift(options.anchor);
    }
    bucket.items = merged;

    // 同步用户分组上的准确总数
    const groupItem = userGroups.value.find(g => userKeyOf(g.userId) === userKeyOf(group.userId));
    if (groupItem && data?.total != null) {
      groupItem.sessionCount = data.total;
    }
  } finally {
    bucket.loading = false;
  }
}

watch(sidebarKeyword, () => {
  if (!detailOpen.value) return;
  clearTimeout(sidebarSearchTimer);
  sidebarSearchTimer = setTimeout(() => {
    resetUserBuckets();
    expandedUsers.value = new Set();
    const anchor = currentSession.value;
    if (!sidebarKeyword.value.trim() && anchor) {
      expandedUsers.value = new Set([userKeyOf(anchor.userId)]);
      void loadUserGroups(anchor, false);
      void loadUserSessions({ userId: anchor.userId, sessionCount: 1, matchedByUser: false }, { anchor, append: false });
    } else {
      void loadUserGroups(undefined, false);
    }
  }, 300);
});

const currentSession = computed<AdminSessionItem | undefined>(() => {
  if (detail.value?.session) return detail.value.session;
  if (activeSessionId.value == null) return undefined;
  for (const bucket of Object.values(userBuckets)) {
    const matched = bucket.items.find(item => String(item.id) === String(activeSessionId.value));
    if (matched) return matched;
  }
  return rows.value.find(item => String(item.id) === String(activeSessionId.value));
});

const auditMessages = computed<WorkspaceMessage[]>(() => {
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

const auditUserTurns = computed(() => auditMessages.value.filter(m => m.role.toUpperCase() === 'USER'));

const auditMessageArtifacts = computed(() => {
  const map = new Map<string, SessionFile[]>();
  const lastAssistant = auditMessages.value.toReversed().find(m => m.role.toUpperCase() === 'ASSISTANT');
  for (const file of (detail.value?.files || []).filter(f => f.direction === 'OUTPUT')) {
    const id = String(file.messageId ?? lastAssistant?.id ?? '');
    map.set(id, [...(map.get(id) || []), file]);
  }
  return map;
});

const auditTrajectory = computed(() => projectTrajectory(auditMessages.value));
const auditFileTree = computed(() => sandboxFileTree(detail.value?.files || []));

function inspectTrace(message: WorkspaceMessage, trace?: WorkspaceTrace) {
  const matched =
    auditTrajectory.value.find(record => trace && record.traceKey === trace.key) ||
    auditTrajectory.value.find(record => String(record.messageId) === String(message.id));
  selectedTrajectoryId.value = matched?.id;
  detailTab.value = 'trajectory';
}

function openAuditFilePreview(file: SessionFile) {
  previewFile.value = file;
  detailTab.value = 'files';
}

function selectFilesTab() {
  detailTab.value = 'files';
  if (!previewFile.value && detail.value?.files.length) {
    previewFile.value = detail.value.files[0];
  }
}

function locateAuditTurn(messageId: string) {
  activeTurnId.value = messageId;
  const el = auditChatBody.value?.querySelector<HTMLElement>(`[data-message-id="${messageId}"]`);
  el?.scrollIntoView({ behavior: 'smooth', block: 'start' });
}

function trackAuditScroll() {
  const body = auditChatBody.value;
  if (!body || !auditUserTurns.value.length) return;
  const top = body.getBoundingClientRect().top;
  const visibleTurn = auditUserTurns.value
    .toReversed()
    .find(turn => {
      const rect = body
        .querySelector<HTMLElement>(`[data-message-id="${String(turn.id)}"]`)
        ?.getBoundingClientRect();
      return rect ? rect.top <= top + 90 : false;
    });
  if (visibleTurn) activeTurnId.value = String(visibleTurn.id);
}

async function getList() {
  loading.value = true;
  try {
    const params: AdminSessionQuery = {
      ...query,
      keyword: query.keyword?.trim() || undefined,
      beginTime: dateRange.value?.[0] || undefined,
      endTime: dateRange.value?.[1] || undefined
    };
    const { data } = await listAdminSessions(params);
    rows.value = data?.rows || [];
    total.value = data?.total || 0;
  } finally {
    loading.value = false;
  }
}

function handleQuery() {
  query.pageNum = 1;
  void getList();
}

function resetQuery() {
  query.keyword = '';
  query.userId = undefined;
  userSearchKeyword.value = '';
  void loadUserOptions();
  query.sandboxStatus = undefined;
  query.incognito = undefined;
  dateRange.value = null;
  query.pageNum = 1;
  void getList();
}

function handleSelectionChange(selection: AdminSessionItem[]) {
  selectedIds.value = selection.map(item => item.id);
}

async function loadSessionDetail(id: Id) {
  const reqId = ++detailRequestSeq;
  activeSessionId.value = id;
  detailLoading.value = true;
  selectedTrajectoryId.value = undefined;
  previewFile.value = undefined;
  activeTurnId.value = undefined;
  try {
    const { data } = await getAdminSessionDetail(id);
    if (reqId !== detailRequestSeq) return;
    detail.value = data;
    if (detailTab.value === 'files' && data?.files.length) {
      previewFile.value = data.files[0];
    }
    await nextTick();
    if (auditChatBody.value) {
      auditChatBody.value.scrollTop = 0;
    }
    if (auditUserTurns.value.length) {
      activeTurnId.value = String(auditUserTurns.value[0].id);
    }
  } finally {
    if (reqId === detailRequestSeq) {
      detailLoading.value = false;
    }
  }
}

function selectAuditSession(session: AdminSessionItem) {
  if (String(activeSessionId.value) === String(session.id) && detail.value) return;
  detailTab.value = 'conversation';
  void loadSessionDetail(session.id);
}

async function openDetail(row: AdminSessionItem) {
  clearTimeout(sidebarSearchTimer);
  detailOpen.value = true;
  detailTab.value = 'conversation';
  sidebarKeyword.value = '';
  detail.value = undefined;
  previewFile.value = undefined;
  resetUserBuckets();
  expandedUsers.value = new Set([userKeyOf(row.userId)]);

  void loadUserGroups(row, false);
  void loadUserSessions({ userId: row.userId, sessionCount: 1, matchedByUser: false }, { anchor: row, append: false });
  await loadSessionDetail(row.id);
}

async function handleDelete(row?: AdminSessionItem) {
  const ids = row ? [row.id] : selectedIds.value;
  if (!ids.length) return;
  const label = row ? `会话「${row.title || row.id}」` : `选中的 ${ids.length} 条历史会话`;
  await proxy?.$modal.confirm(`确认删除${label}？删除后用户将无法在工作台看到该会话。`);
  await removeAdminSessions(ids);
  proxy?.$modal.msgSuccess('删除成功');
  if (detail.value && ids.map(String).includes(String(detail.value.session.id))) {
    detailOpen.value = false;
  }
  await getList();
}

onBeforeUnmount(() => {
  clearTimeout(sidebarSearchTimer);
  clearTimeout(userSearchTimer);
  ++userOptionsRequestSeq;
});

onMounted(() => {
  void getList();
  void loadUserOptions();
});
</script>

<template>
  <div class="p-2 admin-session-page">
    <transition
      :enter-active-class="animateConfig.searchAnimate.enter"
      :leave-active-class="animateConfig.searchAnimate.leave"
    >
      <div v-show="showSearch" class="mb-[10px]">
        <el-card shadow="hover">
          <el-form :model="query" :inline="true" class="session-search-form">
            <el-form-item label="关键词">
              <el-input
                v-model="query.keyword"
                placeholder="搜索会话标题或消息正文"
                clearable
                style="width: 220px"
                @keyup.enter="handleQuery"
              />
            </el-form-item>
            <el-form-item label="所属用户">
              <el-select
                v-model="query.userId"
                placeholder="请选择或搜索用户昵称"
                filterable
                remote
                clearable
                remote-show-suffix
                :reserve-keyword="false"
                :loading="userOptionsLoading"
                :remote-method="searchUserOptions"
                style="width: 220px"
                @visible-change="$event && loadUserOptions(userSearchKeyword)"
                @clear="
                  query.userId = undefined;
                  userSearchKeyword = '';
                  loadUserOptions();
                "
              >
                <el-option
                  v-for="opt in userOptions"
                  :key="opt.userId"
                  :label="opt.nickName || opt.userName || String(opt.userId)"
                  :value="opt.userId"
                >
                  <span>{{ opt.nickName || opt.userName || String(opt.userId) }}</span>
                  <small class="user-option-account">{{ opt.userName }} · {{ opt.sessionCount }} 个会话</small>
                </el-option>
              </el-select>
            </el-form-item>
            <el-form-item label="状态">
              <el-select v-model="query.sandboxStatus" placeholder="全部状态" clearable style="width: 130px">
                <el-option label="空闲 (IDLE)" value="IDLE" />
                <el-option label="运行中 (RUNNING)" value="RUNNING" />
                <el-option label="已停止 (STOPPED)" value="STOPPED" />
              </el-select>
            </el-form-item>
            <el-form-item label="模式">
              <el-select v-model="query.incognito" placeholder="全部模式" clearable style="width: 120px">
                <el-option label="普通会话" value="0" />
                <el-option label="无痕会话" value="1" />
              </el-select>
            </el-form-item>
            <el-form-item label="活跃时间">
              <el-date-picker
                v-model="dateRange"
                type="daterange"
                value-format="YYYY-MM-DD"
                range-separator="至"
                start-placeholder="开始日期"
                end-placeholder="结束日期"
                style="width: 240px"
              />
            </el-form-item>
            <el-form-item>
              <el-button type="primary" icon="Search" @click="handleQuery">搜索</el-button>
              <el-button icon="Refresh" @click="resetQuery">重置</el-button>
            </el-form-item>
          </el-form>
        </el-card>
      </div>
    </transition>

    <el-card shadow="hover">
      <template #header>
        <div class="toolbar-row">
          <div class="toolbar-left">
            <el-button
              v-hasPermi="['multiAgent:session:remove']"
              type="danger"
              plain
              icon="Delete"
              :disabled="!selectedIds.length"
              @click="handleDelete()"
            >
              批量删除
            </el-button>
            <span class="toolbar-summary">共 {{ formatNumber(total) }} 条历史会话（仅管理员可见）</span>
          </div>
          <right-toolbar v-model:show-search="showSearch" @query-table="getList" />
        </div>
      </template>

      <el-table v-loading="loading" :data="rows" border @selection-change="handleSelectionChange">
        <el-table-column type="selection" width="48" align="center" />
        <el-table-column label="会话标题" min-width="220" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="title-cell">
              <el-button link type="primary" class="title-link" @click="openDetail(row as AdminSessionItem)">
                {{ row.title || '未命名会话' }}
              </el-button>
              <el-tag v-if="row.incognito === '1'" size="small" type="info" effect="plain">无痕</el-tag>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="所属用户" min-width="150" show-overflow-tooltip>
          <template #default="{ row }">
            <span :title="row.userName && row.userName !== row.nickName ? row.userName : undefined">
              {{ row.nickName || row.userName || '—' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="主脑 Agent" prop="mainAgentName" min-width="130" show-overflow-tooltip />
        <el-table-column label="消息数" prop="messageCount" width="88" align="right">
          <template #default="{ row }">{{ formatNumber(row.messageCount) }}</template>
        </el-table-column>
        <el-table-column label="Token 用量" width="118" align="right">
          <template #default="{ row }">{{ formatNumber(row.totalTokens) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="102" align="center">
          <template #default="{ row }">
            <el-tag :type="statusTagType(row.sandboxStatus)" size="small">{{ row.sandboxStatus || 'IDLE' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="最近活跃" prop="lastActiveTime" width="168" align="center" />
        <el-table-column label="创建时间" prop="createTime" width="168" align="center" />
        <el-table-column label="操作" width="140" align="center" fixed="right">
          <template #default="{ row }">
            <el-button
              v-hasPermi="['multiAgent:session:query']"
              link
              type="primary"
              @click="openDetail(row as AdminSessionItem)"
            >
              查看详情
            </el-button>
            <el-button
              v-hasPermi="['multiAgent:session:remove']"
              link
              type="danger"
              :disabled="row.sandboxStatus === 'RUNNING'"
              @click="handleDelete(row as AdminSessionItem)"
            >
              删除
            </el-button>
          </template>
        </el-table-column>
      </el-table>

      <pagination
        v-show="total > 0"
        v-model:page="query.pageNum"
        v-model:limit="query.pageSize"
        :total="total"
        @pagination="getList"
      />
    </el-card>

    <el-dialog
      v-model="detailOpen"
      width="min(1340px, 92vw)"
      top="4vh"
      :show-close="false"
      class="admin-audit-dialog"
      append-to-body
      destroy-on-close
    >
      <div class="dsh-workspace-root admin-audit-workspace">
        <aside class="dsh-sidebar admin-audit-sidebar" aria-label="按用户分组的历史会话">
          <div class="dsh-brand-row">
            <div class="dsh-brand">
              <HarnessMark :size="20" />
              <span>历史会话</span>
              <b class="dsh-harness-badge">AUDIT</b>
            </div>
            <button
              v-if="expandedUsers.size > 0"
              type="button"
              class="dsh-icon-button admin-fold-all-btn"
              title="折叠全部用户分组"
              aria-label="折叠全部用户分组"
              @click="collapseAllUsers"
            >
              <WorkspaceIcon name="chevron" :size="14" class="expanded" />
            </button>
          </div>

          <label class="dsh-session-search admin-audit-search">
            <WorkspaceIcon name="search" :size="13" />
            <input
              v-model="sidebarKeyword"
              placeholder="搜索用户或会话内容…"
              aria-label="搜索用户或会话内容"
            />
            <button
              v-if="sidebarKeyword"
              type="button"
              class="admin-search-clear"
              aria-label="清空筛选"
              @click="sidebarKeyword = ''"
            >
              <WorkspaceIcon name="close" :size="11" />
            </button>
          </label>

          <div class="dsh-sidebar-scroll">
            <div v-if="usersLoading && !userGroups.length" class="dsh-sidebar-empty">正在加载用户分组…</div>
            <template v-else-if="userGroups.length">
              <section v-for="group in userGroups" :key="group.userId" class="dsh-workspace-group">
                <button
                  type="button"
                  class="dsh-group-heading admin-user-heading"
                  :aria-expanded="isUserExpanded(group.userId)"
                  @click="toggleUserGroup(group)"
                >
                  <WorkspaceIcon name="chevron" :size="12" :class="{ expanded: isUserExpanded(group.userId) }" />
                  <span class="admin-user-avatar" aria-hidden="true">{{ userInitial(userDisplay(group)) }}</span>
                  <strong :title="userDisplay(group)">{{ userDisplay(group) }}</strong>
                  <small>{{ formatNumber(group.sessionCount) }}</small>
                </button>
                <template v-if="isUserExpanded(group.userId)">
                  <div
                    v-if="userBuckets[userKeyOf(group.userId)]?.loading && !userBuckets[userKeyOf(group.userId)]?.items.length"
                    class="admin-group-loading"
                  >
                    正在加载会话…
                  </div>
                  <template v-else>
                    <div
                      v-for="session in userBuckets[userKeyOf(group.userId)]?.items || []"
                      :key="session.id"
                      class="dsh-session-item"
                      :class="{ active: String(activeSessionId) === String(session.id) }"
                    >
                      <button
                        type="button"
                        class="dsh-session-link"
                        :title="session.title || '未命名会话'"
                        @click="selectAuditSession(session)"
                      >
                        {{ session.title || '未命名会话' }}
                      </button>
                      <span
                        v-if="session.incognito === '1'"
                        class="dsh-incognito-marker"
                        title="无痕会话"
                        aria-label="无痕会话"
                      >
                        <WorkspaceIcon name="shield" :size="12" />
                      </span>
                      <span class="dsh-session-time" :title="session.lastActiveTime || session.createTime">
                        {{ relativeSessionTime(session.lastActiveTime || session.createTime) }}
                      </span>
                    </div>
                    <button
                      v-if="
                        userBuckets[userKeyOf(group.userId)] &&
                        userBuckets[userKeyOf(group.userId)].items.length < userBuckets[userKeyOf(group.userId)].total
                      "
                      type="button"
                      class="admin-user-more"
                      :disabled="userBuckets[userKeyOf(group.userId)].loading"
                      @click="loadUserSessions(group, { append: true })"
                    >
                      {{
                        userBuckets[userKeyOf(group.userId)].loading
                          ? '加载中…'
                          : `加载更多（${userBuckets[userKeyOf(group.userId)].items.length} / ${userBuckets[userKeyOf(group.userId)].total}）`
                      }}
                    </button>
                  </template>
                </template>
              </section>

              <button
                v-if="userGroups.length < userTotal"
                type="button"
                class="admin-load-more"
                :disabled="usersLoading"
                @click="loadUserGroups(undefined, true)"
              >
                {{ usersLoading ? '加载中…' : `加载更多用户（${userGroups.length} / ${userTotal}）` }}
              </button>
            </template>
            <div v-else class="dsh-sidebar-empty">暂无匹配的用户或会话</div>
          </div>

          <footer class="dsh-sidebar-footer admin-audit-footer">
            <span>共 {{ formatNumber(userTotal) }} 位用户 · 按需分页加载</span>
          </footer>
        </aside>

        <main class="dsh-conversation admin-audit-main">
          <header class="dsh-conversation-header dsh-session-header admin-audit-header">
            <div class="dsh-session-title-line">
              <div class="dsh-header-leading">
                <span class="dsh-session-title admin-audit-title" :title="currentSession?.title || '历史会话详情'">
                  {{ currentSession?.title || '历史会话详情' }}
                </span>
                <span v-if="currentSession?.mainAgentName" class="dsh-agent-badge">
                  {{ currentSession.mainAgentName }}
                </span>
                <span v-if="currentSession?.incognito === '1'" class="dsh-incognito-label">
                  <WorkspaceIcon name="shield" :size="12" />
                  无痕会话
                </span>
              </div>
              <div class="dsh-header-trailing">
                <div v-if="currentSession" class="admin-audit-meta-chips">
                  <span>{{ userDisplay(currentSession) }}</span>
                  <i aria-hidden="true" />
                  <span>{{ formatNumber(currentSession.messageCount) }} 条消息</span>
                  <i aria-hidden="true" />
                  <span>{{ formatNumber(currentSession.totalTokens) }} tok</span>
                  <template v-if="currentSession.lastActiveTime">
                    <i aria-hidden="true" />
                    <span>{{ currentSession.lastActiveTime }}</span>
                  </template>
                </div>
                <span class="admin-audit-badge">只读审计</span>
                <button
                  type="button"
                  class="dsh-icon-button"
                  aria-label="关闭弹窗"
                  title="关闭"
                  @click="detailOpen = false"
                >
                  <WorkspaceIcon name="close" :size="16" />
                </button>
              </div>
            </div>

            <nav class="dsh-view-tabs" role="tablist" aria-label="会话视图">
              <button
                type="button"
                role="tab"
                :aria-selected="detailTab === 'conversation'"
                @click="detailTab = 'conversation'"
              >
                对话
              </button>
              <button
                type="button"
                role="tab"
                :aria-selected="detailTab === 'trajectory'"
                @click="detailTab = 'trajectory'"
              >
                轨迹 ({{ auditTrajectory.length }})
              </button>
              <button
                type="button"
                role="tab"
                :aria-selected="detailTab === 'files'"
                @click="selectFilesTab"
              >
                文件 ({{ detail?.files.length || 0 }})
              </button>
            </nav>
          </header>

          <div v-if="detailLoading" class="dsh-chat-loading" role="status">正在加载会话详情…</div>
          <div v-else-if="detail" class="dsh-view-body">
            <div v-show="detailTab === 'conversation'" class="dsh-chat-frame">
              <div
                ref="auditChatBody"
                class="dsh-chat-scroll"
                role="log"
                aria-label="历史会话消息"
                tabindex="0"
                @scroll="trackAuditScroll"
              >
                <div v-if="auditMessages.length" class="dsh-chat-column">
                  <ConversationMessage
                    v-for="(message, index) in auditMessages"
                    :key="message.id"
                    :data-message-id="String(message.id)"
                    :message="message"
                    :artifacts="auditMessageArtifacts.get(String(message.id)) || []"
                    :disabled="true"
                    :readonly="true"
                    :file-downloader="downloadAdminSessionFile"
                    :model-name="detail.session.mainAgentName"
                    :session-files="detail.files"
                    :paired-traces="
                      message.role.toUpperCase() === 'USER' &&
                      auditMessages[index + 1]?.role.toUpperCase() === 'ASSISTANT'
                        ? auditMessages[index + 1].traces
                        : undefined
                    "
                    @preview="openAuditFilePreview"
                    @inspect="inspectTrace"
                  />
                </div>
                <div v-else class="dsh-chat-loading">该会话暂无消息记录</div>
              </div>
              <TurnNavigator
                v-if="auditUserTurns.length > 1"
                :turns="auditUserTurns"
                :messages="auditMessages"
                :active-id="activeTurnId"
                @select="locateAuditTurn"
              />
            </div>

            <TrajectoryView
              v-show="detailTab === 'trajectory'"
              :records="auditTrajectory"
              :selected-id="selectedTrajectoryId"
              @select="selectedTrajectoryId = $event.id"
            />

            <div v-show="detailTab === 'files'" class="admin-audit-files-split">
              <template v-if="detail.files.length">
                <div class="admin-audit-file-tree">
                  <div class="admin-file-tree-header">工作区文件（{{ detail.files.length }}）</div>
                  <div class="admin-file-tree-scroll">
                    <SandboxFileTree
                      :nodes="auditFileTree"
                      :selected-id="previewFile ? String(previewFile.id) : undefined"
                      @select="previewFile = $event"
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
      </div>
    </el-dialog>
  </div>
</template>

<style scoped lang="scss">
.toolbar-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.user-option-account {
  margin-left: 12px;
  color: var(--el-text-color-secondary);
}
.toolbar-left {
  display: flex;
  align-items: center;
  gap: 12px;
}
.toolbar-summary {
  font-size: 12px;
  color: #64748b;
}
.title-cell {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 100%;
}
.title-link {
  justify-content: flex-start;
  overflow: hidden;
  text-overflow: ellipsis;
}
</style>

<style lang="scss">
.admin-audit-dialog.el-dialog {
  --el-dialog-padding-primary: 0;
  height: min(88vh, 860px);
  margin-bottom: 0;
  border-radius: 16px;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  box-shadow: 0 24px 64px rgba(15, 23, 42, 0.24);
}
.admin-audit-dialog .el-dialog__header {
  display: none !important;
}
.admin-audit-dialog .el-dialog__body {
  flex: 1;
  min-height: 0;
  max-height: none !important;
  padding: 0 !important;
  overflow: hidden;
}

/* Override dsh-workspace-root fixed full-viewport shell cleanly inside the modal. */
.admin-audit-dialog .dsh-workspace-root.admin-audit-workspace {
  --dsh-sidebar-width: 284px;
  --dsh-chat-content-width: clamp(600px, 78%, 820px);
  position: relative;
  inset: auto;
  z-index: 1;
  display: grid;
  grid-template-columns: 284px minmax(0, 1fr);
  width: 100%;
  height: 100%;
  border-radius: 16px;
  overflow: hidden;
}

.admin-audit-dialog .dsh-workspace-root.admin-audit-workspace > .admin-audit-sidebar {
  position: static;
  transform: none;
  width: 284px;
  height: 100%;
  min-height: 0;
  border-right: 1px solid var(--dsw-alias-border-l2);
}

.admin-audit-dialog .admin-audit-search {
  margin: 0 4px 8px;
}

.admin-audit-dialog .admin-fold-all-btn svg {
  transition: transform 0.15s ease;
}
.admin-audit-dialog .admin-fold-all-btn svg.expanded {
  transform: rotate(90deg);
}

.admin-audit-dialog .admin-search-clear {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  padding: 0;
  border: 0;
  border-radius: 999px;
  background: transparent;
  color: var(--dsw-alias-label-tertiary);
}
.admin-audit-dialog .admin-search-clear:hover {
  background: var(--dsw-alias-interactive-bg-hover);
  color: var(--dsw-alias-label-primary);
}

.admin-audit-dialog .admin-user-heading {
  gap: 7px;
  padding-top: 7px;
  padding-bottom: 7px;
}

.admin-audit-dialog .admin-user-avatar {
  display: inline-flex;
  flex: none;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  border-radius: 999px;
  background: rgba(65, 118, 230, 0.12);
  color: #3b6cd9;
  font-size: 10px;
  font-weight: 600;
  line-height: 1;
}

.admin-audit-dialog .admin-group-loading {
  padding: 6px 8px 6px 28px;
  font-size: 12px;
  color: var(--dsw-alias-label-tertiary);
}

.admin-audit-dialog .admin-user-more {
  display: block;
  width: 100%;
  padding: 5px 8px 5px 28px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: #4176e6;
  font-size: 11px;
  text-align: left;
  transition: background 0.14s ease;
}
.admin-audit-dialog .admin-user-more:hover:not(:disabled) {
  background: var(--dsw-alias-interactive-bg-hover);
}

.admin-audit-dialog .admin-audit-sidebar .dsh-session-item:hover .dsh-session-time,
.admin-audit-dialog .admin-audit-sidebar .dsh-session-item:focus-within .dsh-session-time {
  display: inline;
  opacity: 1;
}

.admin-audit-dialog .admin-load-more {
  display: block;
  width: calc(100% - 16px);
  margin: 8px 8px 4px;
  padding: 6px 10px;
  border: 1px solid var(--dsw-alias-border-l2);
  border-radius: 8px;
  background: var(--dsw-alias-bg-base);
  color: var(--dsw-alias-label-secondary);
  font-size: 12px;
  transition: background 0.15s ease;
}
.admin-audit-dialog .admin-load-more:hover:not(:disabled) {
  background: var(--dsw-alias-interactive-bg-hover);
  color: var(--dsw-alias-label-primary);
}

.admin-audit-dialog .admin-audit-footer {
  padding: 10px 14px;
  border-top: 1px solid var(--dsw-alias-border-l1);
  font-size: 12px;
  color: var(--dsw-alias-label-tertiary);
}

.admin-audit-dialog .admin-audit-main {
  height: 100%;
  min-width: 0;
  min-height: 0;
}

.admin-audit-dialog .admin-audit-title {
  max-width: 340px;
  cursor: default;
}

.admin-audit-dialog .admin-audit-meta-chips {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 11px;
  color: var(--dsw-alias-label-tertiary);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.admin-audit-dialog .admin-audit-meta-chips i {
  display: inline-block;
  width: 3px;
  height: 3px;
  border-radius: 999px;
  background: var(--dsw-alias-border-l4);
}

.admin-audit-dialog .admin-audit-badge {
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

.admin-audit-dialog .dsh-view-body {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
  overflow: hidden;
}

.admin-audit-dialog .admin-audit-files-split {
  display: flex;
  flex: 1;
  min-height: 0;
  overflow: hidden;
}

.admin-audit-dialog .admin-audit-file-tree {
  display: flex;
  flex-direction: column;
  width: 248px;
  flex: none;
  min-height: 0;
  border-right: 1px solid var(--dsw-alias-border-l2);
  background: var(--dsw-alias-bg-module-platform);
}

.admin-audit-dialog .admin-file-tree-header {
  flex: none;
  padding: 10px 14px;
  border-bottom: 1px solid var(--dsw-alias-border-l1);
  font-size: 12px;
  font-weight: 600;
  color: var(--dsw-alias-label-secondary);
}

.admin-audit-dialog .admin-file-tree-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 8px 6px;
}

.admin-audit-dialog .admin-audit-file-preview {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-width: 0;
  min-height: 0;
  overflow: hidden;
  background: var(--dsw-alias-bg-base);
}

.admin-audit-dialog .admin-audit-file-preview > .dsh-file-preview {
  flex: 1;
  height: 100%;
  min-height: 0;
}

@media (max-width: 960px) {
  .admin-audit-dialog .dsh-workspace-root.admin-audit-workspace {
    grid-template-columns: 220px minmax(0, 1fr);
  }
  .admin-audit-dialog .dsh-workspace-root.admin-audit-workspace > .admin-audit-sidebar {
    width: 220px;
  }
  .admin-audit-dialog .admin-audit-meta-chips {
    display: none;
  }
  .admin-audit-dialog .admin-audit-file-tree {
    width: 196px;
  }
}
</style>
