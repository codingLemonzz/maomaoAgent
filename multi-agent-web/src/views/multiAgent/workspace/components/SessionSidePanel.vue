<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import type { Agent, Session, SessionFile } from '@/api/multiAgent/types';
import type { TrajectoryRecord, WorkspaceMessage, WorkspaceTrace } from '../types';
import FilePreview from './FilePreview.vue';
import WorkspaceFileExplorer from './WorkspaceFileExplorer.vue';
import WorkspaceIcon from './WorkspaceIcon.vue';
const props = defineProps<{
  session?: Session;
  agent?: Agent;
  nickname: string;
  files: SessionFile[];
  messages?: WorkspaceMessage[];
  plans: WorkspaceTrace[];
  records?: TrajectoryRecord[];
  disabled: boolean;
}>();
const emit = defineEmits<{
  close: [];
  attach: [file: SessionFile];
  inspect: [record: TrajectoryRecord];
  locateTurn: [messageId: string];
}>();
const tab = defineModel<string>('tab', { default: 'files' });
const fullscreen = defineModel<boolean>('fullscreen', { default: false });
const opened = ref<SessionFile[]>([]);
const tasks = computed(() => (props.records || []).filter(record => record.kind === 'tool'));
const selectedFile = computed(() => opened.value.find(file => 'file:' + file.id === tab.value));
function openFile(file: SessionFile) {
  if (!opened.value.some(item => String(item.id) === String(file.id))) opened.value.push(file);
  tab.value = 'file:' + file.id;
}
function closeFile(file: SessionFile) {
  const index = opened.value.findIndex(item => String(item.id) === String(file.id));
  opened.value = opened.value.filter(item => String(item.id) !== String(file.id));
  if (tab.value === 'file:' + file.id)
    tab.value = opened.value.length ? 'file:' + opened.value[Math.min(index, opened.value.length - 1)].id : 'files';
}
watch(
  () => props.session?.id,
  () => {
    opened.value = [];
    tab.value = 'files';
    fullscreen.value = false;
  }
);
defineExpose({ openFile });
</script>
<template>
  <aside class="dsh-session-panel" aria-label="会话面板" @keydown.esc="fullscreen = false">
    <header class="dsh-dock-header">
      <div class="dsh-dock-tabs" role="tablist" aria-label="工作区预览标签">
        <button role="tab" :aria-selected="tab === 'files'" @click="tab = 'files'">工作区文件</button>
        <button role="tab" :aria-selected="tab === 'tasks'" @click="tab = 'tasks'">任务</button>
        <div
          v-for="file in opened"
          :key="file.id"
          class="dsh-dock-file-tab"
          :class="{ active: tab === 'file:' + file.id }"
        >
          <button
            role="tab"
            :aria-selected="tab === 'file:' + file.id"
            :title="file.sandboxPath || file.fileName"
            @click="tab = 'file:' + file.id"
          >
            {{ file.fileName }}
          </button>
          <button class="dsh-tab-close" :aria-label="'关闭预览 ' + file.fileName" @click="closeFile(file)">
            <WorkspaceIcon name="close" :size="12" />
          </button>
        </div>
      </div>
      <button
        class="dsh-icon-button"
        :aria-label="fullscreen ? '退出面板全屏' : '面板全屏'"
        :title="fullscreen ? '退出全屏' : '全屏'"
        @click="fullscreen = !fullscreen"
      >
        <WorkspaceIcon :name="fullscreen ? 'exit-fullscreen' : 'fullscreen'" :size="16" />
      </button>
      <button
        class="dsh-icon-button"
        aria-label="关闭会话面板"
        title="收起右侧边栏"
        @click="
          fullscreen = false;
          emit('close');
        "
      >
        <WorkspaceIcon name="close" />
      </button>
    </header>
    <div v-show="tab === 'files'" class="dsh-panel-scroll">
      <WorkspaceFileExplorer
        :files="files"
        :messages="messages"
        :selected-id="selectedFile ? String(selectedFile.id) : undefined"
        can-locate
        @select="openFile"
        @locate-turn="emit('locateTurn', $event)"
      />
    </div>
    <div v-show="tab === 'tasks'" class="dsh-panel-scroll">
      <section class="dsh-panel-section">
        <h3>当前环境 / 智能体</h3>
        <div class="dsh-environment">{{ agent?.agentName || '待选择主脑' }}</div>
        <div class="dsh-environment muted">{{ agent?.modelName }} · {{ nickname }} · 个人隔离会话</div>
      </section>
      <section v-if="plans.length" class="dsh-panel-section">
        <h3>任务计划进度</h3>
        <div v-for="plan in plans" :key="plan.key" class="dsh-plan-row">
          <WorkspaceIcon :name="plan.status === 'RUNNING' ? 'plan' : 'check'" :size="14" />
          <span>{{ plan.title }}</span>
        </div>
      </section>
      <section class="dsh-panel-section">
        <h3>执行任务 · {{ tasks.length }}</h3>
        <button v-for="task in tasks" :key="task.id" class="dsh-task-item" @click="emit('inspect', task)">
          <span>{{ task.title }}</span>
          <small>{{ task.status }} · {{ task.durationMs ?? '—' }}ms</small>
        </button>
        <p v-if="!tasks.length" class="dsh-panel-empty">尚无执行任务</p>
      </section>
    </div>
    <div v-for="file in opened" v-show="tab === 'file:' + file.id" :key="file.id" class="dsh-dock-preview">
      <FilePreview :file="file" :disabled="disabled" docked @attach="emit('attach', $event)" />
    </div>
  </aside>
</template>
