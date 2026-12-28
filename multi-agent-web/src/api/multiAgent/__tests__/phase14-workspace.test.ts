// @vitest-environment happy-dom
import { afterEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, type App, type Component } from 'vue';

vi.mock('@/api/multiAgent/session', () => ({
  downloadFile: vi.fn()
}));

import { previewKind } from '@/views/multiAgent/workspace/filePreview';
import { applyExecutionEvent } from '@/views/multiAgent/workspace/trajectory';
import ComposerStatsDock from '@/views/multiAgent/workspace/components/ComposerStatsDock.vue';
import ConversationMessage from '@/views/multiAgent/workspace/components/ConversationMessage.vue';
import InputBar from '@/views/multiAgent/workspace/components/InputBar.vue';
import QuestionCard from '@/views/multiAgent/workspace/components/QuestionCard.vue';
import QueueDock from '@/views/multiAgent/workspace/components/QueueDock.vue';
import TodoPanel from '@/views/multiAgent/workspace/components/TodoPanel.vue';
import type { WorkspaceMessage } from '@/views/multiAgent/workspace/types';

const mounted: Array<{ app: App; root: HTMLElement }> = [];

function mountComponent(component: Component, props: Record<string, unknown>) {
  const root = document.createElement('div');
  root.className = 'dsh-workspace-root';
  document.body.appendChild(root);
  const app = createApp({ render: () => h(component, props) });
  app.mount(root);
  mounted.push({ app, root });
  return { app, root };
}

afterEach(() => {
  while (mounted.length) {
    const item = mounted.pop()!;
    item.app.unmount();
    item.root.remove();
  }
});

describe('Phase 14 workspace components & projections', () => {
  it('renders TodoPanel summary counts and collapses/expands', async () => {
    const { root } = mountComponent(TodoPanel, {
      todos: [
        { content: '拉取数据', status: 'completed' },
        { content: '清洗字段', status: 'in_progress' },
        { content: '输出报告', status: 'pending' }
      ]
    });
    expect(root.textContent).toContain('1/3 已完成');
    expect(root.textContent).toContain('1 进行中');
    expect(root.textContent).toContain('1 待办');
    expect(root.querySelectorAll('.dsh-todo-item')).toHaveLength(3);
    root.querySelector<HTMLButtonElement>('.dsh-todo-header')!.click();
    await nextTick();
    expect(root.querySelectorAll('.dsh-todo-item')).toHaveLength(0);
  });

  it('handles QuestionCard selection, custom input, validation, and skip', async () => {
    const onSubmit = vi.fn();
    const { root } = mountComponent(QuestionCard, {
      question: {
        questionId: 'q-100',
        questions: [
          {
            id: 'lang',
            header: '语言选择',
            question: '请选择脚本语言',
            options: [
              { label: 'TypeScript', description: '类型安全' },
              { label: 'Python', description: '数据科学生态' }
            ]
          }
        ]
      },
      onSubmit
    });
    root.querySelector<HTMLButtonElement>('.dsh-primary-button')!.click();
    await nextTick();
    expect(onSubmit).not.toHaveBeenCalled();
    expect(root.querySelector('[role="alert"]')).toBeTruthy();

    root.querySelectorAll<HTMLButtonElement>('.dsh-question-option')[0].click();
    await nextTick();
    root.querySelector<HTMLButtonElement>('.dsh-primary-button')!.click();
    await nextTick();
    expect(onSubmit).toHaveBeenCalledWith({
      questionId: 'q-100',
      answers: [{ id: 'lang', selected: ['TypeScript'], custom: undefined }]
    });

    // Typing custom answer in single-select replaces option selection
    const customInput = root.querySelector<HTMLInputElement>('.dsh-question-custom')!;
    customInput.value = '附带单元测试';
    customInput.dispatchEvent(new Event('input'));
    await nextTick();
    root.querySelector<HTMLButtonElement>('.dsh-primary-button')!.click();
    await nextTick();
    expect(onSubmit).toHaveBeenCalledWith({
      questionId: 'q-100',
      answers: [{ id: 'lang', selected: [], custom: '附带单元测试' }]
    });

    root.querySelector<HTMLButtonElement>('.dsh-q-skip-btn')!.click();
    await nextTick();
    expect(onSubmit).toHaveBeenCalledWith({
      questionId: 'q-100',
      answers: [],
      skipped: true
    });
  });

  it('renders QueueDock items and emits steer, edit, remove', async () => {
    const item = { id: 'q1', prompt: '顺便生成一份 CSV', createdAt: Date.now() };
    const onSteer = vi.fn();
    const onEdit = vi.fn();
    const onRemove = vi.fn();
    const { root } = mountComponent(QueueDock, {
      items: [item],
      running: true,
      onSteer,
      onEdit,
      onRemove
    });
    expect(root.textContent).toContain('待发送队列（1）');
    root.querySelector<HTMLButtonElement>('.dsh-queue-steer')!.click();
    expect(onSteer).toHaveBeenCalledWith(item);
    root.querySelector<HTMLButtonElement>('button[aria-label="编辑排队消息"]')!.click();
    expect(onEdit).toHaveBeenCalledWith(item);
    root.querySelector<HTMLButtonElement>('button[aria-label="移除排队消息"]')!.click();
    expect(onRemove).toHaveBeenCalledWith('q1');
  });

  it('displays liveContext metrics in ComposerStatsDock and emits compact', async () => {
    const onCompact = vi.fn();
    const { root } = mountComponent(ComposerStatsDock, {
      messages: [],
      liveContext: {
        usedTokens: 32768,
        contextWindow: 131072,
        systemTokens: 1200,
        toolsTokens: 2800,
        messageTokens: 28768,
        percent: 25
      },
      canCompact: true,
      compacting: false,
      onCompact
    });
    expect(root.textContent).toContain('25%');
    root.querySelector<HTMLButtonElement>('button[aria-label="上下文占用"]')!.click();
    await nextTick();
    expect(root.textContent).toContain('32768 / 131072');
    root.querySelector<HTMLButtonElement>('.dsh-compact-btn')!.click();
    expect(onCompact).toHaveBeenCalledTimes(1);
  });

  it('keeps InputBar editable while running for queue/steer and previews image thumbnails', async () => {
    const createSpy = vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:mock-thumb');
    const revokeSpy = vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => undefined);
    const onQueue = vi.fn();
    const onSteer = vi.fn();
    const pngFile = new File([new Uint8Array([137, 80, 78, 71])], 'chart.png', { type: 'image/png' });
    const { app, root } = mountComponent(InputBar, {
      modelValue: '补充一个图表',
      agents: [{ id: 1, agentCode: 'main', agentName: '主脑' }],
      agentId: 1,
      attachments: [{ localId: 'loc-1', file: pngFile, fileName: 'chart.png', fileSize: 4, status: 'pending' }],
      disabled: true,
      running: true,
      stopping: false,
      uploading: 0,
      onQueue,
      onSteer
    });
    const textarea = root.querySelector<HTMLTextAreaElement>('textarea')!;
    expect(textarea.disabled).toBe(false);
    expect(root.querySelector<HTMLImageElement>('img.dsh-attachment-thumb')?.getAttribute('src')).toBe('blob:mock-thumb');

    textarea.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    expect(onQueue).toHaveBeenCalledTimes(1);
    textarea.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', ctrlKey: true, bubbles: true }));
    expect(onSteer).toHaveBeenCalledTimes(1);

    app.unmount();
    root.remove();
    mounted.pop();
    expect(createSpy).toHaveBeenCalled();
    expect(revokeSpy).toHaveBeenCalledWith('blob:mock-thumb');
    createSpy.mockRestore();
    revokeSpy.mockRestore();
  });

  it('classifies html/pdf/csv preview kinds and records todo/question/steer traces', () => {
    expect(previewKind({ id: 1, sessionId: 1, fileName: 'report.html', direction: 'OUTPUT' })).toBe('html');
    expect(previewKind({ id: 2, sessionId: 1, fileName: 'slides.pdf', direction: 'OUTPUT' })).toBe('pdf');
    expect(previewKind({ id: 3, sessionId: 1, fileName: 'metrics.csv', direction: 'OUTPUT' })).toBe('csv');

    const msg: WorkspaceMessage = { id: 'm1', sessionId: 1, role: 'ASSISTANT', content: '', traces: [] };
    expect(
      applyExecutionEvent(msg, {
        event: 'todo.updated',
        data: { spanId: 'sp1', todos: [{ content: 'A', status: 'completed' }] }
      })
    ).toBe(true);
    expect(
      applyExecutionEvent(msg, {
        event: 'user.question',
        data: { spanId: 'sp2', questionId: 'q1', questions: [{ id: 'a', question: '?' }] }
      })
    ).toBe(true);
    expect(
      applyExecutionEvent(msg, {
        event: 'session.steered',
        data: { spanId: 'sp3', prompt: '快一点' }
      })
    ).toBe(true);
    expect(msg.traces.map(t => t.kind)).toEqual(['TODO', 'QUESTION', 'STEER']);
  });

  it('binds TodoPanel inline to its AI message with Antigravity spinner and live elapsed time', async () => {
    const startMs = Date.now() - 65_000;
    const runningMsg: WorkspaceMessage = {
      id: 'm-run',
      sessionId: 1,
      role: 'ASSISTANT',
      status: 'RUNNING',
      startedAtMs: startMs,
      content: '正在整理报告…',
      traces: [
        {
          key: 'TODO:sp-1',
          spanId: 'sp-1',
          kind: 'TODO',
          title: '任务清单',
          status: 'SUCCESS',
          meta: {
            todos: [
              { content: '收集原始数据', status: 'completed' },
              { content: '汇总分析图表', status: 'in_progress' }
            ]
          }
        },
        {
          key: 'TOOL:sp-2',
          spanId: 'sp-2',
          kind: 'TOOL',
          title: 'script_exec',
          status: 'RUNNING'
        }
      ]
    };

    const { root } = mountComponent(ConversationMessage, {
      message: runningMsg,
      artifacts: [],
      disabled: false,
      nowMs: startMs + 65_000
    });
    expect(root.textContent).toContain('正在执行 · 已用时 1 分 5 秒');
    expect(root.querySelector('.dsh-turn-todo')).toBeTruthy();
    expect(root.querySelectorAll('.dsh-turn-todo .dsh-todo-item')).toHaveLength(2);
    expect(root.querySelector('.dsh-turn-todo .dsh-agy-spinner')).toBeTruthy();
    expect(root.querySelectorAll('.dsh-process-flow .dsh-tool-row')).toHaveLength(1);

    const doneMsg: WorkspaceMessage = {
      ...runningMsg,
      id: 'm-done',
      status: 'DONE',
      costMs: 12_400,
      traces: [
        {
          key: 'TOOL:sp-hist',
          spanId: 'sp-hist',
          kind: 'TOOL',
          title: 'todo_write',
          status: 'SUCCESS',
          meta: {
            todos: [{ content: '收集原始数据', status: 'completed' }]
          }
        }
      ]
    };
    const { root: doneRoot } = mountComponent(ConversationMessage, {
      message: doneMsg,
      artifacts: [],
      disabled: false
    });
    expect(doneRoot.querySelector('.dsh-turn-todo')).toBeTruthy();
    // Completed historical turn starts collapsed by default
    expect(doneRoot.querySelectorAll('.dsh-turn-todo .dsh-todo-item')).toHaveLength(0);
    expect(doneRoot.querySelector('.dsh-turn-todo')?.textContent).toContain('1/1 已完成');
  });
});
