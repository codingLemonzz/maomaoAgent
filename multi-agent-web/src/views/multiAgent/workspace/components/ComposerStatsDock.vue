<script setup lang="ts">
import { computed, ref } from 'vue';
import type { ContextMetricsSnapshot } from '@/api/multiAgent/types';
import type { WorkspaceMessage } from '../types';
import { compactTokens, deriveWorkspaceStats } from '../metrics';
import { usePopoverDismiss } from '../usePopoverDismiss';
import WorkspaceIcon from './WorkspaceIcon.vue';

const props = defineProps<{
  messages: WorkspaceMessage[];
  liveContext?: ContextMetricsSnapshot;
  canCompact?: boolean;
  compacting?: boolean;
  inline?: boolean;
}>();

const emit = defineEmits<{ compact: [] }>();
const baseStats = computed(() => deriveWorkspaceStats(props.messages));
const stats = computed(() => {
  const base = baseStats.value;
  if (!props.liveContext) return base;
  return {
    ...base,
    context: {
      window: props.liveContext.contextWindow,
      used: props.liveContext.usedTokens,
      percent: props.liveContext.percent,
      system: props.liveContext.systemTokens,
      tools: props.liveContext.toolsTokens,
      conversation: props.liveContext.messageTokens
    }
  };
});

const contextPercent = computed(() => stats.value.context.percent);
const contextPercentText = computed(() => {
  const p = contextPercent.value;
  if (p == null) return '—';
  if (p > 0 && p < 100) return `${p.toFixed(1)}%`;
  return `${p.toFixed(0)}%`;
});
const contextTone = computed(() => {
  const p = contextPercent.value ?? 0;
  if (p >= 85) return 'is-danger';
  if (p >= 60) return 'is-warn';
  return 'is-normal';
});
const speedTone = computed(() => {
  const s = stats.value.speed;
  if (s == null) return '';
  if (s >= 60) return 'is-speed-fast';
  if (s >= 25) return 'is-speed-medium';
  if (s >= 10) return 'is-speed-slow';
  return 'is-speed-very-slow';
});

const remainingTokens = computed(() => {
  const used = stats.value.context.used;
  const win = stats.value.context.window;
  if (used == null || win == null) return undefined;
  return Math.max(0, win - used);
});

const contextBreakdown = computed(() => {
  const rows = [
    { key: 'system', part: 0, label: '系统上下文', value: stats.value.context.system },
    { key: 'tools', part: 1, label: '工具上下文', value: stats.value.context.tools },
    { key: 'conversation', part: 2, label: '对话上下文', value: stats.value.context.conversation }
  ];
  const breakdownTotal = rows.reduce((sum, row) => sum + (row.value ?? 0), 0);
  const denominator = Math.max(stats.value.context.used || 0, breakdownTotal);
  return rows.map(row => ({
    ...row,
    barPercent: denominator > 0 && row.value != null ? Math.min(100, (row.value / denominator) * 100) : 0,
    share: denominator > 0 && row.value != null ? `${Math.min(100, (row.value / denominator) * 100).toFixed(0)}%` : undefined
  }));
});
const cacheUnreported = computed(() => stats.value.cacheReported === false && stats.value.cached === 0);

function formatDuration(ms: number): string {
  const sec = ms / 1000;
  if (sec < 60) return `${sec.toFixed(sec >= 10 ? 1 : 2)}s`;
  const m = Math.floor(sec / 60);
  const s = (sec % 60).toFixed(1);
  return `${m}m ${s}s`;
}

function formatNumber(value?: number): string {
  if (value == null) return '未记录';
  return value.toLocaleString('en-US');
}

const open = ref<'activity' | 'tokens' | 'context'>();
const anchor = ref<HTMLElement>();
usePopoverDismiss(anchor, () => {
  open.value = undefined;
});
</script>

<template>
  <div
    ref="anchor"
    class="dsh-stats-dock"
    :class="{ 'is-inline': inline }"
    @keydown.esc="open = undefined"
  >
    <template v-if="inline">
      <button
        type="button"
        class="dsh-telemetry-pill dsh-context-trigger"
        :class="contextTone"
        :aria-expanded="open === 'context'"
        aria-label="上下文占用"
        title="查看上下文构成与手动压缩"
        @click="open = open === 'context' ? undefined : 'context'"
      >
        <svg width="16" height="16" viewBox="0 0 16 16" aria-hidden="true">
          <circle
            cx="8"
            cy="8"
            r="5.8"
            fill="none"
            stroke="currentColor"
            stroke-opacity="0.22"
            stroke-width="2"
          />
          <circle
            cx="8"
            cy="8"
            r="5.8"
            fill="none"
            stroke="currentColor"
            stroke-width="2.1"
            stroke-linecap="round"
            :stroke-dasharray="`${(36.44 * Math.min(100, Math.max(0, contextPercent || 0))) / 100} 36.44`"
            transform="rotate(-90 8 8)"
          />
        </svg>
        <span class="dsh-telemetry-value">{{ contextPercentText }}</span>
      </button>

      <button
        type="button"
        class="dsh-telemetry-pill dsh-speed-trigger"
        :class="speedTone"
        :aria-expanded="open === 'activity'"
        aria-label="输出速率与 Token 用量"
        title="查看运行效率与 Token 构成"
        @click="open = open === 'activity' ? undefined : 'activity'"
      >
        <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
          <circle cx="8" cy="8" r="6" stroke="currentColor" stroke-width="1.5" />
          <path
            d="M4.8 10.2a4.3 4.3 0 0 1 6.4 0"
            stroke="currentColor"
            stroke-width="1.2"
            stroke-linecap="round"
            stroke-opacity="0.45"
          />
          <path d="M8 8.3 10.6 5.8" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" />
          <circle cx="8" cy="8.4" r="1.1" fill="currentColor" />
        </svg>
        <span v-if="stats.speed != null" class="dsh-telemetry-value">{{ stats.speed.toFixed(1) }} tok/s</span>
        <span v-else class="dsh-telemetry-value is-muted">{{ stats.turns }} 轮 {{ stats.steps }} 步</span>
        <span v-if="stats.speed != null" class="dsh-sr-only">{{ stats.turns }} 轮 {{ stats.steps }} 步</span>
      </button>
    </template>

    <template v-else>
      <button :aria-expanded="open === 'activity'" @click="open = open === 'activity' ? undefined : 'activity'">
        <WorkspaceIcon name="clock" :size="14" />
        {{ stats.turns }} 轮 {{ stats.steps }} 步 · {{ stats.speed == null ? '—' : stats.speed.toFixed(1) + ' tok/s' }}
      </button>
      <button :aria-expanded="open === 'tokens'" @click="open = open === 'tokens' ? undefined : 'tokens'">
        <WorkspaceIcon name="database" :size="14" />
        {{ compactTokens(stats.tokens) }} tok · 缓存命中
        {{ cacheUnreported ? '模型未上报' : stats.cachePercent == null ? '—' : stats.cachePercent.toFixed(0) + '%' }}
      </button>
      <button
        :aria-expanded="open === 'context'"
        aria-label="上下文占用"
        title="点击查看上下文构成并可手动压缩"
        :class="['dsh-context-trigger', contextTone]"
        @click="open = open === 'context' ? undefined : 'context'"
      >
        <svg width="14" height="14" viewBox="0 0 14 14" aria-hidden="true">
          <circle cx="7" cy="7" r="5.5" fill="none" stroke="var(--dsw-alias-border-l3)" stroke-width="2" />
          <circle
            cx="7"
            cy="7"
            r="5.5"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
            :stroke-dasharray="`${(34.56 * (stats.context.percent || 0)) / 100} 34.56`"
            transform="rotate(-90 7 7)"
          />
        </svg>
        <span>上下文 {{ stats.context.percent == null ? '—' : stats.context.percent.toFixed(0) + '%' }}</span>
      </button>
    </template>

    <div
      v-if="open"
      class="dsh-stats-popover dsh-glass-popover"
      :class="{ 'is-inline-popover': inline }"
      role="dialog"
      aria-label="会话统计详情"
    >
      <template v-if="open === 'activity'">
        <header class="dsh-pop-header">
          <strong>运行效率与用量</strong>
          <span class="dsh-pop-badge">{{ stats.turns }} 轮 · {{ stats.steps }} 步</span>
        </header>
        <div class="dsh-pop-kpi-grid">
          <div class="dsh-pop-kpi">
            <span>输出速度</span>
            <strong :class="speedTone">
              {{ stats.speed == null ? '—' : stats.speed.toFixed(1) }}
              <small v-if="stats.speed != null">tok/s</small>
            </strong>
          </div>
          <div class="dsh-pop-kpi">
            <span>平均首字 TTFT</span>
            <strong>
              {{ stats.averageTtft == null ? '—' : stats.averageTtft.toFixed(0) }}
              <small v-if="stats.averageTtft != null">ms</small>
            </strong>
          </div>
        </div>
        <div class="dsh-pop-section">
          <div class="dsh-pop-section-title">耗时分布</div>
          <dl class="dsh-pop-kv">
            <dt>总耗时</dt>
            <dd>{{ formatDuration(stats.totalMs) }}</dd>
            <dt>模型推理</dt>
            <dd>{{ formatDuration(stats.llmMs) }}</dd>
            <dt>工具执行</dt>
            <dd>{{ formatDuration(stats.toolMs) }}</dd>
          </dl>
        </div>
        <div class="dsh-pop-section">
          <div class="dsh-pop-section-title">Token 用量</div>
          <dl class="dsh-pop-kv">
            <dt>输入 Token</dt>
            <dd>{{ compactTokens(stats.input) }}</dd>
            <dt>输出 Token</dt>
            <dd>{{ compactTokens(stats.output) }}</dd>
            <dt>缓存命中</dt>
            <dd :title="cacheUnreported ? '当前模型接口未返回缓存命中字段（如 prompt_tokens_details.cached_tokens）' : undefined">
              <template v-if="cacheUnreported">模型未上报</template>
              <template v-else>
                {{ stats.cachePercent == null ? '—' : stats.cachePercent.toFixed(0) + '%' }}
                <small v-if="stats.cached > 0">({{ compactTokens(stats.cached) }})</small>
              </template>
            </dd>
            <dt class="is-total">累计总计</dt>
            <dd class="is-total">{{ compactTokens(stats.tokens) }}</dd>
          </dl>
        </div>
      </template>

      <template v-else-if="open === 'tokens'">
        <header class="dsh-pop-header">
          <strong>Token 构成</strong>
          <span class="dsh-pop-badge">{{ compactTokens(stats.tokens) }}</span>
        </header>
        <dl class="dsh-pop-kv">
          <dt>输入 Token</dt>
          <dd>{{ formatNumber(stats.input) }}</dd>
          <dt>缓存读取</dt>
          <dd :title="cacheUnreported ? '当前模型接口未返回缓存命中字段（如 prompt_tokens_details.cached_tokens）' : undefined">
            {{ cacheUnreported ? '模型未上报' : formatNumber(stats.cached) }}
          </dd>
          <dt>输出 Token</dt>
          <dd>{{ formatNumber(stats.output) }}</dd>
          <dt class="is-total">总计</dt>
          <dd class="is-total">{{ formatNumber(stats.tokens) }}</dd>
        </dl>
      </template>

      <template v-else>
        <header class="dsh-pop-header">
          <strong>上下文占用</strong>
          <span class="dsh-pop-badge" :class="contextTone">{{ contextPercentText }}</span>
        </header>
        <div class="dsh-pop-context-meta">
          <span class="dsh-pop-context-ratio">
            {{ stats.context.used ?? '—' }} / {{ stats.context.window ?? '窗口上限未记录' }}
          </span>
          <span v-if="remainingTokens != null" class="dsh-pop-context-rem">
            剩余 {{ compactTokens(remainingTokens) }}
          </span>
        </div>
        <div class="dsh-context-bar">
          <span
            v-for="row in contextBreakdown"
            :key="row.key"
            :data-part="row.part"
            :style="{ width: `${row.barPercent}%` }"
          />
        </div>
        <dl class="dsh-pop-kv dsh-pop-legend">
          <template v-for="row in contextBreakdown" :key="row.key">
            <dt>
              <i class="dsh-legend-dot" :data-part="row.part" aria-hidden="true" />
              {{ row.label }}
            </dt>
            <dd>
              {{ formatNumber(row.value) }}
              <small v-if="row.share">{{ row.share }}</small>
            </dd>
          </template>
        </dl>
        <div class="dsh-context-actions">
          <button
            type="button"
            class="dsh-compact-btn"
            :disabled="!canCompact || compacting"
            @click="emit('compact')"
          >
            <WorkspaceIcon name="compress" :size="13" />
            {{ compacting ? '正在压缩上下文…' : '手动压缩上下文' }}
          </button>
        </div>
      </template>
    </div>
  </div>
</template>
