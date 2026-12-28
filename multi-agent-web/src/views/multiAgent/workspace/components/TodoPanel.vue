<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import type { TodoItem } from '@/api/multiAgent/types';
import WorkspaceIcon from './WorkspaceIcon.vue';

const props = withDefaults(
  defineProps<{
    todos: TodoItem[];
    running?: boolean;
  }>(),
  { running: true }
);

const manualExpanded = ref<boolean>();
const expanded = computed(() => manualExpanded.value ?? props.running);

watch(
  () => props.running,
  (isRunning, wasRunning) => {
    if (wasRunning && !isRunning) manualExpanded.value = false;
  }
);

const counts = computed(() => {
  let completed = 0;
  let inProgress = 0;
  let pending = 0;
  for (const item of props.todos) {
    if (item.status === 'completed') completed++;
    else if (item.status === 'in_progress') inProgress++;
    else pending++;
  }
  const total = props.todos.length;
  const percent = total > 0 ? Math.round((completed / total) * 100) : 0;
  return { completed, inProgress, pending, total, percent };
});

const activeTask = computed(() => props.todos.find(item => item.status === 'in_progress')?.content);
</script>

<template>
  <section
    v-if="todos.length"
    class="dsh-todo-panel"
    :class="{ 'is-running': running, 'is-done': !running && counts.completed === counts.total }"
    aria-label="任务进度清单"
  >
    <button
      type="button"
      class="dsh-todo-header"
      :aria-expanded="expanded"
      @click="manualExpanded = !expanded"
    >
      <div class="dsh-todo-title">
        <span v-if="running && counts.inProgress > 0" class="dsh-agy-spinner" aria-hidden="true">
          <svg width="15" height="15" viewBox="0 0 16 16" fill="none">
            <circle cx="8" cy="8" r="6" stroke="currentColor" stroke-opacity="0.2" stroke-width="2" />
            <path d="M8 2a6 6 0 0 1 6 6" stroke="currentColor" stroke-width="2" stroke-linecap="round" />
          </svg>
        </span>
        <span v-else-if="counts.completed === counts.total" class="dsh-todo-head-done" aria-hidden="true">
          <svg width="11" height="11" viewBox="0 0 12 12" fill="none">
            <path d="M2.5 6.2 4.8 8.5 9.5 3.5" stroke="#ffffff" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
        </span>
        <WorkspaceIcon v-else name="plan" :size="15" />
        <strong>任务进度</strong>
        <span class="dsh-todo-summary">
          {{ counts.completed }}/{{ counts.total }} 已完成
          <template v-if="counts.inProgress">
            · {{ counts.inProgress }} {{ running ? '进行中' : '已中断' }}
          </template>
          <template v-if="counts.pending"> · {{ counts.pending }} 待办</template>
        </span>
        <span v-if="!expanded && activeTask" class="dsh-todo-active-preview">{{ activeTask }}</span>
      </div>
      <div class="dsh-todo-header-right">
        <span class="dsh-todo-mini-bar" aria-hidden="true">
          <i :style="{ width: `${counts.percent}%` }" />
        </span>
        <WorkspaceIcon name="chevron" :size="12" class="dsh-todo-chevron" :class="{ expanded }" />
      </div>
    </button>
    <ul v-if="expanded" class="dsh-todo-list">
      <li
        v-for="(item, index) in todos"
        :key="`${index}:${item.content}`"
        class="dsh-todo-item"
        :class="[`is-${item.status}`, { 'is-stopped': item.status === 'in_progress' && !running }]"
      >
        <span
          v-if="item.status === 'in_progress' && running"
          class="dsh-agy-spinner dsh-todo-spinner"
          aria-hidden="true"
        >
          <svg width="15" height="15" viewBox="0 0 16 16" fill="none">
            <circle cx="8" cy="8" r="5.8" stroke="currentColor" stroke-opacity="0.22" stroke-width="2" />
            <path d="M8 2.2a5.8 5.8 0 0 1 5.8 5.8" stroke="currentColor" stroke-width="2" stroke-linecap="round" />
          </svg>
        </span>
        <span
          v-else-if="item.status === 'in_progress'"
          class="dsh-todo-dot is-stopped"
          aria-hidden="true"
          title="已中断"
        >
          <svg width="8" height="8" viewBox="0 0 10 10" fill="none">
            <rect x="2" y="2" width="6" height="6" rx="1.2" fill="currentColor" />
          </svg>
        </span>
        <span v-else class="dsh-todo-dot" aria-hidden="true">
          <svg v-if="item.status === 'completed'" width="10" height="10" viewBox="0 0 12 12" fill="none">
            <path d="M2.5 6.2 4.8 8.5 9.5 3.5" stroke="#ffffff" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
        </span>
        <span class="dsh-todo-text">{{ item.content }}</span>
      </li>
    </ul>
  </section>
</template>
