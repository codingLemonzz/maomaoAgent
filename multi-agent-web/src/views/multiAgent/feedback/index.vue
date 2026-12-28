<script setup lang="ts">
import { ElMessage } from 'element-plus';
import { onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import { listAdminSessionUsers, type AdminSessionUserGroup } from '@/api/multiAgent/adminSession';
import {
  BADCASE_REASON_TAGS,
  getFeedbackStats,
  handleFeedback,
  listFeedbackAdmin,
  type FeedbackQuery,
  type FeedbackRecord,
  type FeedbackStats,
  type FeedbackStatus
} from '@/api/multiAgent/feedback';
import type { Id } from '@/api/multiAgent/types';
import AdminSessionViewerDialog from '../components/AdminSessionViewerDialog.vue';
import WorkspaceIcon from '../workspace/components/WorkspaceIcon.vue';

defineOptions({ name: 'MultiAgentFeedback' });

const loading = ref(false);
const statsLoading = ref(false);
const dateRange = ref<[string, string] | null>(null);
const stats = ref<FeedbackStats>();
const rows = ref<FeedbackRecord[]>([]);
const total = ref(0);

const query = reactive<{
  pageNum: number;
  pageSize: number;
  rating: string;
  status: string;
  reasonTag: string;
  userId?: Id;
}>({
  pageNum: 1,
  pageSize: 20,
  rating: '',
  status: '',
  reasonTag: '',
  userId: undefined
});

const userOptions = ref<AdminSessionUserGroup[]>([]);
const userOptionsLoading = ref(false);
let userSearchTimer: ReturnType<typeof setTimeout> | undefined;
let userSearchSeq = 0;

function userOptionLabel(row: { userId: Id; nickName?: string; userName?: string }): string {
  const nick = row.nickName?.trim();
  const account = row.userName?.trim();
  if (nick && account && nick !== account) return `${nick} (${account})`;
  return nick || account || `用户 #${row.userId}`;
}

async function loadUserOptions(keyword = '') {
  clearTimeout(userSearchTimer);
  const seq = ++userSearchSeq;
  userOptionsLoading.value = true;
  try {
    const { data } = await listAdminSessionUsers({
      pageNum: 1,
      pageSize: 50,
      keyword: keyword.trim() || undefined
    });
    if (seq !== userSearchSeq) return;
    const list = data?.rows || [];
    const current = userOptions.value.find(item => String(item.userId) === String(query.userId));
    userOptions.value =
      current && !list.some(item => String(item.userId) === String(current.userId)) ? [current, ...list] : list;
  } catch {
    if (seq === userSearchSeq) userOptions.value = [];
  } finally {
    if (seq === userSearchSeq) userOptionsLoading.value = false;
  }
}

function searchUsers(keyword: string) {
  clearTimeout(userSearchTimer);
  ++userSearchSeq;
  userOptionsLoading.value = true;
  userSearchTimer = setTimeout(() => void loadUserOptions(keyword), 220);
}

function handleUserDropdownVisible(visible: boolean) {
  if (visible && !userOptions.value.length) {
    void loadUserOptions('');
  }
}

const sessionViewerRef = ref<InstanceType<typeof AdminSessionViewerDialog>>();
const activeRecord = ref<FeedbackRecord>();
const asideSaving = ref(false);
const asideForm = reactive<{
  status: FeedbackStatus;
  handleNote: string;
}>({
  status: 'RESOLVED',
  handleNote: ''
});

const HANDLE_STATUS_OPTIONS: Array<{
  value: FeedbackStatus;
  label: string;
  desc: string;
  tone: 'success' | 'muted' | 'warn';
}> = [
  { value: 'RESOLVED', label: '已解决', desc: '已定位并优化', tone: 'success' },
  { value: 'IGNORED', label: '已忽略', desc: '非问题或误报', tone: 'muted' },
  { value: 'OPEN', label: '重新打开', desc: '恢复为待处理', tone: 'warn' }
];

const handleVisible = ref(false);
const handleSaving = ref(false);
const handleForm = reactive<{
  id: string;
  status: FeedbackStatus;
  handleNote: string;
}>({
  id: '',
  status: 'RESOLVED',
  handleNote: ''
});

function buildParams(): FeedbackQuery {
  return {
    pageNum: query.pageNum,
    pageSize: query.pageSize,
    rating: query.rating || undefined,
    status: query.status || undefined,
    reasonTag: query.reasonTag || undefined,
    userId: query.userId,
    beginDate: dateRange.value?.[0] || undefined,
    endDate: dateRange.value?.[1] || undefined
  };
}

async function loadStats() {
  statsLoading.value = true;
  try {
    const { data } = await getFeedbackStats(buildParams());
    stats.value = data;
  } finally {
    statsLoading.value = false;
  }
}

async function loadList() {
  loading.value = true;
  try {
    const { data } = await listFeedbackAdmin(buildParams());
    rows.value = data?.rows || [];
    total.value = Number(data?.total || 0);
  } finally {
    loading.value = false;
  }
}

function reloadAll() {
  query.pageNum = 1;
  void Promise.all([loadStats(), loadList()]);
}

function resetFilters() {
  query.rating = '';
  query.status = '';
  query.reasonTag = '';
  query.userId = undefined;
  dateRange.value = null;
  void loadUserOptions('');
  reloadAll();
}

function filterByReason(tag: string) {
  query.rating = 'DOWN';
  query.reasonTag = query.reasonTag === tag ? '' : tag;
  reloadAll();
}

function openDetail(row: FeedbackRecord) {
  activeRecord.value = row;
  asideForm.status = row.status;
  asideForm.handleNote = row.handleNote || '';
  void sessionViewerRef.value?.open(row.sessionId, {
    focusMessageId: row.messageId,
    focusTone: row.rating === 'DOWN' ? 'down' : 'up',
    focusLabel: row.rating === 'DOWN' ? '当前点踩 Badcase 回答' : '当前点赞回答'
  });
}

async function saveAsideHandle() {
  if (!activeRecord.value) return;
  asideSaving.value = true;
  try {
    const { data } = await handleFeedback(activeRecord.value.id, {
      status: asideForm.status,
      handleNote: asideForm.handleNote.trim()
    });
    if (data) {
      activeRecord.value = data;
      asideForm.status = data.status;
      asideForm.handleNote = data.handleNote || '';
    }
    ElMessage.success('处理结果已保存');
    void Promise.all([loadStats(), loadList()]);
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '保存失败');
  } finally {
    asideSaving.value = false;
  }
}

function openHandle(row: FeedbackRecord) {
  handleForm.id = row.id;
  handleForm.status = row.status === 'OPEN' ? 'RESOLVED' : row.status;
  handleForm.handleNote = row.handleNote || '';
  handleVisible.value = true;
}

async function submitHandle() {
  if (!handleForm.id) return;
  handleSaving.value = true;
  try {
    const { data } = await handleFeedback(handleForm.id, {
      status: handleForm.status,
      handleNote: handleForm.handleNote.trim()
    });
    if (data && activeRecord.value?.id === data.id) {
      activeRecord.value = data;
    }
    handleVisible.value = false;
    ElMessage.success('反馈状态已更新');
    void Promise.all([loadStats(), loadList()]);
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '保存失败');
  } finally {
    handleSaving.value = false;
  }
}

function statusLabel(status: FeedbackStatus): string {
  if (status === 'RESOLVED') return '已解决';
  if (status === 'IGNORED') return '已忽略';
  return '待处理';
}

function statusType(status: FeedbackStatus): 'success' | 'info' | 'warning' {
  if (status === 'RESOLVED') return 'success';
  if (status === 'IGNORED') return 'info';
  return 'warning';
}

onMounted(() => {
  void Promise.all([loadStats(), loadList(), loadUserOptions('')]);
});
onBeforeUnmount(() => {
  clearTimeout(userSearchTimer);
});
</script>

<template>
  <div class="feedback-page">
    <!-- 顶部筛选项：简洁双行排版 -->
    <section class="panel-card toolbar-card">
      <div class="toolbar-row">
        <div class="toolbar-field">
          <span class="field-label">评价类型</span>
          <el-select v-model="query.rating" clearable placeholder="全部评价" style="width: 132px" @change="reloadAll">
            <el-option label="点踩 (Badcase)" value="DOWN" />
            <el-option label="点赞 (好评)" value="UP" />
          </el-select>
        </div>
        <div class="toolbar-field">
          <span class="field-label">处理状态</span>
          <el-select v-model="query.status" clearable placeholder="全部状态" style="width: 132px" @change="reloadAll">
            <el-option label="待处理" value="OPEN" />
            <el-option label="已解决" value="RESOLVED" />
            <el-option label="已忽略" value="IGNORED" />
          </el-select>
        </div>
        <div class="toolbar-field">
          <span class="field-label">原因标签</span>
          <el-select v-model="query.reasonTag" clearable placeholder="全部原因" style="width: 156px" @change="reloadAll">
            <el-option v-for="tag in BADCASE_REASON_TAGS" :key="tag" :label="tag" :value="tag" />
          </el-select>
        </div>
        <div class="toolbar-field">
          <span class="field-label">评价用户</span>
          <el-select
            v-model="query.userId"
            filterable
            remote
            clearable
            reserve-keyword
            placeholder="选择或搜索用户昵称"
            :remote-method="searchUsers"
            :loading="userOptionsLoading"
            style="width: 196px"
            @visible-change="handleUserDropdownVisible"
            @change="reloadAll"
            @clear="
              loadUserOptions('');
              reloadAll();
            "
          >
            <el-option
              v-for="item in userOptions"
              :key="item.userId"
              :label="userOptionLabel(item)"
              :value="item.userId"
            />
          </el-select>
        </div>
        <div class="toolbar-field">
          <span class="field-label">时间范围</span>
          <el-date-picker
            v-model="dateRange"
            type="daterange"
            value-format="YYYY-MM-DD"
            start-placeholder="开始日期"
            end-placeholder="结束日期"
            style="width: 240px"
            @change="reloadAll"
          />
        </div>
        <div class="toolbar-actions">
          <el-button type="primary" @click="reloadAll">查询</el-button>
          <el-button @click="resetFilters">重置</el-button>
        </div>
      </div>
    </section>

    <!-- KPI 汇总卡片 -->
    <section v-loading="statsLoading" class="kpi-grid">
      <div class="kpi-card">
        <span class="kpi-label">总评价数</span>
        <strong class="kpi-value">{{ stats?.totalCount ?? 0 }}</strong>
        <span class="kpi-sub">点赞 {{ stats?.totalUp ?? 0 }} / 点踩 {{ stats?.totalDown ?? 0 }}</span>
      </div>
      <div class="kpi-card is-positive">
        <span class="kpi-label">回答满意度</span>
        <strong class="kpi-value">{{ (stats?.satisfactionRate ?? 0).toFixed(1) }}%</strong>
        <span class="kpi-sub">点赞占总评价比例</span>
      </div>
      <div class="kpi-card is-warn">
        <span class="kpi-label">待处理 Badcase</span>
        <strong class="kpi-value">{{ stats?.openBadcase ?? 0 }}</strong>
        <span class="kpi-sub">需定位提示词、技能或模型问题</span>
      </div>
      <div class="kpi-card">
        <span class="kpi-label">已闭环解决</span>
        <strong class="kpi-value">{{ stats?.resolvedBadcase ?? 0 }}</strong>
        <span class="kpi-sub">已忽略 {{ stats?.ignoredBadcase ?? 0 }} 条</span>
      </div>
    </section>

    <!-- 高频问题分布条 -->
    <section v-if="stats?.topReasons?.length" class="panel-card reason-bar">
      <span class="reason-bar-title">高频点踩归因：</span>
      <button
        v-for="item in stats.topReasons"
        :key="item.tag"
        type="button"
        class="reason-pill"
        :class="{ active: query.reasonTag === item.tag }"
        @click="filterByReason(item.tag)"
      >
        <span>{{ item.tag }}</span>
        <strong>{{ item.count }}</strong>
      </button>
    </section>

    <!-- 反馈明细列表 -->
    <section class="panel-card table-card">
      <el-table v-loading="loading" :data="rows" border stripe style="width: 100%">
        <el-table-column label="评价" width="90" align="center">
          <template #default="{ row }">
            <el-tag :type="row.rating === 'UP' ? 'success' : 'danger'" effect="light" size="small">
              {{ row.rating === 'UP' ? '点赞' : '点踩' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="评价人 / 部门" min-width="150" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="user-cell">
              <strong>{{ row.nickName || row.userName || `用户 #${row.userId}` }}</strong>
              <small>{{ row.deptName || '未分配部门' }}</small>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="用户提问与会话" min-width="220">
          <template #default="{ row }">
            <div class="qa-cell">
              <div class="qa-session">{{ row.sessionTitle || `会话 #${row.sessionId}` }}</div>
              <div class="qa-question">{{ row.userQuestion || '—' }}</div>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="归因标签与说明" min-width="220">
          <template #default="{ row }">
            <div v-if="row.reasonTags?.length" class="tag-list">
              <el-tag v-for="tag in row.reasonTags" :key="tag" size="small" type="info" effect="plain">{{ tag }}</el-tag>
            </div>
            <div v-if="row.comment" class="comment-text">{{ row.comment }}</div>
            <span v-if="!row.reasonTags?.length && !row.comment" class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="处理状态" width="108" align="center">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" size="small" effect="light">
              {{ statusLabel(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="createTime" label="提交时间" width="168" />
        <el-table-column label="操作" width="150" fixed="right" align="center">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row as FeedbackRecord)">查看详情</el-button>
            <el-button v-if="row.rating === 'DOWN'" link type="primary" @click="openHandle(row as FeedbackRecord)">处理</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="table-pager">
        <el-pagination
          v-model:current-page="query.pageNum"
          v-model:page-size="query.pageSize"
          :total="total"
          :page-sizes="[10, 20, 50]"
          layout="total, sizes, prev, pager, next"
          @size-change="loadList"
          @current-change="loadList"
        />
      </div>
    </section>

    <!-- 复用历史会话管理原样 AI 工作台只读审计视图 + 右侧极简反馈处理属性栏 -->
    <AdminSessionViewerDialog ref="sessionViewerRef">
      <template #aside="{ close }">
        <div v-if="activeRecord" class="aside-panel">
          <header class="aside-head">
            <div class="aside-head-title">
              <h3>反馈详情</h3>
              <span class="aside-status-pill" :class="`is-${activeRecord.status.toLowerCase()}`">
                <i />
                {{ statusLabel(activeRecord.status) }}
              </span>
            </div>
            <button type="button" class="aside-close-btn" aria-label="关闭弹窗" title="关闭" @click="close">
              <WorkspaceIcon name="close" :size="15" />
            </button>
          </header>

          <div class="aside-body">
            <section class="aside-section">
              <div class="aside-kv">
                <span>评价类型</span>
                <strong class="aside-rating" :class="activeRecord.rating === 'DOWN' ? 'is-down' : 'is-up'">
                  <WorkspaceIcon :name="activeRecord.rating === 'DOWN' ? 'thumb-down-filled' : 'thumb-up-filled'" :size="13" />
                  {{ activeRecord.rating === 'DOWN' ? '点踩 · Badcase' : '点赞 · 好评' }}
                </strong>
              </div>
              <div class="aside-kv">
                <span>评价人</span>
                <strong>{{ activeRecord.nickName || activeRecord.userName || `用户 #${activeRecord.userId}` }}</strong>
              </div>
              <div class="aside-kv">
                <span>所属部门</span>
                <strong>{{ activeRecord.deptName || '未分配部门' }}</strong>
              </div>
              <div class="aside-kv">
                <span>提交时间</span>
                <strong class="aside-mono">{{ activeRecord.createTime }}</strong>
              </div>
            </section>

            <section v-if="activeRecord.reasonTags?.length || activeRecord.comment" class="aside-section">
              <div class="aside-label">用户反馈归因</div>
              <div v-if="activeRecord.reasonTags?.length" class="aside-tags">
                <span v-for="tag in activeRecord.reasonTags" :key="tag" class="aside-chip">{{ tag }}</span>
              </div>
              <p v-if="activeRecord.comment" class="aside-quote">{{ activeRecord.comment }}</p>
            </section>

            <section v-if="activeRecord.rating === 'DOWN'" class="aside-section aside-handle-section">
              <div class="aside-label">处理状态</div>
              <div class="aside-status-list" role="radiogroup" aria-label="处理状态">
                <button
                  v-for="opt in HANDLE_STATUS_OPTIONS"
                  :key="opt.value"
                  type="button"
                  role="radio"
                  :aria-checked="asideForm.status === opt.value"
                  class="aside-status-option"
                  :class="[`is-${opt.tone}`, { active: asideForm.status === opt.value }]"
                  @click="asideForm.status = opt.value"
                >
                  <span class="aside-opt-top">
                    <i class="status-dot" />
                    <strong>{{ opt.label }}</strong>
                  </span>
                  <small>{{ opt.desc }}</small>
                </button>
              </div>

              <div class="aside-label" style="margin-top: 14px">处理备注（选填）</div>
              <textarea
                v-model="asideForm.handleNote"
                class="aside-textarea"
                rows="4"
                maxlength="500"
                placeholder="记录根因分析或修复版本（如：已更新主脑提示词 v4）"
              />
              <div class="aside-char-count">{{ asideForm.handleNote.length }} / 500</div>

              <button
                type="button"
                class="aside-save-btn"
                :disabled="asideSaving"
                @click="saveAsideHandle"
              >
                {{ asideSaving ? '保存中…' : '保存处理结果' }}
              </button>

              <p v-if="activeRecord.handledTime" class="aside-audit-line">
                最近由 {{ activeRecord.handlerNickName || '管理员' }} 于 {{ activeRecord.handledTime }} 更新
              </p>
            </section>

            <section v-else class="aside-section">
              <div class="aside-positive-note">该条为员工正向认可评价，无需额外处理。</div>
            </section>
          </div>
        </div>
      </template>
    </AdminSessionViewerDialog>

    <!-- Badcase 处理弹窗 -->
    <el-dialog v-model="handleVisible" title="处理 Badcase 反馈" width="500px" append-to-body destroy-on-close>
      <el-form label-position="top" class="handle-form">
        <el-form-item label="处理状态">
          <div class="status-card-grid" role="radiogroup" aria-label="处理状态">
            <button
              v-for="opt in HANDLE_STATUS_OPTIONS"
              :key="opt.value"
              type="button"
              role="radio"
              :aria-checked="handleForm.status === opt.value"
              class="status-card"
              :class="[`is-${opt.tone}`, { active: handleForm.status === opt.value }]"
              @click="handleForm.status = opt.value"
            >
              <span class="status-card-head">
                <i class="status-dot" />
                <strong>{{ opt.label }}</strong>
              </span>
              <span class="status-card-desc">{{ opt.desc }}</span>
            </button>
          </div>
        </el-form-item>
        <el-form-item label="处理备注（选填）">
          <el-input
            v-model="handleForm.handleNote"
            type="textarea"
            :rows="4"
            maxlength="500"
            show-word-limit
            placeholder="记录根因分析或修复版本（如：已更新主脑提示词 v4）"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="handleVisible = false">取消</el-button>
        <el-button type="primary" :loading="handleSaving" @click="submitHandle">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.feedback-page {
  padding: 16px 20px 24px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.panel-card {
  background: #ffffff;
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  padding: 16px 18px;
}
.toolbar-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 14px 18px;
}
.toolbar-field {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
.field-label {
  font-size: 13px;
  color: #475569;
  white-space: nowrap;
}
.toolbar-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  margin-left: auto;
}
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
}
.kpi-card {
  background: #ffffff;
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  padding: 16px 18px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.kpi-label {
  font-size: 12.5px;
  color: #64748b;
}
.kpi-value {
  font-size: 26px;
  font-weight: 700;
  color: #0f172a;
  line-height: 1.2;
  font-variant-numeric: tabular-nums;
}
.kpi-card.is-positive .kpi-value {
  color: #059669;
}
.kpi-card.is-warn .kpi-value {
  color: #d97706;
}
.kpi-sub {
  font-size: 12px;
  color: #94a3b8;
}
.reason-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  padding: 12px 18px;
}
.reason-bar-title {
  font-size: 12.5px;
  font-weight: 600;
  color: #475569;
}
.reason-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 11px;
  border-radius: 999px;
  border: 1px solid #e2e8f0;
  background: #f8fafc;
  color: #334155;
  font-size: 12px;
  cursor: pointer;
  transition: all 0.15s ease;
}
.reason-pill strong {
  color: #ef4444;
  font-variant-numeric: tabular-nums;
}
.reason-pill.active,
.reason-pill:hover {
  border-color: #f87171;
  background: #fef2f2;
  color: #b91c1c;
}
.user-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.user-cell strong {
  font-size: 13px;
  color: #0f172a;
}
.user-cell small {
  font-size: 11.5px;
  color: #94a3b8;
}
.qa-cell {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.qa-session {
  font-size: 12px;
  color: #64748b;
}
.qa-question {
  font-size: 13px;
  color: #0f172a;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.tag-list {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}
.comment-text {
  margin-top: 4px;
  font-size: 12.5px;
  color: #475569;
  line-height: 1.5;
}
.muted {
  color: #94a3b8;
  font-size: 12.5px;
}
.table-pager {
  margin-top: 16px;
  display: flex;
  justify-content: flex-end;
}
/* 方案 B：右侧极简「反馈处理」属性栏 */
.aside-panel {
  display: flex;
  flex-direction: column;
  height: 100%;
  background: #ffffff;
  color: #0f172a;
}
.aside-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 14px 16px;
  border-bottom: 1px solid #eef0f4;
  flex-shrink: 0;
}
.aside-head-title {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
.aside-head-title h3 {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: #0f172a;
}
.aside-status-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 500;
  background: #f4f5f7;
  color: #475569;
}
.aside-status-pill i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #94a3b8;
}
.aside-status-pill.is-open {
  background: #fffbeb;
  color: #b45309;
}
.aside-status-pill.is-open i {
  background: #f59e0b;
}
.aside-status-pill.is-resolved {
  background: #ecfdf5;
  color: #047857;
}
.aside-status-pill.is-resolved i {
  background: #10b981;
}
.aside-close-btn {
  width: 28px;
  height: 28px;
  border: 0;
  border-radius: 7px;
  background: transparent;
  color: #64748b;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: background-color 0.15s ease, color 0.15s ease;
}
.aside-close-btn:hover {
  background: #f1f5f9;
  color: #0f172a;
}
.aside-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px;
  display: flex;
  flex-direction: column;
  gap: 18px;
}
.aside-section {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.aside-section + .aside-section {
  padding-top: 16px;
  border-top: 1px solid #f1f5f9;
}
.aside-kv {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  font-size: 12.5px;
  line-height: 1.5;
}
.aside-kv > span {
  color: #64748b;
  flex-shrink: 0;
}
.aside-kv > strong {
  color: #1e293b;
  font-weight: 500;
  text-align: right;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.aside-mono {
  font-variant-numeric: tabular-nums;
  font-size: 12px;
}
.aside-rating {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-weight: 600 !important;
}
.aside-rating.is-down {
  color: #dc2626 !important;
}
.aside-rating.is-up {
  color: #16a34a !important;
}
.aside-label {
  font-size: 12px;
  font-weight: 600;
  color: #475569;
}
.aside-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.aside-chip {
  padding: 3px 9px;
  border-radius: 6px;
  background: #f4f5f7;
  color: #334155;
  font-size: 12px;
}
.aside-quote {
  margin: 2px 0 0;
  padding: 10px 12px;
  border-radius: 8px;
  background: #f8fafc;
  border: 1px solid #eef0f4;
  font-size: 12.5px;
  line-height: 1.6;
  color: #334155;
  white-space: pre-wrap;
  word-break: break-word;
}
.aside-status-list {
  display: flex;
  flex-direction: column;
  gap: 7px;
}
.aside-status-option {
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 9px 11px;
  border-radius: 9px;
  border: 1px solid #e5e7eb;
  background: #ffffff;
  text-align: left;
  cursor: pointer;
  transition: border-color 0.15s ease, background-color 0.15s ease, box-shadow 0.15s ease;
}
.aside-status-option:hover {
  border-color: #cbd5e1;
  background: #f8fafc;
}
.aside-opt-top {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 13px;
  color: #1e293b;
}
.aside-opt-top strong {
  font-weight: 600;
}
.aside-status-option small {
  font-size: 11.5px;
  color: #94a3b8;
}
.aside-status-option.is-success .status-dot {
  background: #10b981;
}
.aside-status-option.is-muted .status-dot {
  background: #94a3b8;
}
.aside-status-option.is-warn .status-dot {
  background: #f59e0b;
}
.aside-status-option.active {
  border-color: #18181b;
  background: #f8fafc;
  box-shadow: 0 0 0 1px rgba(24, 24, 27, 0.08);
}
.aside-status-option.active small {
  color: #475569;
}
.aside-textarea {
  width: 100%;
  box-sizing: border-box;
  resize: vertical;
  min-height: 88px;
  padding: 9px 11px;
  border-radius: 9px;
  border: 1px solid #e2e8f0;
  background: #ffffff;
  color: #0f172a;
  font-size: 12.5px;
  line-height: 1.6;
  font-family: inherit;
  outline: none;
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}
.aside-textarea:focus {
  border-color: #18181b;
  box-shadow: 0 0 0 2px rgba(24, 24, 27, 0.08);
}
.aside-char-count {
  text-align: right;
  font-size: 11px;
  color: #94a3b8;
  margin-top: -4px;
  font-variant-numeric: tabular-nums;
}
.aside-save-btn {
  margin-top: 4px;
  width: 100%;
  height: 36px;
  border: 0;
  border-radius: 9px;
  background: #18181b;
  color: #ffffff;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition: background-color 0.15s ease, opacity 0.15s ease;
}
.aside-save-btn:hover:not(:disabled) {
  background: #27272a;
}
.aside-save-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.aside-audit-line {
  margin: 4px 0 0;
  font-size: 11.5px;
  color: #94a3b8;
  line-height: 1.5;
}
.aside-positive-note {
  padding: 12px;
  border-radius: 9px;
  background: #f8fafc;
  border: 1px solid #eef0f4;
  font-size: 12.5px;
  color: #64748b;
  text-align: center;
}
.status-card-grid {
  width: 100%;
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}
.status-card {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  padding: 11px 13px;
  border-radius: 10px;
  border: 1px solid #e2e8f0;
  background: #ffffff;
  text-align: left;
  cursor: pointer;
  transition:
    border-color 0.16s ease,
    background-color 0.16s ease,
    box-shadow 0.16s ease;
}
.status-card:hover {
  border-color: #cbd5e1;
  background: #f8fafc;
}
.status-card-head {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 13.5px;
  color: #1e293b;
}
.status-card-head strong {
  font-weight: 600;
}
.status-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  flex-shrink: 0;
}
.status-card.is-success .status-dot {
  background: #10b981;
}
.status-card.is-muted .status-dot {
  background: #94a3b8;
}
.status-card.is-warn .status-dot {
  background: #f59e0b;
}
.status-card-desc {
  font-size: 11.5px;
  color: #64748b;
  line-height: 1.4;
}
.status-card.active.is-success {
  border-color: #10b981;
  background: #ecfdf5;
  box-shadow: 0 0 0 2px rgba(16, 185, 129, 0.12);
}
.status-card.active.is-success .status-card-head {
  color: #065f46;
}
.status-card.active.is-muted {
  border-color: #64748b;
  background: #f1f5f9;
  box-shadow: 0 0 0 2px rgba(100, 116, 139, 0.12);
}
.status-card.active.is-muted .status-card-head {
  color: #0f172a;
}
.status-card.active.is-warn {
  border-color: #f59e0b;
  background: #fffbeb;
  box-shadow: 0 0 0 2px rgba(245, 158, 11, 0.14);
}
.status-card.active.is-warn .status-card-head {
  color: #92400e;
}
@media (max-width: 1100px) {
  .kpi-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
