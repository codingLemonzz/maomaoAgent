<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue';
import type { TrajectoryRecord } from '../types';
import { trajectorySummary } from '../trajectory';
import WorkspaceIcon from './WorkspaceIcon.vue';
const props = defineProps<{
  records: TrajectoryRecord[];
  selectedId?: string;
  hoveredId?: string;
  turnsCollapsed: boolean;
  callsCollapsed: boolean;
  subCallsCollapsed: boolean;
}>();
const emit = defineEmits<{ select: [record: TrajectoryRecord]; hover: [id?: string] }>();
const root = ref<HTMLElement>();
const foldedTurns = ref(new Set<number>());
const turns = computed(() =>
  [...new Set(props.records.map(record => record.turn))].map(turn => ({
    turn,
    records: props.records.filter(record => record.turn === turn)
  }))
);
watch(
  () => props.selectedId,
  async id => {
    if (!id) return;
    const turn = props.records.find(record => record.id === id)?.turn;
    if (turn != null) foldedTurns.value.delete(turn);
    await nextTick();
    [...(root.value?.querySelectorAll<HTMLElement>('[data-record-id]') || [])]
      .find(row => row.dataset.recordId === id)
      ?.scrollIntoView?.({ block: 'nearest', behavior: 'smooth' });
  }
);
const summaries = computed(() => new Map(props.records.map(record => [record.id, trajectorySummary(record)])));
const labels = { user: '用户', context: '上下文', model: '助手', tool: '工具' };
</script>
<template>
  <div ref="root" class="dsh-trajectory-ledger">
    <section v-for="turn in turns" :key="turn.turn" class="dsh-ledger-turn">
      <button
        class="dsh-ledger-turn-heading"
        :data-turn="turn.turn"
        :aria-expanded="!turnsCollapsed && !foldedTurns.has(turn.turn)"
        @click="foldedTurns.has(turn.turn) ? foldedTurns.delete(turn.turn) : foldedTurns.add(turn.turn)"
      >
        <span>
          <WorkspaceIcon
            :name="turnsCollapsed || foldedTurns.has(turn.turn) ? 'square-plus' : 'square-minus'"
            :size="12"
          />
          第 {{ turn.turn }} 轮
        </span>
        <small>{{ turn.records.length }} 个事件</small>
      </button>
      <template v-if="!turnsCollapsed && !foldedTurns.has(turn.turn)">
        <template v-for="record in turn.records" :key="record.id">
          <div
            v-if="
              !(callsCollapsed && record.kind === 'tool' && record.depth > 0) &&
              !(subCallsCollapsed && record.depth > 1)
            "
            class="dsh-ledger-record"
            :class="{
              selected: selectedId === record.id,
              hovered: hoveredId === record.id,
              failed: ['FAILED', 'ERROR'].includes(record.status || '')
            }"
            :data-record-id="record.id"
            @mouseenter="emit('hover', record.id)"
            @mouseleave="emit('hover', undefined)"
          >
            <button class="dsh-ledger-row" :aria-pressed="selectedId === record.id" @click="emit('select', record)">
              <span class="dsh-ledger-role">
                <span class="dsh-ledger-kind" :data-kind="record.kind">{{ labels[record.kind] }}</span>
              </span>
              <span
                class="dsh-ledger-title"
                :style="{ paddingLeft: Math.min(4, record.depth) * 8 + 'px' }"
                :title="[record.title, summaries.get(record.id)].filter(Boolean).join(' · ')"
              >
                {{
                  record.kind === 'context' && record.meta?.spanType !== 'COMPACTION'
                    ? summaries.get(record.id)
                    : record.title
                }}
                <small
                  v-if="(record.kind !== 'context' || record.meta?.spanType === 'COMPACTION') && summaries.get(record.id)"
                >
                  {{ summaries.get(record.id) }}
                </small>
              </span>
              <span class="dsh-ledger-metric">
                {{ record.durationMs != null ? (record.durationMs / 1000).toFixed(2) + 's' : '—' }}
              </span>
              <span
                class="dsh-ledger-dot"
                :class="{
                  failed: ['FAILED', 'ERROR'].includes(record.status || ''),
                  running: record.status === 'RUNNING'
                }"
              />
            </button>
          </div>
        </template>
      </template>
    </section>
    <p v-if="!records.length" class="dsh-panel-empty">当前筛选条件下没有事件</p>
  </div>
</template>
