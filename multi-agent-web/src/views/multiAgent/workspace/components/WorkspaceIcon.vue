<script setup lang="ts">
withDefaults(defineProps<{ name: string; size?: number }>(), { size: 16 });
const paths: Record<string, string[]> = {
  folder: ['M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z'],
  'folder-open': ['M3 10V7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v1', 'M5 19h14l3-8H7l-2 8-2-9'],
  'folder-plus': ['M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z', 'M12 10v6m-3-3h6'],
  sort: ['M8 4v16m-3-3 3 3 3-3', 'M16 20V4m-3 3 3-3 3 3'],
  pin: ['M8 3h8l-1 6 4 4H5l4-4-1-6z', 'M12 13v8'],
  'pin-filled': ['M8 3h8l-1 6 4 4H5l4-4-1-6z', 'M12 13v8'],
  shield: ['M12 3 4 6v6c0 5 8 9 8 9s8-4 8-9V6z', 'm8 12 3 3 5-5'],
  eye: ['M2 12s4-7 10-7 10 7 10 7-4 7-10 7S2 12 2 12z', 'M15 12a3 3 0 1 1-6 0 3 3 0 0 1 6 0'],
  clock: ['M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0', 'M12 7v5l3 2'],
  database: ['M20 6c0 2-16 2-16 0s16-2 16 0v12c0 3-16 3-16 0V6', 'M4 12c0 3 16 3 16 0'],
  sparkles: ['m12 3 2.5 6.5L21 12l-6.5 2.5L12 21l-2.5-6.5L3 12l6.5-2.5z', 'M20 2v4m-2-2h4'],
  fullscreen: ['M9 3H3v6m12-6h6v6M3 15v6h6m6 0h6v-6'],
  'exit-fullscreen': ['M3 9h6V3m6 0v6h6M9 21v-6H3m18 0h-6v6'],
  'file-pdf': ['M14 3H5v18h14V8z', 'M14 3v5h5', 'M8 15h2a1.5 1.5 0 0 0 0-3H8v6m5-6h3m-3 0v6m0-3h2'],
  'file-code': ['M14 3H5v18h14V8z', 'M14 3v5h5', 'm9 12-2 3 2 3m6-6 2 3-2 3'],
  'file-text': ['M14 3H5v18h14V8z', 'M14 3v5h5', 'M8 12h8m-8 4h6'],
  'file-table': ['M14 3H5v18h14V8z', 'M14 3v5h5', 'M8 11h8v7H8zm0 3.5h8m-4-3.5v7'],
  'file-word': ['M14 3H5v18h14V8z', 'M14 3v5h5', 'm8 12 1.5 6 2-4 2 4L15 12'],
  'file-slides': ['M4 5h16v11H4z', 'M12 16v4m-4 0h8M8 9h4m-4 3h8'],
  'thumb-up': ['M7 10.5v9H4a1 1 0 0 1-1-1v-7a1 1 0 0 1 1-1h3zm0 0 3.2-6.4a1.8 1.8 0 0 1 3.3 1.4L12.8 9.5h5.4a2 2 0 0 1 1.96 2.38l-1.1 6A2 2 0 0 1 17.1 19.5H7'],
  'thumb-down': ['M17 13.5v-9h3a1 1 0 0 1 1 1v7a1 1 0 0 1-1 1h-3zm0 0-3.2 6.4a1.8 1.8 0 0 1-3.3-1.4l.7-4H5.8a2 2 0 0 1-1.96-2.38l1.1-6A2 2 0 0 1 6.9 4.5H17'],
  share: ['M18 5a3 3 0 1 0 0 .01M6 12a3 3 0 1 0 0 .01M18 19a3 3 0 1 0 0 .01', 'm8.6 13.5 6.8 4m0-11-6.8 4'],
  export: ['M14 3H5v18h14V8z', 'M14 3v5h5', 'M12 17v-6m-3 3 3-3 3 3'],
  'square-plus': ['M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z', 'M8 12h8m-4-4v8'],
  'square-minus': ['M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z', 'M8 12h8'],
  keyboard: ['M3 5h18v14H3z', 'M6 9h.01m4 0h.01m4 0h.01m4 0h.01M6 12h.01m4 0h.01m4 0h.01m4 0h.01M7 16h10'],
  menu: ['M4 4h16v16H4z', 'M9 4v16'],
  panel: ['M4 4h16v16H4z', 'M15 4v16'],
  new: ['M15 4l5 5-10 10-6 1 1-6z', 'M13 6l5 5'],
  search: ['M20 20l-5-5', 'M17 10a7 7 0 1 1-14 0 7 7 0 0 1 14 0'],
  light: [
    'M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8',
    'M12 2v2m0 16v2M2 12h2m16 0h2M5 5l1.5 1.5m11 11L19 19M5 19l1.5-1.5m11-11L19 5'
  ],
  dark: ['M20 15a8 8 0 0 1-11-11A8.5 8.5 0 1 0 20 15'],
  plus: ['M12 5v14M5 12h14'],
  send: ['M12 19V5m-6 6 6-6 6 6'],
  close: ['M6 6l12 12M6 18 18 6'],
  chevron: ['m9 5 7 7-7 7'],
  down: ['m6 9 6 6 6-6'],
  logout: ['M9 4H4v16h5', 'M10 12h10m-4-4 4 4-4 4'],
  home: ['m3 10 9-7 9 7', 'M5 9v12h5v-7h4v7h5V9'],
  more: ['M5 12h.01M12 12h.01M19 12h.01'],
  file: ['M14 3H5v18h14V8z', 'M14 3v5h5'],
  copy: ['M9 9h12v12H9z', 'M5 15H3V3h12v2'],
  download: ['M12 3v12m-5-5 5 5 5-5', 'M4 17v4h16v-4'],
  check: ['m5 12 4 4L19 6'],
  brain: [
    'M9 18a4 4 0 0 1-5-6 4 4 0 0 1 3-6 3 3 0 0 1 5-2 3 3 0 0 1 5 2 4 4 0 0 1 3 6 4 4 0 0 1-5 6',
    'M12 5v15m-5-9 3 2m7-2-3 2'
  ],
  plan: ['M9 6h12M9 12h12M9 18h12', 'm3 6 1 1 2-2m-3 7 1 1 2-2m-3 7 1 1 2-2'],
  terminal: ['M3 4h18v16H3z', 'm7 9 3 3-3 3m6 0h4'],
  agent: ['M6 8h12v12H6z', 'M12 3v5m-4 5h.01m8 0h.01M9 17h6M3 11v6m18-6v6'],
  skill: ['m12 3 2 6 7 3-7 3-2 6-2-6-7-3 7-3z'],
  image: ['M3 3h18v18H3z', 'm3 16 5-5 5 5 3-3 5 5', 'M16 7h.01'],
  lock: ['M5 10h14v11H5z', 'M8 10V7a4 4 0 0 1 8 0v3'],
  warning: ['m12 3 10 18H2z', 'M12 9v4m0 4h.01'],
  refresh: ['M21 12a9 9 0 1 1-2.64-6.36', 'M21 3v6h-6'],
  fork: ['M6 3v12', 'M18 9a3 3 0 1 0 0-6 3 3 0 0 0 0 6z', 'M6 21a3 3 0 1 0 0-6 3 3 0 0 0 0 6z', 'M18 9a9 9 0 0 1-9 9'],
  edit: ['M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7', 'M18.5 2.5a2.12 2.12 0 1 1 3 3L12 15l-4 1 1-4z'],
  bolt: ['M13 2 3 14h7l-1 8 10-12h-7z'],
  compress: ['M4 14h6v6', 'M20 10h-6V4', 'm14 10 7-7', 'm3 21 7-7']
};
</script>
<template>
  <svg
    :width="size"
    :height="size"
    viewBox="0 0 24 24"
    :data-icon="name"
    fill="none"
    stroke="currentColor"
    stroke-width="1.6"
    stroke-linecap="round"
    stroke-linejoin="round"
    aria-hidden="true"
  >
    <template v-if="name === 'sidebar-left'">
      <rect x="3" y="4" width="18" height="16" rx="3" />
      <line x1="9" y1="4" x2="9" y2="20" />
    </template>
    <template v-else-if="name === 'stop'">
      <rect x="6" y="6" width="12" height="12" rx="2.5" fill="currentColor" stroke="none" />
    </template>
    <template v-else-if="name === 'thumb-up-filled'">
      <rect x="2.5" y="10.2" width="3.5" height="9.8" rx="1.2" fill="currentColor" stroke="none" />
      <path
        d="M8 10.4v7.8a1.8 1.8 0 0 0 1.8 1.8h7.1a2.1 2.1 0 0 0 2.06-1.68l1.15-5.8A2.1 2.1 0 0 0 18.05 10h-3.7l.6-3.2a2 2 0 0 0-3.68-1.45L8 10.4Z"
        fill="currentColor"
        stroke="none"
      />
    </template>
    <template v-else-if="name === 'thumb-down-filled'">
      <rect x="18" y="4" width="3.5" height="9.8" rx="1.2" fill="currentColor" stroke="none" />
      <path
        d="M16 13.6V5.8A1.8 1.8 0 0 0 14.2 4H7.1a2.1 2.1 0 0 0-2.06 1.68l-1.15 5.8A2.1 2.1 0 0 0 5.95 14h3.7l-.6 3.2a2 2 0 0 0 3.68 1.45L16 13.6Z"
        fill="currentColor"
        stroke="none"
      />
    </template>
    <template v-else>
      <path
        v-for="(path, index) in paths[name] || paths.file"
        :key="index"
        :d="path"
        :fill="name === 'pin-filled' && index === 0 ? 'currentColor' : undefined"
      />
    </template>
  </svg>
</template>
