<script setup lang="ts">
import { BarChart, LineChart, PieChart } from 'echarts/charts';
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components';
import { init, use, type ECharts, type EChartsCoreOption } from 'echarts/core';
import { CanvasRenderer } from 'echarts/renderers';
import { computed, getCurrentInstance, nextTick, onActivated, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import type { DeptTreeVO } from '@/api/system/dept/types';
import * as modelApi from '@/api/multiAgent/model';
import type { Id, ModelOption } from '@/api/multiAgent/types';
import {
  exportUsageCsv,
  getUsageSummary,
  listDeptUsage,
  listUsageDetail,
  listUserUsage,
  recalculateUsageCost,
  type DeptUsageRow,
  type UsageDetailRow,
  type UsageQuery,
  type UsageSummary,
  type UserUsageRow
} from '@/api/multiAgent/usage';
import { deptTreeSelect } from '@/api/system/user';
import { saveBlob } from '@/utils/save';
import AdminSessionViewerDialog from '../components/AdminSessionViewerDialog.vue';

defineOptions({ name: 'MultiAgentUsage' });
use([BarChart, LineChart, PieChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer]);

type ViewKey = 'overview' | 'dept' | 'user' | 'detail';
type TableViewKey = 'dept' | 'user' | 'detail';

const { proxy } = getCurrentInstance()!;
const numbers = new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 0 });

const activeView = ref<ViewKey>('overview');
const datePreset = ref<'today' | '7d' | '30d' | 'all' | 'custom'>('30d');
const dateRange = ref<[string, string] | null>(null);
const departments = ref<DeptTreeVO[]>([]);
const modelOptions = ref<ModelOption[]>([]);
const userOptions = ref<UserUsageRow[]>([]);
const userOptionsLoading = ref(false);
const summaryLoading = ref(false);
const tableLoading = ref(false);
const recalculating = ref(false);
const exporting = ref(false);
const summary = ref<UsageSummary>();

const workspaceCardRef = ref<HTMLElement>();
const sessionViewerRef = ref<InstanceType<typeof AdminSessionViewerDialog>>();

let userSearchTimer: ReturnType<typeof setTimeout> | undefined;
let userSearchSeq = 0;
let summaryRequestSeq = 0;
let tableRequestSeq = 0;
let suppressViewWatch = false;

const filter = reactive<{
  deptId?: Id;
  userId?: Id;
  modelCode?: string;
  orderBy: 'totalTokens' | 'estimatedCost' | 'requestCount';
}>({
  deptId: undefined,
  userId: undefined,
  modelCode: undefined,
  orderBy: 'totalTokens'
});

const deptPage = reactive({ pageNum: 1, pageSize: 20, total: 0, rows: [] as DeptUsageRow[] });
const userPage = reactive({ pageNum: 1, pageSize: 20, total: 0, rows: [] as UserUsageRow[] });
const detailPage = reactive({ pageNum: 1, pageSize: 20, total: 0, rows: [] as UsageDetailRow[] });

const loadedFilterKey = reactive<Record<TableViewKey, string>>({
  dept: '',
  user: '',
  detail: ''
});

const trendNode = ref<HTMLDivElement>();
const modelNode = ref<HTMLDivElement>();
let trendChart: ECharts | undefined;
let modelChart: ECharts | undefined;
let resizeObserver: ResizeObserver | undefined;
let disposed = false;

function formatDate(date: Date): string {
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, '0');
  const d = String(date.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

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
    const { data } = await listUserUsage({
      pageNum: 1,
      pageSize: 50,
      deptId: filter.deptId,
      userKeyword: keyword.trim() || undefined
    });
    if (seq !== userSearchSeq || disposed) return;
    const rows = data?.rows || [];
    const current = userOptions.value.find(item => String(item.userId) === String(filter.userId));
    if (current && !rows.some(item => String(item.userId) === String(current.userId))) {
      userOptions.value = [current, ...rows];
    } else {
      userOptions.value = rows;
    }
  } catch {
    if (seq === userSearchSeq && !disposed) userOptions.value = [];
  } finally {
    if (seq === userSearchSeq && !disposed) userOptionsLoading.value = false;
  }
}

function searchUsers(keyword: string) {
  clearTimeout(userSearchTimer);
  ++userSearchSeq;
  userOptionsLoading.value = true;
  userSearchTimer = setTimeout(() => void loadUserOptions(keyword), 220);
}

function applyPreset(preset: 'today' | '7d' | '30d' | 'all') {
  datePreset.value = preset;
  if (preset === 'all') {
    dateRange.value = null;
  } else {
    const end = new Date();
    const start = new Date();
    if (preset === '7d') start.setDate(end.getDate() - 6);
    else if (preset === '30d') start.setDate(end.getDate() - 29);
    dateRange.value = [formatDate(start), formatDate(end)];
  }
  void reloadAll();
}

function handleDateChange() {
  datePreset.value = dateRange.value ? 'custom' : 'all';
  void reloadAll();
}

function handleDeptChange() {
  filter.userId = undefined;
  void loadUserOptions('');
  void reloadAll();
}

function formatCost(value?: number): string {
  const num = Number(value || 0);
  if (!Number.isFinite(num) || num <= 0) return '¥0.00';
  if (num < 0.01) return `¥${num.toFixed(4)}`;
  return `¥${num.toFixed(2)}`;
}

function formatTokens(value?: number): string {
  return numbers.format(Number(value || 0));
}

function buildQuery(extra?: { pageNum?: number; pageSize?: number }): UsageQuery {
  return {
    beginDate: dateRange.value?.[0] || undefined,
    endDate: dateRange.value?.[1] || undefined,
    deptId: filter.deptId,
    userId: filter.userId,
    modelCode: filter.modelCode || undefined,
    orderBy: filter.orderBy,
    ...extra
  };
}

function getFilterFingerprint(view: TableViewKey): string {
  return JSON.stringify({
    beginDate: dateRange.value?.[0] || '',
    endDate: dateRange.value?.[1] || '',
    deptId: filter.deptId ?? '',
    userId: filter.userId ?? '',
    modelCode: filter.modelCode || '',
    orderBy: view === 'detail' ? '' : filter.orderBy
  });
}

const deptTreeOptions = computed(() => [
  { id: -1, label: '未分配部门', children: [] },
  ...departments.value
]);

const exportDimension = computed<TableViewKey>(() => (activeView.value === 'overview' ? 'dept' : activeView.value));
const exportButtonLabel = computed(() => {
  if (exportDimension.value === 'user') return '导出用户 CSV';
  if (exportDimension.value === 'detail') return '导出明细 CSV';
  return '导出部门 CSV';
});

const viewTabs = computed(() => [
  { key: 'overview' as const, label: '趋势概览', badge: undefined as number | undefined },
  {
    key: 'dept' as const,
    label: '按部门统计',
    badge: loadedFilterKey.dept ? deptPage.total : summary.value?.activeDepts
  },
  {
    key: 'user' as const,
    label: '按用户统计',
    badge: loadedFilterKey.user ? userPage.total : summary.value?.activeUsers
  },
  {
    key: 'detail' as const,
    label: '调用明细流水',
    badge: loadedFilterKey.detail ? detailPage.total : undefined
  }
]);

const kpis = computed(() => {
  const s = summary.value;
  return [
    {
      label: '总 Token 消耗',
      value: formatTokens(s?.totalTokens),
      detail: `输入 ${formatTokens(s?.promptTokens)} / 输出 ${formatTokens(s?.completionTokens)}`,
      accent: false
    },
    {
      label: '估算总成本',
      value: formatCost(s?.estimatedCost),
      detail: '按模型百万 Token 单价核算',
      accent: true
    },
    {
      label: '对话调用轮次',
      value: formatTokens(s?.requestCount),
      detail: `涉及 ${formatTokens(s?.sessionCount)} 个会话`,
      accent: false
    },
    {
      label: '活跃部门 / 用户',
      value: `${formatTokens(s?.activeDepts)} / ${formatTokens(s?.activeUsers)}`,
      detail: '当前筛选条件内产生消耗',
      accent: false
    },
    {
      label: '缓存命中率',
      value: `${(s?.cacheHitRate ?? 0).toFixed(1)}%`,
      detail: `缓存读取 ${formatTokens(s?.cacheReadTokens)}`,
      accent: false
    }
  ];
});

async function loadSummary() {
  const seq = ++summaryRequestSeq;
  summaryLoading.value = true;
  try {
    const { data } = await getUsageSummary(buildQuery());
    if (disposed || seq !== summaryRequestSeq) return;
    summary.value = data;
    await nextTick();
    renderCharts();
  } finally {
    if (!disposed && seq === summaryRequestSeq) summaryLoading.value = false;
  }
}

async function loadTable(view: TableViewKey) {
  const seq = ++tableRequestSeq;
  const key = getFilterFingerprint(view);
  tableLoading.value = true;
  try {
    if (view === 'dept') {
      const { data } = await listDeptUsage(buildQuery({ pageNum: deptPage.pageNum, pageSize: deptPage.pageSize }));
      if (disposed || seq !== tableRequestSeq) return;
      deptPage.rows = data?.rows || [];
      deptPage.total = data?.total || 0;
    } else if (view === 'user') {
      const { data } = await listUserUsage(buildQuery({ pageNum: userPage.pageNum, pageSize: userPage.pageSize }));
      if (disposed || seq !== tableRequestSeq) return;
      userPage.rows = data?.rows || [];
      userPage.total = data?.total || 0;
    } else {
      const { data } = await listUsageDetail(buildQuery({ pageNum: detailPage.pageNum, pageSize: detailPage.pageSize }));
      if (disposed || seq !== tableRequestSeq) return;
      detailPage.rows = data?.rows || [];
      detailPage.total = data?.total || 0;
    }
    loadedFilterKey[view] = key;
  } finally {
    if (!disposed && seq === tableRequestSeq) tableLoading.value = false;
  }
}

async function loadActiveTable() {
  if (activeView.value === 'overview') return;
  await loadTable(activeView.value);
}

function keepWorkspaceTopInView() {
  const el = workspaceCardRef.value;
  if (!el) return;
  const rect = el.getBoundingClientRect();
  if (rect.top < 12) {
    el.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }
}

async function handleTablePagination() {
  await loadActiveTable();
  keepWorkspaceTopInView();
}

async function handleOrderChange() {
  deptPage.pageNum = 1;
  userPage.pageNum = 1;
  loadedFilterKey.dept = '';
  loadedFilterKey.user = '';
  if (activeView.value === 'dept' || activeView.value === 'user') {
    await loadTable(activeView.value);
  }
}

async function reloadAll() {
  deptPage.pageNum = 1;
  userPage.pageNum = 1;
  detailPage.pageNum = 1;
  loadedFilterKey.dept = '';
  loadedFilterKey.user = '';
  loadedFilterKey.detail = '';
  if (activeView.value === 'overview') {
    await loadSummary();
  } else {
    await Promise.all([loadSummary(), loadTable(activeView.value)]);
  }
}

function resetFilters() {
  filter.deptId = undefined;
  filter.userId = undefined;
  filter.modelCode = undefined;
  filter.orderBy = 'totalTokens';
  void loadUserOptions('');
  applyPreset('30d');
}

function switchView(view: ViewKey) {
  activeView.value = view;
}

function drillIntoDept(row: DeptUsageRow) {
  filter.deptId = row.deptId;
  filter.userId = undefined;
  suppressViewWatch = true;
  activeView.value = 'user';
  suppressViewWatch = false;
  void loadUserOptions('');
  void reloadAll();
}

function drillIntoUser(row: UserUsageRow) {
  if (!userOptions.value.some(item => String(item.userId) === String(row.userId))) {
    userOptions.value = [row, ...userOptions.value];
  }
  filter.userId = row.userId;
  suppressViewWatch = true;
  activeView.value = 'detail';
  suppressViewWatch = false;
  void reloadAll();
}

function openSessionDetail(row: UsageDetailRow) {
  if (!row.sessionId) return;
  void sessionViewerRef.value?.open(row.sessionId, {
    focusMessageId: row.messageId,
    focusTone: 'neutral',
    focusLabel: '当前消耗流水对应回答'
  });
}

async function handleRecalculate() {
  try {
    await proxy?.$modal.confirm(
      '将按照「模型管理」中各模型当前配置的输入/输出/缓存单价，重新计算当前筛选范围内历史流水的估算成本，是否继续？'
    );
  } catch {
    return;
  }
  recalculating.value = true;
  try {
    const { data } = await recalculateUsageCost(buildQuery());
    proxy?.$modal.msgSuccess(`已重算 ${data?.updatedCount ?? 0} 条用量记录的估算成本`);
    await reloadAll();
  } finally {
    recalculating.value = false;
  }
}

async function handleExport() {
  exporting.value = true;
  try {
    const dim = exportDimension.value;
    const blob = await exportUsageCsv(dim, buildQuery());
    const label = dim === 'dept' ? '部门' : dim === 'user' ? '用户' : '明细';
    saveBlob(blob, `Token消耗统计-${label}-${formatDate(new Date())}.csv`);
  } finally {
    exporting.value = false;
  }
}

function renderCharts() {
  if (disposed || !summary.value || activeView.value !== 'overview') return;
  const trend = summary.value.dailyTrend || [];
  if (trendNode.value && trend.length && trendNode.value.clientWidth > 0) {
    trendChart ||= init(trendNode.value);
    trendChart.setOption(
      {
        color: ['#527ce9', '#4dc7b5', '#f1b65a'],
        tooltip: { trigger: 'axis', renderMode: 'richText', confine: true },
        legend: { bottom: 0, textStyle: { color: '#728099' } },
        grid: { top: 24, left: 16, right: 20, bottom: 38, containLabel: true },
        xAxis: {
          type: 'category',
          data: trend.map(item => item.date.slice(5)),
          axisLine: { lineStyle: { color: '#e2e8f2' } },
          axisTick: { show: false }
        },
        yAxis: [
          { type: 'value', name: 'Tokens', splitLine: { lineStyle: { color: '#f0f3f8' } } },
          { type: 'value', name: '成本(元)', splitLine: { show: false } }
        ],
        series: [
          {
            name: '输入 Token',
            type: 'bar',
            stack: 'tokens',
            barMaxWidth: 24,
            data: trend.map(item => item.promptTokens)
          },
          {
            name: '输出 Token',
            type: 'bar',
            stack: 'tokens',
            barMaxWidth: 24,
            data: trend.map(item => item.completionTokens)
          },
          {
            name: '估算成本(元)',
            type: 'line',
            yAxisIndex: 1,
            smooth: true,
            data: trend.map(item => Number(item.estimatedCost || 0))
          }
        ]
      } as EChartsCoreOption,
      true
    );
    trendChart.resize();
  } else if (!trend.length) {
    trendChart?.dispose();
    trendChart = undefined;
  }

  const models = (summary.value.modelBreakdown || []).filter(item => item.totalTokens > 0);
  if (modelNode.value && models.length && modelNode.value.clientWidth > 0) {
    modelChart ||= init(modelNode.value);
    modelChart.setOption(
      {
        color: ['#527ce9', '#4dc7b5', '#f1b65a', '#9a8be7', '#6abce8'],
        tooltip: { trigger: 'item', renderMode: 'richText', confine: true },
        legend: { bottom: 0, type: 'scroll', textStyle: { color: '#728099' } },
        series: [
          {
            name: 'Token 消耗',
            type: 'pie',
            radius: ['46%', '68%'],
            center: ['50%', '44%'],
            label: { formatter: '{b}: {d}%', overflow: 'truncate', width: 150 },
            data: models.map(item => ({ name: item.modelName || item.modelCode, value: item.totalTokens }))
          }
        ]
      } as EChartsCoreOption,
      true
    );
    modelChart.resize();
  } else if (!models.length) {
    modelChart?.dispose();
    modelChart = undefined;
  }
}

function resizeCharts() {
  if (activeView.value !== 'overview') return;
  trendChart?.resize();
  modelChart?.resize();
}

watch(activeView, async view => {
  if (suppressViewWatch) return;
  if (view === 'overview') {
    await nextTick();
    renderCharts();
    return;
  }
  if (loadedFilterKey[view] !== getFilterFingerprint(view)) {
    await loadTable(view);
  }
});

onMounted(async () => {
  resizeObserver = new ResizeObserver(resizeCharts);
  if (trendNode.value) resizeObserver.observe(trendNode.value);
  if (modelNode.value) resizeObserver.observe(modelNode.value);
  window.addEventListener('resize', resizeCharts);
  const [deptRes, modelRes] = await Promise.all([
    deptTreeSelect().catch(() => ({ data: [] as DeptTreeVO[] })),
    modelApi.options().catch(() => ({ data: [] as ModelOption[] })),
    loadUserOptions('')
  ]);
  departments.value = deptRes.data || [];
  modelOptions.value = modelRes.data || [];
  applyPreset('30d');
});

onActivated(async () => {
  await nextTick();
  if (activeView.value === 'overview') {
    renderCharts();
  }
});

onBeforeUnmount(() => {
  disposed = true;
  clearTimeout(userSearchTimer);
  resizeObserver?.disconnect();
  window.removeEventListener('resize', resizeCharts);
  trendChart?.dispose();
  modelChart?.dispose();
});
</script>

<template>
  <div class="usage-page p-2 app-container">
    <el-card shadow="hover" class="mb-3 filter-card">
      <div class="filter-top-row">
        <div class="preset-group">
          <div class="preset-segment" role="group" aria-label="快捷时间范围">
            <button
              v-for="item in [
                { key: 'today', label: '今日' },
                { key: '7d', label: '近 7 天' },
                { key: '30d', label: '近 30 天' },
                { key: 'all', label: '全部' }
              ] as const"
              :key="item.key"
              type="button"
              class="preset-btn"
              :class="{ 'is-active': datePreset === item.key }"
              @click="applyPreset(item.key)"
            >
              {{ item.label }}
            </button>
          </div>
          <el-date-picker
            v-model="dateRange"
            type="daterange"
            value-format="YYYY-MM-DD"
            start-placeholder="开始日期"
            end-placeholder="结束日期"
            class="date-picker"
            @change="handleDateChange"
          />
        </div>
        <div class="action-group">
          <el-button :loading="recalculating" icon="RefreshRight" @click="handleRecalculate">按最新单价重算成本</el-button>
          <el-button
            v-hasPermi="['multiAgent:usage:export', 'multiAgent:usage:list']"
            :loading="exporting"
            type="primary"
            plain
            icon="Download"
            @click="handleExport"
          >
            {{ exportButtonLabel }}
          </el-button>
        </div>
      </div>

      <div class="filter-bottom-row">
        <div class="filter-controls">
          <div class="filter-item">
            <span class="filter-label">部门</span>
            <el-tree-select
              v-model="filter.deptId"
              :data="deptTreeOptions"
              :props="{ label: 'label', children: 'children' }"
              node-key="id"
              check-strictly
              filterable
              clearable
              placeholder="全部部门（可搜索）"
              class="filter-input"
              @change="handleDeptChange"
            />
          </div>
          <div class="filter-item">
            <span class="filter-label">用户</span>
            <el-select
              v-model="filter.userId"
              filterable
              remote
              clearable
              reserve-keyword
              :remote-method="searchUsers"
              :loading="userOptionsLoading"
              placeholder="全部用户（按昵称搜索）"
              class="filter-input"
              @visible-change="open => open && loadUserOptions('')"
              @change="reloadAll"
              @clear="
                filter.userId = undefined;
                reloadAll();
              "
            >
              <el-option
                v-for="user in userOptions"
                :key="String(user.userId)"
                :value="user.userId"
                :label="userOptionLabel(user)"
              >
                <div class="user-option-row">
                  <span>{{ userOptionLabel(user) }}</span>
                  <span class="user-option-dept">{{ user.deptName || '未分配部门' }}</span>
                </div>
              </el-option>
            </el-select>
          </div>
          <div class="filter-item">
            <span class="filter-label">模型</span>
            <el-select
              v-model="filter.modelCode"
              clearable
              filterable
              placeholder="全部模型"
              class="filter-input"
              @change="reloadAll"
            >
              <el-option
                v-for="item in modelOptions"
                :key="item.modelCode"
                :label="item.modelName || item.modelCode"
                :value="item.modelCode"
              />
            </el-select>
          </div>
        </div>
        <div class="filter-actions">
          <el-button type="primary" icon="Search" @click="reloadAll">查询</el-button>
          <el-button icon="Refresh" @click="resetFilters">重置</el-button>
        </div>
      </div>
    </el-card>

    <section v-loading="summaryLoading" class="kpi-strip mb-3">
      <article v-for="card in kpis" :key="card.label" class="kpi-cell">
        <div class="kpi-label">{{ card.label }}</div>
        <strong class="kpi-value" :class="{ 'is-accent': card.accent }">{{ card.value }}</strong>
        <div class="kpi-detail" :title="card.detail">{{ card.detail }}</div>
      </article>
    </section>

    <section ref="workspaceCardRef" class="workspace-card">
      <header class="workspace-header">
        <nav class="view-tabs" role="tablist" aria-label="Token 消耗统计视图">
          <button
            v-for="tab in viewTabs"
            :key="tab.key"
            type="button"
            role="tab"
            :aria-selected="activeView === tab.key"
            class="view-tab"
            :class="{ 'is-active': activeView === tab.key }"
            @click="switchView(tab.key)"
          >
            <span>{{ tab.label }}</span>
            <span v-if="tab.badge != null" class="view-tab-badge">{{ formatTokens(tab.badge) }}</span>
          </button>
        </nav>

        <div class="view-toolbar">
          <template v-if="activeView === 'dept' || activeView === 'user'">
            <span class="toolbar-label">排序</span>
            <el-select v-model="filter.orderBy" size="small" class="toolbar-sort" @change="handleOrderChange">
              <el-option label="按总 Token" value="totalTokens" />
              <el-option label="按估算成本" value="estimatedCost" />
              <el-option label="按调用轮次" value="requestCount" />
            </el-select>
          </template>
          <span v-else-if="activeView === 'detail'" class="toolbar-hint">按调用时间倒序 · 点击会话标题可查看原对话</span>
          <span v-else class="toolbar-hint">当前筛选条件下的趋势与模型分布</span>
        </div>
      </header>

      <div class="workspace-body">
        <div v-show="activeView === 'overview'" v-loading="summaryLoading" class="chart-grid">
          <div class="chart-panel">
            <div class="chart-panel-head">
              <strong>每日 Token 消耗与成本趋势</strong>
              <span>柱状为输入/输出 Token，折线为估算成本</span>
            </div>
            <div v-show="(summary?.dailyTrend || []).length" ref="trendNode" class="usage-chart"></div>
            <el-empty v-if="!(summary?.dailyTrend || []).length" description="暂无趋势数据" :image-size="72" />
          </div>
          <div class="chart-panel">
            <div class="chart-panel-head">
              <strong>模型 Token 占比</strong>
              <span>当前筛选条件</span>
            </div>
            <div
              v-show="(summary?.modelBreakdown || []).some(item => item.totalTokens > 0)"
              ref="modelNode"
              class="usage-chart"
            ></div>
            <el-empty
              v-if="!(summary?.modelBreakdown || []).some(item => item.totalTokens > 0)"
              description="暂无模型消耗数据"
              :image-size="72"
            />
          </div>
        </div>

        <div v-if="activeView === 'dept'" class="table-pane">
          <el-table v-loading="tableLoading" :data="deptPage.rows">
            <el-table-column label="部门名称" prop="deptName" min-width="170">
              <template #default="{ row }">
                <el-button link type="primary" @click="drillIntoDept(row as DeptUsageRow)">{{ row.deptName }}</el-button>
              </template>
            </el-table-column>
            <el-table-column label="活跃用户数" prop="userCount" width="110" align="right" />
            <el-table-column label="会话数" prop="sessionCount" width="100" align="right" />
            <el-table-column label="调用轮次" prop="requestCount" width="100" align="right" />
            <el-table-column label="输入 Token" min-width="120" align="right">
              <template #default="{ row }">{{ formatTokens(row.promptTokens) }}</template>
            </el-table-column>
            <el-table-column label="输出 Token" min-width="120" align="right">
              <template #default="{ row }">{{ formatTokens(row.completionTokens) }}</template>
            </el-table-column>
            <el-table-column label="总 Token" min-width="130" align="right">
              <template #default="{ row }">
                <strong>{{ formatTokens(row.totalTokens) }}</strong>
              </template>
            </el-table-column>
            <el-table-column label="缓存命中率" width="110" align="right">
              <template #default="{ row }">{{ Number(row.cacheHitRate || 0).toFixed(1) }}%</template>
            </el-table-column>
            <el-table-column label="估算成本" width="120" align="right">
              <template #default="{ row }">
                <span class="cost-text">{{ formatCost(row.estimatedCost) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="120" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="drillIntoDept(row as DeptUsageRow)">查看部门员工</el-button>
              </template>
            </el-table-column>
          </el-table>
          <pagination
            v-show="deptPage.total > 0"
            v-model:page="deptPage.pageNum"
            v-model:limit="deptPage.pageSize"
            :total="deptPage.total"
            :auto-scroll="false"
            @pagination="handleTablePagination"
          />
        </div>

        <div v-if="activeView === 'user'" class="table-pane">
          <el-table v-loading="tableLoading" :data="userPage.rows">
            <el-table-column label="用户昵称" min-width="150">
              <template #default="{ row }">
                <el-button link type="primary" @click="drillIntoUser(row as UserUsageRow)">
                  {{ row.nickName || row.userName || `用户 #${row.userId}` }}
                </el-button>
              </template>
            </el-table-column>
            <el-table-column label="登录账号" prop="userName" min-width="130" />
            <el-table-column label="所属部门" prop="deptName" min-width="140" />
            <el-table-column label="会话数" prop="sessionCount" width="90" align="right" />
            <el-table-column label="调用轮次" prop="requestCount" width="95" align="right" />
            <el-table-column label="输入 Token" min-width="120" align="right">
              <template #default="{ row }">{{ formatTokens(row.promptTokens) }}</template>
            </el-table-column>
            <el-table-column label="输出 Token" min-width="120" align="right">
              <template #default="{ row }">{{ formatTokens(row.completionTokens) }}</template>
            </el-table-column>
            <el-table-column label="总 Token" min-width="130" align="right">
              <template #default="{ row }">
                <strong>{{ formatTokens(row.totalTokens) }}</strong>
              </template>
            </el-table-column>
            <el-table-column label="估算成本" width="115" align="right">
              <template #default="{ row }">
                <span class="cost-text">{{ formatCost(row.estimatedCost) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="最近活跃" prop="lastActiveTime" width="170" />
            <el-table-column label="操作" width="100" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="drillIntoUser(row as UserUsageRow)">查看明细</el-button>
              </template>
            </el-table-column>
          </el-table>
          <pagination
            v-show="userPage.total > 0"
            v-model:page="userPage.pageNum"
            v-model:limit="userPage.pageSize"
            :total="userPage.total"
            :auto-scroll="false"
            @pagination="handleTablePagination"
          />
        </div>

        <div v-if="activeView === 'detail'" class="table-pane">
          <el-table v-loading="tableLoading" :data="detailPage.rows">
            <el-table-column label="时间" prop="createTime" width="168" />
            <el-table-column label="用户" min-width="135">
              <template #default="{ row }">{{ row.nickName || row.userName || `用户 #${row.userId}` }}</template>
            </el-table-column>
            <el-table-column label="部门" prop="deptName" min-width="115" />
            <el-table-column label="会话标题" min-width="190" show-overflow-tooltip>
              <template #default="{ row }">
                <el-button
                  v-if="row.sessionId"
                  link
                  type="primary"
                  class="session-title-link"
                  @click="openSessionDetail(row as UsageDetailRow)"
                >
                  {{ row.sessionTitle || `会话 #${row.sessionId}` }}
                </el-button>
                <span v-else>{{ row.sessionTitle || '—' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="来源" width="110">
              <template #default="{ row }">
                <el-tooltip
                  v-if="row.sourceCode"
                  :content="`${row.usageType || 'CHAT'}: ${row.sourceCode}`"
                  placement="top"
                >
                  <el-tag
                    size="small"
                    :type="
                      row.usageType === 'SUBAGENT'
                        ? 'primary'
                        : row.usageType === 'COMPACT'
                          ? 'warning'
                          : row.usageType === 'MEMORY_EXTRACT'
                            ? 'info'
                            : 'success'
                    "
                    effect="plain"
                  >
                    {{
                      row.usageType === 'SUBAGENT'
                        ? '子Agent'
                        : row.usageType === 'COMPACT'
                          ? '上下文压缩'
                          : row.usageType === 'MEMORY_EXTRACT'
                            ? '记忆抽取'
                            : '对话'
                    }}
                  </el-tag>
                </el-tooltip>
                <el-tag
                  v-else
                  size="small"
                  :type="
                    row.usageType === 'SUBAGENT'
                      ? 'primary'
                      : row.usageType === 'COMPACT'
                        ? 'warning'
                        : row.usageType === 'MEMORY_EXTRACT'
                          ? 'info'
                          : 'success'
                  "
                  effect="plain"
                >
                  {{
                    row.usageType === 'SUBAGENT'
                      ? '子Agent'
                      : row.usageType === 'COMPACT'
                        ? '上下文压缩'
                        : row.usageType === 'MEMORY_EXTRACT'
                          ? '记忆抽取'
                          : '对话'
                  }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="模型" prop="modelName" min-width="130" show-overflow-tooltip />
            <el-table-column label="输入" width="92" align="right">
              <template #default="{ row }">{{ formatTokens(row.promptTokens) }}</template>
            </el-table-column>
            <el-table-column label="输出" width="92" align="right">
              <template #default="{ row }">{{ formatTokens(row.completionTokens) }}</template>
            </el-table-column>
            <el-table-column label="总 Token" width="104" align="right">
              <template #default="{ row }">
                <strong>{{ formatTokens(row.totalTokens) }}</strong>
              </template>
            </el-table-column>
            <el-table-column label="耗时" width="84" align="right">
              <template #default="{ row }">{{ (Number(row.costMs || 0) / 1000).toFixed(1) }}s</template>
            </el-table-column>
            <el-table-column label="估算成本" width="104" align="right">
              <template #default="{ row }">
                <span class="cost-text">{{ formatCost(row.estimatedCost) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="88">
              <template #default="{ row }">
                <el-tag
                  size="small"
                  :type="row.status === 'DONE' ? 'success' : row.status === 'FAILED' ? 'danger' : 'warning'"
                >
                  {{ row.status }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="92" fixed="right">
              <template #default="{ row }">
                <el-button
                  v-if="row.sessionId"
                  link
                  type="primary"
                  @click="openSessionDetail(row as UsageDetailRow)"
                >
                  查看对话
                </el-button>
                <span v-else class="text-muted">—</span>
              </template>
            </el-table-column>
          </el-table>
          <pagination
            v-show="detailPage.total > 0"
            v-model:page="detailPage.pageNum"
            v-model:limit="detailPage.pageSize"
            :total="detailPage.total"
            :auto-scroll="false"
            @pagination="handleTablePagination"
          />
        </div>
      </div>
    </section>

    <AdminSessionViewerDialog ref="sessionViewerRef" />
  </div>
</template>

<style scoped>
.filter-card :deep(.el-card__body) {
  padding: 13px 18px;
}
.filter-top-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 12px;
  padding-bottom: 11px;
  border-bottom: 1px solid var(--el-border-color-extra-light, #eef2f7);
}
.preset-group,
.action-group {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.action-group :deep(.el-button + .el-button),
.filter-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}
.preset-segment {
  display: inline-flex;
  align-items: center;
  padding: 3px;
  border-radius: 9px;
  background: var(--el-fill-color-light, #f2f5fa);
  gap: 2px;
}
.preset-btn {
  border: none;
  background: transparent;
  color: var(--el-text-color-regular, #5c6a82);
  font-size: 12px;
  font-weight: 500;
  padding: 5px 12px;
  border-radius: 7px;
  cursor: pointer;
  transition: background-color 0.15s ease, color 0.15s ease, box-shadow 0.15s ease;
}
.preset-btn:hover {
  color: var(--el-text-color-primary, #1f2937);
}
.preset-btn.is-active {
  background: var(--el-bg-color, #fff);
  color: var(--el-color-primary, #2563eb);
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.08);
}
.date-picker {
  width: 244px;
}
.filter-bottom-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px 16px;
  padding-top: 11px;
}
.filter-controls {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px 20px;
  flex: 1 1 auto;
  min-width: 0;
}
.filter-item {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.filter-label {
  font-size: 13px;
  color: var(--el-text-color-regular, #52607a);
  white-space: nowrap;
  flex-shrink: 0;
}
.filter-input {
  width: 204px;
}
.filter-actions {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
.user-option-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.user-option-dept {
  font-size: 11px;
  color: #8a94a6;
}

/* Compact single-row KPI summary strip */
.kpi-strip {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  background: var(--el-bg-color, #fff);
  border: 1px solid var(--el-border-color-lighter, #e8edf5);
  border-radius: 10px;
  overflow: hidden;
}
.kpi-cell {
  position: relative;
  padding: 12px 18px;
  min-width: 0;
}
.kpi-cell + .kpi-cell::before {
  content: '';
  position: absolute;
  left: 0;
  top: 14px;
  bottom: 14px;
  width: 1px;
  background: var(--el-border-color-extra-light, #eef2f7);
}
.kpi-label {
  font-size: 12px;
  color: #728099;
  line-height: 1.3;
}
.kpi-value {
  display: block;
  margin-top: 4px;
  font-size: 20px;
  font-weight: 650;
  line-height: 1.25;
  color: #1f2937;
  font-variant-numeric: tabular-nums;
}
.kpi-value.is-accent {
  color: #2563eb;
}
.kpi-detail {
  margin-top: 4px;
  font-size: 11.5px;
  color: #8a95a8;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* Unified workspace card */
.workspace-card {
  background: var(--el-bg-color, #fff);
  border: 1px solid var(--el-border-color-lighter, #e8edf5);
  border-radius: 10px;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.03);
}
.workspace-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 16px;
  padding: 0 20px;
  border-bottom: 1px solid var(--el-border-color-extra-light, #eef2f7);
}
.view-tabs {
  display: flex;
  align-items: center;
  gap: 4px;
}
.view-tab {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 13px 14px;
  border: none;
  background: transparent;
  color: #5c6a82;
  font-size: 14px;
  font-weight: 500;
  cursor: pointer;
  transition: color 0.15s ease;
}
.view-tab:hover {
  color: #1f2937;
}
.view-tab.is-active {
  color: #2563eb;
  font-weight: 600;
}
.view-tab.is-active::after {
  content: '';
  position: absolute;
  left: 14px;
  right: 14px;
  bottom: 0;
  height: 2px;
  border-radius: 2px 2px 0 0;
  background: #2563eb;
}
.view-tab-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 20px;
  height: 18px;
  padding: 0 6px;
  border-radius: 999px;
  background: #f1f5f9;
  color: #64748b;
  font-size: 11px;
  font-weight: 500;
  font-variant-numeric: tabular-nums;
}
.view-tab.is-active .view-tab-badge {
  background: #eff6ff;
  color: #2563eb;
}
.view-toolbar {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 0;
}
.toolbar-label {
  font-size: 12.5px;
  color: #64748b;
  white-space: nowrap;
}
.toolbar-sort {
  width: 126px;
}
.toolbar-hint {
  font-size: 12px;
  color: #8a95a8;
}
.workspace-body {
  padding: 16px 20px 18px;
}

/* Charts inside overview tab */
.chart-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.45fr) minmax(0, 1fr);
  gap: 16px;
}
.chart-panel {
  border: 1px solid var(--el-border-color-extra-light, #eef2f7);
  border-radius: 10px;
  padding: 16px 18px 12px;
  background: var(--el-bg-color, #fff);
  min-width: 0;
}
.chart-panel-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
}
.chart-panel-head strong {
  font-size: 14px;
  font-weight: 600;
  color: #1f2937;
}
.chart-panel-head span {
  font-size: 12px;
  color: #8a95a8;
}
.usage-chart {
  width: 100%;
  height: 320px;
}

.session-title-link {
  max-width: 100%;
  justify-content: flex-start;
}
.session-title-link :deep(span) {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cost-text {
  color: #365ee0;
  font-weight: 500;
  font-variant-numeric: tabular-nums;
}
.text-muted {
  color: #94a3b8;
}

@media (max-width: 1280px) {
  .kpi-strip {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
  .kpi-cell:nth-child(n + 4) {
    border-top: 1px solid var(--el-border-color-extra-light, #eef2f7);
  }
  .kpi-cell:nth-child(4)::before {
    display: none;
  }
  .chart-grid {
    grid-template-columns: 1fr;
  }
}
@media (max-width: 768px) {
  .kpi-strip {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .filter-input {
    width: 168px;
  }
  .workspace-header {
    padding: 0 12px;
  }
  .workspace-body {
    padding: 12px;
  }
}
</style>
