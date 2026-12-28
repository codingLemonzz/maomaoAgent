<script setup lang="ts">
import type { InputTriggerOption } from '../inputTriggers';
import WorkspaceIcon from './WorkspaceIcon.vue';
defineProps<{ options: InputTriggerOption[]; active: number; symbol: string }>();
const emit = defineEmits<{ select: [option: InputTriggerOption] }>();
const labels = { skill: '技能', command: '指令', agent: '子 Agent', file: '文件' };
</script>
<template>
  <div id="dsh-input-trigger-list" class="dsh-input-trigger-menu" role="listbox" aria-label="输入引用建议">
    <header>{{ symbol === '/' ? '已授权技能与快捷指令' : '会话文件与已授权子 Agent' }}</header>
    <button
      v-for="(option, index) in options"
      :id="`dsh-trigger-${index}`"
      :key="option.key"
      role="option"
      :aria-selected="active === index"
      :class="{ active: active === index }"
      @mousedown.prevent
      @click="emit('select', option)"
    >
      <WorkspaceIcon :name="option.kind === 'agent' ? 'agent' : option.kind === 'file' ? 'file' : 'skill'" />
      <span>
        <strong>{{ option.label }}</strong>
        <small>{{ option.description }}</small>
      </span>
      <em>{{ labels[option.kind] }}</em>
    </button>
    <p v-if="!options.length">暂无匹配项</p>
  </div>
</template>
