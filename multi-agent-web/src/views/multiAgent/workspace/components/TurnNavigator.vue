<script setup lang="ts">
import { computed, ref } from 'vue';
import type { WorkspaceMessage } from '../types';
import { usePopoverDismiss } from '../usePopoverDismiss';
const props = defineProps<{ turns: WorkspaceMessage[]; messages?: WorkspaceMessage[]; activeId?: string }>();
const emit = defineEmits<{ select: [id: string] }>();
const root = ref<HTMLElement>(),
  hovered = ref<number>(),
  top = ref(0);
usePopoverDismiss(root, () => {
  hovered.value = undefined;
});
const preview = computed(() => {
  const user = props.turns[hovered.value ?? -1];
  if (!user) return undefined;
  const list = props.messages || [];
  const index = list.findIndex(message => String(message.id) === String(user.id));
  const next = list.slice(index + 1).find(message => ['USER', 'ASSISTANT'].includes(message.role.toUpperCase()));
  return { user, answer: next?.role.toUpperCase() === 'ASSISTANT' ? next.content : '' };
});
</script>
<template>
  <nav
    v-if="turns.length > 1"
    ref="root"
    class="dsh-turn-navigator"
    aria-label="对话轮次定位"
    @mouseleave="hovered = undefined"
  >
    <button
      v-for="(turn, index) in turns"
      :key="turn.id"
      :class="{ active: activeId === String(turn.id) }"
      :aria-label="'定位第 ' + (index + 1) + ' 轮'"
      @mouseenter="
        hovered = index;
        top = ($event.currentTarget as HTMLElement).offsetTop;
      "
      @focus="
        hovered = index;
        top = ($event.currentTarget as HTMLElement).offsetTop;
      "
      @click="emit('select', String(turn.id))"
    >
      <span />
    </button>
    <button
      v-if="preview"
      class="dsh-glass-popover dsh-turn-preview"
      :style="{ top: top + 'px' }"
      @click="emit('select', String(preview.user.id))"
    >
      <header>
        第 {{ (hovered ?? 0) + 1 }} 轮
        <small v-if="activeId === String(preview.user.id)">当前位置</small>
      </header>
      <strong>{{ preview.user.content }}</strong>
      <p>{{ preview.answer || '等待助手回复…' }}</p>
    </button>
  </nav>
</template>
