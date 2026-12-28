<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import type { TrajectoryRecord } from '../types';
import { projectTimeline, trajectoryMatches } from '../trajectory';
import TrajectoryDetailDrawer from './TrajectoryDetailDrawer.vue';
import TrajectoryLedger from './TrajectoryLedger.vue';
import TrajectoryTimeline from './TrajectoryTimeline.vue';
import WorkspaceIcon from './WorkspaceIcon.vue';
const props = defineProps<{ records: TrajectoryRecord[]; selectedId?: string }>();
const emit = defineEmits<{ select: [record: TrajectoryRecord] }>();
const duration = ref(false),
  turnsCollapsed = ref(false),
  callsCollapsed = ref(false),
  subCallsCollapsed = ref(false),
  search = ref('');
const hoveredRecordId = ref<string>();
const detailOpen = ref(false);
const localSelectedId = ref<string>();
const selected = computed(() =>
  props.records.find(record => record.id === (localSelectedId.value || props.selectedId))
);
function select(record: TrajectoryRecord) {
  localSelectedId.value = record.id;
  detailOpen.value = true;
  turnsCollapsed.value = callsCollapsed.value = subCallsCollapsed.value = false;
  emit('select', record);
}
const range = ref<{ start: number; end: number }>();
const projection = computed(() => projectTimeline(props.records, duration.value));
const matches = computed(
  () => new Set(props.records.filter(record => trajectoryMatches(record, search.value)).map(record => record.id))
);
const visible = computed(() =>
  projection.value.spans
    .filter(
      span =>
        matches.value.has(span.record.id) &&
        (!range.value || (span.start <= range.value.end && span.end >= range.value.start))
    )
    .map(span => span.record)
);
watch(
  () => props.selectedId,
  id => {
    localSelectedId.value = id;
    detailOpen.value = !!id;
    turnsCollapsed.value = false;
    callsCollapsed.value = false;
    subCallsCollapsed.value = false;
  }
);
watch(duration, () => {
  range.value = undefined;
});
</script>
<template>
  <div class="dsh-trajectory-view">
    <div class="dsh-trajectory-toolbar" role="toolbar" aria-label="轨迹工具栏">
      <button :aria-pressed="duration" @click="duration = !duration">
        <WorkspaceIcon name="clock" :size="12" />
        时长
      </button>
      <button :aria-pressed="turnsCollapsed" @click="turnsCollapsed = !turnsCollapsed">
        <WorkspaceIcon :name="turnsCollapsed ? 'square-plus' : 'square-minus'" :size="12" />
        轮次
      </button>
      <button :aria-pressed="callsCollapsed" @click="callsCollapsed = !callsCollapsed">
        <WorkspaceIcon :name="callsCollapsed ? 'square-plus' : 'square-minus'" :size="12" />
        调用
      </button>
      <button :aria-pressed="subCallsCollapsed" @click="subCallsCollapsed = !subCallsCollapsed">
        <WorkspaceIcon :name="subCallsCollapsed ? 'square-plus' : 'square-minus'" :size="12" />
        子调用
      </button>
      <button v-if="range" @click="range = undefined">清除区间</button>
      <label>
        <WorkspaceIcon name="search" :size="11" />
        <input v-model="search" type="search" placeholder="搜索轨迹" aria-label="搜索轨迹" />
      </label>
    </div>
    <TrajectoryTimeline
      :projection="projection"
      :selected-id="selected?.id"
      :hovered-id="hoveredRecordId"
      @hover="hoveredRecordId = $event"
      :matches="matches"
      :searching="!!search.trim()"
      :range="range"
      @range="range = $event"
      @select="select"
    />
    <div class="dsh-trajectory-split">
      <TrajectoryLedger
        :records="visible"
        :selected-id="selected?.id"
        :hovered-id="hoveredRecordId"
        @hover="hoveredRecordId = $event"
        :turns-collapsed="turnsCollapsed"
        :calls-collapsed="callsCollapsed"
        :sub-calls-collapsed="subCallsCollapsed"
        @select="select"
      />
      <Transition name="dsh-detail-slide">
        <TrajectoryDetailDrawer v-if="detailOpen && selected" :record="selected" @close="detailOpen = false" />
      </Transition>
    </div>
  </div>
</template>
