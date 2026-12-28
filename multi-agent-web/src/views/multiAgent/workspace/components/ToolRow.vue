<script setup lang="ts">
import { computed, ref } from 'vue';
import type { WorkspaceTrace } from '../types';
import WorkspaceIcon from './WorkspaceIcon.vue';
const props = defineProps<{ trace: WorkspaceTrace }>();
const emit = defineEmits<{ inspect: [] }>();
const expanded = ref(false);
const labels: Record<string, string> = {
  PLAN: '任务计划',
  SKILL: '加载技能',
  SCRIPT: '执行脚本',
  SUBAGENT: '调用子 Agent',
  TOOL: '调用工具',
  MCP: 'MCP 工具',
  MODEL: '模型调用',
  CONTEXT: '注入上下文',
  COMPACTION: '上下文自动压缩',
  FILE: '文件操作'
};
const icons: Record<string, string> = {
  PLAN: 'plan',
  SKILL: 'skill',
  SCRIPT: 'terminal',
  SUBAGENT: 'agent',
  TOOL: 'skill',
  MCP: 'skill',
  MODEL: 'agent',
  CONTEXT: 'file',
  COMPACTION: 'brain',
  FILE: 'file'
};
const failed = computed(() => ['FAILED', 'ERROR'].includes(props.trace.status || ''));
const title = computed(() => {
  if (['FILE', 'TOOL'].includes(props.trace.kind)) {
    const tool = String(props.trace.meta?.toolName || props.trace.title)
      .match(/\b(?:file_(?:list|read|write|edit|delete|presign)|mcp_fetch_file|mcp_poll_until)\b/i)?.[0]
      .toLowerCase();
    const fileLabels: Record<string, string> = {
      file_list: '列出文件',
      file_read: '读取文件',
      file_write: '写入文件',
      file_edit: '编辑文件',
      file_delete: '删除文件',
      file_presign: '签发临时链接',
      mcp_fetch_file: '代拉远程产物',
      mcp_poll_until: '等待异步任务'
    };
    if (tool) return fileLabels[tool];
  }
  return labels[props.trace.kind] || props.trace.kind;
});
const inlineSummary = computed(() => {
  let summary = props.trace.summary?.trim() || '';
  if (/^[{["]/.test(summary)) {
    // MCP 结果可能在 content[].text 内再包一层 JSON，只提取可读进度。
    const pending: unknown[] = [summary];
    summary = '';
    for (let index = 0; index < pending.length && index < 30; index++) {
      let value = pending[index];
      if (typeof value === 'string') {
        if (!/^[{["]/.test(value.trim())) {
          if (!summary && value.trim()) summary = value;
          continue;
        }
        try {
          value = JSON.parse(value);
        } catch {
          continue;
        }
      }
      if (!value || typeof value !== 'object') continue;
      if (Array.isArray(value)) {
        pending.push(...value);
        continue;
      }
      const result = value as Record<string, unknown>;
      const progress = [
        ['状态', result.状态 ?? result.status],
        ['阶段', result.阶段 ?? result.stage ?? result.phase],
        ['进度', result.进度 ?? result.progress]
      ]
        .filter(([, detail]) => (typeof detail === 'string' && detail.trim()) || typeof detail === 'number')
        .filter(([, detail]) => !/^(recorded|ok)$/i.test(String(detail).trim()))
        .map(([label, detail]) => `${label}: ${detail}`)
        .join(' · ');
      if (progress) {
        summary = progress;
        break;
      }
      pending.push(result.structuredContent, result.content, result.data, result.result, result.summary, result.text);
    }
  }
  const traceTitle = props.trace.title.trim();
  if (traceTitle) {
    if (summary && traceTitle.includes(summary)) return '';
    summary = summary.split(traceTitle).join('');
  }
  return summary
    .split(/[·\n\r]+/)
    .map(part => part.replace(/\s+/g, ' ').replace(/^[\s:：,，;；|-]+|[\s:：,，;；|-]+$/g, ''))
    .filter(part => part && !/^(recorded|ok)$/i.test(part) && !/^[{[]/.test(part))
    .join(' · ')
    .slice(0, 80);
});
</script>
<template>
  <div class="dsh-tool-row" :class="{ 'is-compaction': trace.kind === 'COMPACTION' }">
    <button
      class="dsh-disclosure"
      :class="{ 'is-error': failed }"
      :aria-expanded="expanded"
      @click="expanded = !expanded"
    >
      <span v-if="trace.status === 'RUNNING'" class="dsh-agy-spinner dsh-tool-spinner" aria-hidden="true">
        <svg width="14" height="14" viewBox="0 0 16 16" fill="none">
          <circle cx="8" cy="8" r="5.8" stroke="currentColor" stroke-opacity="0.22" stroke-width="2" />
          <path d="M8 2.2a5.8 5.8 0 0 1 5.8 5.8" stroke="currentColor" stroke-width="2" stroke-linecap="round" />
        </svg>
      </span>
      <WorkspaceIcon v-else :name="icons[trace.kind] || 'skill'" />
      <span class="dsh-disclosure-title">{{ title }}</span>
      <span class="dsh-separator" />
      <span class="dsh-disclosure-summary">
        <template v-if="trace.kind !== 'COMPACTION'">{{ trace.title }}</template>
        <span v-if="inlineSummary" class="dsh-disclosure-detail">
          {{ trace.kind === 'COMPACTION' ? inlineSummary : '· ' + inlineSummary }}
        </span>
      </span>
      <span v-if="trace.agentType" class="dsh-mini-badge">
        {{ trace.agentType === 'CONFIG' ? '配置型' : `外部 ${trace.protocol || '服务'}` }}
      </span>
      <span class="dsh-trace-state">
        {{
          trace.durationMs
            ? `${(trace.durationMs / 1000).toFixed(1)}s`
            : trace.status === 'RUNNING'
              ? '执行中'
              : failed
                ? '失败'
                : trace.status === 'CANCELLED'
                  ? '已停止'
                  : '完成'
        }}
      </span>
      <WorkspaceIcon name="chevron" :size="12" class="dsh-disclosure-chevron" :class="{ expanded }" />
    </button>
    <template v-if="expanded">
      <button class="dsh-text-button dsh-inspect-trace" @click="emit('inspect')">在详情中检视</button>
      <div v-if="trace.kind === 'SCRIPT'" class="dsh-terminal-body">
        <header>
          <span>{{ trace.command || trace.title }}</span>
          <span>
            {{
              trace.exitCode != null ? `exit ${trace.exitCode}` : trace.status === 'RUNNING' ? '运行中' : trace.status
            }}
          </span>
        </header>
        <pre>{{ trace.output || '等待脚本输出…' }}</pre>
      </div>
      <div v-else-if="trace.kind === 'SUBAGENT'" class="dsh-io-card">
        <div class="dsh-io-section">
          <span>IN</span>
          <pre>{{ trace.input || trace.title }}</pre>
        </div>
        <div class="dsh-io-section">
          <span>OUT</span>
          <pre>{{ trace.summary || trace.output || '等待子 Agent 返回…' }}</pre>
        </div>
      </div>
      <div v-else class="dsh-tool-details">{{ trace.summary || trace.output || trace.title }}</div>
    </template>
  </div>
</template>
