// @vitest-environment happy-dom
import { describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { SessionCapabilities } from '@/api/multiAgent/types';

vi.mock('@/api/multiAgent/session', () => ({ downloadFile: vi.fn() }));

import ConversationMessage from '@/views/multiAgent/workspace/components/ConversationMessage.vue';
import InputBar from '@/views/multiAgent/workspace/components/InputBar.vue';
import {
  parseUserMessageContent,
  removeMentionToken,
  splitComposerLeadingInvocations
} from '@/views/multiAgent/workspace/userMentions';

const capabilities: SessionCapabilities = {
  skills: [
    { id: '1', skillKey: 'cn-web-search', skillName: '中文网页搜索', description: '检索最新资讯' },
    { id: '2', skillKey: 'data-analysis-python', skillName: 'Python 数据分析' }
  ],
  subagents: [{ id: '10', agentCode: 'ppt-agent', agentName: '文档分析专家', description: '处理 PDF 与 PPT' }]
};

describe('Antigravity 风格极简内联技能与子 Agent 调用（严格白名单防误判）', () => {
  it('将合法的 /技能 与 @子Agent 内联拆分为令牌段，保持单气泡自然流式展示', () => {
    const parsed = parseUserMessageContent('/cn-web-search @ppt-agent 看看今日新闻', { capabilities });
    expect(parsed.hasMentions).toBe(true);
    expect(parsed.segments).toEqual([
      {
        type: 'mention',
        mention: expect.objectContaining({ kind: 'skill', label: '中文网页搜索', code: '/cn-web-search' })
      },
      { type: 'text', text: ' ' },
      {
        type: 'mention',
        mention: expect.objectContaining({ kind: 'agent', label: '文档分析专家', code: '@ppt-agent' })
      },
      { type: 'text', text: ' 看看今日新闻' }
    ]);
  });

  it('绝不误伤 URL、文件路径、邮箱、未知 /xxx 或未知 @人名', () => {
    const raw =
      '请参考 https://example.com/cn-web-search 和 /workspace/outputs/cn-web-search.csv，联系 user@ppt-agent.com 或 @张三，单价 100/天，不要管 /not-a-skill';
    const parsed = parseUserMessageContent(raw, { capabilities });
    expect(parsed.hasMentions).toBe(false);
    expect(parsed.segments).toEqual([{ type: 'text', text: raw }]);
  });

  it('行内中文标点紧跟与历史轨迹兜底均可精准识别', () => {
    const parsed = parseUserMessageContent('请先用 /legacy-skill，再让 @ppt-agent 分析 @"季度 报表.pdf"！', {
      capabilities,
      files: [{ id: 'f1', fileName: '季度 报表.pdf', direction: 'INPUT', fileSize: 1024 }],
      traces: [{ key: 's1', kind: 'SKILL', title: 'legacy-skill', meta: { skillKey: 'legacy-skill' } }]
    });
    const mentions = parsed.segments
      .filter((seg): seg is { type: 'mention'; mention: any } => seg.type === 'mention')
      .map(seg => [seg.mention.kind, seg.mention.label]);
    expect(mentions).toEqual([
      ['skill', 'legacy-skill'],
      ['agent', '文档分析专家'],
      ['file', '季度 报表.pdf']
    ]);
  });

  it('输入框仅对已空格确认的合法开头令牌转内联芯片，未确认时不打断输入', () => {
    expect(splitComposerLeadingInvocations('/cn-web-search', { capabilities }).leading).toEqual([]);
    const confirmed = splitComposerLeadingInvocations('/cn-web-search 看看今日新闻', { capabilities });
    expect(confirmed.leading.map(i => i.label)).toEqual(['中文网页搜索']);
    expect(confirmed.prefix).toBe('/cn-web-search ');
    expect(confirmed.body).toBe('看看今日新闻');
    expect(removeMentionToken('/cn-web-search 看看今日新闻', confirmed.leading[0])).toBe('看看今日新闻');
  });

  it('InputBar 内联显示无框图标+名称且 textarea 不重复显示原始 /skill，Backspace 可直接退格删除', async () => {
    const host = document.createElement('div');
    let value = '/cn-web-search ';
    const updates: string[] = [];
    const app = createApp({
      render: () =>
        h(InputBar, {
          modelValue: value,
          agents: [],
          attachments: [],
          disabled: false,
          running: false,
          stopping: false,
          uploading: 0,
          capabilities,
          'onUpdate:modelValue': (next: string) => {
            value = next;
            updates.push(next);
          }
        })
    });
    app.mount(host);
    try {
      const token = host.querySelector('.dsh-composer-editor .dsh-inline-token');
      const textarea = host.querySelector('textarea') as HTMLTextAreaElement;
      expect(token?.textContent?.trim()).toBe('中文网页搜索');
      expect(textarea.value).toBe('');
      textarea.setSelectionRange(0, 0);
      textarea.dispatchEvent(new KeyboardEvent('keydown', { key: 'Backspace', bubbles: true }));
      await nextTick();
      expect(updates.at(-1)).toBe('');
    } finally {
      app.unmount();
    }
  });

  it('ConversationMessage 在用户气泡内联渲染极简令牌，不再浮在气泡外', () => {
    const host = document.createElement('div');
    const app = createApp({
      render: () =>
        h(ConversationMessage, {
          message: { id: 'm1', sessionId: 's1', role: 'USER', content: '/cn-web-search 看看今日新闻', traces: [] },
          artifacts: [],
          disabled: false,
          capabilities
        })
    });
    app.mount(host);
    try {
      expect(host.querySelector('.dsh-user-invocations')).toBeNull();
      const token = host.querySelector('.dsh-user-bubble .dsh-bubble-token.is-skill');
      expect(token?.textContent?.trim()).toBe('中文网页搜索');
      expect(host.querySelector('.dsh-user-bubble')?.textContent?.trim()).toBe('中文网页搜索 看看今日新闻');
    } finally {
      app.unmount();
    }
  });
});
