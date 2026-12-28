// @vitest-environment happy-dom
import { describe, expect, it } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import JSZip from 'jszip';
import * as XLSX from 'xlsx';
import MessageContent from '@/views/multiAgent/components/MessageContent.vue';
import { buildSessionReportHtml } from '@/views/multiAgent/workspace/exportDoc';
import {
  buildExcelRenderedRows,
  detectExcelHasCharts,
  excelColLetter,
  parseExcelBuffer,
  parsePptxBuffer,
  previewKind
} from '@/views/multiAgent/workspace/filePreview';

describe('Phase 2 enhancements: Office preview, Mermaid/KaTeX & Report Export', () => {
  it('recognizes Office preview kinds for xlsx, xls, docx and pptx', () => {
    expect(previewKind({ id: 1, sessionId: 1, fileName: 'budget.xlsx', direction: 'OUTPUT' })).toBe('excel');
    expect(previewKind({ id: 2, sessionId: 1, fileName: 'legacy.xls', direction: 'OUTPUT' })).toBe('excel');
    expect(previewKind({ id: 3, sessionId: 1, fileName: 'proposal.docx', direction: 'OUTPUT' })).toBe('docx');
    expect(previewKind({ id: 31, sessionId: 1, fileName: 'legacy.doc', direction: 'OUTPUT' })).toBe('docx');
    expect(previewKind({ id: 4, sessionId: 1, fileName: 'deck.pptx', direction: 'OUTPUT' })).toBe('pptx');
    expect(previewKind({ id: 41, sessionId: 1, fileName: 'legacy.ppt', direction: 'OUTPUT' })).toBe('pptx');
  });

  it('parses multi-sheet Excel workbooks, merged cells, and detects charts', async () => {
    const wb = XLSX.utils.book_new();
    const sheet1 = XLSX.utils.aoa_to_sheet([
      ['2026 汇总', ''],
      ['部门', '预算'],
      ['研发中心', 1200]
    ]);
    sheet1['!merges'] = [{ s: { r: 0, c: 0 }, e: { r: 0, c: 1 } }];
    XLSX.utils.book_append_sheet(wb, sheet1, 'Q4汇总');
    const array = XLSX.write(wb, { type: 'array', bookType: 'xlsx' }) as ArrayBuffer;
    const sheets = await parseExcelBuffer(array);
    expect(sheets).toHaveLength(1);
    expect(sheets[0].name).toBe('Q4汇总');
    expect(sheets[0].merges).toEqual([{ startRow: 0, startCol: 0, endRow: 0, endCol: 1 }]);
    const rendered = buildExcelRenderedRows(sheets[0]);
    expect(rendered[0]).toHaveLength(1);
    expect(rendered[0][0].colspan).toBe(2);
    expect(excelColLetter(0)).toBe('A');
    expect(excelColLetter(26)).toBe('AA');
    expect(await detectExcelHasCharts(array)).toBe(false);

    const chartZip = new JSZip();
    chartZip.file('xl/charts/chart1.xml', '<c:chartSpace/>');
    const chartBuf = await chartZip.generateAsync({ type: 'arraybuffer' });
    expect(await detectExcelHasCharts(chartBuf)).toBe(true);
  });

  it('parses PPTX slide XML and speaker notes via parsePptxBuffer', async () => {
    const zip = new JSZip();
    zip.file(
      'ppt/slides/slide1.xml',
      '<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>季度复盘</a:t></a:r></a:p><a:p><a:r><a:t>核心指标达成 115%</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>'
    );
    zip.file(
      'ppt/notesSlides/notesSlide1.xml',
      '<p:notes xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><a:p><a:r><a:t>重点强调增长来源</a:t></a:r></a:p></p:notes>'
    );
    const buf = await zip.generateAsync({ type: 'arraybuffer' });
    const slides = await parsePptxBuffer(buf);
    expect(slides).toHaveLength(1);
    expect(slides[0].title).toBe('季度复盘');
    expect(slides[0].paragraphs).toContain('核心指标达成 115%');
    expect(slides[0].notes).toBe('重点强调增长来源');
  });

  it('renders KaTeX formulas while leaving currency prices intact, and scaffolds Mermaid blocks', async () => {
    const content = [
      '成本为 $100 到 $200 美元。',
      '质能方程 $E = mc^2$ 与块级公式：',
      '$$\\sum_{i=1}^{n} x_i = S$$',
      '```mermaid',
      'flowchart LR',
      '  A[输入] --> B[输出]',
      '```'
    ].join('\n\n');
    const host = document.createElement('div');
    document.body.appendChild(host);
    const app = createApp({ render: () => h(MessageContent, { content }) });
    app.mount(host);
    await nextTick();
    try {
      const html = host.innerHTML;
      expect(html).toContain('katex');
      expect(html).toContain('dsh-math-block');
      expect(html).toContain('dsh-math-inline');
      expect(html).toContain('dsh-mermaid-block');
      expect(html).toContain('下载 SVG');
      expect(host.textContent).toContain('$100');
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('builds sanitized Word/PDF report HTML from session messages', () => {
    const html = buildSessionReportHtml({
      title: '经营分析 <script>alert(1)</script>',
      agentName: '企业智能主脑',
      ownerName: '张三',
      messages: [
        { role: 'USER', content: '帮我分析 Q4 数据', createTime: '2026-12-22 10:00:00' },
        { role: 'ASSISTANT', content: '## 结论\n\n- 增长 **18%**', createTime: '2026-12-22 10:01:00' }
      ]
    });
    expect(html).not.toContain('<script>alert(1)</script>');
    expect(html).toContain('&lt;script&gt;alert(1)&lt;/script&gt;');
    expect(html).toContain('企业智能主脑');
    expect(html).toContain('<strong>18%</strong>');
  });

  it('resolves sandbox relative/workspace image links in Markdown via fileDownloader', async () => {
    const fakeBlob = new Blob([new Uint8Array([137, 80, 78, 71])], { type: 'image/png' });
    let downloadedId = '';
    const host = document.createElement('div');
    document.body.appendChild(host);
    const app = createApp({
      render: () =>
        h(MessageContent, {
          content: '流程图如下：\n\n![示例流程图](outputs/示例流程图.png)',
          files: [
            {
              id: '9001',
              sessionId: '1',
              fileName: '示例流程图.png',
              sandboxPath: '/workspace/outputs/示例流程图.png',
              direction: 'OUTPUT'
            }
          ],
          fileDownloader: async id => {
            downloadedId = String(id);
            return fakeBlob;
          }
        })
    });
    app.mount(host);
    await new Promise(resolve => setTimeout(resolve, 30));
    try {
      const img = host.querySelector('img.dsh-inline-artifact-img') as HTMLImageElement | null;
      expect(img).not.toBeNull();
      expect(downloadedId).toBe('9001');
      expect(img?.getAttribute('src')).toMatch(/^blob:/);
    } finally {
      app.unmount();
      host.remove();
    }
  });
});
