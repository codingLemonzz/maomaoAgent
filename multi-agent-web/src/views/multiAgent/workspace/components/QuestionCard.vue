<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import type { PendingUserQuestion, UserQuestionAnswer } from '@/api/multiAgent/types';
import WorkspaceIcon from './WorkspaceIcon.vue';

const props = defineProps<{
  question: PendingUserQuestion;
  submitting?: boolean;
}>();

const emit = defineEmits<{
  submit: [payload: { questionId: string; answers: UserQuestionAnswer[]; skipped?: boolean }];
}>();

const selectedMap = reactive<Record<string, string[]>>({});
const customMap = reactive<Record<string, string>>({});
const activeIndex = ref(0);
const minimized = ref(false);
const validationError = ref('');

const currentItem = computed(() => props.question.questions[activeIndex.value] || props.question.questions[0]);
const totalQuestions = computed(() => props.question.questions.length);

function parseRecommendedLabel(raw: string): { label: string; recommended: boolean } {
  const suffix = /\s*(?:\((?:recommended|推荐)\)|（(?:recommended|推荐)）)\s*$/i;
  return suffix.test(raw)
    ? { label: raw.replace(suffix, '').trim(), recommended: true }
    : { label: raw, recommended: false };
}

watch(
  () => props.question.questionId,
  () => {
    for (const key of Object.keys(selectedMap)) delete selectedMap[key];
    for (const key of Object.keys(customMap)) delete customMap[key];
    activeIndex.value = 0;
    minimized.value = false;
    validationError.value = '';
    for (const item of props.question.questions) {
      const recommended = (item.options || []).find(opt => parseRecommendedLabel(opt.label).recommended);
      selectedMap[item.id] = recommended && !item.multi_select ? [recommended.label] : [];
      customMap[item.id] = '';
    }
  },
  { immediate: true }
);

function toggleOption(questionId: string, label: string, multiSelect?: boolean) {
  validationError.value = '';
  const current = selectedMap[questionId] || [];
  if (multiSelect) {
    selectedMap[questionId] = current.includes(label) ? current.filter(v => v !== label) : [...current, label];
  } else {
    selectedMap[questionId] = current[0] === label ? [] : [label];
    if (selectedMap[questionId].length) customMap[questionId] = '';
  }
}

function onCustomInput(questionId: string, value: string, multiSelect?: boolean) {
  validationError.value = '';
  customMap[questionId] = value;
  if (!multiSelect && value.trim()) {
    selectedMap[questionId] = [];
  }
}

function handleKeydown(event: KeyboardEvent) {
  if (minimized.value || props.submitting) return;
  const target = event.target as HTMLElement | null;
  if (target && ['INPUT', 'TEXTAREA'].includes(target.tagName)) return;
  const item = currentItem.value;
  if (!item?.options?.length) return;
  const digit = Number(event.key);
  if (Number.isInteger(digit) && digit >= 1 && digit <= item.options.length) {
    event.preventDefault();
    toggleOption(item.id, item.options[digit - 1].label, item.multi_select);
  }
}

onMounted(() => window.addEventListener('keydown', handleKeydown));
onBeforeUnmount(() => window.removeEventListener('keydown', handleKeydown));

function submit(skipped = false) {
  if (props.submitting) return;
  if (skipped) {
    emit('submit', { questionId: props.question.questionId, answers: [], skipped: true });
    return;
  }
  const answers: UserQuestionAnswer[] = props.question.questions.map(item => ({
    id: item.id,
    selected: [...(selectedMap[item.id] || [])].map(label => parseRecommendedLabel(label).label),
    custom: customMap[item.id]?.trim() || undefined
  }));
  const hasAnyAnswer = answers.some(a => a.selected.length > 0 || Boolean(a.custom));
  if (!hasAnyAnswer) {
    validationError.value = '请选择一个选项或输入自定义回答，也可以点击「跳过」按默认方案继续。';
    return;
  }
  emit('submit', { questionId: props.question.questionId, answers });
}

function handlePrimaryAction() {
  if (activeIndex.value < totalQuestions.value - 1) {
    activeIndex.value++;
    return;
  }
  submit(false);
}
</script>

<template>
  <section
    v-if="currentItem"
    class="dsh-question-card"
    :class="{ 'is-minimized': minimized }"
    role="region"
    aria-label="智能体提问确认"
  >
    <header class="dsh-question-header">
      <div class="dsh-question-heading">
        <div class="dsh-question-eyebrow">
          <span class="dsh-question-pill">{{ currentItem.header || '需要确认' }}</span>
          <span v-if="currentItem.multi_select" class="dsh-question-tag">可多选</span>
        </div>
        <h3 class="dsh-question-title">{{ currentItem.question }}</h3>
      </div>
      <div class="dsh-question-header-actions">
        <button
          type="button"
          class="dsh-icon-button"
          :aria-label="minimized ? '展开提问卡片' : '收起提问卡片'"
          :title="minimized ? '展开' : '收起'"
          @click="minimized = !minimized"
        >
          <WorkspaceIcon name="down" :size="14" :class="{ 'is-flipped': !minimized }" />
        </button>
      </div>
    </header>

    <template v-if="!minimized">
      <div class="dsh-question-body">
        <div class="dsh-question-options" role="listbox" :aria-multiselectable="Boolean(currentItem.multi_select)">
          <button
            v-for="(opt, idx) in currentItem.options || []"
            :key="opt.label"
            type="button"
            class="dsh-question-option"
            :class="{ selected: (selectedMap[currentItem.id] || []).includes(opt.label) }"
            :disabled="submitting"
            @click="toggleOption(currentItem.id, opt.label, currentItem.multi_select)"
          >
            <span
              v-if="currentItem.multi_select"
              class="dsh-q-checkbox"
              :class="{ checked: (selectedMap[currentItem.id] || []).includes(opt.label) }"
              aria-hidden="true"
            >
              <svg v-if="(selectedMap[currentItem.id] || []).includes(opt.label)" width="11" height="11" viewBox="0 0 12 12" fill="none">
                <path d="M2.5 6.2 4.8 8.5 9.5 3.5" stroke="#ffffff" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
            </span>
            <span
              v-else
              class="dsh-q-number"
              :class="{ checked: (selectedMap[currentItem.id] || []).includes(opt.label) }"
              aria-hidden="true"
            >
              <svg v-if="(selectedMap[currentItem.id] || []).includes(opt.label)" width="12" height="12" viewBox="0 0 12 12" fill="none">
                <path d="M2.5 6.2 4.8 8.5 9.5 3.5" stroke="#ffffff" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
              <template v-else>{{ idx + 1 }}</template>
            </span>
            <span class="dsh-option-copy">
              <span class="dsh-option-line">
                <strong>{{ parseRecommendedLabel(opt.label).label }}</strong>
                <span v-if="parseRecommendedLabel(opt.label).recommended" class="dsh-q-recommend">推荐</span>
              </span>
              <small v-if="opt.description">{{ opt.description }}</small>
            </span>
          </button>

          <div
            class="dsh-question-custom-row"
            :class="{ active: Boolean(customMap[currentItem.id]?.trim()) }"
          >
            <span
              v-if="currentItem.multi_select"
              class="dsh-q-checkbox"
              :class="{ checked: Boolean(customMap[currentItem.id]?.trim()) }"
              aria-hidden="true"
            >
              <svg v-if="customMap[currentItem.id]?.trim()" width="11" height="11" viewBox="0 0 12 12" fill="none">
                <path d="M2.5 6.2 4.8 8.5 9.5 3.5" stroke="#ffffff" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
            </span>
            <span
              v-else
              class="dsh-q-number"
              :class="{ checked: Boolean(customMap[currentItem.id]?.trim()) }"
              aria-hidden="true"
            >
              <WorkspaceIcon name="edit" :size="12" />
            </span>
            <input
              :value="customMap[currentItem.id] || ''"
              type="text"
              class="dsh-question-custom"
              :disabled="submitting"
              placeholder="其他，输入自定义回答或补充说明…"
              @input="onCustomInput(currentItem.id, ($event.target as HTMLInputElement).value, currentItem.multi_select)"
              @keydown.enter.prevent="handlePrimaryAction"
            />
          </div>
        </div>
        <p v-if="validationError" class="dsh-question-error" role="alert">{{ validationError }}</p>
      </div>

      <footer class="dsh-question-footer">
        <div v-if="totalQuestions > 1" class="dsh-question-pager">
          <button
            type="button"
            class="dsh-icon-button"
            :disabled="activeIndex <= 0"
            aria-label="上一题"
            @click="activeIndex--"
          >
            <WorkspaceIcon name="chevron" :size="12" class="is-left" />
          </button>
          <span>{{ activeIndex + 1 }} / {{ totalQuestions }}</span>
          <button
            type="button"
            class="dsh-icon-button"
            :disabled="activeIndex >= totalQuestions - 1"
            aria-label="下一题"
            @click="activeIndex++"
          >
            <WorkspaceIcon name="chevron" :size="12" />
          </button>
        </div>
        <span v-else-if="currentItem.options?.length" class="dsh-question-shortcut">
          按 1–{{ currentItem.options.length }} 快捷选择
        </span>
        <div class="dsh-question-footer-actions">
          <button type="button" class="dsh-q-skip-btn" :disabled="submitting" @click="submit(true)">
            跳过
          </button>
          <button type="button" class="dsh-primary-button dsh-q-submit-btn" :disabled="submitting" @click="handlePrimaryAction">
            {{
              submitting
                ? '提交中…'
                : activeIndex < totalQuestions - 1
                  ? '下一题'
                  : '提交'
            }}
          </button>
        </div>
      </footer>
    </template>
  </section>
</template>
