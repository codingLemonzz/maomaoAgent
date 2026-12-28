<script setup lang="ts">
import type { QueuedTurn } from '../types';
import WorkspaceIcon from './WorkspaceIcon.vue';

defineProps<{
  items: QueuedTurn[];
  running: boolean;
}>();

const emit = defineEmits<{
  steer: [item: QueuedTurn];
  edit: [item: QueuedTurn];
  remove: [id: string];
}>();
</script>

<template>
  <section v-if="items.length" class="dsh-queue-dock" aria-label="待发送消息队列">
    <header class="dsh-queue-header">
      <strong>待发送队列（{{ items.length }}）</strong>
      <span>{{ running ? '当前轮次结束后自动发送，或点击「立即插话」实时引导' : '即将自动发送' }}</span>
    </header>
    <ul class="dsh-queue-list">
      <li v-for="item in items" :key="item.id" class="dsh-queue-item">
        <span class="dsh-queue-text" :title="item.prompt">{{ item.prompt }}</span>
        <div class="dsh-queue-actions">
          <button
            v-if="running"
            type="button"
            class="dsh-queue-steer"
            title="立即作为运行中补充指令发送给模型"
            @click="emit('steer', item)"
          >
            <WorkspaceIcon name="bolt" :size="12" />
            立即插话
          </button>
          <button type="button" class="dsh-icon-button" aria-label="编辑排队消息" title="编辑" @click="emit('edit', item)">
            <WorkspaceIcon name="edit" :size="13" />
          </button>
          <button type="button" class="dsh-icon-button" aria-label="移除排队消息" title="移除" @click="emit('remove', item.id)">
            <WorkspaceIcon name="close" :size="12" />
          </button>
        </div>
      </li>
    </ul>
  </section>
</template>
