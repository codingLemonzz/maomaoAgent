import { Marked } from 'marked';
import { sanitizeHtml } from '@/utils/sanitize';
import { saveBlob } from '@/utils/save';

export interface ExportableMessage {
  role: string;
  content?: string;
  createTime?: string;
}

export interface ExportSessionOptions {
  title: string;
  brandName?: string;
  agentName?: string;
  ownerName?: string;
  messages: ExportableMessage[];
}

const exportMarkdown = new Marked({ gfm: true, breaks: true });

function escapeHtml(text: string): string {
  return text
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

function safeFileName(raw: string): string {
  return (raw || 'MaoMaoAgent智能工作台报告').replace(/[\\/:*?"<>|]/g, '_').slice(0, 80);
}

/** 构建兼顾 Word (.doc) 与打印 PDF 的干净排版 HTML 文档。 */
export function buildSessionReportHtml(options: ExportSessionOptions): string {
  const brandName = escapeHtml(options.brandName || 'MaoMaoAgent 智能工作台');
  const title = escapeHtml(options.title || 'AI 工作台会话报告');
  const exportedAt = new Date().toLocaleString('zh-CN', { hour12: false });
  const metaParts = [
    options.agentName ? `主脑：${escapeHtml(options.agentName)}` : '',
    options.ownerName ? `作者：${escapeHtml(options.ownerName)}` : '',
    `导出时间：${escapeHtml(exportedAt)}`
  ].filter(Boolean);

  const bodyBlocks = options.messages
    .map(msg => {
      const isUser = msg.role.toUpperCase() === 'USER';
      const roleLabel = isUser ? '提问' : 'AI 回答';
      const timeLabel = msg.createTime ? `<span class="msg-time">${escapeHtml(msg.createTime)}</span>` : '';
      const rendered = isUser
        ? `<p class="user-text">${escapeHtml(msg.content || '').replace(/\n/g, '<br/>')}</p>`
        : sanitizeHtml(exportMarkdown.parse(msg.content || '', { async: false }));
      return `
        <section class="turn ${isUser ? 'turn-user' : 'turn-assistant'}">
          <div class="turn-head">
            <span class="role-badge ${isUser ? 'is-user' : 'is-ai'}">${roleLabel}</span>
            ${timeLabel}
          </div>
          <div class="turn-body">${rendered}</div>
        </section>`;
    })
    .join('\n');

  return `<!DOCTYPE html>
<html lang="zh-CN" xmlns:o="urn:schemas-microsoft-com:office:office" xmlns:w="urn:schemas-microsoft-com:office:word">
<head>
  <meta charset="utf-8" />
  <title>${title}</title>
  <style>
    @page { size: A4; margin: 18mm 16mm; }
    * { box-sizing: border-box; }
    body {
      margin: 0;
      padding: 28px 32px;
      font-family: "PingFang SC", "Microsoft YaHei", "Noto Sans CJK SC", -apple-system, sans-serif;
      font-size: 14px;
      line-height: 1.75;
      color: #1e293b;
      background: #ffffff;
    }
    .doc-header {
      padding-bottom: 14px;
      margin-bottom: 22px;
      border-bottom: 2px solid #0f172a;
    }
    .doc-brand {
      font-size: 11px;
      font-weight: 700;
      letter-spacing: 0.08em;
      color: #dc2626;
      margin-bottom: 6px;
    }
    .doc-title {
      margin: 0 0 8px;
      font-size: 22px;
      font-weight: 700;
      color: #0f172a;
      line-height: 1.35;
    }
    .doc-meta {
      font-size: 12px;
      color: #64748b;
    }
    .turn {
      margin-bottom: 18px;
      page-break-inside: avoid;
    }
    .turn-user {
      padding: 12px 16px;
      border-radius: 8px;
      background: #f8fafc;
      border: 1px solid #e2e8f0;
    }
    .turn-assistant {
      padding: 4px 2px 14px;
      border-bottom: 1px solid #eef2f7;
    }
    .turn-head {
      display: flex;
      align-items: center;
      gap: 10px;
      margin-bottom: 8px;
    }
    .role-badge {
      display: inline-block;
      padding: 2px 8px;
      border-radius: 4px;
      font-size: 11px;
      font-weight: 600;
    }
    .role-badge.is-user { background: #e0e7ff; color: #3730a3; }
    .role-badge.is-ai { background: #ecfdf5; color: #047857; }
    .msg-time { font-size: 11px; color: #94a3b8; }
    .user-text { margin: 0; font-weight: 500; color: #0f172a; }
    .turn-body h1 { font-size: 18px; margin: 14px 0 8px; color: #0f172a; }
    .turn-body h2 { font-size: 16px; margin: 12px 0 6px; color: #0f172a; }
    .turn-body h3 { font-size: 14.5px; margin: 10px 0 6px; color: #1e293b; }
    .turn-body p { margin: 8px 0; }
    .turn-body table { width: 100%; border-collapse: collapse; margin: 12px 0; font-size: 12.5px; }
    .turn-body th, .turn-body td { border: 1px solid #cbd5e1; padding: 6px 10px; text-align: left; }
    .turn-body th { background: #f1f5f9; font-weight: 600; }
    .turn-body pre {
      background: #f8fafc;
      border: 1px solid #e2e8f0;
      border-radius: 6px;
      padding: 10px 12px;
      font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
      font-size: 12px;
      white-space: pre-wrap;
      word-break: break-word;
    }
    .turn-body blockquote {
      margin: 10px 0;
      padding: 6px 12px;
      border-left: 3px solid #94a3b8;
      background: #f8fafc;
      color: #475569;
    }
    @media print {
      body { padding: 0; }
      .turn { page-break-inside: auto; }
    }
  </style>
</head>
<body>
  <header class="doc-header">
    <div class="doc-brand">${brandName} · 导出报告</div>
    <h1 class="doc-title">${title}</h1>
    <div class="doc-meta">${metaParts.join(' &nbsp;|&nbsp; ')}</div>
  </header>
  <main>${bodyBlocks}</main>
</body>
</html>`;
}

/** 一键导出为 Microsoft Word / WPS 可直接打开编辑的 .doc 报告。 */
export function exportSessionToWord(options: ExportSessionOptions): void {
  const html = buildSessionReportHtml(options);
  const blob = new Blob(['\uFEFF', html], { type: 'application/msword;charset=utf-8' });
  saveBlob(blob, `${safeFileName(options.title)}.doc`);
}

/** 打开排版洁净的打印预览窗口以保存为 PDF（同时支持保留渲染后的表格与结构）。 */
export function exportSessionToPdf(options: ExportSessionOptions): boolean {
  const html = buildSessionReportHtml(options);
  const win = window.open('', '_blank', 'width=960,height=800');
  if (!win) return false;
  win.document.open();
  win.document.write(html);
  win.document.close();
  win.focus();
  setTimeout(() => {
    win.print();
  }, 260);
  return true;
}
