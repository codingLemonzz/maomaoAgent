<script setup lang="ts">
import { ElMessage } from 'element-plus';
import { computed, ref, watch } from 'vue';
import type { TrajectoryRecord } from '../types';
import MessageContent from '../../components/MessageContent.vue';
import { traceText, trajectorySummary } from '../trajectory';
import { copyTextToClipboard } from '../browserCompat';
import WorkspaceIcon from './WorkspaceIcon.vue';
const props = defineProps<{ record: TrajectoryRecord }>();
const emit = defineEmits<{ close: [] }>();
const tab = ref('概述');
const tabs = computed(() =>
  props.record.kind === 'tool' ? ['概述', '参数', '结果', '计时'] : ['概述', '预览', '原始内容']
);
watch(
  () => props.record.id,
  () => {
    tab.value = '概述';
  }
);
const raw = computed(() => JSON.stringify(props.record, null, 2));
const formatted = computed(() => {
  const value = tab.value === '参数' ? props.record.input : props.record.output;
  if (typeof value === 'string') {
    try {
      return JSON.stringify(JSON.parse(value), null, 2);
    } catch {
      return value;
    }
  }
  return traceText(value);
});
async function copy() {
  try {
    await copyTextToClipboard(['参数', '结果'].includes(tab.value) ? formatted.value : raw.value);
    ElMessage.success('已复制');
  } catch {
    ElMessage.error('复制失败');
  }
}
</script>
<template>
  <aside class="dsh-trajectory-detail" aria-label="轨迹详情" @keydown.esc="emit('close')">
    <header>
      <strong :title="record.title">{{ record.title }}</strong>
      <button class="dsh-icon-button" aria-label="关闭轨迹详情" @click="emit('close')">
        <WorkspaceIcon name="close" />
      </button>
    </header>
    <nav class="dsh-detail-tabs" role="tablist" aria-label="事件详情标签">
      <button v-for="item in tabs" :key="item" role="tab" :aria-selected="tab === item" @click="tab = item">
        {{ item }}
      </button>
    </nav>
    <div class="dsh-detail-content">
      <button class="dsh-detail-copy dsh-text-button" aria-label="复制轨迹详情" @click="copy">
        <WorkspaceIcon name="copy" :size="13" />
        复制
      </button>
      <template v-if="tab === '概述'">
        <dl>
          <dt>类型</dt>
          <dd>{{ record.kind }}</dd>
          <dt>状态</dt>
          <dd>{{ record.status || '—' }}</dd>
          <dt>目标</dt>
          <dd>{{ record.title }}</dd>
          <dt>耗时</dt>
          <dd>{{ record.durationMs ?? '—' }} ms</dd>
          <template v-if="record.kind === 'context'">
            <template v-if="record.meta?.historyCount != null">
              <dt>历史消息</dt>
              <dd>{{ record.meta.historyCount }} 条</dd>
            </template>
            <template v-if="typeof record.meta?.hasCompactedSummary === 'boolean'">
              <dt>压缩摘要</dt>
              <dd>{{ record.meta.hasCompactedSummary ? '已注入' : '未注入' }}</dd>
            </template>
            <template v-if="record.meta?.spanType === 'COMPACTION'">
              <dt>压缩消息</dt>
              <dd>{{ record.meta.compactedMessages ?? '—' }} 条</dd>
              <dt>压缩前 / 后</dt>
              <dd>{{ record.meta.originalTokens ?? '—' }} / {{ record.meta.compactedTokens ?? '—' }} tokens</dd>
            </template>
          </template>
          <template v-if="record.kind === 'tool'">
            <dt>命令</dt>
            <dd>{{ record.meta?.command || record.title }}</dd>
            <dt>退出码</dt>
            <dd>{{ record.meta?.exitCode ?? '—' }}</dd>
          </template>
          <template v-if="record.kind === 'model'">
            <dt>输入 / 输出</dt>
            <dd>{{ record.promptTokens ?? '—' }} / {{ record.completionTokens ?? '—' }} tok</dd>
            <dt>TTFT</dt>
            <dd>{{ record.ttftMs ?? '—' }} ms</dd>
          </template>
        </dl>
        <section v-if="record.kind === 'tool' && record.output != null">
          <h4>stdout / stderr</h4>
          <pre>{{ traceText(record.output) }}</pre>
        </section>
        <section v-else>
          <h4>摘要</h4>
          <pre>{{
            record.kind === 'context' ? trajectorySummary(record) : traceText(record.input || record.output)
          }}</pre>
        </section>
      </template>
      <template v-else-if="tab === '预览'">
        <section v-if="record.thinking">
          <h4>思考</h4>
          <div class="dsh-detail-thinking">{{ record.thinking }}</div>
        </section>
        <MessageContent :content="traceText(record.output || record.input)" />
      </template>
      <dl v-else-if="tab === '计时'">
        <dt>开始</dt>
        <dd>{{ record.startedAtMs ?? '未记录' }}</dd>
        <dt>结束</dt>
        <dd>
          {{
            record.startedAtMs != null && record.durationMs != null ? record.startedAtMs + record.durationMs : '未记录'
          }}
        </dd>
        <dt>耗时</dt>
        <dd>{{ record.durationMs ?? '—' }} ms</dd>
      </dl>
      <pre v-else>{{ tab === '原始内容' ? raw : formatted || '未记录' }}</pre>
    </div>
  </aside>
</template>
