<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import type { Agent, Id, SessionFile, SessionCapabilities } from '@/api/multiAgent/types';
import type { PendingDraftFile } from '../types';
import { inputTrigger, triggerOptions, type InputTriggerOption } from '../inputTriggers';
import { formatFileSize, getAuthorizedModels } from '../presentation';
import { removeMentionToken, splitComposerLeadingInvocations, type UserMentionItem } from '../userMentions';
import { usePopoverDismiss } from '../usePopoverDismiss';
import DshSelect from './DshSelect.vue';
import InputTriggerMenu from './InputTriggerMenu.vue';
import WorkspaceIcon from './WorkspaceIcon.vue';
const props = defineProps<{
  modelValue: string;
  agents: Agent[];
  agentId?: Id;
  currentAgentName?: string;
  attachments: (SessionFile | PendingDraftFile)[];
  disabled: boolean;
  running: boolean;
  stopping: boolean;
  uploading: number;
  hero?: boolean;
  canSetIncognito?: boolean;
  capabilities?: SessionCapabilities;
  capabilitiesLoading?: boolean;
  sessionFiles?: SessionFile[];
  modelName?: string;
}>();
const executionMode = defineModel<'WORKSPACE_WRITE' | 'READ_ONLY'>('executionMode', { default: 'WORKSPACE_WRITE' });
const incognito = defineModel<boolean>('incognito', { default: false });
const emit = defineEmits<{
  'update:modelValue': [value: string];
  agent: [id: Id];
  files: [files: File[]];
  remove: [file: SessionFile | PendingDraftFile];
  send: [];
  queue: [];
  steer: [];
  stop: [];
  reference: [file: SessionFile];
  model: [name: string];
}>();
const imageThumbnails = ref<Record<string, string>>({});
const imageExtRe = /\.(png|jpe?g|webp|gif)$/i;
function isImageAttachment(file: SessionFile | PendingDraftFile): boolean {
  if ('localId' in file) return file.file.type.startsWith('image/') || imageExtRe.test(file.fileName);
  return Boolean(file.contentType?.startsWith('image/') || imageExtRe.test(file.fileName));
}
watch(
  () => props.attachments,
  list => {
    const activeIds = new Set<string>();
    const next: Record<string, string> = { ...imageThumbnails.value };
    for (const item of list) {
      if ('localId' in item && isImageAttachment(item)) {
        activeIds.add(item.localId);
        if (!next[item.localId] && typeof URL.createObjectURL === 'function') {
          next[item.localId] = URL.createObjectURL(item.file);
        }
      }
    }
    for (const [id, url] of Object.entries(next)) {
      if (!activeIds.has(id)) {
        if (typeof URL.revokeObjectURL === 'function') URL.revokeObjectURL(url);
        delete next[id];
      }
    }
    imageThumbnails.value = next;
  },
  { deep: true, immediate: true }
);
onBeforeUnmount(() => {
  for (const url of Object.values(imageThumbnails.value)) {
    if (typeof URL.revokeObjectURL === 'function') URL.revokeObjectURL(url);
  }
});
const canComposeDuringRun = computed(() => props.running && !props.stopping && props.uploading === 0);
const inputDisabled = computed(() => (canComposeDuringRun.value ? false : props.disabled));
const models = computed(() =>
  getAuthorizedModels(props.capabilities).map(item => ({
    value: item.modelCode,
    label: item.modelName || item.modelCode,
    description: item.modelName && item.modelName !== item.modelCode ? item.modelCode : item.provider
  }))
);
const textarea = ref<HTMLTextAreaElement>();
const fileInput = ref<HTMLInputElement>();
const dragging = ref(false);
const caret = ref(0),
  activeOption = ref(0),
  dismissed = ref(false);
const anchor = ref<HTMLElement>();
usePopoverDismiss(anchor, () => {
  dismissed.value = true;
});
const composerState = computed(() =>
  splitComposerLeadingInvocations(props.modelValue, {
    capabilities: props.capabilities
  })
);
const trigger = computed(() => (dismissed.value ? undefined : inputTrigger(composerState.value.body, caret.value)));
const options = computed(() =>
  trigger.value
    ? triggerOptions(
        trigger.value.symbol,
        trigger.value.query,
        props.capabilities || { skills: [], subagents: [] },
        props.sessionFiles || []
      )
    : []
);
function removeInvocation(item: UserMentionItem) {
  emit('update:modelValue', removeMentionToken(props.modelValue, item));
  nextTick(() => {
    textarea.value?.focus();
  });
}
function invocationTitle(item: UserMentionItem): string {
  const kind = item.kind === 'skill' ? '技能' : item.kind === 'agent' ? '子 Agent' : '指令';
  const head = `${kind} · ${item.label} (${item.code})`;
  return item.description ? `${head}\n${item.description}` : head;
}
function invocationIcon(kind: UserMentionItem['kind']): string {
  if (kind === 'skill') return 'skill';
  if (kind === 'agent') return 'agent';
  return 'plan';
}
watch(
  () => props.modelValue,
  () => {
    dismissed.value = false;
    activeOption.value = 0;
  }
);
async function choose(option: InputTriggerOption) {
  if (!trigger.value) return;
  const start = trigger.value.start,
    end = trigger.value.end;
  const body = composerState.value.body;
  const nextBody = body.slice(0, start) + option.insertion + body.slice(end);
  const nextValue = composerState.value.prefix + nextBody;
  const nextSplit = splitComposerLeadingInvocations(nextValue, { capabilities: props.capabilities });
  emit('update:modelValue', nextValue);
  if (option.file) emit('reference', option.file);
  dismissed.value = true;
  await nextTick();
  textarea.value?.focus();
  const nextCaret =
    nextSplit.leading.length > composerState.value.leading.length ? 0 : start + option.insertion.length;
  textarea.value?.setSelectionRange(nextCaret, nextCaret);
  caret.value = nextCaret;
}
let dragDepth = 0;
async function resize() {
  await nextTick();
  if (textarea.value) {
    textarea.value.style.height = 'auto';
    textarea.value.style.height = `${Math.min(textarea.value.scrollHeight, 240)}px`;
  }
}
watch(() => props.modelValue, resize);
watch(() => props.hero, resize);
onMounted(resize);
function keydown(event: KeyboardEvent) {
  if (event.isComposing) return;
  if (
    event.key === 'Backspace' &&
    composerState.value.leading.length > 0 &&
    textarea.value &&
    textarea.value.selectionStart === 0 &&
    textarea.value.selectionEnd === 0
  ) {
    event.preventDefault();
    removeInvocation(composerState.value.leading.at(-1)!);
    return;
  }
  if (trigger.value && event.key === 'Escape') {
    event.preventDefault();
    dismissed.value = true;
    return;
  }
  if (trigger.value && options.value.length) {
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      activeOption.value =
        (activeOption.value + (event.key === 'ArrowDown' ? 1 : -1) + options.value.length) % options.value.length;
      return;
    }
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      void choose(options.value[activeOption.value]);
      return;
    }
  }
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault();
    if (!props.modelValue.trim()) return;
    if (canComposeDuringRun.value) {
      if (event.metaKey || event.ctrlKey) emit('steer');
      else emit('queue');
      return;
    }
    if (!props.disabled) emit('send');
  }
}
function drop(event: DragEvent) {
  dragging.value = false;
  dragDepth = 0;
  if (!props.disabled && event.dataTransfer?.files.length) emit('files', Array.from(event.dataTransfer.files));
}
let pastedSequence = 0;
function paste(event: ClipboardEvent) {
  if (props.disabled || !event.clipboardData) return;
  const candidates = [
    ...Array.from(event.clipboardData.files || []),
    ...Array.from(event.clipboardData.items || []).flatMap(item => {
      const file = item.kind === 'file' ? item.getAsFile() : null;
      return file ? [file] : [];
    })
  ];
  const seen = new Set<string>();
  const files = candidates
    .filter(file => {
      const key = [file.name, file.size, file.type, file.lastModified].join(':');
      if (seen.has(key)) return false;
      seen.add(key);
      return true;
    })
    .map(file => {
      if (file.name && !/^(image|clipboard|screenshot|blob)([-_ ]*\d*)?(\.[a-z0-9]+)?$/i.test(file.name)) return file;
      const now = new Date();
      const stamp =
        [now.getFullYear(), String(now.getMonth() + 1).padStart(2, '0'), String(now.getDate()).padStart(2, '0')].join(
          ''
        ) +
        '-' +
        [now.getHours(), now.getMinutes(), now.getSeconds()].map(part => String(part).padStart(2, '0')).join('');
      const ext =
        (
          { 'image/png': 'png', 'image/jpeg': 'jpg', 'image/webp': 'webp', 'image/gif': 'gif' } as Record<
            string,
            string
          >
        )[file.type] ||
        (file.name.includes('.') ? file.name.split('.').at(-1) : 'bin') ||
        'bin';
      return new File([file], 'pasted-' + stamp + '-' + ++pastedSequence + '.' + ext, {
        type: file.type,
        lastModified: file.lastModified
      });
    });
  if (!files.length) return;
  if (!event.clipboardData.getData('text/plain')) event.preventDefault();
  emit('files', files);
}
function uploadingStatusText(file: PendingDraftFile): string {
  if (file.status === 'error') return file.error || '上传失败';
  if (file.status !== 'uploading') return '待发送';
  if (file.saving) return '正在写入存储 · 99%';
  if (typeof file.progress === 'number' && file.progress > 0) {
    return file.loadedBytes
      ? `上传中 ${file.progress}% · ${formatFileSize(file.loadedBytes)}`
      : `上传中 ${file.progress}%`;
  }
  return '上传中…';
}
const uploadSummaryText = computed(() => {
  if (!props.uploading) return '';
  const active = props.attachments.find(
    (item): item is PendingDraftFile =>
      'localId' in item && item.status === 'uploading' && (Boolean(item.saving) || (item.progress ?? 0) > 0)
  );
  if (active?.saving) return `正在写入存储（${props.uploading}）…`;
  if (active && typeof active.progress === 'number' && active.progress > 0) {
    return `上传中（${props.uploading}）${active.progress}%`;
  }
  return `上传中（${props.uploading}）…`;
});
</script>
<template>
  <div
    ref="anchor"
    class="dsh-input-card"
    :class="{ 'is-hero': hero, 'is-dragging': dragging }"
    @dragenter.prevent="
      dragDepth++;
      dragging = !disabled;
    "
    @dragover.prevent
    @dragleave.prevent="
      dragDepth--;
      if (dragDepth <= 0) dragging = false;
    "
    @drop.prevent="drop"
    @paste="paste"
  >
    <InputTriggerMenu
      v-if="trigger && !disabled"
      :options="options"
      :active="activeOption"
      :symbol="trigger.symbol"
      @select="choose"
    />
    <div v-if="dragging" class="dsh-drop-mask">
      <WorkspaceIcon name="file" :size="26" />
      <span>松开文件，添加到当前会话</span>
    </div>
    <div v-if="attachments.length" class="dsh-input-accessory">
      <div
        v-for="file in attachments"
        :key="'localId' in file ? file.localId : file.id"
        class="dsh-attachment-chip"
        :class="{
          'is-error': 'localId' in file && file.status === 'error',
          'is-uploading': 'localId' in file && file.status === 'uploading'
        }"
        :title="'localId' in file ? file.error : undefined"
      >
        <img
          v-if="'localId' in file && imageThumbnails[file.localId]"
          :src="imageThumbnails[file.localId]"
          :alt="file.fileName"
          class="dsh-attachment-thumb"
        />
        <WorkspaceIcon v-else :name="isImageAttachment(file) ? 'image' : 'file'" />
        <div>
          <span>{{ file.fileName }}</span>
          <small>{{ formatFileSize(file.fileSize) }}</small>
          <small
            v-if="'localId' in file"
            class="dsh-attachment-status"
            :class="{ 'is-uploading': file.status === 'uploading' }"
            :role="file.status === 'error' ? 'alert' : undefined"
          >
            {{ uploadingStatusText(file) }}
          </small>
        </div>
        <button
          class="dsh-icon-button"
          :disabled="disabled"
          :aria-label="`移除本轮附件 ${file.fileName}`"
          @click="emit('remove', file)"
        >
          <WorkspaceIcon name="close" :size="12" />
        </button>
        <div
          v-if="'localId' in file && file.status === 'uploading'"
          class="dsh-attachment-progress"
          role="progressbar"
          :aria-valuenow="file.saving ? 99 : file.progress ?? 0"
          aria-valuemin="0"
          aria-valuemax="100"
        >
          <div
            class="dsh-attachment-progress-bar"
            :class="{ 'is-saving': file.saving }"
            :style="{ width: `${file.saving ? 99 : Math.max(4, file.progress ?? 0)}%` }"
          />
        </div>
      </div>
    </div>
    <div
      class="dsh-composer-editor"
      :class="{ 'has-tokens': composerState.leading.length > 0 }"
      @click="textarea?.focus()"
    >
      <span
        v-for="item in composerState.leading"
        :key="`${item.kind}:${item.start}`"
        class="dsh-inline-token"
        :class="`is-${item.kind}`"
        :title="invocationTitle(item)"
      >
        <WorkspaceIcon :name="invocationIcon(item.kind)" :size="15" />
        <span class="dsh-inline-token-label">{{ item.label }}</span>
        <button
          type="button"
          class="dsh-inline-token-remove"
          :disabled="inputDisabled"
          :aria-label="`移除 ${item.label}`"
          @click.stop="removeInvocation(item)"
        >
          <WorkspaceIcon name="close" :size="11" />
        </button>
      </span>
      <textarea
        ref="textarea"
        :value="composerState.body"
        :disabled="inputDisabled"
        class="dsh-input-text"
        :class="{ 'is-inline': composerState.leading.length > 0 }"
        :rows="hero && !composerState.leading.length ? 2 : 1"
        maxlength="100000"
        :placeholder="
          composerState.leading.length
            ? '继续描述你的需求…'
            : canComposeDuringRun
              ? '执行中可继续输入：Enter 加入待发送队列，Ctrl/⌘+Enter 立即插话引导'
              : '描述你想要构建的内容，/ 调用技能，@ 引用文件或子 Agent'
        "
        aria-label="输入任务"
        :aria-controls="trigger ? 'dsh-input-trigger-list' : undefined"
        :aria-activedescendant="trigger ? `dsh-trigger-${activeOption}` : undefined"
        @input="
          caret = ($event.target as HTMLTextAreaElement).selectionStart;
          emit('update:modelValue', composerState.prefix + ($event.target as HTMLTextAreaElement).value);
        "
        @click="caret = textarea?.selectionStart || 0"
        @keyup="caret = textarea?.selectionStart || 0"
        @keydown="keydown"
        @paste.stop="paste"
      />
    </div>
    <div class="dsh-input-toolbar">
      <div class="dsh-input-tools">
        <button
          class="dsh-attach-button"
          :disabled="disabled"
          aria-label="上传附件"
          title="上传附件（单个文件最多 100 MB）"
          @click="fileInput?.click()"
        >
          <WorkspaceIcon name="plus" :size="20" />
        </button>
        <DshSelect
          :model-value="executionMode"
          label="执行权限"
          :disabled="disabled"
          :placement="hero ? 'bottom' : 'top'"
          align="left"
          :options="[
            {
              value: 'WORKSPACE_WRITE',
              label: '工作区内修改',
              icon: 'shield',
              description: '允许读写沙箱文件与运行脚本'
            },
            { value: 'READ_ONLY', label: '只读模式', icon: 'eye', description: '仅分析提问，禁止写入与执行脚本' }
          ]"
          @change="executionMode = $event as 'WORKSPACE_WRITE' | 'READ_ONLY'"
        />
        <slot name="metrics" />
        <button
          v-if="hero && canSetIncognito"
          type="button"
          class="dsh-incognito-toggle"
          role="switch"
          aria-label="无痕会话"
          :aria-checked="incognito"
          :disabled="disabled"
          title="本次会话不读取也不写入个人记忆"
          @click="incognito = !incognito"
        >
          <WorkspaceIcon name="shield" :size="14" />
          无痕会话
          <span>{{ incognito ? '已开启' : '未开启' }}</span>
        </button>
        <span v-if="uploading" class="dsh-upload-hint">{{ uploadSummaryText }}</span>
        <input
          ref="fileInput"
          type="file"
          multiple
          hidden
          @change="
            emit('files', Array.from(($event.target as HTMLInputElement).files || []));
            ($event.target as HTMLInputElement).value = '';
          "
        />
      </div>
      <div class="dsh-input-trailing">
        <DshSelect
          :model-value="modelName"
          :options="models"
          :placeholder="capabilitiesLoading ? '正在加载模型…' : models.length ? '选择模型' : '暂无可用模型'"
          label="选择模型"
          :disabled="disabled || !models.length"
          :placement="hero ? 'bottom' : 'top'"
          align="right"
          @change="emit('model', String($event))"
        />
        <template v-if="running || stopping">
          <button
            v-if="canComposeDuringRun && modelValue.trim()"
            type="button"
            class="dsh-run-inline-btn"
            title="加入待发送队列，当前轮次结束后自动发送（Enter）"
            @click="emit('queue')"
          >
            排队
          </button>
          <button
            v-if="canComposeDuringRun && modelValue.trim()"
            type="button"
            class="dsh-run-inline-btn is-steer"
            title="立即作为补充指令注入本轮执行（Ctrl/⌘+Enter）"
            @click="emit('steer')"
          >
            <WorkspaceIcon name="bolt" :size="12" />
            插话
          </button>
          <button
            class="dsh-send-button is-stop"
            :disabled="stopping"
            aria-label="停止生成"
            title="停止生成"
            @click="emit('stop')"
          >
            <WorkspaceIcon name="stop" :size="24" />
          </button>
        </template>
        <button
          v-else
          class="dsh-send-button"
          :disabled="disabled || !modelValue.trim() || agentId == null"
          aria-label="发送"
          title="发送（Enter）"
          @click="emit('send')"
        >
          <WorkspaceIcon name="send" :size="20" />
        </button>
      </div>
    </div>
  </div>
</template>
