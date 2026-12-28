<script setup lang="ts">
import { computed, ref } from 'vue';
import type { TimelineProjection, TrajectoryRecord } from '../types';
const props = defineProps<{
  projection: TimelineProjection;
  selectedId?: string;
  hoveredId?: string;
  matches: Set<string>;
  searching: boolean;
  range?: { start: number; end: number };
}>();
const emit = defineEmits<{
  select: [record: TrajectoryRecord];
  range: [range?: { start: number; end: number }];
  hover: [id?: string];
}>();
const track = ref<HTMLElement>();
const drag = ref<{ start: number; end: number }>();
let origin = 0,
  dragging = false,
  moved = false;
const domain = computed(() => Math.max(1, props.projection.end - props.projection.start));
const turnBoundaries = computed(() =>
  [...new Set(props.projection.spans.map(span => span.record.turn))].map(turn => ({
    turn,
    start: Math.min(...props.projection.spans.filter(span => span.record.turn === turn).map(span => span.start))
  }))
);
const selection = computed(() => drag.value || props.range);
function point(event: PointerEvent) {
  const box = track.value!.getBoundingClientRect();
  return (
    props.projection.start +
    Math.min(1, Math.max(0, (event.clientX - box.left) / Math.max(1, box.width))) * domain.value
  );
}
function begin(event: PointerEvent) {
  if (event.button !== 0) return;
  origin = point(event);
  dragging = true;
  moved = false;
}
function move(event: PointerEvent) {
  if (!dragging) return;
  const end = point(event);
  if (Math.abs(end - origin) / domain.value > 0.005) moved = true;
  if (moved) {
    track.value?.setPointerCapture?.(event.pointerId);
    drag.value = { start: Math.min(origin, end), end: Math.max(origin, end) };
  }
}
function finish() {
  if (!dragging) return;
  dragging = false;
  if (moved && drag.value) emit('range', drag.value);
  drag.value = undefined;
}
function tooltip(record: TrajectoryRecord) {
  return `${record.kind === 'model' ? '模型' : record.kind === 'tool' ? '工具' : '输入'} · ${record.title}\n${record.startedAtMs == null ? '开始时间未记录' : `${record.startedAtMs} → ${record.startedAtMs + (record.durationMs || 0)} ms`}\n耗时 ${record.durationMs == null ? '未记录' : record.durationMs + ' ms'}${record.kind === 'model' ? `\nTTFT ${record.ttftMs ?? '—'} ms · 解码 ${record.durationMs != null && record.ttftMs != null ? Math.max(0, record.durationMs - record.ttftMs) : '—'} ms` : ''}`;
}
</script>
<template>
  <div class="dsh-trajectory-timeline">
    <div class="dsh-timeline-labels">
      <span>输入</span>
      <span>模型</span>
      <span>工具</span>
    </div>
    <div
      ref="track"
      class="dsh-timeline-track"
      aria-label="轨迹泳道，拖拽框选区间，双击清除"
      @pointerdown="begin"
      @pointermove="move"
      @pointerup="finish"
      @pointercancel="
        dragging = false;
        drag = undefined;
      "
      @dblclick="emit('range', undefined)"
    >
      <div
        v-if="selection"
        class="dsh-timeline-selection"
        :style="{
          left: `${((selection.start - projection.start) / domain) * 100}%`,
          width: `${((selection.end - selection.start) / domain) * 100}%`
        }"
      />
      <span
        v-for="boundary in turnBoundaries"
        :key="boundary.turn"
        class="dsh-timeline-boundary"
        :data-turn="boundary.turn"
        :style="{ left: ((boundary.start - projection.start) / domain) * 100 + '%' }"
      />
      <button
        v-for="span in projection.spans"
        :key="span.record.id"
        class="dsh-timeline-block"
        :data-kind="span.record.kind"
        :class="{
          hovered: hoveredId === span.record.id,
          selected: selectedId === span.record.id,
          failed: ['FAILED', 'ERROR'].includes(span.record.status || ''),
          unmatched: searching && !matches.has(span.record.id)
        }"
        :style="{
          left: `${((span.start - projection.start) / domain) * 100}%`,
          width: `max(2px, calc(${((span.end - span.start) / domain) * 100}% - 2px))`,
          top: `${7 + span.record.lane * 14}px`
        }"
        :title="tooltip(span.record)"
        @mouseenter="emit('hover', span.record.id)"
        @mouseleave="emit('hover', undefined)"
        :aria-label="span.record.title"
        @click.stop="!moved && emit('select', span.record)"
      >
        <template v-if="span.record.kind === 'model' && span.record.ttftMs != null && span.record.durationMs">
          <span
            class="dsh-model-ttft"
            :style="{ width: Math.min(100, Math.max(0, (span.record.ttftMs / span.record.durationMs) * 100)) + '%' }"
          />
          <span class="dsh-model-decode" />
        </template>
      </button>
      <span v-if="!projection.spans.length" class="dsh-timeline-empty">暂无轨迹</span>
    </div>
  </div>
</template>
