<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useId } from 'vue';
import { usePopoverDismiss } from '../usePopoverDismiss';
import WorkspaceIcon from './WorkspaceIcon.vue';
const props = withDefaults(
  defineProps<{
    modelValue?: string | number;
    options: {
      value: string | number;
      label: string;
      icon?: string;
      description?: string;
      disabled?: boolean;
      separatorBefore?: boolean;
    }[];
    label: string;
    placeholder?: string;
    icon?: string;
    disabled?: boolean;
    placement?: 'top' | 'bottom';
    align?: 'left' | 'right';
  }>(),
  { placement: 'bottom', align: 'left' }
);
const emit = defineEmits<{ 'update:modelValue': [value: string | number]; change: [value: string | number] }>();
const anchor = ref<HTMLElement>(),
  menu = ref<HTMLElement>(),
  trigger = ref<HTMLButtonElement>();
const portal = ref<HTMLElement>();
const open = ref(false),
  active = ref(0);
const position = ref<Record<string, string>>({ position: 'fixed' });
const id = useId();
const current = computed(() => props.options.find(option => String(option.value) === String(props.modelValue)));
usePopoverDismiss(
  anchor,
  () => {
    open.value = false;
  },
  menu
);
async function place() {
  await nextTick();
  if (!open.value || !anchor.value) return;
  const box = anchor.value.getBoundingClientRect();
  const width = Math.max(168, menu.value?.getBoundingClientRect().width || 0, box.width);
  const height = menu.value?.getBoundingClientRect().height || 0;
  const above =
    props.placement === 'top'
      ? box.top >= height + 6
      : window.innerHeight - box.bottom < height + 6 && box.top >= height + 6;
  position.value = {
    position: 'fixed',
    left:
      Math.max(8, Math.min(window.innerWidth - width - 8, props.align === 'right' ? box.right - width : box.left)) +
      'px',
    minWidth: Math.max(168, box.width) + 'px',
    ...(above ? { bottom: window.innerHeight - box.top + 6 + 'px' } : { top: box.bottom + 6 + 'px' })
  };
}
function toggle() {
  if (props.disabled) return;
  open.value = !open.value;
  if (open.value) {
    active.value = Math.max(
      0,
      props.options.findIndex(option => option === current.value)
    );
    void place();
  }
}
function choose(index: number) {
  const option = props.options[index];
  if (!option || option.disabled) return;
  emit('update:modelValue', option.value);
  emit('change', option.value);
  open.value = false;
  trigger.value?.focus();
}
async function keydown(event: KeyboardEvent) {
  if (props.disabled || event.isComposing) return;
  if (['ArrowDown', 'ArrowUp', 'Home', 'End'].includes(event.key)) {
    event.preventDefault();
    if (!open.value) {
      toggle();
      return;
    }
    const enabled = props.options.flatMap((option, index) => (option.disabled ? [] : [index]));
    if (!enabled.length) return;
    const index = enabled.indexOf(active.value);
    active.value =
      event.key === 'Home'
        ? enabled[0]
        : event.key === 'End'
          ? enabled.at(-1)!
          : enabled[(index + (event.key === 'ArrowDown' ? 1 : -1) + enabled.length) % enabled.length];
    await nextTick();
    menu.value?.querySelector<HTMLElement>('[data-active="true"]')?.scrollIntoView?.({ block: 'nearest' });
  } else if (event.key === 'Enter' || event.key === ' ') {
    event.preventDefault();
    if (open.value) choose(active.value);
    else toggle();
  } else if (event.key === 'Escape') {
    open.value = false;
    trigger.value?.focus();
  } else if (event.key === 'Tab') open.value = false;
}
onMounted(() => {
  portal.value = anchor.value?.closest<HTMLElement>('.dsh-workspace-root') || undefined;
  window.addEventListener('resize', place);
  window.addEventListener('scroll', place, true);
});
onBeforeUnmount(() => {
  window.removeEventListener('resize', place);
  window.removeEventListener('scroll', place, true);
});
</script>
<template>
  <span ref="anchor" class="dsh-select" @keydown="keydown">
    <button
      ref="trigger"
      type="button"
      class="dsh-select-trigger"
      :disabled="disabled"
      :aria-label="label"
      aria-haspopup="listbox"
      :aria-expanded="open"
      :aria-controls="open ? id : undefined"
      @click="toggle"
    >
      <WorkspaceIcon v-if="icon || current?.icon" :name="icon || current!.icon!" :size="15" />
      <span>{{ current?.label || placeholder || '请选择' }}</span>
      <WorkspaceIcon name="down" :size="12" class="dsh-select-chevron" :class="{ expanded: open }" />
    </button>
    <Teleport :to="portal" :disabled="!portal">
      <div
        v-if="open"
        :id="id"
        ref="menu"
        class="dsh-select-menu dsh-glass-popover"
        :style="position"
        role="listbox"
        :aria-label="label + '选项'"
        @pointerdown.stop
        @click.stop
        @keydown.stop="keydown"
      >
        <button
          v-for="(option, index) in options"
          :key="option.value"
          type="button"
          role="option"
          :disabled="option.disabled"
          :aria-selected="String(option.value) === String(modelValue)"
          :data-active="active === index"
          :class="{ 'has-separator': option.separatorBefore }"
          @mouseenter="active = index"
          @click="choose(index)"
        >
          <WorkspaceIcon v-if="option.icon" :name="option.icon" :size="15" />
          <span>
            <strong>{{ option.label }}</strong>
            <small v-if="option.description">{{ option.description }}</small>
          </span>
          <WorkspaceIcon
            v-if="String(option.value) === String(modelValue)"
            name="check"
            :size="14"
            class="dsh-select-check"
          />
        </button>
        <p v-if="!options.length">暂无可用选项</p>
      </div>
    </Teleport>
  </span>
</template>
