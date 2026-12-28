<script setup lang="ts">
import { ElMessage } from 'element-plus';
import hljs from 'highlight.js/lib/common';
import katex from 'katex';
import 'katex/dist/katex.min.css';
import { Marked } from 'marked';
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import type { Id, SessionFile } from '@/api/multiAgent/types';
import { sanitizeHtml } from '@/utils/sanitize';
import { saveBlob } from '@/utils/save';
import { copyTextToClipboard } from '../workspace/browserCompat';

const props = defineProps<{
  content?: string;
  files?: SessionFile[];
  fileDownloader?: (fileId: Id, signal?: AbortSignal) => Promise<Blob>;
}>();
const emit = defineEmits<{ preview: [file: SessionFile] }>();
const rootRef = ref<HTMLElement>();

interface MathSegment {
  token: string;
  expr: string;
  display: boolean;
}

const escapeHtml = (value: string) =>
  value.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');

/** 根据 Markdown 图片 href 匹配当前会话的沙箱文件（支持 outputs/xxx.png、/workspace/outputs/xxx.png 等写法）。 */
function matchSessionFile(href: string | null | undefined, files?: SessionFile[]): SessionFile | undefined {
  if (!href || !files?.length) return undefined;
  const trimmed = href.trim();
  if (/^(?:https?:|data:|blob:)/i.test(trimmed)) return undefined;
  let decoded = trimmed;
  try {
    decoded = decodeURIComponent(trimmed);
  } catch {
    /* 保留原始路径 */
  }
  const normalized = decoded.replace(/^\.?\//, '').replace(/^workspace\//, '');
  const baseName = normalized.split('/').pop() || normalized;
  return (
    files.find(file => {
      const sb = (file.sandboxPath || '').replace(/^\//, '').replace(/^workspace\//, '');
      return sb && (sb === normalized || file.sandboxPath === decoded);
    }) ||
    files.find(file => file.fileName === baseName)
  );
}

/**
 * 在 Markdown 解析前提取公式片段，跳过代码块和行内代码，并避免误伤 `$100` 等金额文本。
 */
function extractMathSegments(source: string): { text: string; segments: MathSegment[] } {
  if (!source || (!source.includes('$') && !source.includes('\\(') && !source.includes('\\['))) {
    return { text: source || '', segments: [] };
  }
  const codePlaceholders: Array<{ token: string; raw: string }> = [];
  let working = source.replace(/(```[\s\S]*?```|~~~[\s\S]*?~~~|`[^`\n]+`)/g, match => {
    const token = `DSHCODEGUARD${codePlaceholders.length}END`;
    codePlaceholders.push({ token, raw: match });
    return token;
  });

  const segments: MathSegment[] = [];
  const pushMath = (expr: string, display: boolean) => {
    const trimmed = expr.trim();
    if (!trimmed) return display ? '$$$$' : '$$';
    const token = `DSHMATHGUARD${segments.length}END`;
    segments.push({ token, expr: trimmed, display });
    return display ? `\n\n${token}\n\n` : token;
  };

  // 1. 块级公式：$$...$$ 与 \[...\]
  working = working.replace(/\$\$([\s\S]+?)\$\$/g, (_, inner) => pushMath(inner, true));
  working = working.replace(/\\\[([\s\S]+?)\\\]/g, (_, inner) => pushMath(inner, true));
  // 2. 行内公式：\(...\)
  working = working.replace(/\\\(([^\n]+?)\\\)/g, (_, inner) => pushMath(inner, false));
  // 3. 行内公式：$...$（严格排除货币如 $100 / $50-$60）
  working = working.replace(
    /(^|[^\\$])\$(?!\s)([^\n$]+?)(?<!\s)\$(?!\d)/g,
    (full, prefix: string, inner: string) => {
      if (/^\d[\d,.\s]*(?:元|美元|万|亿|k|K|m|M|%)?$/.test(inner.trim())) {
        return full;
      }
      return `${prefix}${pushMath(inner, false)}`;
    }
  );

  for (const item of codePlaceholders) {
    working = working.replace(item.token, () => item.raw);
  }
  return { text: working, segments };
}

function restoreMathSegments(sanitizedHtml: string, segments: MathSegment[]): string {
  if (!segments.length) return sanitizedHtml;
  let output = sanitizedHtml;
  for (const seg of segments) {
    const rendered = katex.renderToString(seg.expr, {
      displayMode: seg.display,
      throwOnError: false,
      strict: 'ignore',
      output: 'html'
    });
    const wrapped = seg.display
      ? `<div class="dsh-math-block">${rendered}</div>`
      : `<span class="dsh-math-inline">${rendered}</span>`;
    if (seg.display) {
      output = output.replace(`<p>${seg.token}</p>`, () => wrapped);
    }
    output = output.replace(seg.token, () => wrapped);
  }
  return output;
}

const html = computed(() => {
  const sessionFiles = props.files;
  const localMarkdown = new Marked({
    gfm: true,
    breaks: true,
    renderer: {
      code({ text, lang }) {
        const language = lang?.split(/\s/)[0]?.toLowerCase() || 'text';
        const safeLanguage = /^[\w+-]+$/.test(language) ? language : 'text';
        if (safeLanguage === 'mermaid') {
          return `<pre><code class="hljs language-mermaid">${escapeHtml(text)}</code></pre>`;
        }
        const result = hljs.getLanguage(safeLanguage)
          ? hljs.highlight(text, { language: safeLanguage })
          : hljs.highlightAuto(text);
        return `<pre><code class="hljs language-${safeLanguage}">${result.value}</code></pre>`;
      },
      image({ href, title, text }) {
        const matched = matchSessionFile(href, sessionFiles);
        if (matched) {
          const alt = escapeHtml(text || matched.fileName);
          const ttl = escapeHtml(title || matched.fileName);
          return `<img src="#dsh-file-${escapeHtml(String(matched.id))}" alt="${alt}" title="${ttl}" class="dsh-inline-artifact-img" />`;
        }
        const safeSrc = escapeHtml(href || '');
        const alt = escapeHtml(text || '');
        const ttl = title ? ` title="${escapeHtml(title)}"` : '';
        return `<img src="${safeSrc}" alt="${alt}"${ttl} />`;
      }
    }
  });
  const { text, segments } = extractMathSegments(props.content || '');
  const template = document.createElement('template');
  const parsed = sanitizeHtml(localMarkdown.parse(text, { async: false }));
  template.innerHTML = restoreMathSegments(parsed, segments);
  template.content.querySelectorAll('a').forEach(link => {
    link.target = '_blank';
    link.rel = 'noopener noreferrer';
  });
  template.content.querySelectorAll('pre').forEach(pre => {
    const code = pre.querySelector('code');
    if (!code) return;
    const langClass = [...code.classList].find(name => name.startsWith('language-'))?.slice(9) || 'text';
    if (langClass === 'mermaid') {
      const wrapper = document.createElement('div');
      wrapper.className = 'dsh-mermaid-block';
      const toolbar = document.createElement('div');
      toolbar.className = 'dsh-code-toolbar dsh-mermaid-toolbar';
      const left = document.createElement('span');
      left.className = 'dsh-mermaid-badge';
      left.textContent = 'mermaid 图表';
      const actions = document.createElement('div');
      actions.className = 'dsh-mermaid-actions';

      const tabChart = document.createElement('button');
      tabChart.type = 'button';
      tabChart.className = 'dsh-mermaid-tab is-active';
      tabChart.dataset.mode = 'chart';
      tabChart.textContent = '图表';

      const tabSource = document.createElement('button');
      tabSource.type = 'button';
      tabSource.className = 'dsh-mermaid-tab';
      tabSource.dataset.mode = 'source';
      tabSource.textContent = '源码';

      const dlBtn = document.createElement('button');
      dlBtn.type = 'button';
      dlBtn.className = 'dsh-mermaid-download';
      dlBtn.textContent = '下载 SVG';

      const copy = document.createElement('button');
      copy.type = 'button';
      copy.className = 'dsh-code-copy';
      copy.textContent = '复制源码';
      copy.setAttribute('aria-label', '复制代码');

      actions.append(tabChart, tabSource, dlBtn, copy);
      toolbar.append(left, actions);

      const stage = document.createElement('div');
      stage.className = 'dsh-mermaid-stage';
      stage.innerHTML = '<div class="dsh-mermaid-status">正在渲染流程图…</div>';

      pre.classList.add('dsh-mermaid-source');
      pre.setAttribute('hidden', 'true');
      pre.before(wrapper);
      wrapper.append(toolbar, stage, pre);
      return;
    }

    const wrapper = document.createElement('div');
    wrapper.className = 'dsh-code-block';
    const toolbar = document.createElement('div');
    toolbar.className = 'dsh-code-toolbar';
    const language = document.createElement('span');
    language.textContent = langClass;
    // 清洗后仅插入受控的原生复制按钮，Markdown 无法自行注入交互元素。
    const copy = document.createElement('button');
    copy.type = 'button';
    copy.className = 'dsh-code-copy';
    copy.textContent = '复制代码';
    copy.setAttribute('aria-label', '复制代码');
    toolbar.append(language, copy);
    pre.before(wrapper);
    wrapper.append(toolbar, pre);
  });
  return template.innerHTML;
});

let mermaidInitPromise: Promise<typeof import('mermaid').default> | null = null;
let mermaidTimer: ReturnType<typeof setTimeout> | undefined;
let mermaidRenderSeq = 0;

async function getMermaid() {
  if (!mermaidInitPromise) {
    mermaidInitPromise = import('mermaid').then(mod => {
      const m = mod.default;
      m.initialize({
        startOnLoad: false,
        securityLevel: 'strict',
        theme: 'neutral',
        suppressErrorRendering: true
      });
      return m;
    });
  }
  return mermaidInitPromise;
}

async function renderMermaidBlocks() {
  const host = rootRef.value;
  if (!host) return;
  const blocks = host.querySelectorAll<HTMLElement>('.dsh-mermaid-block');
  if (!blocks.length) return;
  let mermaid: Awaited<ReturnType<typeof getMermaid>>;
  try {
    mermaid = await getMermaid();
  } catch {
    return;
  }
  for (const block of blocks) {
    const codeEl = block.querySelector('pre.dsh-mermaid-source code');
    const stage = block.querySelector<HTMLElement>('.dsh-mermaid-stage');
    const pre = block.querySelector<HTMLElement>('pre.dsh-mermaid-source');
    const source = codeEl?.textContent?.trim() || '';
    if (!stage || !source) continue;
    if (stage.dataset.renderedSource === source && stage.querySelector('svg')) continue;
    const renderId = `dsh-mmd-${Date.now()}-${++mermaidRenderSeq}`;
    try {
      const { svg } = await mermaid.render(renderId, source);
      stage.innerHTML = svg;
      stage.dataset.renderedSource = source;
      stage.classList.remove('is-fallback');
    } catch {
      // 流式输出尚未闭合或语法不合法时优雅降级显示源码
      stage.innerHTML = '<div class="dsh-mermaid-status">Mermaid 语法解析中或格式待完善，以下展示源码：</div>';
      stage.classList.add('is-fallback');
      pre?.removeAttribute('hidden');
    }
  }
}

const imageUrlCache = new Map<string, string>();
let imageAbort: AbortController | undefined;

async function resolveInlineArtifactImages() {
  const host = rootRef.value;
  if (!host) return;
  const imgs = host.querySelectorAll<HTMLImageElement>('img[src^="#dsh-file-"]');
  if (!imgs.length) return;
  imageAbort?.abort();
  const controller = new AbortController();
  imageAbort = controller;
  let fetchBlob = props.fileDownloader;
  if (!fetchBlob) {
    try {
      fetchBlob = (await import('@/api/multiAgent/session')).downloadFile;
    } catch {
      return;
    }
  }
  for (const img of imgs) {
    const fileId = img.getAttribute('src')?.slice('#dsh-file-'.length);
    if (!fileId) continue;
    img.dataset.dshFileId = fileId;
    const cached = imageUrlCache.get(fileId);
    if (cached) {
      img.src = cached;
      img.classList.add('is-loaded');
      continue;
    }
    try {
      const blob = await fetchBlob(fileId, controller.signal);
      if (controller.signal.aborted) return;
      const url = URL.createObjectURL(blob);
      imageUrlCache.set(fileId, url);
      img.src = url;
      img.classList.add('is-loaded');
    } catch {
      /* 忽略已取消或鉴权失败的图片加载 */
    }
  }
}

function scheduleMermaidRender() {
  clearTimeout(mermaidTimer);
  mermaidTimer = setTimeout(() => {
    void nextTick(() => {
      void renderMermaidBlocks();
      void resolveInlineArtifactImages();
    });
  }, 160);
}

onMounted(() => {
  scheduleMermaidRender();
  void nextTick(() => resolveInlineArtifactImages());
});
watch([html, () => props.files], () => {
  scheduleMermaidRender();
  void nextTick(() => resolveInlineArtifactImages());
});
onBeforeUnmount(() => {
  clearTimeout(mermaidTimer);
  imageAbort?.abort();
  for (const url of imageUrlCache.values()) {
    URL.revokeObjectURL(url);
  }
  imageUrlCache.clear();
});

async function handleBlockClick(event: MouseEvent) {
  const target = event.target as HTMLElement;

  const artifactImg = target.closest<HTMLImageElement>('img.dsh-inline-artifact-img');
  if (artifactImg && artifactImg.dataset.dshFileId && props.files?.length) {
    const matched = props.files.find(f => String(f.id) === artifactImg.dataset.dshFileId);
    if (matched) {
      emit('preview', matched);
      return;
    }
  }

  const tab = target.closest<HTMLButtonElement>('button.dsh-mermaid-tab');
  if (tab) {
    const block = tab.closest<HTMLElement>('.dsh-mermaid-block');
    if (!block) return;
    const mode = tab.dataset.mode;
    block.querySelectorAll('button.dsh-mermaid-tab').forEach(btn => {
      btn.classList.toggle('is-active', btn === tab);
    });
    const stage = block.querySelector<HTMLElement>('.dsh-mermaid-stage');
    const pre = block.querySelector<HTMLElement>('pre.dsh-mermaid-source');
    if (mode === 'source') {
      stage?.setAttribute('hidden', 'true');
      pre?.removeAttribute('hidden');
    } else {
      stage?.removeAttribute('hidden');
      pre?.setAttribute('hidden', 'true');
    }
    return;
  }

  const dl = target.closest<HTMLButtonElement>('button.dsh-mermaid-download');
  if (dl) {
    const svgEl = dl.closest('.dsh-mermaid-block')?.querySelector('.dsh-mermaid-stage svg');
    if (!svgEl) {
      ElMessage.warning('图表尚未渲染完成');
      return;
    }
    const serialized = new XMLSerializer().serializeToString(svgEl);
    saveBlob(new Blob([serialized], { type: 'image/svg+xml;charset=utf-8' }), `diagram-${Date.now()}.svg`);
    return;
  }

  const button = target.closest<HTMLButtonElement>('button.dsh-code-copy');
  if (!button) return;
  const code = button.closest('.dsh-code-block, .dsh-mermaid-block')?.querySelector('code')?.textContent;
  try {
    await copyTextToClipboard(code || '');
    const original = button.textContent;
    button.textContent = '已复制';
    setTimeout(() => {
      button.textContent = original || '复制代码';
    }, 1500);
  } catch {
    ElMessage.error('复制失败，请检查浏览器剪贴板权限');
  }
}
</script>
<template><div ref="rootRef" class="message-markdown" v-html="html" @click="handleBlockClick" /></template>
<style scoped>
.message-markdown {
  overflow-wrap: anywhere;
  line-height: 1.75;
  font-size: 14px;
  color: var(--dsw-alias-label-primary, var(--el-text-color-primary));
}
.message-markdown :deep(p:first-child) {
  margin-top: 0;
}
.message-markdown :deep(p:last-child) {
  margin-bottom: 0;
}
.message-markdown :deep(p) {
  margin: 10px 0;
}
.message-markdown :deep(h1) {
  font-size: 21px;
}
.message-markdown :deep(h2) {
  font-size: 19px;
}
.message-markdown :deep(h3) {
  font-size: 16px;
}
.message-markdown :deep(.dsh-math-block) {
  margin: 14px 0;
  padding: 12px 16px;
  overflow-x: auto;
  text-align: center;
  border-radius: 10px;
  background: #f8fafc;
  border: 1px solid #eef2f7;
}
.message-markdown :deep(.dsh-math-inline) {
  display: inline-block;
  vertical-align: baseline;
  padding: 0 2px;
}
.message-markdown :deep(.dsh-code-block),
.message-markdown :deep(.dsh-mermaid-block) {
  margin: 12px 0;
  overflow: hidden;
  border-radius: 12px;
  background: var(--dsw-alias-markdown-code-block, #f9fafb);
  border: 0.5px solid var(--dsw-alias-border-l1, #ddd);
}
.message-markdown :deep(.dsh-code-toolbar) {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 6px 12px;
  font: 11px/20px var(--ds-font-family-code, monospace);
  color: var(--dsw-alias-label-tertiary, #81858c);
  background: var(--dsw-alias-markdown-code-block-banner, #f5f6f7);
}
.message-markdown :deep(.dsh-mermaid-actions) {
  display: flex;
  align-items: center;
  gap: 6px;
}
.message-markdown :deep(.dsh-mermaid-tab),
.message-markdown :deep(.dsh-mermaid-download),
.message-markdown :deep(.dsh-code-copy) {
  border: 0;
  padding: 2px 7px;
  background: none;
  color: inherit;
  font: inherit;
  cursor: pointer;
  border-radius: 5px;
  transition: background 0.15s ease, color 0.15s ease;
}
.message-markdown :deep(.dsh-mermaid-tab.is-active) {
  background: #ffffff;
  color: #1d4ed8;
  font-weight: 600;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08);
}
.message-markdown :deep(.dsh-mermaid-tab:hover),
.message-markdown :deep(.dsh-mermaid-download:hover),
.message-markdown :deep(.dsh-code-copy:hover) {
  color: var(--dsw-alias-link, #4176e6);
}
.message-markdown :deep(.dsh-mermaid-stage) {
  padding: 18px 16px;
  background: #ffffff;
  overflow-x: auto;
  display: flex;
  justify-content: center;
}
.message-markdown :deep(.dsh-mermaid-stage svg) {
  max-width: 100%;
  height: auto;
}
.message-markdown :deep(.dsh-mermaid-status) {
  font-size: 12px;
  color: #64748b;
}
.message-markdown :deep(pre) {
  overflow-x: auto;
  margin: 0;
  padding: 12px 16px;
  font-size: 12px;
  line-height: 1.65;
}
.message-markdown :deep(code) {
  font-family: var(--ds-font-family-code, ui-monospace, monospace);
}
.message-markdown :deep(.hljs) {
  background: transparent;
  padding: 0;
  color: var(--dsw-alias-label-primary, #333);
}
.message-markdown :deep(.hljs-keyword),
.message-markdown :deep(.hljs-literal) {
  color: var(--dsw-alias-link, #4176e6);
}
.message-markdown :deep(.hljs-string) {
  color: var(--dsw-alias-state-success-primary, #22a567);
}
.message-markdown :deep(.hljs-comment) {
  color: var(--dsw-alias-label-tertiary, #81858c);
}
.message-markdown :deep(img) {
  max-width: 100%;
  border-radius: 8px;
}
.message-markdown :deep(img.dsh-inline-artifact-img) {
  display: block;
  margin: 12px 0;
  max-height: 520px;
  border: 1px solid var(--dsw-alias-border-l2, #e5e7eb);
  border-radius: 10px;
  background: #ffffff;
  box-shadow: 0 2px 10px rgba(15, 23, 42, 0.05);
  cursor: zoom-in;
}
.message-markdown :deep(table) {
  border-collapse: collapse;
  display: block;
  overflow-x: auto;
  margin: 12px 0;
  font-size: 13px;
}
.message-markdown :deep(th),
.message-markdown :deep(td) {
  border: 0.5px solid var(--dsw-alias-border-l3, #ddd);
  padding: 8px 12px;
}
.message-markdown :deep(th) {
  background: var(--dsw-alias-card-fill, #f9fafb);
}
.message-markdown :deep(blockquote) {
  border-left: 2px solid var(--dsw-alias-border-l3, #ddd);
  margin-left: 0;
  padding-left: 14px;
  color: var(--dsw-alias-label-secondary, #81858c);
}
.message-markdown :deep(a) {
  color: var(--dsw-alias-link, #4176e6);
  text-decoration: underline;
  text-underline-offset: 3px;
}
</style>
