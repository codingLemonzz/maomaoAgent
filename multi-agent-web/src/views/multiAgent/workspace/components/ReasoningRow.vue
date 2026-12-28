<script setup lang="ts">
import { computed, ref } from 'vue';
import WorkspaceIcon from './WorkspaceIcon.vue';
const props = defineProps<{ content: string; running?: boolean }>();
const emit = defineEmits<{ inspect: [] }>();
const expanded = ref(false);
function firstLine(text: string): string {
  const newline = text.indexOf('\n');
  return newline === -1 ? text : text.slice(0, newline);
}
/** 与原生 DSH 同步：段落首行换行完成后，摘要才推进到该段。 */
function latestCompletedParagraphFirstLine(text: string): string {
  let summary = '',
    paragraphStart = 0;
  const separator = /\r?\n(?:[\t ]*\r?\n)+/g;
  while (true) {
    const nextParagraph = separator.exec(text);
    const paragraphEnd = nextParagraph === null ? text.length : nextParagraph.index + nextParagraph[0].indexOf('\n');
    const newline = text.indexOf('\n', paragraphStart);
    if (newline !== -1 && newline <= paragraphEnd) {
      const candidate = text.slice(paragraphStart, newline).trim();
      if (candidate !== '') summary = candidate;
    }
    if (nextParagraph === null) return summary;
    paragraphStart = nextParagraph.index + nextParagraph[0].length;
  }
}
const preview = computed(() =>
  (props.running ? latestCompletedParagraphFirstLine(props.content) : firstLine(props.content)).replaceAll('**', '')
);
</script>
<template>
  <div class="dsh-reasoning">
    <button class="dsh-disclosure" :aria-expanded="expanded" @click="expanded = !expanded">
      <WorkspaceIcon name="brain" />
      <span class="dsh-disclosure-title">{{ running ? '深度思考' : '已深度思考' }}</span>
      <span class="dsh-separator" />
      <span class="dsh-disclosure-summary" :class="{ 'is-streaming': running }">
        <span :class="{ 'dsh-reasoning-shimmer': running }">{{ preview || (running ? '正在梳理思路…' : '') }}</span>
      </span>
      <WorkspaceIcon name="chevron" :size="12" class="dsh-disclosure-chevron" :class="{ expanded }" />
    </button>
    <div v-if="expanded" class="dsh-think-body">
      {{ content }}
      <div v-if="running" class="dsh-thinking-status">
        <span />
        思考中…
      </div>
      <button class="dsh-text-button" @click="emit('inspect')">在详情中检视</button>
    </div>
  </div>
</template>
