<script setup lang="ts">
import { indentWithTab } from '@codemirror/commands';
import { javascript } from '@codemirror/lang-javascript';
import { json } from '@codemirror/lang-json';
import { markdown } from '@codemirror/lang-markdown';
import { python } from '@codemirror/lang-python';
import { yaml } from '@codemirror/lang-yaml';
import { Compartment, EditorState } from '@codemirror/state';
import { EditorView, keymap } from '@codemirror/view';
import { basicSetup } from 'codemirror';
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { detectLanguage } from '../skillIdeHelpers';

const props = defineProps<{ modelValue: string; path: string; disabled?: boolean }>();
const emit = defineEmits<{ 'update:modelValue': [value: string]; save: [] }>();
const host = ref<HTMLElement>();
let view: EditorView | undefined;
const language = new Compartment();
const editable = new Compartment();
const languageExtension = computed(() => {
  switch (detectLanguage(props.path)) {
    case 'python':
      return python();
    case 'markdown':
      return markdown();
    case 'json':
      return json();
    case 'yaml':
      return yaml();
    case 'javascript':
      return javascript({ jsx: /\.jsx$/i.test(props.path) });
    case 'typescript':
      return javascript({ typescript: true, jsx: /\.tsx$/i.test(props.path) });
    default:
      return [];
  }
});
onMounted(() => {
  view = new EditorView({
    parent: host.value,
    state: EditorState.create({
      doc: props.modelValue,
      extensions: [
        keymap.of([
          {
            key: 'Mod-s',
            run: () => {
              emit('save');
              return true;
            }
          },
          indentWithTab
        ]),
        basicSetup,
        language.of(languageExtension.value),
        editable.of(EditorView.editable.of(!props.disabled)),
        EditorView.updateListener.of(update => {
          if (update.docChanged) emit('update:modelValue', update.state.doc.toString());
        }),
        EditorView.theme({
          '&': { height: '100%', fontSize: '13px', background: '#fff' },
          '.cm-scroller': {
            overflow: 'auto',
            fontFamily: 'ui-monospace, SFMono-Regular, Menlo, monospace',
            lineHeight: '1.65'
          },
          '.cm-content': { padding: '12px 0' },
          '.cm-gutters': { background: '#f8fafc', borderRight: '1px solid #e2e8f0', color: '#94a3b8' },
          '&.cm-focused': { outline: 'none' }
        })
      ]
    })
  });
});
watch(
  () => props.modelValue,
  value => {
    if (view && value !== view.state.doc.toString())
      view.dispatch({ changes: { from: 0, to: view.state.doc.length, insert: value } });
  }
);
watch(languageExtension, value => view?.dispatch({ effects: language.reconfigure(value) }));
watch(
  () => props.disabled,
  value => view?.dispatch({ effects: editable.reconfigure(EditorView.editable.of(!value)) })
);
onBeforeUnmount(() => view?.destroy());
</script>

<template><div ref="host" class="skill-code-editor" :aria-label="`编辑 ${path}`" /></template>

<style scoped>
.skill-code-editor {
  height: 100%;
  min-height: 0;
  overflow: hidden;
}
</style>
