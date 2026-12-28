<template>
  <main class="dashboard" :aria-busy="loading">
    <header class="overview-header">
      <div>
        <p v-if="brandStore.subtitle" class="eyebrow">{{ brandStore.subtitle }}</p>
        <h1>{{ brandStore.siteName }} · 运营数据概览</h1>
        <p class="header-note">洞察协作效率，掌握平台运行与资源使用情况</p>
      </div>
      <div class="header-actions">
        <el-select v-model="days" aria-label="统计时间范围" class="range-select" :disabled="loading">
          <el-option v-for="value in [7, 14, 30]" :key="value" :label="`近 ${value} 天`" :value="value" />
        </el-select>
        <el-button :loading="loading" @click="loadOverview">刷新</el-button>
        <router-link to="/workspace"><el-button type="primary">进入 AI 工作台</el-button></router-link>
      </div>
    </header>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="load-error" />
    <p v-if="loading" class="loading-note" role="status">正在加载运营数据…</p>
    <template v-if="overview">
      <section class="kpi-grid" aria-label="核心运营指标">
        <article v-for="card in kpis" :key="card.label" class="kpi-card">
          <p>{{ card.label }}</p>
          <strong>{{ card.value }}</strong>
          <span>{{ card.detail }}</span>
        </article>
      </section>
      <p class="scope-note">
        累计指标、调用分布与资源资产为全量数据；趋势为近 {{ days }} 天，活跃用户固定统计近 7 日。
      </p>
      <section class="chart-grid" aria-label="运营趋势图表">
        <article v-for="(chart, index) in charts" :key="chart.title" class="panel chart-panel">
          <div class="panel-heading">
            <h2>{{ chart.title }}</h2>
            <span>{{ chart.rangeLabel }}</span>
          </div>
          <div
            v-show="chart.hasData"
            :ref="
              element => {
                chartNodes[index] = element as HTMLDivElement;
              }
            "
            class="chart"
            role="img"
            :aria-label="chart.title"
          ></div>
          <el-empty v-if="!chart.hasData" :description="`暂无${chart.emptyLabel}数据`" :image-size="76" />
        </article>
      </section>
      <section class="rank-grid" aria-label="部门与用户消耗排行">
        <article class="panel rank-panel">
          <div class="panel-heading">
            <h2>部门 Token 消耗排行 Top 10</h2>
            <div class="panel-heading-right">
              <span>全量累计 · 按总 Token 排序</span>
              <router-link v-hasPermi="['multiAgent:usage:list']" to="/historyAndData/usage" class="recent-more-link">
                查看用量统计 →
              </router-link>
            </div>
          </div>
          <div v-if="deptUsageTop.length" class="table-scroll">
            <table>
              <thead>
                <tr>
                  <th>排名</th>
                  <th>部门</th>
                  <th>活跃人/轮次</th>
                  <th>总 Token</th>
                  <th>估算成本</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(item, idx) in deptUsageTop" :key="String(item.deptId)">
                  <td>
                    <span class="rank-badge" :class="{ top: idx < 3 }">{{ idx + 1 }}</span>
                  </td>
                  <td class="session-title" :title="item.deptName">{{ item.deptName }}</td>
                  <td class="rank-sub">{{ item.userCount }} 人 · {{ numbers.format(item.requestCount) }} 轮</td>
                  <td class="rank-tokens">{{ numbers.format(item.totalTokens) }}</td>
                  <td class="rank-cost">{{ formatCost(item.estimatedCost) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <el-empty v-else description="暂无部门 Token 消耗数据" :image-size="70" />
        </article>
        <article class="panel rank-panel">
          <div class="panel-heading">
            <h2>用户 Token 消耗排行 Top 10</h2>
            <div class="panel-heading-right">
              <span>全量累计 · 按总 Token 排序</span>
              <router-link v-hasPermi="['multiAgent:usage:list']" to="/historyAndData/usage" class="recent-more-link">
                查看用量统计 →
              </router-link>
            </div>
          </div>
          <div v-if="userUsageTop.length" class="table-scroll">
            <table>
              <thead>
                <tr>
                  <th>排名</th>
                  <th>用户</th>
                  <th>所属部门</th>
                  <th>总 Token</th>
                  <th>估算成本</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(item, idx) in userUsageTop" :key="String(item.userId)">
                  <td>
                    <span class="rank-badge" :class="{ top: idx < 3 }">{{ idx + 1 }}</span>
                  </td>
                  <td class="session-title" :title="item.nickName || item.userName">
                    {{ item.nickName || item.userName || '—' }}
                  </td>
                  <td class="rank-sub">{{ item.deptName || '未分配部门' }}</td>
                  <td class="rank-tokens">{{ numbers.format(item.totalTokens) }}</td>
                  <td class="rank-cost">{{ formatCost(item.estimatedCost) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <el-empty v-else description="暂无用户 Token 消耗数据" :image-size="70" />
        </article>
      </section>
      <section class="bottom-grid">
        <article class="panel recent-panel">
          <div class="panel-heading">
            <h2>最近活跃会话</h2>
            <div class="panel-heading-right">
              <span>按最近活跃时间排序</span>
              <router-link v-hasPermi="['multiAgent:session:list']" to="/historyAndData/session" class="recent-more-link">
                查看全部历史会话 →
              </router-link>
            </div>
          </div>
          <div v-if="overview.recentSessions.length" class="table-scroll">
            <table>
              <thead>
                <tr>
                  <th>会话</th>
                  <th>用户昵称</th>
                  <th>沙箱状态</th>
                  <th>最近活跃</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="session in overview.recentSessions" :key="session.id">
                  <td class="session-title" :title="session.title">{{ session.title || '未命名会话' }}</td>
                  <td>{{ session.nickName || session.userName || '—' }}</td>
                  <td>
                    <span class="session-status">{{ session.sandboxStatus || '—' }}</span>
                  </td>
                  <td class="session-time">{{ session.lastActiveTime || '—' }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <el-empty v-else description="暂无活跃会话，前往 AI 工作台开启首次协作" :image-size="76" />
        </article>
      </section>
    </template>
  </main>
</template>

<script setup lang="ts" name="Index">
import { BarChart, LineChart, PieChart } from 'echarts/charts';
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components';
import { init, use, type ECharts, type EChartsCoreOption } from 'echarts/core';
import { CanvasRenderer } from 'echarts/renderers';
import { computed, nextTick, onActivated, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { getDashboardOverview, type DashboardOverview } from '@/api/multiAgent/dashboard';
import { useBrandStore } from '@/store/modules/branding';

use([BarChart, LineChart, PieChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer]);
const brandStore = useBrandStore();
const days = ref(14);
const overview = ref<DashboardOverview>();
const loading = ref(false);
const error = ref('');
let requestVersion = 0;
let disposed = false;
const numbers = new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 0 });
function formatCost(value?: number): string {
  const num = Number(value || 0);
  if (!Number.isFinite(num) || num <= 0) return '¥0.00';
  if (num < 0.01) return `¥${num.toFixed(4)}`;
  return `¥${num.toFixed(2)}`;
}
const deptUsageTop = computed(() => overview.value?.deptUsageTop || []);
const userUsageTop = computed(() => overview.value?.userUsageTop || []);
const kpis = computed(() => {
  const summary = overview.value!.summary;
  return [
    {
      label: '累计会话数',
      value: numbers.format(summary.totalSessions),
      detail: `今日新增 ${numbers.format(summary.todaySessions)}`
    },
    {
      label: '累计消息数',
      value: numbers.format(summary.totalMessages),
      detail: `今日新增 ${numbers.format(summary.todayMessages)}`
    },
    {
      label: 'Token 总消耗',
      value: numbers.format(summary.totalPromptTokens + summary.totalCompletionTokens),
      detail: `估算成本 ${formatCost(summary.totalEstimatedCost)} · 缓存命中率 ${summary.cacheHitRate.toFixed(1)}%`
    },
    {
      label: '近 7 日活跃用户',
      value: numbers.format(summary.activeUsers7d),
      detail: `平均响应 ${(summary.avgCostMs / 1000).toFixed(2)} 秒`
    },
    {
      label: '平台资源资产',
      value: numbers.format(
        summary.agentCount + summary.skillCount + summary.mcpCount + summary.modelCount + summary.memoryCount
      ),
      detail: `Agent ${summary.agentCount} / Skill ${summary.skillCount} / MCP ${summary.mcpCount} / 模型 ${summary.modelCount} / 个人记忆 ${summary.memoryCount}`
    }
  ];
});
function normalizeSingleLine(text: string): string {
  return String(text || '')
    .replace(/[\r\n\t]+/g, ' ')
    .replace(/ {2,}/g, ' ')
    .trim();
}
function formatToolAxisLabel(name: string, spanType: string): string {
  const clean = normalizeSingleLine(name) || spanType || '工具';
  const short = clean.length > 18 ? `${clean.slice(0, 18)}…` : clean;
  return `${short} · ${spanType}`;
}
const charts = computed(() => {
  const trend = overview.value?.dailyTrend || [];
  const models = (overview.value?.modelDistribution || []).filter(item => item.calls > 0);
  const tools = (overview.value?.toolUsageTop || [])
    .toSorted((a, b) => b.calls - a.calls)
    .slice(0, 10)
    .toReversed();
  const common = {
    color: ['#527ce9', '#4dc7b5'],
    tooltip: { trigger: 'axis', renderMode: 'richText', confine: true },
    legend: { bottom: 0, textStyle: { color: '#728099' } },
    grid: { top: 24, left: 12, right: 20, bottom: 38, containLabel: true },
    xAxis: {
      type: 'category',
      data: trend.map(item => item.date.slice(5)),
      axisLine: { lineStyle: { color: '#e2e8f2' } },
      axisTick: { show: false }
    },
    yAxis: { type: 'value', splitLine: { lineStyle: { color: '#f0f3f8' } } }
  };
  return [
    {
      title: '会话与消息趋势',
      rangeLabel: `近 ${days.value} 天`,
      emptyLabel: '会话与消息',
      hasData: trend.some(item => item.sessions > 0 || item.messages > 0),
      option: {
        ...common,
        series: [
          {
            name: '会话数',
            type: 'bar',
            barMaxWidth: 24,
            itemStyle: { borderRadius: [4, 4, 0, 0] },
            data: trend.map(item => item.sessions)
          },
          { name: '消息数', type: 'line', smooth: true, data: trend.map(item => item.messages) }
        ]
      }
    },
    {
      title: 'Token 消耗趋势',
      rangeLabel: `近 ${days.value} 天`,
      emptyLabel: 'Token 消耗',
      hasData: trend.some(item => item.promptTokens > 0 || item.completionTokens > 0),
      option: {
        ...common,
        series: [
          {
            name: '输入 Token',
            type: 'bar',
            stack: 'tokens',
            barMaxWidth: 28,
            data: trend.map(item => item.promptTokens)
          },
          {
            name: '输出 Token',
            type: 'bar',
            stack: 'tokens',
            barMaxWidth: 28,
            data: trend.map(item => item.completionTokens)
          }
        ]
      }
    },
    {
      title: '模型调用分布',
      rangeLabel: '累计调用',
      emptyLabel: '模型调用',
      hasData: models.length > 0,
      option: {
        color: ['#527ce9', '#4dc7b5', '#f1b65a', '#9a8be7', '#6abce8'],
        tooltip: { trigger: 'item', renderMode: 'richText', confine: true },
        legend: { bottom: 0, type: 'scroll', textStyle: { color: '#728099' } },
        series: [
          {
            name: '模型调用次数',
            type: 'pie',
            radius: ['46%', '68%'],
            center: ['50%', '44%'],
            label: { formatter: '{b}: {d}%', overflow: 'truncate', width: 155 },
            data: models.map(item => ({ name: item.modelName, value: item.calls }))
          }
        ]
      }
    },
    {
      title: '工具 / 技能 / 子 Agent 调用 Top 10',
      rangeLabel: '累计调用',
      emptyLabel: '工具调用',
      hasData: tools.some(item => item.calls > 0),
      option: {
        ...common,
        tooltip: {
          trigger: 'axis',
          axisPointer: { type: 'shadow' },
          renderMode: 'richText',
          confine: true,
          formatter: (params: unknown) => {
            const first = Array.isArray(params) ? (params[0] as { dataIndex?: number }) : undefined;
            const item = first?.dataIndex != null ? tools[first.dataIndex] : undefined;
            if (!item) return '';
            const fullName = normalizeSingleLine(item.name);
            const clipped = fullName.length > 60 ? `${fullName.slice(0, 60)}…` : fullName;
            return `${clipped} (${item.spanType})\n调用次数：${item.calls} 次\n成功率：${item.successRate.toFixed(1)}%\n平均耗时：${numbers.format(item.avgDurationMs)} ms`;
          }
        },
        legend: { show: false },
        grid: { top: 8, left: 12, right: 42, bottom: 16, containLabel: true },
        xAxis: { type: 'value', minInterval: 1, splitLine: { lineStyle: { color: '#f0f3f8' } } },
        yAxis: {
          type: 'category',
          data: tools.map(item => formatToolAxisLabel(item.name, item.spanType)),
          axisLabel: {
            width: 170,
            overflow: 'truncate',
            ellipsis: '…',
            interval: 0,
            color: '#52607a',
            fontSize: 12
          },
          axisLine: { show: false },
          axisTick: { show: false }
        },
        series: [
          {
            name: '调用次数',
            type: 'bar',
            barMaxWidth: 16,
            label: { show: true, position: 'right', color: '#52607a', fontSize: 11 },
            itemStyle: { borderRadius: [0, 4, 4, 0] },
            data: tools.map(item => item.calls)
          }
        ]
      }
    }
  ];
});
const chartNodes: HTMLDivElement[] = [];
const chartInstances: (ECharts | undefined)[] = [];
let resizeObserver: ResizeObserver | undefined;
function renderCharts() {
  resizeObserver?.disconnect();
  charts.value.forEach((chart, index) => {
    if (!chart.hasData || !overview.value) {
      chartInstances[index]?.dispose();
      chartInstances[index] = undefined;
    } else if (chartNodes[index]) {
      chartInstances[index] ||= init(chartNodes[index]);
      chartInstances[index]!.setOption(chart.option as EChartsCoreOption, true);
      chartInstances[index]!.resize();
      resizeObserver?.observe(chartNodes[index]);
    }
  });
}
function resizeCharts() {
  chartInstances.forEach(chart => chart?.resize());
}
async function loadOverview() {
  const version = ++requestVersion;
  loading.value = true;
  error.value = '';
  try {
    const response = await getDashboardOverview(days.value);
    if (disposed || version !== requestVersion) return;
    if (!response.data) throw new Error('Missing dashboard data');
    overview.value = response.data;
  } catch {
    if (disposed || version !== requestVersion) return;
    overview.value = undefined;
    error.value = '运营数据加载失败，请点击刷新重试';
  } finally {
    if (!disposed && version === requestVersion) loading.value = false;
  }
}
watch(days, loadOverview);
watch(charts, async () => {
  await nextTick();
  if (!disposed) renderCharts();
});
onMounted(() => {
  resizeObserver = new ResizeObserver(resizeCharts);
  window.addEventListener('resize', resizeCharts);
  loadOverview();
});
onActivated(async () => {
  await nextTick();
  if (!disposed) resizeCharts();
});
onBeforeUnmount(() => {
  disposed = true;
  requestVersion++;
  resizeObserver?.disconnect();
  window.removeEventListener('resize', resizeCharts);
  chartInstances.forEach(chart => chart?.dispose());
});
</script>

<style lang="scss" scoped>
.dashboard {
  padding: 24px;
  color: var(--app-text-title, #24344d);
}
.overview-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  margin-bottom: 24px;
}
.eyebrow {
  margin: 0 0 8px;
  font-size: 11px;
  font-weight: 650;
  letter-spacing: 0.16em;
  color: #6b83b5;
}
h1 {
  margin: 0;
  font-size: clamp(20px, 2vw, 28px);
  font-weight: 650;
  letter-spacing: -0.02em;
}
.header-note {
  color: #7d8ba1;
  margin: 10px 0 0;
  font-size: 13px;
}
.header-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  flex-shrink: 0;
}
.header-actions :deep(.el-button) {
  margin-left: 0;
}
.range-select {
  width: 128px;
}
.load-error {
  margin-bottom: 20px;
}
.loading-note {
  font-size: 13px;
  color: #728099;
}
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 16px;
}
.kpi-card {
  background: #fff;
  border: 1px solid #e8edf5;
  border-radius: 16px;
  padding: 22px 20px;
  box-shadow: 0 4px 16px #34598c04;
  min-width: 0;
}
.kpi-card p {
  font-size: 13px;
  color: #728099;
  margin: 0 0 14px;
}
.kpi-card strong {
  display: block;
  font-size: clamp(22px, 2vw, 32px);
  font-weight: 650;
  color: #24344d;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
.kpi-card span {
  display: block;
  color: #8793a8;
  font-size: 11px;
  line-height: 1.8;
  margin-top: 10px;
}
.scope-note {
  margin: 12px 0 20px;
  font-size: 12px;
  color: #8793a8;
}
.chart-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 20px;
}
.panel {
  min-width: 0;
  padding: 22px;
  border: 1px solid var(--app-surface-border, #e8edf5);
  border-radius: 16px;
  background: var(--app-surface-bg, #fff);
}
.panel-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 20px;
}
.panel-heading h2 {
  margin: 0;
  font-weight: 600;
  font-size: 15px;
}
.panel-heading > span {
  flex-shrink: 0;
  color: #8a96aa;
  font-size: 11px;
}
.chart {
  width: 100%;
  height: 290px;
}
.chart-panel :deep(.el-empty) {
  height: 290px;
  padding: 0;
}
.rank-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 20px;
  margin-top: 20px;
}
.rank-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  border-radius: 6px;
  font-size: 11px;
  font-weight: 600;
  color: #6b7a94;
  background: #f2f5fa;
}
.rank-badge.top {
  color: #365ee0;
  background: #eaf0ff;
}
.rank-sub {
  color: #728099;
  white-space: nowrap;
}
.rank-tokens {
  font-weight: 600;
  color: #24344d;
  white-space: nowrap;
}
.rank-cost {
  color: #3f6ad8;
  font-weight: 500;
  white-space: nowrap;
}
.bottom-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 20px;
  margin-top: 20px;
}
.panel-heading-right {
  display: inline-flex;
  align-items: center;
  gap: 14px;
}
.panel-heading-right > span {
  color: #8a96aa;
  font-size: 11px;
}
.recent-more-link {
  font-size: 12px;
  font-weight: 500;
  color: #416fe8;
  text-decoration: none;
}
.recent-more-link:hover {
  text-decoration: underline;
}
.table-scroll {
  overflow-x: auto;
}
table {
  width: 100%;
  border-collapse: collapse;
  text-align: left;
  font-size: 12px;
}
th {
  padding: 12px 10px;
  color: #8793a8;
  font-weight: 500;
  background: #f6f8fc;
  white-space: nowrap;
}
td {
  padding: 16px 10px;
  border-bottom: 1px solid #edf1f6;
  font-variant-numeric: tabular-nums;
}
.session-title {
  max-width: 240px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.session-status {
  color: #4d9e90;
  background: #eef9f6;
  padding: 4px 8px;
  border-radius: 5px;
  font-size: 10px;
}
.session-time {
  white-space: nowrap;
  color: #8793a8;
}
@media (max-width: 1400px) {
  .overview-header {
    align-items: flex-start;
    flex-direction: column;
  }
  .kpi-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
@media (max-width: 900px) {
  .dashboard {
    padding: 16px;
  }
  .kpi-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .chart-grid,
  .rank-grid,
  .bottom-grid {
    grid-template-columns: 1fr;
  }
}
@media (max-width: 480px) {
  .kpi-grid {
    grid-template-columns: 1fr;
  }
  .panel {
    padding: 16px;
  }
  .panel-heading {
    align-items: flex-start;
  }
  .panel-heading > span {
    display: none;
  }
}
</style>
