<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import type { SessionFile } from '@/api/multiAgent/types';
import {
  groupSessionFilesByTurn,
  previewKind,
  sandboxFileTree,
  type FileGroupMessageLike
} from '../filePreview';
import { formatFileSize } from '../presentation';
import SandboxFileTree from './SandboxFileTree.vue';
import WorkspaceIcon from './WorkspaceIcon.vue';

const props = withDefaults(
  defineProps<{
    files: SessionFile[];
    messages?: FileGroupMessageLike[];
    selectedId?: string;
    canLocate?: boolean;
    emptyText?: string;
  }>(),
  {
    messages: () => [],
    canLocate: false,
    emptyText: '通过输入框上传资料，生成的交付物也会显示在这里。'
  }
);

const emit = defineEmits<{
  select: [file: SessionFile];
  locateTurn: [messageId: string];
}>();

const viewMode = ref<'turn' | 'tree'>('turn');
const keyword = ref('');
const collapsedKeys = ref(new Set<string>());

const icons: Record<string, string> = {
  image: 'image',
  pdf: 'file-pdf',
  html: 'file-code',
  json: 'file-code',
  code: 'file-code',
  csv: 'file-table',
  excel: 'file-table',
  docx: 'file-word',
  pptx: 'file-slides',
  markdown: 'file-text',
  text: 'file-text',
  unsupported: 'file'
};

const normalizedKeyword = computed(() => keyword.value.trim().toLowerCase());

const filteredFiles = computed(() => {
  if (!normalizedKeyword.value) return props.files;
  return props.files.filter(
    file =>
      file.fileName.toLowerCase().includes(normalizedKeyword.value) ||
      (file.sandboxPath || '').toLowerCase().includes(normalizedKeyword.value)
  );
});

const turnGroups = computed(() => groupSessionFilesByTurn(filteredFiles.value, props.messages));
const treeNodes = computed(() => sandboxFileTree(filteredFiles.value));
const hasTurns = computed(() => props.messages.some(m => (m.role || '').toUpperCase() === 'USER'));
const effectiveMode = computed<'turn' | 'tree'>(() => (hasTurns.value ? viewMode.value : 'tree'));

watch(
  () => turnGroups.value.map(g => g.key).join('|'),
  () => {
    // 超过 2 轮时默认展开最新一轮、折叠更早轮次，避免长会话刷屏；1~2 轮默认全展开方便对比。
    if (normalizedKeyword.value) {
      collapsedKeys.value = new Set();
      return;
    }
    const keys = turnGroups.value.map(g => g.key);
    if (keys.length > 2) {
      collapsedKeys.value = new Set(keys.slice(1));
    } else {
      collapsedKeys.value = new Set();
    }
  },
  { immediate: true }
);

function isExpanded(key: string): boolean {
  return !collapsedKeys.value.has(key);
}

function toggleGroup(key: string) {
  const next = new Set(collapsedKeys.value);
  if (next.has(key)) next.delete(key);
  else next.add(key);
  collapsedKeys.value = next;
}

function countLabel(uploads: number, outputs: number): string {
  const parts: string[] = [];
  if (uploads > 0) parts.push(`${uploads} 上传`);
  if (outputs > 0) parts.push(`${outputs} 产物`);
  return parts.join(' · ');
}
</script>

<template>
  <div class="dsh-file-explorer">
    <div v-if="files.length" class="dsh-file-explorer-bar">
      <div v-if="hasTurns" class="dsh-file-view-switch" role="tablist" aria-label="文件视图切换">
        <button
          type="button"
          role="tab"
          :aria-selected="effectiveMode === 'turn'"
          :class="{ active: effectiveMode === 'turn' }"
          @click="viewMode = 'turn'"
        >
          按对话
        </button>
        <button
          type="button"
          role="tab"
          :aria-selected="effectiveMode === 'tree'"
          :class="{ active: effectiveMode === 'tree' }"
          @click="viewMode = 'tree'"
        >
          按目录
        </button>
      </div>
      <div v-if="files.length >= 6" class="dsh-file-filter-box">
        <WorkspaceIcon name="search" :size="13" />
        <input v-model="keyword" type="text" placeholder="筛选文件名…" aria-label="筛选工作区文件" />
        <button v-if="keyword" type="button" class="dsh-file-filter-clear" aria-label="清空筛选" @click="keyword = ''">
          <WorkspaceIcon name="close" :size="11" />
        </button>
      </div>
    </div>

    <template v-if="!files.length">
      <p class="dsh-panel-empty">{{ emptyText }}</p>
    </template>
    <template v-else-if="!filteredFiles.length">
      <p class="dsh-panel-empty">未找到匹配「{{ keyword }}」的文件</p>
    </template>
    <div v-else-if="effectiveMode === 'turn'" class="dsh-turn-file-groups">
      <section v-for="group in turnGroups" :key="group.key" class="dsh-turn-file-group">
        <header class="dsh-turn-file-head">
          <button
            type="button"
            class="dsh-turn-file-toggle"
            :aria-expanded="isExpanded(group.key)"
            :title="group.prompt"
            @click="toggleGroup(group.key)"
          >
            <WorkspaceIcon name="chevron" :size="11" class="dsh-turn-file-chevron" :class="{ expanded: isExpanded(group.key) }" />
            <span class="dsh-turn-file-badge">{{ group.turnIndex > 0 ? `第 ${group.turnIndex} 轮` : '其他' }}</span>
            <span class="dsh-turn-file-prompt">{{ group.prompt }}</span>
          </button>
          <div class="dsh-turn-file-head-meta">
            <span class="dsh-turn-file-count">{{ countLabel(group.uploads.length, group.outputs.length) }}</span>
            <button
              v-if="canLocate && group.userMessageId"
              type="button"
              class="dsh-turn-locate-btn"
              title="定位到该轮对话"
              aria-label="定位到该轮对话"
              @click.stop="emit('locateTurn', group.userMessageId)"
            >
              定位
            </button>
          </div>
        </header>

        <div v-if="isExpanded(group.key)" class="dsh-turn-file-body">
          <div v-if="group.uploads.length" class="dsh-turn-file-section">
            <div class="dsh-turn-file-section-label">
              <span class="dsh-dir-tag is-input">上传</span>
              <span>上传资料（{{ group.uploads.length }}）</span>
            </div>
            <button
              v-for="file in group.uploads"
              :key="file.id"
              type="button"
              class="dsh-turn-file-item"
              :class="{ selected: String(file.id) === selectedId }"
              :title="file.sandboxPath || file.fileName"
              @click="emit('select', file)"
            >
              <WorkspaceIcon :name="icons[previewKind(file)]" :size="15" />
              <span class="dsh-turn-file-name">{{ file.fileName }}</span>
              <small v-if="file.fileSize != null" class="dsh-turn-file-size">{{ formatFileSize(file.fileSize) }}</small>
            </button>
          </div>

          <div v-if="group.outputs.length" class="dsh-turn-file-section">
            <div class="dsh-turn-file-section-label">
              <span class="dsh-dir-tag is-output">产物</span>
              <span>生成产物（{{ group.outputs.length }}）</span>
            </div>
            <button
              v-for="file in group.outputs"
              :key="file.id"
              type="button"
              class="dsh-turn-file-item"
              :class="{ selected: String(file.id) === selectedId }"
              :title="file.sandboxPath || file.fileName"
              @click="emit('select', file)"
            >
              <WorkspaceIcon :name="icons[previewKind(file)]" :size="15" />
              <span class="dsh-turn-file-name">{{ file.fileName }}</span>
              <small v-if="file.fileSize != null" class="dsh-turn-file-size">{{ formatFileSize(file.fileSize) }}</small>
            </button>
          </div>
        </div>
      </section>
    </div>
    <SandboxFileTree
      v-else
      :nodes="treeNodes"
      :selected-id="selectedId"
      @select="emit('select', $event)"
    />
  </div>
</template>
