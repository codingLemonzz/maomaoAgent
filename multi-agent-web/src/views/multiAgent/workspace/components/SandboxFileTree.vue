<script setup lang="ts">
import { ref } from 'vue';
import type { SessionFile } from '@/api/multiAgent/types';
import { previewKind, type SandboxFileNode } from '../filePreview';
import WorkspaceIcon from './WorkspaceIcon.vue';
defineProps<{ nodes: SandboxFileNode[]; selectedId?: string }>();
const emit = defineEmits<{ select: [file: SessionFile] }>();
const closed = ref(new Set<string>());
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
</script>
<template>
  <div class="dsh-sandbox-tree">
    <template v-for="node in nodes" :key="node.path">
      <button
        v-if="node.file"
        :class="{ selected: String(node.file.id) === selectedId }"
        :title="node.file.sandboxPath || node.name"
        @click="emit('select', node.file)"
      >
        <WorkspaceIcon :name="icons[previewKind(node.file)]" :size="15" />
        <span>{{ node.name }}</span>
      </button>
      <details
        v-else
        :open="!closed.has(node.path)"
        @toggle="($event.target as HTMLDetailsElement).open ? closed.delete(node.path) : closed.add(node.path)"
      >
        <summary>
          <WorkspaceIcon name="chevron" :size="12" class="dsh-tree-chevron" />
          <WorkspaceIcon :name="closed.has(node.path) ? 'folder' : 'folder-open'" :size="15" />
          <span>{{ node.name.replace(/\/$/, '') }}</span>
          <small>{{ node.children.length }}</small>
        </summary>
        <SandboxFileTree :nodes="node.children" :selected-id="selectedId" @select="emit('select', $event)" />
      </details>
    </template>
  </div>
</template>
