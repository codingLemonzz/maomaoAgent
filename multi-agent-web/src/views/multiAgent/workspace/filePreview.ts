import type { SessionFile } from '@/api/multiAgent/types';
import { sanitizeHtml } from '@/utils/sanitize';

export type PreviewKind =
  | 'image'
  | 'pdf'
  | 'html'
  | 'markdown'
  | 'json'
  | 'csv'
  | 'excel'
  | 'docx'
  | 'pptx'
  | 'code'
  | 'text'
  | 'unsupported';

export interface ExcelMergeRange {
  startRow: number;
  startCol: number;
  endRow: number;
  endCol: number;
}

export interface ExcelRenderedCell {
  value: string;
  colIndex: number;
  rowspan: number;
  colspan: number;
}

export interface ExcelSheetData {
  name: string;
  rows: string[][];
  totalRows: number;
  truncated: boolean;
  colCount?: number;
  merges?: ExcelMergeRange[];
}

export interface PptxSlideData {
  index: number;
  title: string;
  paragraphs: string[];
  notes: string;
}

export function previewKind(file: SessionFile): PreviewKind {
  const ext = file.fileName.split('.').pop()?.toLowerCase() || '';
  if (['png', 'jpg', 'jpeg', 'gif', 'webp', 'avif'].includes(ext)) return 'image';
  if (ext === 'pdf') return 'pdf';
  if (['html', 'htm'].includes(ext)) return 'html';
  if (['md', 'markdown'].includes(ext)) return 'markdown';
  if (ext === 'json') return 'json';
  if (['csv', 'tsv'].includes(ext)) return 'csv';
  if (['xlsx', 'xls'].includes(ext)) return 'excel';
  if (['docx', 'doc'].includes(ext)) return 'docx';
  if (['pptx', 'ppt'].includes(ext)) return 'pptx';
  if (
    [
      'py',
      'js',
      'ts',
      'tsx',
      'jsx',
      'java',
      'sh',
      'bash',
      'sql',
      'xml',
      'html',
      'css',
      'scss',
      'yaml',
      'yml',
      'vue',
      'go',
      'rs',
      'c',
      'cpp',
      'h',
      'rb',
      'toml'
    ].includes(ext)
  )
    return 'code';
  return file.contentType?.startsWith('text/') || ['txt', 'log', 'ini', 'conf'].includes(ext) ? 'text' : 'unsupported';
}

export function excelColLetter(index: number): string {
  let n = index;
  let result = '';
  while (n >= 0) {
    result = String.fromCharCode((n % 26) + 65) + result;
    n = Math.floor(n / 26) - 1;
  }
  return result;
}

export function buildExcelRenderedRows(sheet: ExcelSheetData): ExcelRenderedCell[][] {
  const rowCount = sheet.rows.length;
  const colCount = sheet.colCount ?? sheet.rows.reduce((max, row) => Math.max(max, row.length), 0);
  const merges = sheet.merges || [];
  const skip = new Set<string>();
  const spanMap = new Map<string, { rowspan: number; colspan: number }>();

  for (const m of merges) {
    if (m.startRow >= rowCount || m.startCol >= colCount) continue;
    const endRow = Math.min(m.endRow, rowCount - 1);
    const endCol = Math.min(m.endCol, colCount - 1);
    const rowspan = endRow - m.startRow + 1;
    const colspan = endCol - m.startCol + 1;
    if (rowspan <= 1 && colspan <= 1) continue;
    spanMap.set(`${m.startRow}:${m.startCol}`, { rowspan, colspan });
    for (let r = m.startRow; r <= endRow; r++) {
      for (let c = m.startCol; c <= endCol; c++) {
        if (r === m.startRow && c === m.startCol) continue;
        skip.add(`${r}:${c}`);
      }
    }
  }

  return sheet.rows.map((row, rIdx) => {
    const cells: ExcelRenderedCell[] = [];
    for (let cIdx = 0; cIdx < colCount; cIdx++) {
      const key = `${rIdx}:${cIdx}`;
      if (skip.has(key)) continue;
      const span = spanMap.get(key);
      cells.push({
        value: row[cIdx] ?? '',
        colIndex: cIdx,
        rowspan: span?.rowspan ?? 1,
        colspan: span?.colspan ?? 1
      });
    }
    return cells;
  });
}

/** CSV 引号可跨行，双引号转义；预览保留最多 1000 行，下载始终保留原件。 */
export function parseCsv(text: string, delimiter = ',', limit = 1000): string[][] {
  const rows: string[][] = [];
  let row: string[] = [],
    cell = '',
    quoted = false;
  for (let index = 0; index < text.length; index++) {
    const char = text[index];
    if (char === '"') {
      if (quoted && text[index + 1] === '"') {
        cell += '"';
        index++;
      } else quoted = !quoted;
    } else if (char === delimiter && !quoted) {
      row.push(cell);
      cell = '';
    } else if ((char === '\n' || char === '\r') && !quoted) {
      row.push(cell);
      rows.push(row);
      row = [];
      cell = '';
      if (char === '\r' && text[index + 1] === '\n') index++;
      if (rows.length >= limit) return rows;
    } else cell += char;
  }
  if (cell || row.length) {
    row.push(cell);
    rows.push(row);
  }
  return rows;
}

/** 延迟加载 SheetJS 解析 Excel（.xlsx / .xls）多工作表及合并单元格，单表最多预览 500 行。 */
export async function parseExcelBuffer(buffer: ArrayBuffer, maxRows = 500): Promise<ExcelSheetData[]> {
  const XLSX = await import('xlsx');
  const workbook = XLSX.read(new Uint8Array(buffer), { type: 'array' });
  return workbook.SheetNames.map(name => {
    const sheet = workbook.Sheets[name];
    const rawRows = XLSX.utils.sheet_to_json<unknown[]>(sheet, { header: 1, defval: '' });
    const totalRows = rawRows.length;
    const truncated = totalRows > maxRows;
    const sliced = rawRows.slice(0, maxRows);
    const maxCols = sliced.reduce((max, row) => Math.max(max, Array.isArray(row) ? row.length : 0), 0);
    const rows = sliced.map(row => {
      const cells = Array.isArray(row) ? row : [];
      const normalized: string[] = [];
      for (let i = 0; i < maxCols; i++) {
        const value = cells[i];
        normalized.push(value == null ? '' : String(value));
      }
      return normalized;
    });
    const rawMerges = Array.isArray(sheet['!merges']) ? sheet['!merges'] : [];
    const merges: ExcelMergeRange[] = rawMerges
      .filter(m => m && m.s && m.e && m.s.r < rows.length)
      .map(m => ({
        startRow: m.s.r,
        startCol: m.s.c,
        endRow: Math.min(m.e.r, rows.length - 1),
        endCol: Math.min(m.e.c, Math.max(0, maxCols - 1))
      }));
    return { name, rows, totalRows, truncated, colCount: maxCols, merges };
  });
}

/** 检测 .xlsx 工作簿是否包含原生图表（xl/charts/），用于在表格视图中给出精准提示。 */
export async function detectExcelHasCharts(buffer: ArrayBuffer): Promise<boolean> {
  try {
    const { default: JSZip } = await import('jszip');
    const zip = await JSZip.loadAsync(buffer);
    return Object.keys(zip.files).some(name => /^xl\/charts\/chart\d+\.xml$/i.test(name));
  } catch {
    return false;
  }
}

/** 延迟加载 mammoth 将 Word (.docx) 转为安全清洗后的富文本 HTML。 */
export async function parseDocxBuffer(buffer: ArrayBuffer): Promise<string> {
  const mammoth = await import('mammoth');
  const result = await mammoth.convertToHtml({ arrayBuffer: buffer });
  return sanitizeHtml(result.value || '');
}

/** 延迟加载 JSZip 解析 PPTX 幻灯片结构与演讲者备注（降级大纲视图使用）。 */
export async function parsePptxBuffer(buffer: ArrayBuffer): Promise<PptxSlideData[]> {
  const { default: JSZip } = await import('jszip');
  const zip = await JSZip.loadAsync(buffer);
  const slideEntries = Object.keys(zip.files)
    .filter(name => /^ppt\/slides\/slide\d+\.xml$/i.test(name))
    .map(name => ({
      name,
      num: Number(name.match(/slide(\d+)\.xml$/i)?.[1] || 0)
    }))
    .toSorted((a, b) => a.num - b.num);

  const parser = new DOMParser();
  const extractParagraphs = (xmlText: string): string[] => {
    const doc = parser.parseFromString(xmlText, 'application/xml');
    const paragraphs: string[] = [];
    const pNodes = Array.from(doc.getElementsByTagName('*')).filter(el => el.localName === 'p');
    for (const p of pNodes) {
      const texts = Array.from(p.getElementsByTagName('*'))
        .filter(el => el.localName === 't')
        .map(el => el.textContent || '')
        .join('')
        .trim();
      if (texts) paragraphs.push(texts);
    }
    return paragraphs;
  };

  const slides: PptxSlideData[] = [];
  for (const entry of slideEntries) {
    const xml = await zip.files[entry.name].async('text');
    const lines = extractParagraphs(xml);
    const title = lines[0] || `第 ${entry.num} 页`;
    const paragraphs = lines.length > 1 ? lines.slice(1) : lines;
    let notes = '';
    const notesPath = `ppt/notesSlides/notesSlide${entry.num}.xml`;
    if (zip.files[notesPath]) {
      const notesXml = await zip.files[notesPath].async('text');
      notes = extractParagraphs(notesXml)
        .filter(line => !/^\d+$/.test(line))
        .join('\n');
    }
    slides.push({ index: entry.num, title, paragraphs, notes });
  }
  return slides;
}

export interface SandboxFileNode {
  name: string;
  path: string;
  file?: SessionFile;
  children: SandboxFileNode[];
}

export interface TurnFileGroup {
  key: string;
  /** 1-based 对话轮次；0 表示未归属到具体对话轮次的文件。 */
  turnIndex: number;
  userMessageId?: string;
  prompt: string;
  timeLabel?: string;
  uploads: SessionFile[];
  outputs: SessionFile[];
}

export interface FileGroupMessageLike {
  id: string | number;
  role: string;
  content?: string;
  createTime?: string;
  attachments?: SessionFile[];
}

export function groupSessionFilesByTurn(
  files: SessionFile[],
  messages: FileGroupMessageLike[] = []
): TurnFileGroup[] {
  if (!files.length) return [];

  interface InternalTurn {
    key: string;
    turnIndex: number;
    userMessageId: string;
    assistantIds: Set<string>;
    uploadIds: Set<string>;
    prompt: string;
    timeLabel?: string;
    uploads: SessionFile[];
    outputs: SessionFile[];
  }

  const turns: InternalTurn[] = [];
  let current: InternalTurn | undefined;

  for (const msg of messages) {
    const role = (msg.role || '').toUpperCase();
    const idStr = String(msg.id);
    if (role === 'USER') {
      const cleaned = (msg.content || '').replace(/\s+/g, ' ').trim();
      current = {
        key: `turn:${idStr}`,
        turnIndex: turns.length + 1,
        userMessageId: idStr,
        assistantIds: new Set<string>(),
        uploadIds: new Set((msg.attachments || []).map(f => String(f.id))),
        prompt: cleaned || `第 ${turns.length + 1} 轮对话`,
        timeLabel: msg.createTime ? msg.createTime.slice(11, 16) : undefined,
        uploads: [],
        outputs: []
      };
      turns.push(current);
    } else if (role === 'ASSISTANT' && current) {
      current.assistantIds.add(idStr);
    }
  }

  const ungrouped: TurnFileGroup = {
    key: 'turn:ungrouped',
    turnIndex: 0,
    prompt: '其他会话文件',
    uploads: [],
    outputs: []
  };

  for (const file of files) {
    const fileId = String(file.id);
    const msgId = file.messageId != null ? String(file.messageId) : undefined;
    let matched: InternalTurn | undefined;

    if (file.direction === 'INPUT') {
      matched =
        (msgId ? turns.find(t => t.userMessageId === msgId || t.assistantIds.has(msgId)) : undefined) ||
        turns.find(t => t.uploadIds.has(fileId));
    } else {
      matched =
        (msgId ? turns.find(t => t.assistantIds.has(msgId) || t.userMessageId === msgId) : undefined) ||
        turns[turns.length - 1];
    }

    const bucket = matched || ungrouped;
    if (file.direction === 'INPUT') {
      bucket.uploads.push(file);
    } else {
      bucket.outputs.push(file);
    }
  }

  const result: TurnFileGroup[] = turns
    .filter(t => t.uploads.length > 0 || t.outputs.length > 0)
    .map(t => ({
      key: t.key,
      turnIndex: t.turnIndex,
      userMessageId: t.userMessageId,
      prompt: t.prompt,
      timeLabel: t.timeLabel,
      uploads: t.uploads,
      outputs: t.outputs
    }))
    .reverse();

  if (ungrouped.uploads.length > 0 || ungrouped.outputs.length > 0) {
    result.push(ungrouped);
  }
  return result;
}

export function sandboxFileTree(files: SessionFile[]): SandboxFileNode[] {
  const roots: SandboxFileNode[] = ['uploads', 'outputs'].map(name => ({ name: `${name}/`, path: name, children: [] }));
  for (const file of files) {
    const root = roots[file.direction === 'INPUT' ? 0 : 1];
    const parts = (file.sandboxPath || '').split('/').filter(Boolean);
    const position = parts.indexOf(root.path);
    const folders = position >= 0 ? parts.slice(position + 1, -1).filter(name => name !== '.' && name !== '..') : [];
    let parent = root;
    for (const folder of folders) {
      let child = parent.children.find(item => !item.file && item.name === `${folder}/`);
      if (!child) {
        child = { name: `${folder}/`, path: `${parent.path}/${folder}`, children: [] };
        parent.children.push(child);
      }
      parent = child;
    }
    parent.children.push({ name: file.fileName, path: `${parent.path}/${file.id}`, file, children: [] });
  }
  return roots;
}
