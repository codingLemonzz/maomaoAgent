<script setup lang="ts">
import { computed } from 'vue';
import type { AnsweredQuestionRecord } from '../types';
import WorkspaceIcon from './WorkspaceIcon.vue';

const props = defineProps<{ records: AnsweredQuestionRecord[] }>();

const summaries = computed(() =>
  props.records.map(record => ({
    ...record,
    items: [
      ...record.questions,
      ...record.answers
        .filter(answer => !record.questions.some(question => question.id === answer.id))
        .map(answer => ({ id: answer.id, question: answer.id, header: undefined }))
    ].map(question => {
      const answer = record.answers.find(item => item.id === question.id);
      return {
        id: question.id,
        label: question.header || question.question,
        question: question.question,
        selected: Array.isArray(answer?.selected) ? answer.selected : [],
        custom: answer?.custom?.trim() || ''
      };
    })
  }))
);
</script>

<template>
  <div class="dsh-question-records">
    <section
      v-for="record in summaries"
      :key="record.key"
      class="dsh-question-record"
      :class="{ 'is-skipped': record.skipped }"
      aria-label="用户确认记录"
    >
      <div class="dsh-qrec-eyebrow">
        <WorkspaceIcon :name="record.skipped ? 'plan' : 'check'" :size="12" />
        <span>{{ record.skipped ? '已跳过确认 · 按默认方案继续' : '已确认' }}</span>
      </div>
      <dl v-if="!record.skipped && record.items.length" class="dsh-qrec-body">
        <div v-for="item in record.items" :key="item.id" class="dsh-qrec-row">
          <dt :title="item.question">{{ item.label }}</dt>
          <dd>
            <span v-for="(option, index) in item.selected" :key="index" class="dsh-qrec-chip">{{ option }}</span>
            <span v-if="item.custom" class="dsh-qrec-custom"><small>补充：</small>{{ item.custom }}</span>
            <span v-if="!item.selected.length && !item.custom" class="dsh-qrec-empty">未选择</span>
          </dd>
        </div>
      </dl>
    </section>
  </div>
</template>
