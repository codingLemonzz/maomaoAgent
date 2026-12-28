<script setup lang="ts">
import { ElMessage } from 'element-plus';
import { computed, ref } from 'vue';
import type { Id, SessionFile } from '@/api/multiAgent/types';
import { downloadFile } from '@/api/multiAgent/session';
import { saveBlob } from '@/utils/save';
import WorkspaceIcon from '../workspace/components/WorkspaceIcon.vue';
import { previewKind } from '../workspace/filePreview';
import { formatFileSize } from '../workspace/presentation';
const props = defineProps<{
  file: SessionFile;
  disabled?: boolean;
  readonly?: boolean;
  downloader?: (fileId: Id, signal?: AbortSignal) => Promise<Blob>;
}>();
const emit = defineEmits<{ attach: [file: SessionFile]; preview: [file: SessionFile] }>();
const image = computed(() => previewKind(props.file) === 'image');
const busy = ref(false);
async function download() {
  if (busy.value) return;
  busy.value = true;
  try {
    const fetchBlob = props.downloader || downloadFile;
    saveBlob(await fetchBlob(props.file.id), props.file.fileName);
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '下载失败');
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <div class="dsh-artifact-card">
    <button
      class="dsh-artifact-open"
      :aria-label="`预览 ${file.fileName}`"
      title="在线预览"
      @click="emit('preview', file)"
    >
      <span class="dsh-file-icon"><WorkspaceIcon :name="image ? 'image' : 'file'" :size="22" /></span>
      <span class="dsh-file-details">
        <strong>{{ file.fileName }}</strong>
        <small>{{ formatFileSize(file.fileSize) }}{{ file.sandboxPath ? ' · ' + file.sandboxPath : '' }}</small>
      </span>
    </button>
    <div class="dsh-artifact-actions">
      <button
        class="dsh-icon-button"
        :disabled="busy"
        :aria-label="`下载 ${file.fileName}`"
        title="下载"
        @click="download"
      >
        <WorkspaceIcon name="download" :size="14" />
      </button>
      <button
        v-if="!readonly"
        class="dsh-icon-button"
        :disabled="disabled"
        :aria-label="`将 ${file.fileName} 用于本轮`"
        title="用于本轮"
        @click="emit('attach', file)"
      >
        <WorkspaceIcon name="plus" :size="14" />
      </button>
    </div>
  </div>
</template>
