<script setup lang="ts">
import { ElMessage } from 'element-plus';
import hljs from 'highlight.js/lib/common';
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import type { Id, SessionFile } from '@/api/multiAgent/types';
import { downloadFile, previewFilePdf } from '@/api/multiAgent/session';
import { saveBlob } from '@/utils/save';
import MessageContent from '../../components/MessageContent.vue';
import {
  buildExcelRenderedRows,
  detectExcelHasCharts,
  excelColLetter,
  parseCsv,
  parseDocxBuffer,
  parseExcelBuffer,
  parsePptxBuffer,
  previewKind,
  type ExcelSheetData,
  type PptxSlideData
} from '../filePreview';
import { copyTextToClipboard } from '../browserCompat';
import { formatFileSize } from '../presentation';
import WorkspaceIcon from './WorkspaceIcon.vue';

const props = defineProps<{
  file: SessionFile;
  disabled?: boolean;
  docked?: boolean;
  readonly?: boolean;
  downloader?: (fileId: Id, signal?: AbortSignal) => Promise<Blob>;
  pdfPreviewer?: (fileId: Id, signal?: AbortSignal) => Promise<Blob>;
}>();
const emit = defineEmits<{ attach: [file: SessionFile] }>();

const loading = ref(false),
  loadingText = ref('正在鉴权加载文件…'),
  error = ref(''),
  text = ref(''),
  url = ref(''),
  officePdfUrl = ref(''),
  officePdfLoading = ref(false),
  officePdfError = ref(''),
  officeFallbackNotice = ref(''),
  zoom = ref(100),
  viewMode = ref<'rendered' | 'source'>('rendered'),
  officeMode = ref<'pdf' | 'native'>('pdf');

const convertElapsedMs = ref(0);
const convertProgress = ref(0);

const excelSheets = ref<ExcelSheetData[]>([]);
const excelHasCharts = ref(false);
const activeSheetIdx = ref(0);
const docxHtml = ref('');
const pptxSlides = ref<PptxSlideData[]>([]);
const activeSlideIdx = ref(0);

const full = ref<HTMLDialogElement>();
const fullBody = ref<HTMLElement>();
const fullActive = ref(false);
let controller: AbortController | undefined;
let pdfController: AbortController | undefined;
let convertTimer: ReturnType<typeof setInterval> | undefined;
let convertStartedAt = 0;
let blob: Blob | undefined;

const fileExt = computed(() => props.file.fileName.split('.').pop()?.toLowerCase() || '');
const kind = computed(() => previewKind(props.file));
const isOfficeKind = computed(() => ['excel', 'docx', 'pptx'].includes(kind.value));
const isConvertingOfficePdf = computed(() => isOfficeKind.value && officeMode.value === 'pdf' && officePdfLoading.value);
const supportsNativeOffice = computed(() => {
  if (kind.value === 'excel') return true;
  if (kind.value === 'docx') return fileExt.value === 'docx';
  if (kind.value === 'pptx') return fileExt.value === 'pptx';
  return false;
});
const officeTheme = computed(() => {
  if (kind.value === 'pptx') {
    return {
      badge: 'PPT',
      title: '正在生成幻灯片高保真预览',
      renderStep: '渲染 16:9 版式、配色与原生图表',
      fastLabel: '先看文字大纲',
      accent: '#ea580c',
      accentSoft: '#fff7ed',
      accentRing: 'rgba(234, 88, 12, 0.22)'
    };
  }
  if (kind.value === 'excel') {
    return {
      badge: 'XLSX',
      title: '正在生成表格高保真视图',
      renderStep: '还原多工作表排版与原生图表',
      fastLabel: '返回表格视图',
      accent: '#16a34a',
      accentSoft: '#f0fdf4',
      accentRing: 'rgba(22, 163, 74, 0.22)'
    };
  }
  return {
    badge: 'DOC',
    title: '正在生成文档高保真预览',
    renderStep: '还原页面版式、表格与中文字体',
    fastLabel: '先看简洁排版',
    accent: '#2563eb',
    accentSoft: '#eff6ff',
    accentRing: 'rgba(37, 99, 235, 0.22)'
  };
});
const convertStage = computed(() => {
  if (convertElapsedMs.value < 450) return 0;
  if (convertElapsedMs.value < 2200) return 1;
  return 2;
});
const convertSteps = computed(() => [
  { label: '校验权限并读取原文件', index: 0 },
  { label: officeTheme.value.renderStep, index: 1 },
  { label: '优化字体排版并输出高清视图', index: 2 }
]);
const convertElapsedText = computed(() => `${(convertElapsedMs.value / 1000).toFixed(1)}s`);
const activeSheet = computed(() => excelSheets.value[activeSheetIdx.value]);
const activeSheetColCount = computed(() => {
  const sheet = activeSheet.value;
  if (!sheet) return 0;
  return sheet.colCount ?? sheet.rows.reduce((max, row) => Math.max(max, row.length), 0);
});
const activeSheetRenderedRows = computed(() => (activeSheet.value ? buildExcelRenderedRows(activeSheet.value) : []));
const activeSlide = computed(() => pptxSlides.value[activeSlideIdx.value]);
const canCopyText = computed(
  () => !['image', 'pdf', 'excel', 'docx', 'pptx', 'unsupported'].includes(kind.value)
);
const rows = computed(() =>
  kind.value === 'csv' ? parseCsv(text.value, props.file.fileName.endsWith('.tsv') ? '\t' : ',') : []
);
const code = computed(() => {
  let value = text.value;
  if (kind.value === 'json') {
    try {
      value = JSON.stringify(JSON.parse(value), null, 2);
    } catch {
      /* 非法 JSON 仍可查看原文 */
    }
  }
  const ext = props.file.fileName.split('.').pop()!;
  return hljs.getLanguage(ext) ? hljs.highlight(value, { language: ext }).value : hljs.highlightAuto(value).value;
});

function startConvertTicker() {
  stopConvertTicker();
  convertStartedAt = Date.now();
  convertElapsedMs.value = 0;
  convertProgress.value = 8;
  convertTimer = setInterval(() => {
    const elapsed = Date.now() - convertStartedAt;
    convertElapsedMs.value = elapsed;
    convertProgress.value = Math.min(92, Math.round(8 + 84 * (1 - Math.exp(-elapsed / 2600))));
  }, 80);
}

function stopConvertTicker() {
  if (convertTimer) {
    clearInterval(convertTimer);
    convertTimer = undefined;
  }
}

function revokeUrls() {
  if (url.value) {
    URL.revokeObjectURL(url.value);
    url.value = '';
  }
  if (officePdfUrl.value) {
    URL.revokeObjectURL(officePdfUrl.value);
    officePdfUrl.value = '';
  }
}

async function ensureRawBlob(signal: AbortSignal): Promise<Blob> {
  if (blob) return blob;
  const fetchBlob = props.downloader || downloadFile;
  const result = await fetchBlob(props.file.id, signal);
  if (!signal.aborted) blob = result;
  return result;
}

async function loadNativeOfficeContent(signal: AbortSignal) {
  const result = await ensureRawBlob(signal);
  if (signal.aborted) return;
  if (kind.value === 'excel') {
    if (result.size > 20 * 1024 * 1024) throw new Error('表格大于 20 MB，请下载原文件查看');
    const buffer = await result.arrayBuffer();
    if (signal.aborted) return;
    const [sheets, hasCharts] = await Promise.all([
      parseExcelBuffer(buffer),
      fileExt.value === 'xlsx' ? detectExcelHasCharts(buffer) : Promise.resolve(false)
    ]);
    if (!signal.aborted) {
      excelSheets.value = sheets;
      excelHasCharts.value = hasCharts;
      activeSheetIdx.value = 0;
    }
  } else if (kind.value === 'docx') {
    if (fileExt.value !== 'docx') throw new Error('老版 .doc 文档暂不支持简洁排版，请下载原文件查看');
    if (result.size > 20 * 1024 * 1024) throw new Error('文档大于 20 MB，请下载原文件查看');
    const html = await parseDocxBuffer(await result.arrayBuffer());
    if (!signal.aborted) docxHtml.value = html;
  } else if (kind.value === 'pptx') {
    if (fileExt.value !== 'pptx') throw new Error('老版 .ppt 文档暂不支持大纲解析，请下载原文件查看');
    if (result.size > 30 * 1024 * 1024) throw new Error('演示文稿大于 30 MB，请下载原文件查看');
    const slides = await parsePptxBuffer(await result.arrayBuffer());
    if (!signal.aborted) {
      pptxSlides.value = slides;
      activeSlideIdx.value = 0;
    }
  }
}

async function loadOfficePdf(signal: AbortSignal): Promise<boolean> {
  if (officePdfUrl.value) return true;
  const fetchPdf = props.pdfPreviewer || previewFilePdf;
  officePdfLoading.value = true;
  officePdfError.value = '';
  startConvertTicker();
  try {
    const pdfBlob = await fetchPdf(props.file.id, signal);
    if (signal.aborted) return false;
    convertProgress.value = 100;
    officePdfUrl.value = URL.createObjectURL(new Blob([pdfBlob], { type: 'application/pdf' }));
    return true;
  } catch (failure) {
    if (!signal.aborted) {
      officePdfError.value = failure instanceof Error ? failure.message : '高保真预览转换失败';
    }
    return false;
  } finally {
    if (!signal.aborted) {
      officePdfLoading.value = false;
      stopConvertTicker();
    }
  }
}

async function switchOfficeMode(nextMode: 'pdf' | 'native') {
  if (officeMode.value === nextMode) return;
  if (nextMode === 'native' && !supportsNativeOffice.value) return;
  controller?.abort();
  pdfController?.abort();
  stopConvertTicker();
  loading.value = false;
  officePdfLoading.value = false;
  officeMode.value = nextMode;
  error.value = '';
  const active = new AbortController();
  pdfController = active;

  if (nextMode === 'pdf') {
    if (officePdfUrl.value) return;
    const ok = await loadOfficePdf(active.signal);
    if (!ok && !active.signal.aborted) {
      if (kind.value === 'excel' && excelSheets.value.length) {
        ElMessage.warning(officePdfError.value || '高保真视图暂不可用，已保持表格视图，建议下载原文件查看');
        officeMode.value = 'native';
      } else {
        error.value = officePdfError.value || '高保真预览暂不可用，请下载原文件查看';
      }
    }
    return;
  }

  // 切换到本地原生视图（Excel 表格 / Word 简洁排版 / PPT 文字大纲）
  const alreadyLoaded =
    (kind.value === 'excel' && excelSheets.value.length > 0) ||
    (kind.value === 'docx' && Boolean(docxHtml.value)) ||
    (kind.value === 'pptx' && pptxSlides.value.length > 0);
  if (alreadyLoaded) return;

  loading.value = true;
  loadingText.value = '正在解析文档内容…';
  try {
    await loadNativeOfficeContent(active.signal);
  } catch (failure) {
    if (!active.signal.aborted) error.value = failure instanceof Error ? failure.message : '预览加载失败';
  } finally {
    if (!active.signal.aborted) loading.value = false;
  }
}

watch(
  () => props.file.id,
  async () => {
    controller?.abort();
    pdfController?.abort();
    stopConvertTicker();
    revokeUrls();
    text.value = '';
    error.value = '';
    officePdfLoading.value = false;
    officePdfError.value = '';
    officeFallbackNotice.value = '';
    excelSheets.value = [];
    excelHasCharts.value = false;
    activeSheetIdx.value = 0;
    docxHtml.value = '';
    pptxSlides.value = [];
    activeSlideIdx.value = 0;
    blob = undefined;
    zoom.value = 100;
    viewMode.value = 'rendered';
    officeMode.value = kind.value === 'excel' ? 'native' : 'pdf';
    if (kind.value === 'unsupported') return;

    const active = new AbortController();
    controller = active;
    loading.value = true;
    loadingText.value = kind.value === 'pptx' || kind.value === 'docx' ? '正在生成高保真预览…' : '正在鉴权加载文件…';
    try {
      if (kind.value === 'image' || kind.value === 'pdf') {
        const result = await ensureRawBlob(active.signal);
        if (active.signal.aborted) return;
        const mime: Record<string, string> = {
          png: 'image/png',
          jpg: 'image/jpeg',
          jpeg: 'image/jpeg',
          gif: 'image/gif',
          webp: 'image/webp',
          avif: 'image/avif',
          pdf: 'application/pdf'
        };
        url.value = URL.createObjectURL(new Blob([result], { type: mime[fileExt.value] }));
      } else if (kind.value === 'pptx' || kind.value === 'docx') {
        const pdfOk = await loadOfficePdf(active.signal);
        if (active.signal.aborted) return;
        if (!pdfOk) {
          if (supportsNativeOffice.value) {
            officeMode.value = 'native';
            loadingText.value = '高保真视图暂不可用，正在切换兜底预览…';
            officeFallbackNotice.value =
              kind.value === 'pptx'
                ? '高保真幻灯片渲染暂不可用，已自动切换为文字大纲模式；如需查看完整排版与图表，建议下载原文件。'
                : '高保真排版渲染暂不可用，已自动切换为简洁排版模式；如需查看页眉页脚与完整样式，建议下载原文件。';
            await loadNativeOfficeContent(active.signal);
          } else {
            throw new Error(officePdfError.value || '该旧版文档高保真转换暂不可用，请下载原文件查看');
          }
        }
      } else if (kind.value === 'excel') {
        await loadNativeOfficeContent(active.signal);
      } else {
        const result = await ensureRawBlob(active.signal);
        if (active.signal.aborted) return;
        if (result.size > 5 * 1024 * 1024) throw new Error('文本大于 5 MB，请下载原文件查看');
        const value = await result.text();
        if (!active.signal.aborted) text.value = value;
      }
    } catch (failure) {
      if (!active.signal.aborted) error.value = failure instanceof Error ? failure.message : '预览加载失败';
    } finally {
      if (!active.signal.aborted) loading.value = false;
    }
  },
  { immediate: true }
);

async function download() {
  try {
    const fetchBlob = props.downloader || downloadFile;
    saveBlob(blob || (await fetchBlob(props.file.id)), props.file.fileName);
  } catch (failure) {
    ElMessage.error(failure instanceof Error ? failure.message : '下载失败');
  }
}

async function copyText() {
  try {
    await copyTextToClipboard(text.value);
    ElMessage.success('文件内容已复制');
  } catch {
    ElMessage.error('复制失败');
  }
}

function fullscreen() {
  full.value?.showModal();
  fullActive.value = true;
}

onBeforeUnmount(() => {
  controller?.abort();
  pdfController?.abort();
  stopConvertTicker();
  revokeUrls();
});
</script>
<template>
  <section class="dsh-file-preview">
    <header>
      <strong :title="file.sandboxPath || file.fileName">
        {{ docked ? file.sandboxPath || file.fileName : file.fileName }}
      </strong>
      <div v-if="(kind === 'html' || kind === 'csv') && !loading && !error" class="dsh-preview-mode-toggle" role="tablist">
        <button
          type="button"
          role="tab"
          :aria-selected="viewMode === 'rendered'"
          :class="{ active: viewMode === 'rendered' }"
          @click="viewMode = 'rendered'"
        >
          {{ kind === 'html' ? '预览' : '表格' }}
        </button>
        <button
          type="button"
          role="tab"
          :aria-selected="viewMode === 'source'"
          :class="{ active: viewMode === 'source' }"
          @click="viewMode = 'source'"
        >
          源码
        </button>
      </div>
      <div
        v-else-if="isOfficeKind && supportsNativeOffice && !error"
        class="dsh-preview-mode-toggle"
        role="tablist"
      >
        <button
          v-if="kind === 'excel'"
          type="button"
          role="tab"
          :aria-selected="officeMode === 'native'"
          :class="{ active: officeMode === 'native' }"
          @click="switchOfficeMode('native')"
        >
          表格
        </button>
        <button
          type="button"
          role="tab"
          :aria-selected="officeMode === 'pdf'"
          :class="{ active: officeMode === 'pdf' }"
          @click="switchOfficeMode('pdf')"
        >
          高保真
        </button>
        <button
          v-if="kind !== 'excel'"
          type="button"
          role="tab"
          :aria-selected="officeMode === 'native'"
          :class="{ active: officeMode === 'native' }"
          @click="switchOfficeMode('native')"
        >
          {{ kind === 'pptx' ? '大纲' : '简洁' }}
        </button>
      </div>
      <button
        v-if="canCopyText"
        class="dsh-icon-button"
        aria-label="复制文件内容"
        title="复制内容"
        :disabled="loading || !!error"
        @click="copyText"
      >
        <WorkspaceIcon name="copy" :size="14" />
      </button>
      <button v-if="!docked" class="dsh-icon-button" aria-label="全屏预览" title="全屏预览" @click="fullscreen">
        <WorkspaceIcon name="fullscreen" :size="16" />
      </button>
      <button class="dsh-icon-button" title="下载原文件" aria-label="下载预览文件" @click="download">
        <WorkspaceIcon name="download" :size="14" />
      </button>
      <button
        v-if="!readonly"
        class="dsh-icon-button"
        title="作为本轮附件引用"
        aria-label="引用预览文件"
        :disabled="disabled"
        @click="emit('attach', file)"
      >
        <WorkspaceIcon name="plus" :size="14" />
      </button>
    </header>
    <div class="dsh-preview-seat">
      <Teleport :to="fullBody" :disabled="!fullActive">
        <div class="dsh-preview-content">
          <!-- Office 高保真转换精美等待页（PPT / Word / Excel 切换高保真共用） -->
          <div
            v-if="isConvertingOfficePdf"
            class="dsh-office-loading-stage"
            role="status"
            aria-live="polite"
            :style="{
              '--lo-accent': officeTheme.accent,
              '--lo-soft': officeTheme.accentSoft,
              '--lo-ring': officeTheme.accentRing
            }"
          >
            <div class="dsh-office-loading-card">
              <div class="dsh-lo-orbit" aria-hidden="true">
                <span class="dsh-lo-ring-outer" />
                <span class="dsh-lo-ring-inner" />
                <span class="dsh-lo-badge">{{ officeTheme.badge }}</span>
              </div>

              <h4 class="dsh-lo-title">{{ officeTheme.title }}</h4>
              <p class="dsh-lo-filename" :title="file.fileName">
                <span>{{ file.fileName }}</span>
                <span v-if="file.fileSize" class="dsh-lo-size">{{ formatFileSize(file.fileSize) }}</span>
              </p>

              <div class="dsh-lo-progress-wrap">
                <div class="dsh-lo-progress-track">
                  <div class="dsh-lo-progress-fill" :style="{ width: `${convertProgress}%` }" />
                </div>
                <div class="dsh-lo-progress-meta">
                  <span>阶段估算进度 · 首次渲染约 2～4 秒</span>
                  <strong>{{ convertElapsedText }}</strong>
                </div>
              </div>

              <ol class="dsh-lo-steps">
                <li
                  v-for="step in convertSteps"
                  :key="step.index"
                  :class="{
                    'is-done': convertStage > step.index,
                    'is-active': convertStage === step.index
                  }"
                >
                  <span class="dsh-lo-step-dot" aria-hidden="true">
                    <span v-if="convertStage > step.index">✓</span>
                  </span>
                  <span>{{ step.label }}</span>
                </li>
              </ol>

              <div class="dsh-lo-actions">
                <button
                  v-if="supportsNativeOffice"
                  type="button"
                  class="dsh-lo-btn"
                  @click="switchOfficeMode('native')"
                >
                  {{ officeTheme.fastLabel }}
                </button>
                <button type="button" class="dsh-lo-btn is-subtle" @click="download">
                  直接下载原文件
                </button>
              </div>
              <p class="dsh-lo-footnote">完成后自动缓存，再次打开同一文档将瞬间加载</p>
            </div>
          </div>

          <div v-else-if="loading" class="dsh-generic-loading" role="status">
            <span class="dsh-generic-spinner" aria-hidden="true" />
            <span>{{ loadingText }}</span>
          </div>
          <p v-else-if="error" role="alert">{{ error }}</p>
          <p v-else-if="kind === 'unsupported'">此格式暂不支持在线预览，可下载原文件。</p>
          <template v-else-if="kind === 'image'">
            <div class="dsh-image-zoom">
              <button @click="zoom = Math.max(25, zoom - 25)">−</button>
              <span>{{ zoom }}%</span>
              <button @click="zoom = Math.min(400, zoom + 25)">+</button>
            </div>
            <img :src="url" :alt="file.fileName" :style="{ width: `${zoom}%`, maxWidth: 'none' }" />
          </template>
          <iframe v-else-if="kind === 'pdf'" :src="url" :title="file.fileName" />
          <iframe
            v-else-if="kind === 'html' && viewMode === 'rendered'"
            class="dsh-html-preview-frame"
            sandbox="allow-scripts"
            :srcdoc="text"
            :title="file.fileName"
          />
          <MessageContent v-else-if="kind === 'markdown'" :content="text" />

          <!-- Office 高保真 PDF 视图（PPT / Word 默认开启；Excel 可随时切换） -->
          <div v-else-if="isOfficeKind && officeMode === 'pdf'" class="dsh-office-pdf-pane">
            <div v-if="kind === 'excel'" class="dsh-office-notice is-subtle" role="note">
              <span class="dsh-office-notice-icon" aria-hidden="true">i</span>
              <span class="dsh-office-notice-text">
                当前为高保真排版视图（支持图表还原），宽表可能按页折行；如需按工作表滚动核对完整数据，可切回表格视图或下载原文件。
              </span>
              <div class="dsh-office-notice-actions">
                <button type="button" @click="switchOfficeMode('native')">表格视图</button>
                <button type="button" @click="download">下载原文件</button>
              </div>
            </div>
            <iframe
              v-if="officePdfUrl"
              :src="officePdfUrl"
              :title="file.fileName"
              class="dsh-office-pdf-frame"
            />
            <p v-else class="dsh-panel-empty">高保真预览暂不可用，请下载原文件查看。</p>
          </div>

          <!-- Excel (.xlsx / .xls) 多工作表与合并单元格预览 + 柔和提示条 -->
          <div v-else-if="kind === 'excel'" class="dsh-office-excel">
            <div class="dsh-office-notice" :class="{ 'is-chart-warn': excelHasCharts }" role="note">
              <span class="dsh-office-notice-icon" aria-hidden="true">!</span>
              <span class="dsh-office-notice-text">
                <template v-if="excelHasCharts">
                  检测到工作簿包含图表，在线表格视图无法显示图表且部分复杂样式可能不全，建议切换高保真视图或下载原文件查看完整效果。
                </template>
                <template v-else>
                  在线表格预览仅展示基础数据与多工作表，图表、公式样式及复杂排版可能显示不全，建议下载原文件以获取完整内容。
                </template>
              </span>
              <div class="dsh-office-notice-actions">
                <button type="button" @click="switchOfficeMode('pdf')">高保真视图</button>
                <button type="button" class="is-strong" @click="download">下载原文件</button>
              </div>
            </div>

            <div class="dsh-office-sheet-bar">
              <div class="dsh-office-sheet-tabs" role="tablist">
                <button
                  v-for="(sheet, idx) in excelSheets"
                  :key="sheet.name"
                  type="button"
                  role="tab"
                  :aria-selected="activeSheetIdx === idx"
                  :class="{ active: activeSheetIdx === idx }"
                  @click="activeSheetIdx = idx"
                >
                  {{ sheet.name }}
                </button>
              </div>
              <span v-if="activeSheet" class="dsh-office-meta">
                共 {{ activeSheet.totalRows }} 行{{ activeSheet.truncated ? '（仅展示前 500 行）' : '' }}
              </span>
            </div>
            <div v-if="activeSheet && activeSheetRenderedRows.length" class="dsh-office-table-wrap">
              <table class="dsh-office-table">
                <thead>
                  <tr class="dsh-excel-col-header">
                    <th class="dsh-excel-corner" aria-hidden="true" />
                    <th v-for="cIdx in activeSheetColCount" :key="cIdx" class="dsh-excel-col-letter">
                      {{ excelColLetter(cIdx - 1) }}
                    </th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="(row, rIdx) in activeSheetRenderedRows" :key="rIdx" :class="{ 'is-first-row': rIdx === 0 }">
                    <th class="dsh-excel-row-num">{{ rIdx + 1 }}</th>
                    <td
                      v-for="cell in row"
                      :key="`${rIdx}-${cell.colIndex}`"
                      :rowspan="cell.rowspan > 1 ? cell.rowspan : undefined"
                      :colspan="cell.colspan > 1 ? cell.colspan : undefined"
                      :title="cell.value"
                    >
                      {{ cell.value }}
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
            <p v-else class="dsh-panel-empty">当前工作表为空。</p>
          </div>

          <!-- Word (.docx) 简洁排版兜底预览 -->
          <div v-else-if="kind === 'docx'" class="dsh-office-docx">
            <div v-if="officeFallbackNotice" class="dsh-office-notice is-subtle mb-2" role="note">
              <span class="dsh-office-notice-icon" aria-hidden="true">i</span>
              <span class="dsh-office-notice-text">{{ officeFallbackNotice }}</span>
              <div class="dsh-office-notice-actions">
                <button type="button" class="is-strong" @click="download">下载原文件</button>
              </div>
            </div>
            <article v-if="docxHtml" class="dsh-office-docx-paper" v-html="docxHtml" />
            <p v-else class="dsh-panel-empty">未解析到可显示的文档内容，请下载原文件查看。</p>
          </div>

          <!-- PowerPoint (.pptx) 文字大纲兜底预览 -->
          <div v-else-if="kind === 'pptx'" class="dsh-office-pptx">
            <div v-if="officeFallbackNotice" class="dsh-office-notice is-subtle" role="note">
              <span class="dsh-office-notice-icon" aria-hidden="true">i</span>
              <span class="dsh-office-notice-text">{{ officeFallbackNotice }}</span>
              <div class="dsh-office-notice-actions">
                <button type="button" class="is-strong" @click="download">下载原文件</button>
              </div>
            </div>
            <template v-if="pptxSlides.length && activeSlide">
              <div class="dsh-pptx-nav">
                <button
                  type="button"
                  class="dsh-pptx-nav-btn"
                  :disabled="activeSlideIdx <= 0"
                  @click="activeSlideIdx = Math.max(0, activeSlideIdx - 1)"
                >
                  上一页
                </button>
                <span class="dsh-pptx-counter">第 {{ activeSlideIdx + 1 }} / {{ pptxSlides.length }} 页</span>
                <button
                  type="button"
                  class="dsh-pptx-nav-btn"
                  :disabled="activeSlideIdx >= pptxSlides.length - 1"
                  @click="activeSlideIdx = Math.min(pptxSlides.length - 1, activeSlideIdx + 1)"
                >
                  下一页
                </button>
              </div>
              <div class="dsh-pptx-card">
                <div class="dsh-pptx-card-badge">SLIDE {{ activeSlide.index }}</div>
                <h3 class="dsh-pptx-card-title">{{ activeSlide.title }}</h3>
                <ul v-if="activeSlide.paragraphs.length" class="dsh-pptx-card-list">
                  <li v-for="(line, idx) in activeSlide.paragraphs" :key="idx">{{ line }}</li>
                </ul>
                <p v-else class="dsh-panel-empty">该页仅含图形或排版元素，可下载原件查看完整视觉效果。</p>
              </div>
              <div v-if="activeSlide.notes" class="dsh-pptx-notes">
                <strong>演讲者备注</strong>
                <p>{{ activeSlide.notes }}</p>
              </div>
              <div class="dsh-pptx-strip">
                <button
                  v-for="(slide, idx) in pptxSlides"
                  :key="slide.index"
                  type="button"
                  class="dsh-pptx-pill"
                  :class="{ active: activeSlideIdx === idx }"
                  :title="slide.title"
                  @click="activeSlideIdx = idx"
                >
                  {{ idx + 1 }}
                </button>
              </div>
            </template>
            <p v-else class="dsh-panel-empty">未解析到幻灯片内容，请下载原文件查看。</p>
          </div>

          <template v-else-if="kind === 'csv' && viewMode === 'rendered'">
            <p v-if="rows.length >= 1000" class="dsh-panel-empty">预览前 1000 行，下载可获取完整文件。</p>
            <table>
              <tbody>
                <tr v-for="(row, index) in rows" :key="index">
                  <component :is="index === 0 ? 'th' : 'td'" v-for="(cell, column) in row" :key="column">
                    {{ cell }}
                  </component>
                </tr>
              </tbody>
            </table>
          </template>
          <pre v-else-if="kind === 'csv' && viewMode === 'source'">{{ text }}</pre>
          <pre v-else-if="kind === 'text'">{{ text }}</pre>
          <pre v-else><code class="hljs" v-html="code" /></pre>
        </div>
      </Teleport>
    </div>
    <dialog ref="full" class="dsh-preview-full" @close="fullActive = false">
      <header>
        <strong>{{ file.fileName }}</strong>
        <button class="dsh-icon-button" aria-label="关闭全屏预览" @click="full?.close()">
          <WorkspaceIcon name="close" />
        </button>
      </header>
      <div ref="fullBody" class="dsh-preview-full-body" />
    </dialog>
  </section>
</template>
<style scoped>
/* Office 高保真转换精美等待页 */
.dsh-office-loading-stage {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 380px;
  height: 100%;
  padding: 24px 16px;
}
.dsh-office-loading-card {
  width: 100%;
  max-width: 380px;
  padding: 28px 26px 22px;
  border-radius: 16px;
  border: 1px solid #e6ecf5;
  background: linear-gradient(180deg, #ffffff 0%, #fafcff 100%);
  box-shadow:
    0 12px 32px -12px rgba(15, 23, 42, 0.08),
    0 2px 6px rgba(15, 23, 42, 0.03);
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
}
.dsh-lo-orbit {
  position: relative;
  width: 68px;
  height: 68px;
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 16px;
}
.dsh-lo-ring-outer {
  position: absolute;
  inset: 0;
  border-radius: 50%;
  border: 2px solid var(--lo-ring, rgba(37, 99, 235, 0.2));
  border-top-color: var(--lo-accent, #2563eb);
  animation: dsh-lo-spin 1.15s cubic-bezier(0.45, 0.15, 0.55, 0.85) infinite;
}
.dsh-lo-ring-inner {
  position: absolute;
  inset: 7px;
  border-radius: 50%;
  border: 1.5px dashed var(--lo-ring, rgba(37, 99, 235, 0.2));
  animation: dsh-lo-spin-rev 6s linear infinite;
}
.dsh-lo-badge {
  position: relative;
  width: 42px;
  height: 42px;
  border-radius: 12px;
  background: var(--lo-soft, #eff6ff);
  color: var(--lo-accent, #2563eb);
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.04em;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  box-shadow: inset 0 0 0 1px var(--lo-ring, rgba(37, 99, 235, 0.2));
}
.dsh-lo-title {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: #0f172a;
  letter-spacing: -0.01em;
}
.dsh-lo-filename {
  margin: 6px 0 18px;
  max-width: 100%;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  font-size: 12.5px;
  color: #64748b;
}
.dsh-lo-filename > span:first-child {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 240px;
}
.dsh-lo-size {
  padding: 1px 6px;
  border-radius: 999px;
  background: #f1f5f9;
  color: #64748b;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  flex-shrink: 0;
}
.dsh-lo-progress-wrap {
  width: 100%;
  margin-bottom: 16px;
}
.dsh-lo-progress-track {
  position: relative;
  width: 100%;
  height: 5px;
  border-radius: 999px;
  background: #eef2f7;
  overflow: hidden;
}
.dsh-lo-progress-fill {
  position: relative;
  height: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, var(--lo-accent, #2563eb), color-mix(in srgb, var(--lo-accent, #2563eb) 72%, #ffffff));
  transition: width 0.16s ease-out;
  overflow: hidden;
}
.dsh-lo-progress-fill::after {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(90deg, transparent, rgba(255, 255, 255, 0.55), transparent);
  transform: translateX(-100%);
  animation: dsh-lo-shimmer 1.4s ease-in-out infinite;
}
.dsh-lo-progress-meta {
  margin-top: 7px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 11.5px;
  color: #94a3b8;
}
.dsh-lo-progress-meta strong {
  color: #475569;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.dsh-lo-steps {
  width: 100%;
  margin: 0 0 18px;
  padding: 11px 13px;
  list-style: none;
  border-radius: 10px;
  background: #f8fafc;
  border: 1px solid #eef2f7;
  display: flex;
  flex-direction: column;
  gap: 8px;
  text-align: left;
}
.dsh-lo-steps li {
  display: flex;
  align-items: center;
  gap: 9px;
  font-size: 12px;
  color: #94a3b8;
  transition: color 0.2s ease;
}
.dsh-lo-steps li.is-active {
  color: #1e293b;
  font-weight: 500;
}
.dsh-lo-steps li.is-done {
  color: #475569;
}
.dsh-lo-step-dot {
  width: 15px;
  height: 15px;
  border-radius: 50%;
  border: 1.5px solid #cbd5e1;
  background: #fff;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 9.5px;
  font-weight: 700;
  flex-shrink: 0;
  transition: all 0.2s ease;
}
.dsh-lo-steps li.is-active .dsh-lo-step-dot {
  border-color: var(--lo-accent, #2563eb);
  box-shadow: 0 0 0 3px var(--lo-ring, rgba(37, 99, 235, 0.2));
  background: var(--lo-accent, #2563eb);
  animation: dsh-lo-pulse 1.3s ease-in-out infinite;
}
.dsh-lo-steps li.is-done .dsh-lo-step-dot {
  border-color: #16a34a;
  background: #16a34a;
  color: #fff;
}
.dsh-lo-actions {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  flex-wrap: wrap;
}
.dsh-lo-btn {
  padding: 6px 13px;
  border-radius: 8px;
  border: 1px solid #dbe2ec;
  background: #fff;
  color: #1e293b;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  transition: all 0.15s ease;
}
.dsh-lo-btn:hover {
  border-color: #cbd5e1;
  background: #f8fafc;
}
.dsh-lo-btn.is-subtle {
  border-color: transparent;
  background: transparent;
  color: #64748b;
}
.dsh-lo-btn.is-subtle:hover {
  color: #0f172a;
  background: #f1f5f9;
}
.dsh-lo-footnote {
  margin: 12px 0 0;
  font-size: 11px;
  color: #94a3b8;
}
.dsh-generic-loading {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  min-height: 220px;
  color: #64748b;
  font-size: 13px;
}
.dsh-generic-spinner {
  width: 16px;
  height: 16px;
  border-radius: 50%;
  border: 2px solid #e2e8f0;
  border-top-color: #475569;
  animation: dsh-lo-spin 0.8s linear infinite;
}
@keyframes dsh-lo-spin {
  to {
    transform: rotate(360deg);
  }
}
@keyframes dsh-lo-spin-rev {
  to {
    transform: rotate(-360deg);
  }
}
@keyframes dsh-lo-shimmer {
  to {
    transform: translateX(100%);
  }
}
@keyframes dsh-lo-pulse {
  0%,
  100% {
    transform: scale(1);
    opacity: 1;
  }
  50% {
    transform: scale(0.86);
    opacity: 0.78;
  }
}

.dsh-office-pdf-pane {
  display: flex;
  flex-direction: column;
  gap: 10px;
  height: 100%;
  min-height: 0;
}
.dsh-office-pdf-frame {
  flex: 1 1 auto;
  width: 100%;
  min-height: 460px;
  height: 100%;
  border: 0;
  border-radius: 8px;
  background: #ffffff;
}
.dsh-office-notice {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 12px;
  border-radius: 8px;
  border: 1px solid #f5e2b8;
  background: #fffbeb;
  color: #92400e;
  font-size: 12px;
  line-height: 1.45;
  flex-shrink: 0;
}
.dsh-office-notice.is-chart-warn {
  border-color: #f3d299;
  background: #fef7e6;
}
.dsh-office-notice.is-subtle {
  border-color: #e2e8f0;
  background: #f8fafc;
  color: #475569;
}
.dsh-office-notice-icon {
  width: 16px;
  height: 16px;
  border-radius: 999px;
  background: currentColor;
  color: #fff;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 10.5px;
  font-weight: 700;
  flex-shrink: 0;
  opacity: 0.85;
}
.dsh-office-notice-text {
  flex: 1 1 auto;
  min-width: 0;
}
.dsh-office-notice-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.dsh-office-notice-actions button {
  border: none;
  background: transparent;
  padding: 2px 6px;
  border-radius: 5px;
  color: inherit;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  text-decoration: underline;
  text-underline-offset: 2px;
  transition: background-color 0.15s ease;
}
.dsh-office-notice-actions button:hover {
  background: rgba(15, 23, 42, 0.06);
}
.dsh-office-notice-actions button.is-strong {
  font-weight: 600;
}
.dsh-office-excel {
  display: flex;
  flex-direction: column;
  gap: 10px;
  height: 100%;
  min-height: 0;
}
.dsh-office-sheet-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  padding-bottom: 8px;
  border-bottom: 1px solid #e5e7eb;
  flex-shrink: 0;
}
.dsh-office-sheet-tabs {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.dsh-office-sheet-tabs button {
  padding: 4px 12px;
  border-radius: 7px;
  border: 1px solid #e5e7eb;
  background: #f8fafc;
  color: #475569;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  transition: all 0.15s ease;
}
.dsh-office-sheet-tabs button:hover {
  border-color: #cbd5e1;
  color: #0f172a;
}
.dsh-office-sheet-tabs button.active {
  background: #eff6ff;
  border-color: #3b82f6;
  color: #1d4ed8;
}
.dsh-office-meta {
  font-size: 12px;
  color: #64748b;
  font-variant-numeric: tabular-nums;
}
.dsh-office-table-wrap {
  flex: 1 1 auto;
  overflow: auto;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  background: #fff;
}
.dsh-office-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 12.5px;
  font-variant-numeric: tabular-nums;
}
.dsh-office-table th,
.dsh-office-table td {
  border: 1px solid #e8edf4;
  padding: 6px 10px;
  text-align: left;
  white-space: nowrap;
  max-width: 320px;
  overflow: hidden;
  text-overflow: ellipsis;
}
.dsh-excel-col-header th {
  position: sticky;
  top: 0;
  background: #f4f6fa;
  color: #64748b;
  font-size: 11px;
  font-weight: 600;
  text-align: center;
  padding: 5px 8px;
  z-index: 2;
}
.dsh-excel-corner {
  left: 0;
  z-index: 3 !important;
  width: 38px;
  min-width: 38px;
}
.dsh-excel-row-num {
  position: sticky;
  left: 0;
  background: #f8fafc;
  color: #94a3b8;
  font-size: 11px;
  font-weight: 500;
  text-align: center !important;
  width: 38px;
  min-width: 38px;
  z-index: 1;
}
.dsh-office-table tr.is-first-row td {
  background: #f8fafc;
  color: #0f172a;
  font-weight: 600;
}
.dsh-office-table tr:nth-child(even):not(.is-first-row) td {
  background: #fbfcfd;
}
.dsh-office-table tbody tr:hover td {
  background: #f1f5ff;
}
.dsh-office-docx {
  padding: 6px 2px;
}
.dsh-office-docx-paper {
  max-width: 780px;
  margin: 0 auto;
  padding: 24px 28px;
  background: #ffffff;
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  box-shadow: 0 2px 10px rgba(15, 23, 42, 0.04);
  font-size: 14px;
  line-height: 1.8;
  color: #1e293b;
}
.dsh-office-docx-paper :deep(h1),
.dsh-office-docx-paper :deep(h2),
.dsh-office-docx-paper :deep(h3) {
  color: #0f172a;
  margin: 16px 0 8px;
  line-height: 1.4;
}
.dsh-office-docx-paper :deep(p) {
  margin: 8px 0;
}
.dsh-office-docx-paper :deep(table) {
  width: 100%;
  border-collapse: collapse;
  margin: 12px 0;
  font-size: 13px;
}
.dsh-office-docx-paper :deep(th),
.dsh-office-docx-paper :deep(td) {
  border: 1px solid #e2e8f0;
  padding: 6px 10px;
}
.dsh-office-docx-paper :deep(img) {
  max-width: 100%;
  border-radius: 6px;
}
.dsh-office-pptx {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.dsh-pptx-nav {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.dsh-pptx-nav-btn {
  padding: 5px 12px;
  border: 1px solid #e2e8f0;
  border-radius: 7px;
  background: #fff;
  color: #334155;
  font-size: 12.5px;
  cursor: pointer;
  transition: all 0.15s ease;
}
.dsh-pptx-nav-btn:hover:not(:disabled) {
  border-color: #3b82f6;
  color: #1d4ed8;
}
.dsh-pptx-nav-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.dsh-pptx-counter {
  font-size: 13px;
  font-weight: 600;
  color: #334155;
  font-variant-numeric: tabular-nums;
}
.dsh-pptx-card {
  min-height: 280px;
  padding: 26px 30px;
  border-radius: 14px;
  border: 1px solid #e2e8f0;
  background: linear-gradient(180deg, #ffffff 0%, #f8fafc 100%);
  box-shadow: 0 4px 18px rgba(15, 23, 42, 0.05);
}
.dsh-pptx-card-badge {
  display: inline-block;
  padding: 2px 8px;
  border-radius: 999px;
  background: #eff6ff;
  color: #2563eb;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.05em;
  margin-bottom: 10px;
}
.dsh-pptx-card-title {
  margin: 0 0 14px;
  font-size: 19px;
  font-weight: 700;
  color: #0f172a;
  line-height: 1.4;
}
.dsh-pptx-card-list {
  margin: 0;
  padding-left: 20px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  color: #334155;
  font-size: 14px;
  line-height: 1.65;
}
.dsh-pptx-notes {
  padding: 12px 14px;
  border-radius: 10px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  font-size: 12.5px;
  color: #475569;
  line-height: 1.6;
}
.dsh-pptx-notes strong {
  display: block;
  margin-bottom: 4px;
  color: #1e293b;
}
.dsh-pptx-notes p {
  margin: 0;
  white-space: pre-wrap;
}
.dsh-pptx-strip {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.dsh-pptx-pill {
  min-width: 28px;
  height: 26px;
  padding: 0 8px;
  border-radius: 6px;
  border: 1px solid #e2e8f0;
  background: #fff;
  color: #64748b;
  font-size: 12px;
  cursor: pointer;
}
.dsh-pptx-pill.active {
  background: #2563eb;
  border-color: #2563eb;
  color: #fff;
  font-weight: 600;
}
</style>
