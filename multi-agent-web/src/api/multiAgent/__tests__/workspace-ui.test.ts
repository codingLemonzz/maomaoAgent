// @vitest-environment happy-dom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, reactive, type App } from 'vue';
import { createMemoryHistory, createRouter } from 'vue-router';
import ArtifactCard from '@/views/multiAgent/components/ArtifactCard.vue';
import MessageContent from '@/views/multiAgent/components/MessageContent.vue';
import ComposerStatsDock from '@/views/multiAgent/workspace/components/ComposerStatsDock.vue';
import ConversationMessage from '@/views/multiAgent/workspace/components/ConversationMessage.vue';
import DshSelect from '@/views/multiAgent/workspace/components/DshSelect.vue';
import FilePreview from '@/views/multiAgent/workspace/components/FilePreview.vue';
import InputBar from '@/views/multiAgent/workspace/components/InputBar.vue';
import ReasoningRow from '@/views/multiAgent/workspace/components/ReasoningRow.vue';
import SandboxFileTree from '@/views/multiAgent/workspace/components/SandboxFileTree.vue';
import SessionSidePanel from '@/views/multiAgent/workspace/components/SessionSidePanel.vue';
import ToolRow from '@/views/multiAgent/workspace/components/ToolRow.vue';
import TrajectoryView from '@/views/multiAgent/workspace/components/TrajectoryView.vue';
import TurnNavigator from '@/views/multiAgent/workspace/components/TurnNavigator.vue';
import WorkspaceSidebar from '@/views/multiAgent/workspace/components/WorkspaceSidebar.vue';
import { WorkspaceScrollFollow } from '@/views/multiAgent/workspace/scrollFollow';
import { sandboxFileTree } from '@/views/multiAgent/workspace/filePreview';
import Workspace from '@/views/multiAgent/workspace/index.vue';
import { applyExecutionEvent, historyTrace, projectTrajectory } from '@/views/multiAgent/workspace/trajectory';
import type { WorkspaceMessage } from '@/views/multiAgent/workspace/types';
import type { SseEvent } from '../types';

const mocks = vi.hoisted(() => ({
  user: {
    nickname: '测试员工',
    avatar: '',
    permissions: ['multiAgent:session:use'],
    roles: ['employee'],
    logout: vi.fn()
  },
  list: vi.fn(),
  available: vi.fn(),
  capabilities: vi.fn(),
  add: vi.fn(),
  upload: vi.fn(),
  stream: vi.fn(),
  cancel: vi.fn(),
  files: vi.fn(),
  messages: vi.fn(),
  traces: vi.fn(),
  download: vi.fn(),
  update: vi.fn(),
  remove: vi.fn(),
  prompt: vi.fn(),
  confirm: vi.fn()
}));
vi.mock('@/store/modules/user', () => ({ useUserStore: () => mocks.user }));
vi.mock('@/api/system/user', () => ({
  getUserProfile: vi.fn(),
  updateUserProfile: vi.fn(),
  uploadProfileAvatar: vi.fn(),
  updateUserPwd: vi.fn()
}));
vi.mock('@/store/modules/permission', () => ({ usePermissionStore: () => ({ topbarRouters: [] }) }));
vi.mock('@/api/multiAgent/agent', () => ({ listAvailableMain: mocks.available }));
vi.mock('@/api/multiAgent/memory', () => ({
  list: vi.fn().mockResolvedValue({ data: [] }),
  getSetting: vi.fn().mockResolvedValue({ data: { memoryEnabled: '1', autoExtractEnabled: '1', maxCoreItems: 25 } }),
  audits: vi.fn().mockResolvedValue({ data: [] })
}));
vi.mock('@/api/multiAgent/session', () => ({
  list: mocks.list,
  add: mocks.add,
  getCapabilities: mocks.capabilities,
  uploadFile: mocks.upload,
  chatStream: mocks.stream,
  cancel: mocks.cancel,
  listFiles: mocks.files,
  listMessages: mocks.messages,
  listTraces: mocks.traces,
  downloadFile: mocks.download,
  update: mocks.update,
  remove: mocks.remove
}));
vi.mock('element-plus', () => ({
  ElMessage: { error: vi.fn(), success: vi.fn(), info: vi.fn() },
  ElMessageBox: { prompt: mocks.prompt, confirm: mocks.confirm }
}));
let app: App | undefined;
let host: HTMLDivElement;
async function settle() {
  for (let i = 0; i < 8; i++) {
    await Promise.resolve();
    await nextTick();
  }
}
async function pick(label: string, option: string) {
  (host.querySelector('button[aria-label="' + label + '"]') as HTMLButtonElement).click();
  await settle();
  const menu = host.querySelector('[role="listbox"][aria-label="' + label + '选项"]')!;
  [...menu.querySelectorAll<HTMLButtonElement>('[role="option"]')]
    .find(button => button.querySelector('strong')?.textContent === option)!
    .click();
  await settle();
}
async function mountWorkspace() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/workspace', component: Workspace }]
  });
  await router.push('/workspace');
  app = createApp({ template: '<router-view />' });
  app.use(router);
  app.mount(host);
  await settle();
}
async function enterPrompt(value: string) {
  const textarea = host.querySelector('textarea')!;
  textarea.value = value;
  textarea.dispatchEvent(new Event('input', { bubbles: true }));
  await settle();
}
async function chooseFiles(files: File[]) {
  const input = host.querySelector('input[type=file]')!;
  Object.defineProperty(input, 'files', { value: files, configurable: true });
  input.dispatchEvent(new Event('change', { bubbles: true }));
  await settle();
}
async function openSession(title: string) {
  [...host.querySelectorAll<HTMLButtonElement>('.dsh-session-link')]
    .find(button => button.textContent?.trim() === title)!
    .click();
  await settle();
}
beforeEach(() => {
  vi.clearAllMocks();
  localStorage.clear();
  sessionStorage.clear();
  host = document.createElement('div');
  document.body.append(host);
  mocks.user.permissions = ['multiAgent:session:use'];
  mocks.user.roles = ['employee'];
  mocks.list.mockResolvedValue({ data: { rows: [], total: 0 } });
  mocks.available.mockResolvedValue({
    data: [{ id: '1769000000000000010', agentName: '企业主脑', agentCode: 'main', modelName: 'deepseek-chat' }]
  });
  mocks.add.mockResolvedValue({
    data: { id: '1769000000000000020', mainAgentId: '1769000000000000010', title: '新任务' }
  });
  mocks.capabilities.mockResolvedValue({ data: { skills: [], subagents: [], models: ['deepseek-chat'] } });
  mocks.files.mockResolvedValue({ data: [] });
  mocks.messages.mockResolvedValue({ data: [] });
  mocks.traces.mockResolvedValue({ data: [] });
  mocks.download.mockResolvedValue(new Blob(['a,b\n1,2']));
  mocks.cancel.mockResolvedValue({});
  mocks.update.mockResolvedValue({});
  mocks.remove.mockResolvedValue({});
  mocks.prompt.mockResolvedValue({ value: '已重命名会话' });
  mocks.confirm.mockResolvedValue('confirm');
});
afterEach(() => {
  app?.unmount();
  app = undefined;
  host.remove();
  vi.unstubAllGlobals();
});

describe('standalone workspace UI behavior', () => {
  it('无权限展示友好提示且不请求任何会话或主脑数据', async () => {
    mocks.user.permissions = [];
    await mountWorkspace();
    expect(host.textContent).toContain('暂未开通');
    expect(host.textContent).toContain('返回首页');
    expect(mocks.list).not.toHaveBeenCalled();
    expect(mocks.available).not.toHaveBeenCalled();
  });
  it('纯员工显示 Hero，主题只作用于根节点并持久化', async () => {
    await mountWorkspace();
    expect(host.textContent).toContain('智能工作台');
    expect(document.title).toBe('MaoMaoAgent 智能工作台');
    expect(host.querySelector('img[alt="MaoMaoAgent"]')).not.toBeNull();
    expect(host.querySelector('.navbar')).toBeNull();
    expect(host.querySelector('button[aria-label="管理后台"]')).toBeNull();
    (host.querySelector('button[aria-label="更多"]') as HTMLButtonElement).click();
    await settle();
    (host.querySelector('button[aria-label="深色主题"]') as HTMLButtonElement).click();
    await settle();
    expect(host.querySelector('.dsh-workspace-root')?.hasAttribute('data-ds-dark-theme')).toBe(true);
    expect(document.body.hasAttribute('data-ds-dark-theme')).toBe(false);
    expect(localStorage.getItem('dsh-workspace-theme')).toBe('dark');
  });
  it('选文件仅本地暂存，发送时才创建会话和上传，流式轨迹和停止仍可工作', async () => {
    let callback: (event: SseEvent) => void = () => undefined;
    let signal: AbortSignal;
    mocks.upload.mockResolvedValue({
      data: {
        id: '1769000000000000030',
        sessionId: '1769000000000000020',
        fileName: 'sales.csv',
        fileSize: 10,
        direction: 'INPUT'
      }
    });
    mocks.stream.mockImplementation((_data, receive, activeSignal) => {
      callback = receive;
      signal = activeSignal;
      return new Promise((_resolve, reject) =>
        activeSignal.addEventListener('abort', () => reject(new DOMException('Aborted', 'AbortError')))
      );
    });
    await mountWorkspace();
    const file = new File(['a,b\n1,2'], 'sales.csv');
    const input = host.querySelector('input[type=file]') as HTMLInputElement;
    Object.defineProperty(input, 'files', { value: [file] });
    input.dispatchEvent(new Event('change', { bubbles: true }));
    await settle();
    expect(mocks.upload).not.toHaveBeenCalled();
    expect(mocks.add).not.toHaveBeenCalled();
    expect(host.querySelector<HTMLButtonElement>('.dsh-new-session')!.disabled).toBe(false);
    expect(host.textContent).toContain('sales.csv');
    const textarea = host.querySelector('textarea')!;
    textarea.value = '分析数据';
    textarea.dispatchEvent(new Event('input', { bubbles: true }));
    await settle();
    (host.querySelector('button[aria-label="发送"]') as HTMLButtonElement).click();
    await settle();
    expect(mocks.upload).toHaveBeenCalledWith(
      '1769000000000000020',
      file,
      expect.objectContaining({ onProgress: expect.any(Function), signal: expect.any(AbortSignal) })
    );
    expect(mocks.upload.mock.invocationCallOrder[0]).toBeLessThan(mocks.stream.mock.invocationCallOrder[0]);
    expect(mocks.stream.mock.calls[0][0]).toEqual({
      sessionId: '1769000000000000020',
      prompt: '分析数据',
      fileIds: ['1769000000000000030'],
      executionMode: 'WORKSPACE_WRITE',
      modelName: 'deepseek-chat'
    });
    callback({ event: 'thinking.delta', data: { delta: '分析销售额' } });
    callback({ event: 'script.started', data: { spanId: 's1', command: 'python analyze.py' } });
    callback({ event: 'script.output', data: { spanId: 's1', chunk: 'rows=2' } });
    callback({ event: 'subagent.started', data: { agentCode: 'finance', agentType: 'EXTERNAL' } });
    callback({ event: 'assistant.delta', data: { delta: '已分析两行' } });
    await settle();
    expect(host.textContent).toContain('深度思考');
    expect(host.textContent).toContain('执行脚本');
    expect(host.textContent).toContain('外部');
    expect(host.textContent).toContain('已分析两行');
    (host.querySelector('button[aria-label="停止生成"]') as HTMLButtonElement).click();
    await settle();
    expect(signal!.aborted).toBe(true);
    expect(mocks.cancel).toHaveBeenCalledWith('1769000000000000020');
    expect(host.textContent).toContain('已分析两行');
  });
  it('输入法组合期间 Enter 不发送，普通 Enter 发送而 Shift+Enter 换行', async () => {
    const send = vi.fn();
    app = createApp(InputBar, {
      modelValue: '任务',
      agents: [],
      agentId: '1',
      attachments: [],
      disabled: false,
      running: false,
      stopping: false,
      uploading: 0,
      onSend: send
    });
    app.mount(host);
    const textarea = host.querySelector('textarea')!;
    textarea.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', isComposing: true, bubbles: true }));
    textarea.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', shiftKey: true, bubbles: true }));
    expect(send).not.toHaveBeenCalled();
    textarea.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    expect(send).toHaveBeenCalledOnce();
  });
  it('会话菜单仍可重命名和删除，确认框挂载于隔离主题内', async () => {
    const session = { id: '1769000000000000020', mainAgentId: '1769000000000000010', title: '历史会话' };
    mocks.list.mockResolvedValue({ data: { rows: [session], total: 1 } });
    await mountWorkspace();
    (host.querySelector('.dsh-session-link') as HTMLButtonElement).click();
    await settle();
    (host.querySelector('button[aria-label="会话操作"]') as HTMLButtonElement).click();
    await settle();
    [...host.querySelectorAll<HTMLButtonElement>('.dsh-context-menu button')]
      .find(button => button.textContent?.trim() === '重命名')!
      .click();
    await settle();
    expect(mocks.update).toHaveBeenCalledWith({ id: session.id, title: '已重命名会话' });
    expect(mocks.prompt.mock.calls[0][2].appendTo).toBe(host.querySelector('.dsh-workspace-root'));
    mocks.list.mockResolvedValue({ data: { rows: [], total: 0 } });
    (host.querySelector('button[aria-label="会话操作"]') as HTMLButtonElement).click();
    await settle();
    [...host.querySelectorAll<HTMLButtonElement>('.dsh-context-menu button')]
      .find(button => button.textContent?.trim() === '删除会话')!
      .click();
    await settle();
    expect(mocks.remove).toHaveBeenCalledWith(session.id);
    expect(host.querySelector('.dsh-session-link')).toBeNull();
  });
  it('拖拽文件交给上传流程，锁定期间不接受新附件', async () => {
    const receive = vi.fn();
    const props = reactive({
      modelValue: '',
      agents: [],
      agentId: '1',
      attachments: [],
      disabled: false,
      running: false,
      stopping: false,
      uploading: 0
    });
    app = createApp({ render: () => h(InputBar, { ...props, onFiles: receive }) });
    app.mount(host);
    const file = new File(['data'], 'data.csv');
    const drop = () => {
      const event = new Event('drop', { bubbles: true, cancelable: true });
      Object.defineProperty(event, 'dataTransfer', { value: { files: [file] } });
      host.querySelector('.dsh-input-card')!.dispatchEvent(event);
    };
    drop();
    expect(receive).toHaveBeenCalledWith([file]);
    props.disabled = true;
    await settle();
    drop();
    expect(receive).toHaveBeenCalledOnce();
  });
  it('运行与停止中的按钮保持停止样式，并渲染 24px 图标内的实心圆角方框', async () => {
    const stop = vi.fn();
    const state = reactive({ running: true, stopping: false });
    app = createApp({
      render: () =>
        h(InputBar, {
          modelValue: '',
          agents: [],
          agentId: 'm',
          attachments: [],
          disabled: false,
          uploading: 0,
          ...state,
          onStop: stop
        })
    });
    app.mount(host);
    const button = host.querySelector<HTMLButtonElement>('button[aria-label="停止生成"]')!;
    expect(button.classList.contains('is-stop')).toBe(true);
    const icon = button.querySelector('svg[data-icon="stop"]')!;
    expect(icon.getAttribute('width')).toBe('24');
    expect(icon.getAttribute('height')).toBe('24');
    const rect = icon.querySelector('rect')!;
    for (const [attribute, value] of Object.entries({
      x: '6',
      y: '6',
      width: '12',
      height: '12',
      rx: '2.5',
      fill: 'currentColor',
      stroke: 'none'
    }))
      expect(rect.getAttribute(attribute)).toBe(value);
    button.click();
    expect(stop).toHaveBeenCalledOnce();
    state.running = false;
    state.stopping = true;
    await settle();
    expect(button.classList.contains('is-stop')).toBe(true);
    expect(button.disabled).toBe(true);
    button.click();
    expect(stop).toHaveBeenCalledOnce();
  });
  it('回合产物随完成消息展示，并在会话面板归档', async () => {
    const artifact = {
      id: '1769000000000000040',
      sessionId: '1769000000000000020',
      messageId: '1769000000000000050',
      fileName: 'report.csv',
      fileSize: 42,
      direction: 'OUTPUT'
    };
    mocks.files.mockResolvedValue({ data: [artifact] });
    mocks.stream.mockImplementation(async (_data, receive) => {
      receive({ event: 'assistant.delta', data: { delta: '报告已完成' } });
      receive({ event: 'file.output', data: { fileId: artifact.id, fileName: artifact.fileName, size: 42 } });
      receive({
        event: 'session.completed',
        data: { messageId: artifact.messageId, promptTokens: 128, completionTokens: 340, costMs: 3200 }
      });
    });
    await mountWorkspace();
    const textarea = host.querySelector('textarea')!;
    textarea.value = '生成报告';
    textarea.dispatchEvent(new Event('input', { bubbles: true }));
    await settle();
    (host.querySelector('button[aria-label="发送"]') as HTMLButtonElement).click();
    await settle();
    expect(host.querySelector('.dsh-turn-deliverables')?.textContent).toContain('report.csv');
    expect(host.querySelector('.dsh-session-panel')?.textContent).toContain('report.csv');
    expect(host.textContent).toContain('用量 468 tok');
    (host.querySelector('button[aria-label="预览 report.csv"]') as HTMLButtonElement).click();
    await settle();
    expect(host.querySelector('.dsh-dock-file-tab button[aria-selected="true"]')?.textContent).toBe('report.csv');
    expect(host.querySelector('.dsh-dock-preview table')).not.toBeNull();
    (host.querySelector('button[aria-label="面板全屏"]') as HTMLButtonElement).click();
    await settle();
    expect(host.querySelector('.dsh-workspace-root')?.classList.contains('panel-fullscreen')).toBe(true);
    expect(host.querySelector('.dsh-right-mask')).toBeNull();
    (host.querySelector('button[aria-label="退出面板全屏"]') as HTMLButtonElement).click();
    await settle();
    const actions = host.querySelector('details.dsh-session-actions') as HTMLDetailsElement;
    actions.open = true;
    document.body.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true }));
    await settle();
    expect(actions.open).toBe(false);
    expect(host.querySelector('.dsh-running')).toBeNull();
  });
});

describe('workspace Markdown safety', () => {
  it('清洗 XSS、补齐安全链接、代码栏复制原文', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } });
    app = createApp(MessageContent, {
      content:
        '[文档](https://example.com)\n\n<script>window.pwned=1</script><img src=x onerror="bad()">\n\n```python\nprint("<tag>")\n```'
    });
    app.mount(host);
    await settle();
    expect(host.querySelector('script')).toBeNull();
    expect(host.querySelector('[onerror]')).toBeNull();
    expect(host.querySelector('a')?.getAttribute('target')).toBe('_blank');
    expect(host.querySelector('a')?.getAttribute('rel')).toBe('noopener noreferrer');
    (host.querySelector('.dsh-code-copy') as HTMLButtonElement).click();
    await settle();
    expect(writeText).toHaveBeenCalledWith('print("<tag>")');
  });
  it('鉴权获取 octet-stream 图片后设置安全 MIME 预览，销毁时撤销 Blob URL', async () => {
    const create = vi.fn().mockReturnValue('blob:authenticated-image'),
      revoke = vi.fn();
    Object.defineProperty(URL, 'createObjectURL', { configurable: true, value: create });
    Object.defineProperty(URL, 'revokeObjectURL', { configurable: true, value: revoke });
    mocks.download.mockResolvedValue(new Blob(['image-bytes'], { type: 'application/octet-stream' }));
    app = createApp(FilePreview, {
      file: { id: '1769000000000000060', sessionId: '1', fileName: 'chart.png', direction: 'OUTPUT' }
    });
    app.mount(host);
    await settle();
    expect(mocks.download).toHaveBeenCalledWith('1769000000000000060', expect.any(AbortSignal));
    expect(create.mock.calls[0][0].type).toBe('image/png');
    expect(host.querySelector('img')?.getAttribute('src')).toBe('blob:authenticated-image');
    app.unmount();
    app = undefined;
    expect(revoke).toHaveBeenCalledWith('blob:authenticated-image');
  });
});

describe('DSH 5C 交互', () => {
  it('历史会话完整重建三泳道，切换轨迹并固定检视选中工具', async () => {
    const session = { id: 's', mainAgentId: '1769000000000000010', title: '历史研发任务', groupName: '研发' };
    mocks.list.mockResolvedValue({ data: { rows: [session], total: 1 } });
    mocks.messages.mockResolvedValue({
      data: [
        { id: 'u', sessionId: 's', role: 'USER', content: '分析数据' },
        {
          id: 'a',
          sessionId: 's',
          role: 'ASSISTANT',
          content: '历史报告',
          thinking: '完整分析过程',
          status: 'DONE',
          stepCount: 1,
          promptTokens: 100,
          completionTokens: 20
        }
      ]
    });
    mocks.traces.mockResolvedValue({
      data: [
        {
          id: 'ctx',
          messageId: 'a',
          spanId: 'ctx',
          spanType: 'CONTEXT',
          targetName: '上下文注入',
          metaJson: '{"skillCount":1}'
        },
        {
          id: 'm',
          messageId: 'a',
          spanId: 'm',
          parentSpanId: 'ctx',
          spanType: 'MODEL',
          targetName: 'Qwen · Step 1',
          startedAtMs: 1000,
          durationMs: 100,
          metaJson: '{"ttftMs":20}'
        },
        {
          id: 't',
          messageId: 'a',
          spanId: 't',
          parentSpanId: 'm',
          spanType: 'SCRIPT',
          targetName: 'python report.py',
          inputJson: '输入 sales.csv',
          outputSummary: 'stdout=完成',
          status: 'SUCCESS',
          durationMs: 200
        }
      ]
    });
    await mountWorkspace();
    (host.querySelector('.dsh-session-link') as HTMLButtonElement).click();
    await settle();
    [...host.querySelectorAll<HTMLButtonElement>('.dsh-view-tabs button')]
      .find(button => button.textContent?.trim() === '轨迹')!
      .click();
    await settle();
    expect(host.querySelectorAll('.dsh-timeline-block')).toHaveLength(4);
    expect(host.textContent).toContain('1 个执行任务');
    (host.querySelector('.dsh-timeline-block[aria-label="python report.py"]') as HTMLButtonElement).click();
    await settle();
    expect(host.querySelector('.dsh-trajectory-detail')?.textContent).toContain('stdout=完成');
    [...host.querySelectorAll<HTMLButtonElement>('.dsh-detail-tabs button')]
      .find(button => button.textContent === '参数')!
      .click();
    await settle();
    expect(host.querySelector('.dsh-trajectory-detail')?.textContent).toContain('输入 sales.csv');
    expect(host.querySelector('.dsh-stats-dock')?.textContent).toContain('1 轮 1 步');
  });

  it('工作区默认五条、展开与折叠、置顶和移动分组事件保持精确 ID', async () => {
    const pin = vi.fn(),
      move = vi.fn();
    app = createApp(WorkspaceSidebar, {
      sessions: Array.from({ length: 7 }, (_, index) => ({
        id: `17690000000000000${index}`,
        mainAgentId: 'm',
        groupName: '研发',
        title: `任务${index}`,
        pinned: index === 6 ? '1' : '0'
      })),
      total: 7,
      loading: false,
      search: '',
      collapsed: false,
      locked: false,
      nickname: '员工',
      avatar: '',
      dark: false,
      canManage: false,
      groupNames: ['研发', '财务'],
      onPin: pin,
      onMove: move
    });
    app.mount(host);
    expect(host.querySelectorAll('.dsh-session-link')).toHaveLength(5);
    expect(host.querySelector('.dsh-session-link')?.textContent).toContain('任务6');
    expect(host.textContent).not.toMatch(/插件|自动化任务/);
    (host.querySelector('.dsh-session-overflow') as HTMLButtonElement).click();
    await settle();
    expect(host.querySelectorAll('.dsh-session-link')).toHaveLength(7);
    (host.querySelector('.dsh-session-overflow') as HTMLButtonElement).click();
    await settle();
    expect(host.querySelectorAll('.dsh-session-link')).toHaveLength(5);
    (host.querySelector('button[aria-label="会话操作"]') as HTMLButtonElement).click();
    await settle();
    (host.querySelector('.dsh-context-menu button') as HTMLButtonElement).click();
    expect(pin.mock.calls[0][0].id).toBe('176900000000000006');
    (host.querySelector('button[aria-label="会话操作"]') as HTMLButtonElement).click();
    await settle();
    await pick('移动至工作区', '财务');
    expect(move.mock.calls[0]).toMatchObject([{ id: '176900000000000006' }, '财务']);
    [...host.querySelectorAll<HTMLButtonElement>('.dsh-group-heading')]
      .find(button => button.textContent?.includes('研发'))!
      .click();
    await settle();
    expect(host.querySelectorAll('.dsh-session-link')).toHaveLength(0);
  });

  it('/ @ 建议支持键盘选择和文件 ID 引用，空结果 Escape 可关闭且不发送', async () => {
    const send = vi.fn(),
      reference = vi.fn();
    const state = reactive({ text: '' });
    app = createApp({
      render: () =>
        h(InputBar, {
          modelValue: state.text,
          'onUpdate:modelValue': value => {
            state.text = value;
          },
          agents: [],
          agentId: 'm',
          attachments: [],
          disabled: false,
          running: false,
          stopping: false,
          uploading: 0,
          capabilities: { skills: [{ id: 'sk', skillKey: 'data-analysis', skillName: '数据分析' }], subagents: [] },
          sessionFiles: [{ id: '1769000000000000030', sessionId: 's', fileName: 'sales.csv', direction: 'INPUT' }],
          onSend: send,
          onReference: reference
        })
    });
    app.mount(host);
    const textarea = host.querySelector('textarea')!;
    const type = async (text: string) => {
      textarea.value = text;
      textarea.setSelectionRange(text.length, text.length);
      textarea.dispatchEvent(new Event('input', { bubbles: true }));
      await settle();
    };
    await type('/');
    expect(host.querySelectorAll('[role=option]')).toHaveLength(2);
    textarea.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true }));
    textarea.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    await settle();
    expect(state.text).toBe('/data-analysis ');
    expect(send).not.toHaveBeenCalled();
    await type('@sales');
    textarea.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    await settle();
    expect(reference).toHaveBeenCalledWith(expect.objectContaining({ id: '1769000000000000030' }));
    expect(state.text).toBe('/data-analysis @sales.csv ');
    expect(host.querySelector('.dsh-composer-editor .dsh-inline-token')?.textContent?.trim()).toBe('数据分析');
    await type('/not-authorized');
    expect(host.textContent).toContain('暂无匹配项');
    textarea.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await settle();
    expect(host.querySelector('[role=listbox]')).toBeNull();
  });

  it('轨迹搜索高亮泳道、调用折叠、色块定位联动详情，以及框选清除', async () => {
    const select = vi.fn();
    app = createApp(TrajectoryView, {
      records: [
        { id: 'm', turn: 1, kind: 'model', lane: 1, title: 'Qwen', depth: 0, durationMs: 100 },
        {
          id: 't',
          turn: 1,
          kind: 'tool',
          lane: 2,
          title: 'python report.py',
          depth: 1,
          durationMs: 300,
          input: 'sales.csv'
        }
      ],
      onSelect: select
    });
    app.mount(host);
    const search = host.querySelector('input[aria-label="搜索轨迹"]') as HTMLInputElement;
    search.value = 'sales';
    search.dispatchEvent(new Event('input', { bubbles: true }));
    await settle();
    expect(host.querySelectorAll('.dsh-ledger-record')).toHaveLength(1);
    expect(host.querySelectorAll('.dsh-timeline-block.unmatched')).toHaveLength(1);
    (host.querySelector('.dsh-timeline-block[aria-label="python report.py"]') as HTMLButtonElement).click();
    expect(select).toHaveBeenCalledWith(expect.objectContaining({ id: 't' }));
    search.value = '';
    search.dispatchEvent(new Event('input', { bubbles: true }));
    await settle();
    const toolbar = [...host.querySelectorAll<HTMLButtonElement>('.dsh-trajectory-toolbar button')];
    toolbar.find(button => button.textContent?.trim() === '调用')!.click();
    await settle();
    expect(host.querySelectorAll('.dsh-ledger-record')).toHaveLength(1);
    toolbar.find(button => button.textContent?.trim() === '调用')!.click();
    const track = host.querySelector('.dsh-timeline-track')!;
    track.getBoundingClientRect = () => ({ left: 0, width: 200 }) as DOMRect;
    track.dispatchEvent(new PointerEvent('pointerdown', { clientX: 0, button: 0, bubbles: true }));
    track.dispatchEvent(new PointerEvent('pointermove', { clientX: 80, bubbles: true }));
    track.dispatchEvent(new PointerEvent('pointerup', { clientX: 80, bubbles: true }));
    await settle();
    expect(host.textContent).toContain('清除区间');
    expect(host.querySelectorAll('.dsh-ledger-record')).toHaveLength(1);
    track.dispatchEvent(new MouseEvent('dblclick', { bubbles: true }));
    await settle();
    expect(host.querySelectorAll('.dsh-ledger-record')).toHaveLength(2);
  });

  it('统计胶囊展示 Token 子集、上下文环和详情', async () => {
    app = createApp(ComposerStatsDock, {
      messages: [
        { id: 'u', sessionId: 's', role: 'USER', traces: [] },
        {
          id: 'a',
          sessionId: 's',
          role: 'ASSISTANT',
          promptTokens: 1000,
          completionTokens: 100,
          cacheReadTokens: 500,
          contextWindow: 10000,
          llmMs: 1200,
          ttftMs: 200,
          traces: []
        }
      ]
    });
    app.mount(host);
    expect(host.textContent).toContain('1 轮 1 步');
    expect(host.textContent).toContain('100.0 tok/s');
    expect(host.textContent).toContain('1.1K tok');
    expect(host.textContent).toContain('50%');
    (host.querySelector('button[aria-label="上下文占用"]') as HTMLButtonElement).click();
    await settle();
    expect(host.querySelector('[role=dialog]')?.textContent).toContain('1000 / 10000');
    expect(host.querySelector('[role=dialog]')?.classList.contains('dsh-glass-popover')).toBe(true);
    document.body.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true }));
    await settle();
    expect(host.querySelector('[role=dialog]')).toBeNull();
  });

  it.each([
    ['report.csv', 'a,b\n1,2', 'table'],
    ['report.md', '# 报告\n<script>bad()</script>', 'h1'],
    ['result.json', '{"ok":true}', 'code.hljs'],
    ['run.py', 'print("<script>")', 'code.hljs']
  ])('鉴权在线预览 %s 且不会执行文件 HTML', async (fileName, content, selector) => {
    mocks.download.mockResolvedValue(new Blob([content]));
    app = createApp(FilePreview, {
      file: { id: '1769000000000000060', sessionId: 's', fileName, direction: 'OUTPUT' }
    });
    app.mount(host);
    await settle();
    expect(mocks.download).toHaveBeenCalledWith('1769000000000000060', expect.any(AbortSignal));
    expect(host.querySelector(selector)).not.toBeNull();
    expect(host.querySelector('script')).toBeNull();
  });

  it('PDF 使用鉴权 Blob，预览全屏恢复后仍可查看，销毁中止请求并撤销 URL', async () => {
    const settings = (window as any).happyDOM.settings;
    const previous = {
      enableIframePageLoading: settings.enableIframePageLoading,
      disableIframePageLoading: settings.disableIframePageLoading
    };
    Object.assign(settings, { enableIframePageLoading: true, disableIframePageLoading: false });
    try {
      const revoke = vi.fn();
      Object.defineProperty(URL, 'createObjectURL', {
        configurable: true,
        value: vi.fn().mockReturnValue('about:blank')
      });
      Object.defineProperty(URL, 'revokeObjectURL', { configurable: true, value: revoke });
      mocks.download.mockResolvedValue(new Blob(['%PDF-1.7'], { type: 'application/octet-stream' }));
      app = createApp(FilePreview, {
        file: { id: 'pdf', sessionId: 's', fileName: 'report.pdf', direction: 'OUTPUT' }
      });
      app.mount(host);
      await settle();
      const signal = mocks.download.mock.calls[0][1] as AbortSignal;
      // happy-dom 不包含 PDF 渲染器；使用空白页替身验证鉴权 Blob 绑定和弹层生命周期。
      expect(URL.createObjectURL).toHaveBeenCalledWith(expect.objectContaining({ type: 'application/pdf' }));
      expect(host.querySelector('iframe')?.getAttribute('src')).toBe('about:blank');
      (host.querySelector('button[aria-label="全屏预览"]') as HTMLButtonElement).click();
      await settle();
      expect(host.querySelector('dialog')?.open).toBe(true);
      expect(host.querySelector('.dsh-preview-full-body iframe')).not.toBeNull();
      (host.querySelector('button[aria-label="关闭全屏预览"]') as HTMLButtonElement).click();
      await settle();
      expect(host.querySelector('.dsh-preview-seat iframe')).not.toBeNull();
      app.unmount();
      app = undefined;
      expect(signal.aborted).toBe(true);
      expect(revoke).toHaveBeenCalledWith('about:blank');
    } finally {
      Object.assign(settings, previous);
    }
  });
});

describe('DSH 6 视觉交互契约', () => {
  it('完成回合聚合收起，运行中默认展开，用户主动展开在完成后保留', async () => {
    const message = reactive({
      id: 'a',
      sessionId: 's',
      role: 'ASSISTANT',
      content: '正文焦点',
      thinking: '详细思考',
      status: 'DONE',
      costMs: 79200,
      traces: [{ key: 't', kind: 'SCRIPT', title: 'python task.py' }]
    });
    app = createApp({ render: () => h(ConversationMessage, { message, artifacts: [], disabled: false }) });
    app.mount(host);
    expect(host.querySelector('.dsh-turn-process-toggle')?.textContent).toContain('已完成，用时 1 分 19 秒');
    expect(host.querySelector('.dsh-process-flow')).toBeNull();
    expect(host.textContent).toContain('正文焦点');
    message.status = 'RUNNING';
    await settle();
    expect(host.querySelector('.dsh-process-flow')).not.toBeNull();
    message.status = 'DONE';
    await settle();
    // 等待离场动画结束；aria-expanded 即时反映折叠状态。
    expect(host.querySelector('.dsh-turn-process-toggle')?.getAttribute('aria-expanded')).toBe('false');
    (host.querySelector('.dsh-turn-process-toggle') as HTMLButtonElement).click();
    await settle();
    message.status = 'RUNNING';
    await settle();
    message.status = 'DONE';
    await settle();
    expect(host.querySelector('.dsh-turn-process-toggle')?.getAttribute('aria-expanded')).toBe('true');
  });

  it('用户复制反馈与助手用量毛玻璃卡支持点外和 Escape 关闭', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } });
    const message = reactive({
      id: 'u',
      sessionId: 's',
      role: 'USER',
      content: '复制提问',
      createTime: '2026-12-11 10:00:00',
      status: 'DONE',
      promptTokens: 1000,
      completionTokens: 200,
      cacheReadTokens: 500,
      traces: []
    });
    app = createApp({
      render: () => h(ConversationMessage, { message, artifacts: [], disabled: false, modelName: 'Qwen' })
    });
    app.mount(host);
    (host.querySelector('button[aria-label="复制提问"]') as HTMLButtonElement).click();
    await settle();
    expect(writeText).toHaveBeenCalledWith('复制提问');
    expect(host.querySelector('button[aria-label="复制提问"]')?.getAttribute('title')).toBe('已复制');
    message.role = 'ASSISTANT';
    await settle();
    (host.querySelector('.dsh-usage-trigger') as HTMLButtonElement).click();
    await settle();
    expect(host.querySelector('.dsh-glass-popover')?.textContent).toContain('Qwen');
    expect(host.querySelector('.dsh-glass-popover')?.textContent).toContain('500');
    document.body.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true }));
    await settle();
    expect(host.querySelector('.dsh-usage-popover')).toBeNull();
    (host.querySelector('.dsh-usage-trigger') as HTMLButtonElement).click();
    await settle();
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await settle();
    expect(host.querySelector('.dsh-usage-popover')).toBeNull();
  });

  it('轨迹单行点击不展开台账，专属详情分页、TTFT、轮次线与悬停联动', async () => {
    const records = [
      {
        id: 'm',
        turn: 1,
        kind: 'model' as const,
        lane: 1 as const,
        depth: 0,
        title: 'Qwen',
        durationMs: 100,
        ttftMs: 25,
        output: '# 回答',
        thinking: '思考全文'
      },
      {
        id: 't',
        turn: 2,
        kind: 'tool' as const,
        lane: 2 as const,
        depth: 1,
        title: 'script',
        startedAtMs: 1000,
        durationMs: 200,
        input: '{"argv":["python"]}',
        output: 'stdout: done',
        meta: { exitCode: 0 }
      }
    ];
    app = createApp(TrajectoryView, { records });
    app.mount(host);
    const model = host.querySelector('.dsh-timeline-block[aria-label="Qwen"]')!;
    expect((model.querySelector('.dsh-model-ttft') as HTMLElement).style.width).toBe('25%');
    expect(host.querySelectorAll('.dsh-timeline-boundary[data-turn]')).toHaveLength(2);
    model.dispatchEvent(new MouseEvent('mouseenter'));
    await settle();
    expect(host.querySelector('[data-record-id="m"]')?.classList.contains('hovered')).toBe(true);
    const toolRow = host.querySelector('[data-record-id="t"]')!;
    toolRow.dispatchEvent(new MouseEvent('mouseenter'));
    await settle();
    expect(host.querySelector('.dsh-timeline-block[aria-label="script"]')?.classList.contains('hovered')).toBe(true);
    (toolRow.querySelector('button') as HTMLButtonElement).click();
    await settle();
    expect(host.querySelector('.dsh-ledger-details')).toBeNull();
    expect(host.querySelectorAll('.dsh-ledger-row')).toHaveLength(2);
    expect([...host.querySelectorAll('.dsh-detail-tabs button')].map(button => button.textContent)).toEqual([
      '概述',
      '参数',
      '结果',
      '计时'
    ]);
    [...host.querySelectorAll<HTMLButtonElement>('.dsh-detail-tabs button')]
      .find(button => button.textContent === '参数')!
      .click();
    await settle();
    expect(host.querySelector('.dsh-detail-content')?.textContent).toContain('"argv"');
    (model as HTMLButtonElement).click();
    await settle();
    expect([...host.querySelectorAll('.dsh-detail-tabs button')].map(button => button.textContent)).toEqual([
      '概述',
      '预览',
      '原始内容'
    ]);
    [...host.querySelectorAll<HTMLButtonElement>('.dsh-detail-tabs button')]
      .find(button => button.textContent === '预览')!
      .click();
    await settle();
    expect(host.querySelector('.dsh-detail-content h1')?.textContent).toBe('回答');
    expect(host.querySelector('.dsh-detail-content')?.textContent).toContain('思考全文');
    (host.querySelector('button[aria-label="关闭轨迹详情"]') as HTMLButtonElement).click();
    await settle();
    expect(
      host.querySelector('.dsh-trajectory-detail')?.classList.contains('dsh-detail-slide-leave-active') ||
        !host.querySelector('.dsh-trajectory-detail')
    ).toBe(true);
  });

  it('右侧预览去重标签、切换、关闭、全屏与会话切换清理', async () => {
    const files = [
      { id: 'f1', sessionId: 's', fileName: 'one.md', direction: 'OUTPUT' as const },
      { id: 'f2', sessionId: 's', fileName: 'two.csv', direction: 'INPUT' as const }
    ];
    const state = reactive({ tab: 'files', fullscreen: false, session: { id: 's', mainAgentId: 'm' } });
    app = createApp({
      render: () =>
        h(SessionSidePanel, {
          session: state.session,
          nickname: '员工',
          files,
          plans: [],
          disabled: false,
          tab: state.tab,
          fullscreen: state.fullscreen,
          'onUpdate:tab': value => {
            state.tab = value;
          },
          'onUpdate:fullscreen': value => {
            state.fullscreen = value;
          }
        })
    });
    app.mount(host);
    const open = async (name: string) => {
      state.tab = 'files';
      await settle();
      [...host.querySelectorAll<HTMLButtonElement>('.dsh-sandbox-tree > button')]
        .find(button => button.textContent?.includes(name))!
        .click();
      await settle();
    };
    await open('one.md');
    await open('two.csv');
    await open('one.md');
    expect(host.querySelectorAll('.dsh-dock-file-tab')).toHaveLength(2);
    expect(state.tab).toBe('file:f1');
    expect(host.querySelector('.dsh-dock-preview .dsh-file-preview')).not.toBeNull();
    (host.querySelector('button[aria-label="面板全屏"]') as HTMLButtonElement).click();
    await settle();
    expect(state.fullscreen).toBe(true);
    (host.querySelector('button[aria-label="退出面板全屏"]') as HTMLButtonElement).click();
    expect(state.fullscreen).toBe(false);
    (host.querySelector('button[aria-label="关闭预览 one.md"]') as HTMLButtonElement).click();
    await settle();
    expect(state.tab).toBe('file:f2');
    state.session = { id: 'new', mainAgentId: 'm' };
    await settle();
    expect(host.querySelectorAll('.dsh-dock-file-tab')).toHaveLength(0);
    expect(state.tab).toBe('files');
  });

  it('交付物只派发右侧预览事件，保留独立下载与加入附件操作', async () => {
    const preview = vi.fn(),
      attach = vi.fn();
    const file = { id: 'f', sessionId: 's', fileName: 'out.csv', direction: 'OUTPUT' };
    app = createApp(ArtifactCard, { file, onPreview: preview, onAttach: attach });
    app.mount(host);
    (host.querySelector('button[aria-label="预览 out.csv"]') as HTMLButtonElement).click();
    expect(preview).toHaveBeenCalledWith(expect.objectContaining({ id: 'f' }));
    expect(mocks.download).not.toHaveBeenCalled();
    expect(host.querySelector('dialog')).toBeNull();
    (host.querySelector('button[aria-label="将 out.csv 用于本轮"]') as HTMLButtonElement).click();
    expect(attach).toHaveBeenCalledWith(expect.objectContaining({ id: 'f' }));
  });

  it('侧栏更多与底部统计毛玻璃弹层支持点外关闭和 Escape', async () => {
    await mountWorkspace();
    (host.querySelector('button[aria-label="更多"]') as HTMLButtonElement).click();
    await settle();
    expect(host.querySelector('.dsh-more-popover.dsh-glass-popover')).not.toBeNull();
    host.querySelector('main')!.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true }));
    await settle();
    expect(host.querySelector('.dsh-more-popover')).toBeNull();
    (host.querySelector('button[aria-label="更多"]') as HTMLButtonElement).click();
    await settle();
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await settle();
    expect(host.querySelector('.dsh-more-popover')).toBeNull();
  });

  it('拖拽左右栏限制范围、持久化宽度并在结束时清除拖拽态', async () => {
    const previousWidth = window.innerWidth;
    (window as any).happyDOM.setWindowSize({ width: 1600, height: 900 });
    try {
      await mountWorkspace();
      const root = host.querySelector('.dsh-workspace-root') as HTMLElement;
      root.getBoundingClientRect = () => ({ left: 0, right: 1600, width: 1600 }) as DOMRect;
      host
        .querySelector('[aria-label="调整左侧栏宽度"]')!
        .dispatchEvent(new PointerEvent('pointerdown', { button: 0, bubbles: true }));
      window.dispatchEvent(new PointerEvent('pointermove', { clientX: 100 }));
      await settle();
      expect(localStorage.getItem('dsh-workspace-sidebar-width')).toBe('220');
      expect(root.dataset.dragging).toBe('left');
      window.dispatchEvent(new PointerEvent('pointermove', { clientX: 900 }));
      window.dispatchEvent(new PointerEvent('pointerup'));
      await settle();
      expect(localStorage.getItem('dsh-workspace-sidebar-width')).toBe('400');
      expect(root.hasAttribute('data-dragging')).toBe(false);
      (host.querySelector('button[aria-label="会话面板与交付物"]') as HTMLButtonElement).click();
      await settle();
      host
        .querySelector('[aria-label="调整右侧面板宽度"]')!
        .dispatchEvent(new PointerEvent('pointerdown', { button: 0, bubbles: true }));
      window.dispatchEvent(new PointerEvent('pointermove', { clientX: 700 }));
      window.dispatchEvent(new PointerEvent('pointerup'));
      await settle();
      expect(localStorage.getItem('dsh-workspace-panel-width')).toBe('720');
    } finally {
      (window as any).happyDOM.setWindowSize({ width: previousWidth, height: 768 });
    }
  });

  it('轮次导轨悬停展示提问与回答毛玻璃摘要，标识当前位置并可定位', async () => {
    const messages = [
      { id: 'u1', sessionId: 's', role: 'USER', content: '第一轮提问', traces: [] },
      { id: 'a1', sessionId: 's', role: 'ASSISTANT', content: '第一轮回答', traces: [] },
      { id: 'u2', sessionId: 's', role: 'USER', content: '第二轮提问', traces: [] }
    ];
    const select = vi.fn();
    app = createApp(TurnNavigator, { turns: [messages[0], messages[2]], messages, activeId: 'u1', onSelect: select });
    app.mount(host);
    host.querySelector('button[aria-label="定位第 1 轮"]')!.dispatchEvent(new MouseEvent('mouseenter'));
    await settle();
    expect(host.querySelector('.dsh-turn-preview.dsh-glass-popover')?.textContent).toContain('当前位置');
    expect(host.querySelector('.dsh-turn-preview')?.textContent).toContain('第一轮回答');
    (host.querySelector('.dsh-turn-preview') as HTMLButtonElement).click();
    expect(select).toHaveBeenCalledWith('u1');
  });
});

describe('DSH 7B 实机反馈回归', () => {
  it('剪贴板 files/items 合并去重，连续截图自动唯一命名，文本粘贴保持默认', async () => {
    const receive = vi.fn();
    const state = reactive({ disabled: false });
    app = createApp({
      render: () =>
        h(InputBar, {
          modelValue: '',
          agents: [],
          agentId: 'm',
          attachments: [],
          running: false,
          stopping: false,
          uploading: 0,
          disabled: state.disabled,
          onFiles: receive
        })
    });
    app.mount(host);
    const file = new File(['png-bytes'], 'image.png', { type: 'image/png', lastModified: 1 });
    const paste = (target: Element, files: File[], items: unknown[], text = '') => {
      const event = new Event('paste', { bubbles: true, cancelable: true });
      Object.defineProperty(event, 'clipboardData', { value: { files, items, getData: () => text } });
      target.dispatchEvent(event);
      return event;
    };
    const imageItem = {
      kind: 'file',
      getAsFile: () => new File([file], 'image.png', { type: 'image/png', lastModified: 1 })
    };
    const first = paste(host.querySelector('textarea')!, [file], [imageItem]);
    expect(first.defaultPrevented).toBe(true);
    expect(receive).toHaveBeenCalledOnce();
    expect(receive.mock.calls[0][0]).toHaveLength(1);
    expect(receive.mock.calls[0][0][0].name).toMatch(/^pasted-\d{8}-\d{6}-1\.png$/);
    paste(host.querySelector('.dsh-input-card')!, [], [imageItem]);
    expect(receive).toHaveBeenCalledTimes(2);
    expect(receive.mock.calls[1][0][0].name).toMatch(/-2\.png$/);
    expect(receive.mock.calls[1][0][0].name).not.toBe(receive.mock.calls[0][0][0].name);
    const text = paste(host.querySelector('textarea')!, [], [], '纯文本内容');
    expect(text.defaultPrevented).toBe(false);
    expect(receive).toHaveBeenCalledTimes(2);
    const named = new File(['csv'], 'sales.csv', { type: 'text/csv' });
    expect(paste(host.querySelector('textarea')!, [named], [], '伴随文字').defaultPrevented).toBe(false);
    expect(receive.mock.calls[2][0][0]).toBe(named);
    state.disabled = true;
    await settle();
    paste(host.querySelector('.dsh-input-card')!, [file], [imageItem]);
    expect(receive).toHaveBeenCalledTimes(3);
  });

  it('粘贴截图仅本地暂存，不创建个人会话或提前上传', async () => {
    mocks.upload.mockImplementation(async (sessionId, file) => ({
      data: { id: 'pasted-id', sessionId, fileName: file.name, direction: 'INPUT' }
    }));
    await mountWorkspace();
    const file = new File(['image'], 'image.png', { type: 'image/png' });
    const event = new Event('paste', { bubbles: true, cancelable: true });
    Object.defineProperty(event, 'clipboardData', { value: { files: [file], items: [], getData: () => '' } });
    host.querySelector('textarea')!.dispatchEvent(event);
    await settle();
    expect(mocks.upload).not.toHaveBeenCalled();
    expect(mocks.add).not.toHaveBeenCalled();
    expect(host.querySelector('.dsh-attachment-chip')?.textContent).toContain('pasted-');
    expect(host.querySelector('.dsh-attachment-chip')?.textContent).toContain('待发送');
  });

  it('思考预览仅在段落首行完成时推进，结束固定第一行并清除粗体标记', async () => {
    const state = reactive({ content: '**第一段**尚未完成', running: true });
    app = createApp({ render: () => h(ReasoningRow, state) });
    app.mount(host);
    const preview = () => host.querySelector('.dsh-disclosure-summary')!.textContent;
    expect(preview()).toBe('正在梳理思路…');
    state.content += '\n详细内容';
    await settle();
    expect(preview()).toBe('第一段尚未完成');
    state.content += '连续输出多个 token';
    await settle();
    expect(preview()).toBe('第一段尚未完成');
    state.content += '\n\n**第二段首行**';
    await settle();
    expect(preview()).toBe('第一段尚未完成');
    state.content += '\n下一行';
    await settle();
    expect(preview()).toBe('第二段首行');
    expect(host.querySelector('.dsh-reasoning-shimmer')).not.toBeNull();
    (host.querySelector('.dsh-disclosure') as HTMLButtonElement).click();
    await settle();
    expect(host.querySelector('.dsh-thinking-status')?.textContent).toContain('思考中');
    state.running = false;
    await settle();
    expect(preview()).toBe('第一段尚未完成');
    expect(host.querySelector('.dsh-reasoning-shimmer')).toBeNull();
    expect(host.querySelector('.dsh-thinking-status')).toBeNull();
  });

  it('DshSelect 支持键盘选择、跳过禁用项、选中勾选、点外与 Escape 关闭', async () => {
    const state = reactive({ value: '1769000000000000001' }),
      change = vi.fn();
    host.classList.add('dsh-workspace-root');
    app = createApp({
      render: () =>
        h(DshSelect, {
          label: '测试选择',
          modelValue: state.value,
          options: [
            { value: '1769000000000000001', label: '第一项', icon: 'shield' },
            { value: 'disabled', label: '不可选', disabled: true },
            { value: '1769000000000000003', label: '第三项', description: '副标题' }
          ],
          'onUpdate:modelValue': value => {
            state.value = String(value);
          },
          onChange: change
        })
    });
    app.mount(host);
    await settle();
    const trigger = host.querySelector('button[aria-label="测试选择"]')!;
    trigger.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true }));
    await settle();
    expect(host.querySelector('[role=option][aria-selected=true] [data-icon=check]')).not.toBeNull();
    trigger.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true }));
    trigger.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    await settle();
    expect(state.value).toBe('1769000000000000003');
    expect(change).toHaveBeenCalledOnce();
    (trigger as HTMLButtonElement).click();
    await settle();
    document.body.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true }));
    await settle();
    expect(host.querySelector('[role=listbox]')).toBeNull();
    (trigger as HTMLButtonElement).click();
    await settle();
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await settle();
    expect(host.querySelector('[role=listbox]')).toBeNull();
  });

  it('输入栏收到未授权的 modelName 时，触发按钮和下拉菜单都不显示该模型', async () => {
    app = createApp(InputBar, {
      modelValue: '',
      agents: [],
      agentId: 'main',
      attachments: [],
      disabled: false,
      running: false,
      stopping: false,
      uploading: 0,
      modelName: 'private-model',
      capabilities: {
        skills: [],
        subagents: [],
        modelItems: [{ modelName: 'open-model', modelCode: 'open-model', provider: 'qwen' }]
      }
    });
    app.mount(host);
    host.querySelector<HTMLButtonElement>('button[aria-label="选择模型"]')!.click();
    await settle();
    expect(host.textContent).not.toContain('private-model');
    expect(host.querySelectorAll('[role="option"]')).toHaveLength(1);
    expect(host.querySelector('[role="option"] strong')?.textContent).toBe('open-model');
    expect(host.querySelector('[role="option"] small')?.textContent).toBe('qwen');
  });

  it('优先使用 modelItems，未授权的主脑模型和旧列表不进入选项，切换后只发送模型编码', async () => {
    mocks.capabilities.mockResolvedValue({
      data: {
        skills: [],
        subagents: [],
        models: ['legacy-only', 'deepseek-chat'],
        modelItems: [
          { modelName: '研发模型', modelCode: 'dev-27b' },
          { modelName: '通用模型', modelCode: 'general-32b', isDefault: '1' }
        ]
      }
    });
    mocks.stream.mockResolvedValue(undefined);
    await mountWorkspace();
    const trigger = host.querySelector<HTMLButtonElement>('button[aria-label="选择模型"]')!;
    expect(trigger.textContent).toBe('通用模型');
    trigger.click();
    await settle();
    const menu = host.querySelector('[aria-label="选择模型选项"]')!;
    expect([...menu.querySelectorAll('strong')].map(item => item.textContent)).toEqual(['研发模型', '通用模型']);
    expect([...menu.querySelectorAll('small')].map(item => item.textContent)).toEqual(['dev-27b', 'general-32b']);
    menu.querySelector<HTMLButtonElement>('[role="option"]')!.click();
    await settle();
    expect(trigger.textContent).toBe('研发模型');
    const textarea = host.querySelector('textarea')!;
    textarea.value = '测试选模';
    textarea.dispatchEvent(new Event('input', { bubbles: true }));
    await settle();
    host.querySelector<HTMLButtonElement>('button[aria-label="发送"]')!.click();
    await settle();
    expect(mocks.stream.mock.calls[0][0]).toMatchObject({ prompt: '测试选模', modelName: 'dev-27b' });
    expect(host.querySelector('button[aria-label="选择模型"]')?.textContent).toBe('研发模型');
  });

  it('同一主脑保留仍有权限的手选模型，授权撤销后回退至可用默认项', async () => {
    const capabilities = reactive({
      skills: [],
      subagents: [],
      modelItems: [
        { modelName: '默认模型', modelCode: 'primary', isDefault: '1' },
        { modelName: '主脑模型', modelCode: 'deepseek-chat' },
        { modelName: '手选模型', modelCode: 'alternative' }
      ]
    });
    mocks.capabilities.mockResolvedValue({ data: capabilities });
    await mountWorkspace();
    const trigger = host.querySelector<HTMLButtonElement>('button[aria-label="选择模型"]')!;
    expect(trigger.textContent).toBe('主脑模型');
    await pick('选择模型', '手选模型');
    capabilities.modelItems = [...capabilities.modelItems];
    await settle();
    expect(trigger.textContent).toBe('手选模型');
    capabilities.modelItems = capabilities.modelItems.slice(0, 2);
    await settle();
    expect(trigger.textContent).toBe('主脑模型');
    capabilities.modelItems = capabilities.modelItems.slice(0, 1);
    await settle();
    expect(trigger.textContent).toBe('默认模型');
    capabilities.modelItems = [];
    await settle();
    expect(trigger.textContent).toBe('暂无可用模型');
    expect(trigger.disabled).toBe(true);
  });

  it('旧版 models 只展示已授权编码，主脑默认模型不可用时选中第一项', async () => {
    mocks.capabilities.mockResolvedValue({
      data: { skills: [], subagents: [], models: ['first', 'second', 'first'] }
    });
    await mountWorkspace();
    const trigger = host.querySelector<HTMLButtonElement>('button[aria-label="选择模型"]')!;
    expect(trigger.textContent).toBe('first');
    trigger.click();
    await settle();
    expect([...host.querySelectorAll('[aria-label="选择模型选项"] strong')].map(item => item.textContent)).toEqual([
      'first',
      'second'
    ]);
  });

  it.each([{}, { models: [] }, { modelItems: [], models: ['deepseek-chat'] }])(
    '无授权模型时显示提示并阻止点击和回车创建会话或发送 %j',
    async permissions => {
      mocks.capabilities.mockResolvedValue({ data: { skills: [], subagents: [], ...permissions } });
      await mountWorkspace();
      expect(host.textContent).toContain('暂无可用模型，请联系管理员在「模型管理」中授权。');
      const trigger = host.querySelector<HTMLButtonElement>('button[aria-label="选择模型"]')!;
      expect(trigger.textContent).toBe('暂无可用模型');
      expect(trigger.disabled).toBe(true);
      host.querySelector<HTMLButtonElement>('.dsh-quick-tasks button')!.click();
      await settle();
      const textarea = host.querySelector('textarea')!;
      expect(textarea.value).not.toBe('');
      const send = host.querySelector<HTMLButtonElement>('button[aria-label="发送"]')!;
      expect(send.disabled).toBe(true);
      send.click();
      textarea.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
      await settle();
      expect(mocks.add).not.toHaveBeenCalled();
      expect(mocks.stream).not.toHaveBeenCalled();
    }
  );

  it('授权加载中不提前提示无权限，加载失败时停止发送并提示刷新', async () => {
    const pending = Promise.withResolvers();
    mocks.capabilities.mockReturnValueOnce(pending.promise);
    await mountWorkspace();
    expect(host.textContent).not.toContain('暂无可用模型');
    expect(host.querySelector<HTMLButtonElement>('button[aria-label="发送"]')?.disabled).toBe(true);
    pending.reject(new Error('加载失败'));
    await settle();
    expect(host.textContent).toContain('模型权限加载失败，请刷新页面重试。');
    expect(host.querySelector<HTMLButtonElement>('button[aria-label="发送"]')?.disabled).toBe(true);
    expect(mocks.stream).not.toHaveBeenCalled();
  });

  it('模型可选且透传，切换主 Agent 同步回该 Agent 的默认模型', async () => {
    mocks.capabilities.mockResolvedValue({
      data: { skills: [], subagents: [], models: ['deepseek-chat', 'deepseek-reasoner', 'qwen-plus'] }
    });
    mocks.available.mockResolvedValue({
      data: [
        { id: 'm1', agentName: '研发主脑', agentCode: 'dev', modelName: 'deepseek-chat' },
        { id: 'm2', agentName: '财务主脑', agentCode: 'finance', modelName: 'qwen-plus' }
      ]
    });
    mocks.add.mockImplementation(async data => ({
      data: { id: 's-' + data.mainAgentId, mainAgentId: data.mainAgentId, title: data.title }
    }));
    mocks.stream.mockImplementation(async (_data, receive) =>
      receive({ event: 'session.completed', data: { status: 'DONE' } })
    );
    await mountWorkspace();
    expect(host.querySelector('button[aria-label="选择模型"]')?.textContent).toContain('deepseek-chat');
    await pick('选择模型', 'deepseek-reasoner');
    const send = async () => {
      const textarea = host.querySelector('textarea')!;
      textarea.value = '测试';
      textarea.dispatchEvent(new Event('input', { bubbles: true }));
      await settle();
      (host.querySelector('button[aria-label="发送"]') as HTMLButtonElement).click();
      await settle();
    };
    await send();
    expect(mocks.stream.mock.calls[0][0].modelName).toBe('deepseek-reasoner');
    await pick('切换当前主 Agent', '财务主脑');
    expect(host.querySelector('button[aria-label="选择模型"]')?.textContent).toContain('qwen-plus');
    await send();
    expect(mocks.stream.mock.calls[1][0]).toMatchObject({ modelName: 'qwen-plus', sessionId: 's-m2' });
  });

  it('统一选择器覆盖工作区与执行权限，新建分组和只读模式实际生效', async () => {
    await mountWorkspace();
    expect(host.querySelector('.dsh-hero-headline > div > span')?.textContent).toBe('智能工作台');
    expect(host.querySelector('select')).toBeNull();
    await pick('新会话工作区', '新建工作区');
    expect(mocks.prompt).toHaveBeenCalled();
    expect(host.querySelector('button[aria-label="新会话工作区"]')?.textContent).toContain('已重命名会话');
    await pick('执行权限', '只读模式');
    expect(host.querySelector('button[aria-label="执行权限"] [data-icon="eye"]')).not.toBeNull();
    mocks.stream.mockImplementation(async (_data, receive) => receive({ event: 'session.completed', data: {} }));
    const textarea = host.querySelector('textarea')!;
    textarea.value = '只读分析';
    textarea.dispatchEvent(new Event('input', { bubbles: true }));
    await settle();
    (host.querySelector('button[aria-label="发送"]') as HTMLButtonElement).click();
    await settle();
    expect(mocks.stream.mock.calls[0][0].executionMode).toBe('READ_ONLY');
    expect(mocks.add.mock.calls[0][0].groupName).toBe('已重命名会话');
  });

  it('桌面折叠后展开控制只在 56px 左侧窄轨，含个人记忆的 SVG 控制位置与搜索交互正确', async () => {
    await mountWorkspace();
    (host.querySelector('button[aria-label="收起侧边栏"]') as HTMLButtonElement).click();
    await settle();
    expect(host.querySelector('main button[aria-label="展开侧边栏"]')).toBeNull();
    const sidebar = host.querySelector('.dsh-sidebar.is-collapsed')!;
    expect(
      [
        ...sidebar.querySelectorAll(
          ':scope > .dsh-brand-row button, :scope > .dsh-new-session, :scope > .dsh-rail-button'
        )
      ].map(button => button.querySelector('svg')?.getAttribute('data-icon'))
    ).toEqual(['sidebar-left', 'new', 'brain', 'folder-plus', 'search']);
    expect(sidebar.querySelector('img[alt=MaoMaoAgent]')).toBeNull();
    (sidebar.querySelector('button[aria-label="搜索个人会话"]') as HTMLButtonElement).click();
    await settle();
    expect(host.querySelector('.dsh-sidebar.is-collapsed')).toBeNull();
    expect(host.querySelector('input[aria-label="搜索个人会话"]')).not.toBeNull();
    expect(document.activeElement).toBe(host.querySelector('input[aria-label="搜索个人会话"]'));
  });

  it('执行任务使用受控 SVG 按钮，点外关闭，点击可定位轨迹详情', async () => {
    mocks.list.mockResolvedValue({
      data: { rows: [{ id: 's', mainAgentId: '1769000000000000010', title: '任务' }], total: 1 }
    });
    mocks.messages.mockResolvedValue({
      data: [{ id: 'a', sessionId: 's', role: 'ASSISTANT', content: '完成', status: 'DONE' }]
    });
    mocks.traces.mockResolvedValue({
      data: [
        {
          id: 't',
          sessionId: 's',
          messageId: 'a',
          spanType: 'SCRIPT',
          targetName: 'python report.py',
          status: 'SUCCESS'
        }
      ]
    });
    await mountWorkspace();
    (host.querySelector('.dsh-session-link') as HTMLButtonElement).click();
    await settle();
    const trigger = host.querySelector('button[aria-label="执行任务"]') as HTMLButtonElement;
    expect(trigger.querySelector('[data-icon=down]')).not.toBeNull();
    trigger.click();
    await settle();
    expect(host.querySelector('.dsh-task-popover')).not.toBeNull();
    document.body.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true }));
    await settle();
    expect(host.querySelector('.dsh-task-popover')).toBeNull();
    trigger.click();
    await settle();
    (host.querySelector('.dsh-task-popover button') as HTMLButtonElement).click();
    await settle();
    expect(host.querySelector('.dsh-task-popover')).toBeNull();
    expect(host.querySelector('.dsh-trajectory-detail')?.textContent).toContain('python report.py');
  });

  it('文件树隐藏默认三角，文件夹无斜杠并按文件类型显示 SVG', async () => {
    const files = ['doc.pdf', 'image.png', 'data.csv', 'main.ts', 'readme.md', 'archive.zip'].map(
      (fileName, index) => ({ id: String(index), sessionId: 's', fileName, direction: 'OUTPUT' as const })
    );
    app = createApp(SandboxFileTree, { nodes: sandboxFileTree(files), selectedId: '2' });
    app.mount(host);
    const headings = [...host.querySelectorAll('summary')];
    expect(headings.map(row => row.querySelector('span')?.textContent)).toEqual(['uploads', 'outputs']);
    expect(headings[0].querySelector('[data-icon=chevron]')).not.toBeNull();
    expect(headings[1].querySelector('[data-icon=folder-open]')).not.toBeNull();
    expect(
      [...host.querySelectorAll('.dsh-sandbox-tree > button > svg')].map(icon => icon.getAttribute('data-icon'))
    ).toEqual(['file-pdf', 'image', 'file-table', 'file-code', 'file-text', 'file']);
    expect(host.querySelector('button.selected')?.textContent).toContain('data.csv');
    const folder = headings[1].parentElement as HTMLDetailsElement;
    folder.open = false;
    folder.dispatchEvent(new Event('toggle'));
    await settle();
    expect(headings[1].querySelector('[data-icon=folder]')).not.toBeNull();
  });
});

describe('Phase 11C 延迟上传与会话并发', () => {
  const sessionA = { id: 'A', mainAgentId: '1769000000000000010', title: '会话 A' };
  const sessionB = { id: 'B', mainAgentId: '1769000000000000010', title: '会话 B' };

  it('本地校验空文件、200 MB 上限、同名和 100 个上限，移除后可重新选择', async () => {
    await mountWorkspace();
    await chooseFiles([new File([], 'empty.txt')]);
    expect(host.textContent).toContain('须非空');
    expect(host.querySelectorAll('.dsh-attachment-chip')).toHaveLength(0);
    const oversized = new File(['x'], 'large.txt');
    Object.defineProperty(oversized, 'size', { value: 200 * 1024 * 1024 + 1 });
    await chooseFiles([oversized]);
    expect(host.querySelectorAll('.dsh-attachment-chip')).toHaveLength(0);
    const file = new File(['x'], 'valid.txt');
    Object.defineProperty(file, 'size', { value: 200 * 1024 * 1024 });
    await chooseFiles([file]);
    await chooseFiles([file]);
    expect(host.textContent).toContain('不能同名');
    expect(host.querySelectorAll('.dsh-attachment-chip')).toHaveLength(1);
    host.querySelector<HTMLButtonElement>('button[aria-label="移除本轮附件 valid.txt"]')!.click();
    await settle();
    expect(host.querySelectorAll('.dsh-attachment-chip')).toHaveLength(0);
    await chooseFiles(Array.from({ length: 100 }, (_, i) => new File(['x'], `${i}.txt`)));
    await chooseFiles([file]);
    expect(host.textContent).toContain('最多选择 100 个');
    expect(host.querySelectorAll('.dsh-attachment-chip')).toHaveLength(100);
    expect(mocks.upload).not.toHaveBeenCalled();
    expect(mocks.add).not.toHaveBeenCalled();
  });

  it('拖入文件只暂存，@ 引用已有文件与本地附件共用计数和重名校验，发送包含所有 ID', async () => {
    const existing = { id: 'existing', sessionId: 'A', fileName: 'existing.csv', direction: 'INPUT' };
    mocks.list.mockResolvedValue({ data: { rows: [sessionA], total: 1 } });
    mocks.files.mockResolvedValue({ data: [existing] });
    mocks.upload.mockImplementation(async (sessionId, file) => ({
      data: { id: file.name, sessionId, fileName: file.name, direction: 'INPUT' }
    }));
    mocks.stream.mockResolvedValue(undefined);
    await mountWorkspace();
    await openSession('会话 A');
    await enterPrompt('@existing');
    host.querySelector<HTMLTextAreaElement>('textarea')!.dispatchEvent(new Event('click', { bubbles: true }));
    await settle();
    host.querySelector<HTMLButtonElement>('#dsh-input-trigger-list button')!.click();
    await settle();
    expect(host.querySelectorAll('.dsh-attachment-chip')).toHaveLength(1);
    await chooseFiles([new File(['x'], 'existing.csv')]);
    expect(host.textContent).toContain('不能同名');
    const drop = new Event('drop', { bubbles: true, cancelable: true });
    Object.defineProperty(drop, 'dataTransfer', { value: { files: [new File(['x'], 'local.csv')] } });
    host.querySelector('.dsh-input-card')!.dispatchEvent(drop);
    await settle();
    expect(mocks.upload).not.toHaveBeenCalled();
    expect(mocks.add).not.toHaveBeenCalled();
    expect(host.querySelectorAll('.dsh-attachment-chip')).toHaveLength(2);
    await enterPrompt('一起分析');
    host.querySelector<HTMLButtonElement>('button[aria-label="发送"]')!.click();
    await settle();
    expect(mocks.stream.mock.calls[0][0].fileIds).toEqual(['existing', 'local.csv']);
  });

  it('依次上传，失败保留文字和剩余附件，重试不重复上传已成功文件', async () => {
    const first = Promise.withResolvers<{ data: unknown }>();
    mocks.upload.mockReturnValueOnce(first.promise).mockRejectedValueOnce(new Error('网络断开'));
    mocks.stream.mockResolvedValue(undefined);
    await mountWorkspace();
    await chooseFiles([new File(['a'], 'a.txt'), new File(['b'], 'b.txt'), new File(['c'], 'c.txt')]);
    await enterPrompt('保留这份草稿');
    host.querySelector<HTMLButtonElement>('button[aria-label="发送"]')!.click();
    await settle();
    expect(mocks.upload).toHaveBeenCalledTimes(1);
    expect(mocks.stream).not.toHaveBeenCalled();
    expect(host.querySelector<HTMLButtonElement>('.dsh-new-session')!.disabled).toBe(false);
    expect(host.querySelector('textarea')!.disabled).toBe(true);
    expect(host.textContent).toContain('上传中');
    const firstOpts = mocks.upload.mock.calls[0][2] as {
      onProgress?: (p: { loaded: number; total: number; percent: number }) => void;
    };
    firstOpts.onProgress?.({ loaded: 64 * 1024 * 1024, total: 100 * 1024 * 1024, percent: 64 });
    await settle();
    expect(host.textContent).toContain('64%');
    expect(host.querySelector<HTMLElement>('.dsh-attachment-progress-bar')?.style.width).toBe('64%');
    firstOpts.onProgress?.({ loaded: 100 * 1024 * 1024, total: 100 * 1024 * 1024, percent: 100 });
    await settle();
    expect(host.textContent).toContain('正在写入存储');
    first.resolve({
      data: { id: 'uploaded-a', sessionId: '1769000000000000020', fileName: 'a.txt', direction: 'INPUT' }
    });
    await settle();
    expect(mocks.upload).toHaveBeenCalledTimes(2);
    expect(mocks.stream).not.toHaveBeenCalled();
    expect(host.querySelector('textarea')!.value).toBe('保留这份草稿');
    expect(host.querySelector('.dsh-attachment-chip.is-error')?.textContent).toContain('网络断开');
    expect(host.querySelectorAll('.dsh-attachment-chip')).toHaveLength(3);
    expect(host.querySelector('textarea')!.disabled).toBe(false);
    mocks.upload.mockImplementation(async (sessionId, file) => ({
      data: { id: file.name, sessionId, fileName: file.name, direction: 'INPUT' }
    }));
    host.querySelector<HTMLButtonElement>('button[aria-label="发送"]')!.click();
    await settle();
    expect(mocks.upload.mock.calls.map(call => call[1].name)).toEqual(['a.txt', 'b.txt', 'b.txt', 'c.txt']);
    expect(mocks.stream.mock.calls[0][0].fileIds).toEqual(['uploaded-a', 'b.txt', 'c.txt']);
  });

  it('上传期间切到历史会话，上传成功仍向原会话发送且不污染新草稿', async () => {
    mocks.list.mockResolvedValue({ data: { rows: [sessionA, sessionB], total: 2 } });
    const upload = Promise.withResolvers<{ data: unknown }>();
    mocks.upload.mockReturnValue(upload.promise);
    mocks.stream.mockResolvedValue(undefined);
    await mountWorkspace();
    await openSession('会话 A');
    await chooseFiles([new File(['x'], 'a.txt')]);
    await enterPrompt('会话 A 上传');
    host.querySelector<HTMLButtonElement>('button[aria-label="发送"]')!.click();
    await settle();
    await openSession('会话 B');
    expect(host.querySelector('textarea')!.value).toBe('');
    expect(host.querySelector('textarea')!.disabled).toBe(false);
    expect(host.querySelectorAll('.dsh-attachment-chip')).toHaveLength(0);
    await enterPrompt('会话 B 草稿');
    upload.resolve({ data: { id: 'uploaded', sessionId: 'A', fileName: 'a.txt', direction: 'INPUT' } });
    await settle();
    expect(mocks.stream.mock.calls[0][0]).toMatchObject({
      sessionId: 'A',
      prompt: '会话 A 上传',
      fileIds: ['uploaded']
    });
    expect(host.querySelector('textarea')!.value).toBe('会话 B 草稿');
    expect(host.querySelector('.dsh-session-item .is-unread')).not.toBeNull();
    await openSession('会话 A');
    expect(host.textContent).toContain('会话 A 上传');
    expect(host.querySelector('.is-unread')).toBeNull();
  });

  it('A 和 B 并发流式执行，后台接收轨迹与文件，切回不重载且停止只影响当前 A', async () => {
    mocks.list.mockResolvedValue({ data: { rows: [sessionA, sessionB], total: 2 } });
    const runs = new Map<string, { receive: (event: SseEvent) => void; signal: AbortSignal; finish: () => void }>();
    mocks.stream.mockImplementation(
      (request, receive, signal) =>
        new Promise<void>((resolve, reject) => {
          runs.set(request.sessionId, { receive, signal, finish: resolve });
          signal.addEventListener('abort', () => reject(new DOMException('Aborted', 'AbortError')));
        })
    );
    await mountWorkspace();
    await openSession('会话 A');
    await enterPrompt('运行 A');
    host.querySelector<HTMLButtonElement>('button[aria-label="发送"]')!.click();
    await settle();
    expect(host.querySelector('.dsh-session-item .is-running')?.getAttribute('title')).toBe('运行中');
    host.querySelector<HTMLButtonElement>('button[aria-label="会话操作"]')!.click();
    await settle();
    const menu = host.querySelector('.dsh-context-menu')!;
    expect(
      [...menu.querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent?.trim() === '重命名')!
        .disabled
    ).toBe(true);
    expect(menu.querySelector<HTMLButtonElement>('button.is-danger')!.disabled).toBe(true);
    host.querySelector<HTMLButtonElement>('.dsh-new-session')!.click();
    await settle();
    expect(host.querySelector('.dsh-hero-headline')).not.toBeNull();
    expect(host.querySelector('textarea')!.value).toBe('');
    await openSession('会话 B');
    await enterPrompt('运行 B');
    host.querySelector<HTMLButtonElement>('button[aria-label="发送"]')!.click();
    await settle();
    expect(runs.size).toBe(2);
    const runA = runs.get('A')!,
      runB = runs.get('B')!;
    runA.receive({ event: 'thinking.delta', data: { delta: '后台思考 A\n完整保留' } });
    runA.receive({ event: 'script.started', data: { spanId: 'script-a', command: 'python a.py' } });
    runA.receive({ event: 'assistant.delta', data: { delta: '后台回答 A' } });
    runA.receive({ event: 'file.output', data: { fileId: 'out-a', fileName: 'a.csv' } });
    runB.receive({ event: 'assistant.delta', data: { delta: '前台回答 B' } });
    await settle();
    expect(host.querySelector('[role=log]')?.textContent).toContain('前台回答 B');
    expect(host.querySelector('[role=log]')?.textContent).not.toContain('后台回答 A');
    expect(host.querySelector('.panel-open')).toBeNull();
    const historyCalls = mocks.messages.mock.calls.length;
    await openSession('会话 A');
    expect(mocks.messages.mock.calls.length).toBe(historyCalls);
    expect(host.querySelector('[role=log]')?.textContent).toContain('后台回答 A');
    expect(host.querySelector('[role=log]')?.textContent).toContain('后台思考 A');
    expect(host.querySelector('.panel-open')).toBeNull();
    expect(host.textContent).toContain('a.csv');
    expect(host.textContent).toContain('执行脚本');
    host.querySelector<HTMLButtonElement>('button[aria-label="停止生成"]')!.click();
    await settle();
    expect(runA.signal.aborted).toBe(true);
    expect(runB.signal.aborted).toBe(false);
    expect(mocks.cancel.mock.calls).toEqual([['A']]);
    runB.receive({ event: 'assistant.delta', data: { delta: '仍然继续' } });
    await openSession('会话 B');
    expect(host.querySelector('[role=log]')?.textContent).toContain('前台回答 B仍然继续');
    runB.finish();
    await settle();
  });

  it('A 在 Hero 后台完成刷新原会话文件并显示未读，切回保留结果并清除圆点', async () => {
    mocks.list.mockResolvedValue({ data: { rows: [sessionA], total: 1 } });
    const stream = Promise.withResolvers<void>();
    let receive!: (event: SseEvent) => void;
    mocks.stream.mockImplementation((_request, callback) => {
      receive = callback;
      return stream.promise;
    });
    await mountWorkspace();
    await openSession('会话 A');
    await enterPrompt('完成 A');
    host.querySelector<HTMLButtonElement>('button[aria-label="发送"]')!.click();
    await settle();
    host.querySelector<HTMLButtonElement>('.dsh-new-session')!.click();
    await settle();
    receive({ event: 'assistant.delta', data: { delta: 'A 的最终答案' } });
    receive({ event: 'file.output', data: { fileId: 'out', fileName: 'result.csv' } });
    receive({ event: 'session.completed', data: { messageId: 'done-a', status: 'DONE', stepCount: 2 } });
    mocks.files.mockResolvedValue({
      data: [{ id: 'out', sessionId: 'A', messageId: 'done-a', fileName: 'result.csv', direction: 'OUTPUT' }]
    });
    stream.resolve();
    await settle();
    expect(mocks.files).toHaveBeenLastCalledWith('A');
    expect(mocks.list.mock.calls.length).toBeGreaterThan(1);
    expect(host.querySelector('.dsh-session-status-dot.is-running')).toBeNull();
    expect(host.querySelector('.dsh-session-status-dot.is-unread')?.getAttribute('title')).toBe('已完成');
    expect(host.querySelector('.dsh-hero-headline')).not.toBeNull();
    const historyCalls = mocks.messages.mock.calls.length;
    await openSession('会话 A');
    expect(mocks.messages.mock.calls.length).toBe(historyCalls);
    expect(host.querySelector('[role=log]')?.textContent).toContain('A 的最终答案');
    expect(host.textContent).toContain('result.csv');
    expect(host.querySelector('.is-unread')).toBeNull();
    expect(host.querySelector('textarea')!.disabled).toBe(false);
  });

  it('创建会话时可自由新建并发送第二会话，先前创建结果不会抢占当前视图', async () => {
    const first = Promise.withResolvers<{ data: unknown }>();
    mocks.add.mockReturnValueOnce(first.promise).mockResolvedValueOnce({ data: sessionB });
    mocks.stream.mockResolvedValue(undefined);
    await mountWorkspace();
    await enterPrompt('创建中的 A');
    host.querySelector<HTMLButtonElement>('button[aria-label="发送"]')!.click();
    await settle();
    host.querySelector<HTMLButtonElement>('.dsh-new-session')!.click();
    await settle();
    await enterPrompt('新建 B');
    host.querySelector<HTMLButtonElement>('button[aria-label="发送"]')!.click();
    await settle();
    first.resolve({ data: sessionA });
    await settle();
    expect(mocks.add).toHaveBeenCalledTimes(2);
    expect(mocks.stream.mock.calls.map(call => [call[0].sessionId, call[0].prompt])).toEqual([
      ['B', '新建 B'],
      ['A', '创建中的 A']
    ]);
    expect(host.querySelector('[role=log]')?.textContent).toContain('新建 B');
    expect(host.querySelector('[role=log]')?.textContent).not.toContain('创建中的 A');
  });

  it('每会话草稿独立，后台上传失败保留 A 的文字、错误卡片和未传文件', async () => {
    mocks.list.mockResolvedValue({ data: { rows: [sessionA, sessionB], total: 2 } });
    const upload = Promise.withResolvers();
    mocks.upload.mockReturnValue(upload.promise);
    await mountWorkspace();
    await openSession('会话 A');
    await enterPrompt('A 草稿');
    await chooseFiles([new File(['a'], 'a.txt'), new File(['b'], 'b.txt')]);
    await openSession('会话 B');
    await enterPrompt('B 草稿');
    await chooseFiles([new File(['c'], 'c.txt')]);
    await openSession('会话 A');
    expect(host.querySelector('textarea')!.value).toBe('A 草稿');
    expect(host.querySelectorAll('.dsh-attachment-chip')).toHaveLength(2);
    host.querySelector<HTMLButtonElement>('button[aria-label="发送"]')!.click();
    await settle();
    await openSession('会话 B');
    upload.reject(new Error('A 上传失败'));
    await settle();
    expect(mocks.stream).not.toHaveBeenCalled();
    expect(host.querySelector('textarea')!.value).toBe('B 草稿');
    expect(host.querySelectorAll('.dsh-attachment-chip')).toHaveLength(1);
    expect(host.querySelector('.dsh-workspace-notice')).toBeNull();
    await openSession('会话 A');
    expect(host.querySelector('textarea')!.value).toBe('A 草稿');
    expect(host.querySelectorAll('.dsh-attachment-chip')).toHaveLength(2);
    expect(host.querySelector('.dsh-attachment-chip.is-error')?.textContent).toContain('A 上传失败');
    expect(host.querySelector('.dsh-workspace-notice')?.textContent).toContain('A 上传失败');
    host.querySelector<HTMLButtonElement>('button[aria-label="移除本轮附件 a.txt"]')!.click();
    await settle();
    expect(host.querySelectorAll('.dsh-attachment-chip')).toHaveLength(1);
  });

  it('停止上传只作用于该会话，已传文件仍可引用，后续附件不上传且不发起流式请求', async () => {
    const upload = Promise.withResolvers<{ data: unknown }>();
    mocks.upload.mockReturnValue(upload.promise);
    await mountWorkspace();
    await enterPrompt('暂停上传');
    await chooseFiles([new File(['a'], 'a.txt'), new File(['b'], 'b.txt')]);
    host.querySelector<HTMLButtonElement>('button[aria-label="发送"]')!.click();
    await settle();
    host.querySelector<HTMLButtonElement>('button[aria-label="停止生成"]')!.click();
    await settle();
    upload.resolve({ data: { id: 'a', sessionId: '1769000000000000020', fileName: 'a.txt', direction: 'INPUT' } });
    await settle();
    expect(mocks.cancel).toHaveBeenCalledWith('1769000000000000020');
    expect(mocks.upload).toHaveBeenCalledTimes(1);
    expect(mocks.stream).not.toHaveBeenCalled();
    expect(host.querySelector('textarea')!.value).toBe('暂停上传');
    expect(host.querySelector('textarea')!.disabled).toBe(false);
    expect(host.querySelectorAll('.dsh-attachment-chip')).toHaveLength(2);
    expect(host.querySelectorAll('.dsh-attachment-chip')[1].textContent).toContain('待发送');
  });

  it('后台 session.error 保留原会话的部分输出、失败轨迹及文件消息映射', async () => {
    mocks.list.mockResolvedValue({ data: { rows: [sessionA, sessionB], total: 2 } });
    const stream = Promise.withResolvers<void>();
    let receive!: (event: SseEvent) => void;
    mocks.stream.mockImplementation((_request, callback) => {
      receive = callback;
      return stream.promise;
    });
    await mountWorkspace();
    await openSession('会话 A');
    await enterPrompt('测试后台失败');
    host.querySelector<HTMLButtonElement>('button[aria-label="发送"]')!.click();
    await settle();
    await openSession('会话 B');
    receive({ event: 'assistant.delta', data: { delta: '保留部分输出' } });
    receive({ event: 'script.started', data: { spanId: 'err-script', command: 'python err.py' } });
    receive({ event: 'session.error', data: { messageId: 'failed-a', message: '工具执行失败' } });
    stream.resolve();
    await settle();
    expect(host.querySelector('[role=log]')?.textContent || '').not.toContain('保留部分输出');
    expect(host.querySelector('.is-unread')).not.toBeNull();
    await openSession('会话 A');
    expect(host.querySelector('[role=log]')?.textContent).toContain('保留部分输出');
    expect(host.querySelector('[role=log]')?.textContent).toContain('工具执行失败');
    expect(host.querySelector('[data-message-id="failed-a"]')).not.toBeNull();
    expect(host.querySelector('.is-unread')).toBeNull();
  });
});

describe('对话内只读用户确认记录', () => {
  for (const readonly of [false, true]) {
    for (const skipped of [false, true]) {
      it.each(['live', 'history'])('%s 显示确认记录，readonly=' + readonly + '，skipped=' + skipped, async source => {
        const questions = [
          { id: 'language', header: '语言', question: '目标语言？' },
          { id: 'format', question: '格式要求？' },
          { id: 'extra', header: '其他', question: '其他要求？' }
        ];
        const answers = skipped ? [] : [
          { id: 'format', selected: [], custom: '保留原始表格\n包含备注' },
          { id: 'language', selected: ['中文', '英文'], custom: '双语对照' }
        ];
        const intro = '收到！我想先确认几个关键信息：';
        const followUp = '明白了，现在开始执行分析。';
        const fullContent = `${intro}\n\n${followUp}`;
        const contentOffset = `${intro}\n\n`.length;
        const message = reactive<WorkspaceMessage>({
          id: 'a', sessionId: 's', role: 'ASSISTANT', status: 'RUNNING', content: source === 'history' ? fullContent : intro + '\n\n', thinking: '先分析', traces: []
        });
        if (source === 'history') message.traces.push(historyTrace({
          id: 'q', sessionId: 's', spanId: 'q', spanType: 'TOOL', targetName: 'ask_user_question', status: 'SUCCESS',
          metaJson: JSON.stringify({ questions, answers, skipped, contentOffset })
        }));
        else {
          applyExecutionEvent(message, { event: 'tool.started', data: { spanId: 'q', toolName: 'ask_user_question' } });
          applyExecutionEvent(message, { event: 'user.question', data: { spanId: 'q', questionId: 'request', questions } });
        }
        app = createApp({ render: () => h(ConversationMessage, { message, artifacts: [], disabled: readonly, readonly }) });
        app.mount(host);
        if (source === 'live') {
          expect(host.querySelector('.dsh-question-record')).toBeNull();
          applyExecutionEvent(message, { event: 'tool.completed', data: {
            spanId: 'q', toolName: 'ask_user_question', status: 'SUCCESS', questions, answers, skipped, contentOffset
          } });
          message.content = fullContent;
        }
        applyExecutionEvent(message, { event: 'todo.updated', data: {
          spanId: 'todo', todos: [{ content: '完成任务', status: 'in_progress' }]
        } });
        await settle();
        expect(host.querySelectorAll('.dsh-question-record')).toHaveLength(1);
        expect(host.querySelectorAll('.dsh-process-flow .dsh-tool-row')).toHaveLength(0);
        expect(host.querySelector('.dsh-process-flow')?.textContent).not.toContain('用户确认');
        // 确认气泡按 contentOffset 精准插在「提问前文」与「确认后继续执行文本」之间
        const markdownBlocks = [...host.querySelectorAll('.message-markdown')];
        expect(markdownBlocks).toHaveLength(2);
        expect(markdownBlocks[0].textContent).toContain(intro);
        expect(markdownBlocks[1].textContent).toContain(followUp);
        const children = [...host.querySelector('.dsh-assistant-row')!.children];
        const qIndex = children.indexOf(host.querySelector('.dsh-turn-question-record')!);
        expect(children.indexOf(markdownBlocks[0])).toBeLessThan(qIndex);
        expect(qIndex).toBeLessThan(children.indexOf(markdownBlocks[1]));
        expect(host.querySelector('.dsh-question-record input, .dsh-question-record textarea')).toBeNull();
        if (skipped) {
          expect(host.querySelector('.dsh-question-record')?.textContent).toContain('已跳过确认 · 按默认方案继续');
          expect(host.querySelector('.dsh-qrec-body')).toBeNull();
        } else {
          expect(host.querySelector('.dsh-qrec-eyebrow')?.textContent).toContain('已确认');
          expect([...host.querySelectorAll('.dsh-qrec-chip')].map(chip => chip.textContent)).toEqual(['中文', '英文']);
          const rows = host.querySelectorAll('.dsh-qrec-row');
          expect(rows[0].querySelector('dt')?.getAttribute('title')).toBe('目标语言？');
          expect(rows[0].textContent).toContain('语言');
          expect(rows[0].querySelector('.dsh-qrec-custom')?.textContent).toBe('补充：双语对照');
          expect(rows[1].querySelector('.dsh-qrec-custom')?.textContent).toBe('补充：保留原始表格\n包含备注');
          expect(rows[2].textContent).toContain('未选择');
        }
        expect(projectTrajectory([message]).filter(record => record.meta?.spanType === 'QUESTION')).toHaveLength(1);
      });
    }
  }

  it('多个旧记录仅有回答时按 id 回退，未回答的问题仍留在执行步骤', async () => {
    const message: WorkspaceMessage = {
      id: 'a', sessionId: 's', role: 'ASSISTANT', status: 'RUNNING', traces: [
        { key: 'old', kind: 'TOOL', title: 'ask_user_question', status: 'SUCCESS', meta: {
          answers: [{ id: 'legacy-id', selected: ['旧版选择'], custom: '旧版自定义' }]
        } },
        { key: 'skip', kind: 'QUESTION', title: '用户确认', status: 'SUCCESS', meta: { skipped: true } },
        { key: 'pending', kind: 'QUESTION', title: '待确认问题', status: 'RUNNING', meta: { questions: [] } }
      ]
    };
    app = createApp({ render: () => h(ConversationMessage, { message, artifacts: [], disabled: false, readonly: true }) });
    app.mount(host);
    expect(host.querySelectorAll('.dsh-question-record')).toHaveLength(2);
    expect(host.querySelector('.dsh-qrec-row dt')?.textContent).toBe('legacy-id');
    expect(host.querySelector('.dsh-qrec-chip')?.textContent).toBe('旧版选择');
    expect(host.querySelector('.dsh-qrec-custom')?.textContent).toBe('补充：旧版自定义');
    expect(host.querySelector('.dsh-process-flow')?.textContent).toContain('待确认问题');
  });
});

describe('实机对比细节回归', () => {
  it.each(['live', 'history'])('压缩记录在 %s 工具行及轨迹中显示中文标题和 token 缩减摘要', async source => {
    const message: WorkspaceMessage = { id: 'a', sessionId: 's', role: 'ASSISTANT', traces: [] };
    const data = { spanId: 'compact', compactedMessages: 24, originalTokens: 42000, compactedTokens: 6000 };
    if (source === 'live') applyExecutionEvent(message, { event: 'context.compacted', data });
    else
      message.traces.push(historyTrace({
        id: 'c',
        sessionId: 's',
        spanType: 'COMPACTION',
        spanId: 'compact',
        outputSummary: 'recorded',
        metaJson: JSON.stringify(data)
      }));
    app = createApp({
      render: () => h('div', [
        h(ToolRow, { trace: message.traces[0] }),
        h(TrajectoryView, { records: projectTrajectory([message]) })
      ])
    });
    app.mount(host);
    expect(host.querySelector('.dsh-disclosure-title')?.textContent).toBe('上下文自动压缩');
    expect(host.querySelector('.dsh-disclosure-summary')?.textContent).toContain('24 条消息：约 42000 → 6000 tokens');
    expect(host.querySelector('.dsh-disclosure-summary')?.textContent).not.toContain('上下文自动压缩');
    expect(host.querySelector('.dsh-tool-row.is-compaction')).not.toBeNull();
    expect(host.querySelector('.dsh-trace-state')?.textContent?.trim()).toBe('完成');
    const row = [...host.querySelectorAll<HTMLButtonElement>('.dsh-ledger-row')].find(
      button => button.textContent?.includes('上下文自动压缩')
    )!;
    expect(row.textContent).toContain('42000 → 6000 tokens');
    row.click();
    await settle();
    const detail = host.querySelector('.dsh-trajectory-detail')!;
    expect(detail.textContent).toContain('24 条');
    expect(detail.textContent).toContain('42000 / 6000 tokens');
    (host.querySelector('.dsh-disclosure') as HTMLButtonElement).click();
    await settle();
    expect(host.querySelector('.dsh-tool-details')?.textContent).toContain('已自动压缩早期上下文');
    expect(host.textContent).not.toContain('recorded');
  });

  it.each([
    [4, true, '已注入压缩摘要', '已注入'],
    [0, false, '未注入压缩摘要', '未注入']
  ])('历史注入摘要和详情显示 %s 条消息与摘要状态 %s', async (historyCount, hasCompactedSummary, summary, status) => {
    const message: WorkspaceMessage = { id: 'a', sessionId: 's', role: 'ASSISTANT', traces: [] };
    applyExecutionEvent(message, {
      event: 'context.injected',
      data: { spanId: 'ctx', historyCount, hasCompactedSummary, summary: '系统与技能'.repeat(30) }
    });
    app = createApp({
      render: () => h('div', [
        h(ToolRow, { trace: message.traces[0] }),
        h(TrajectoryView, { records: projectTrajectory([message]) })
      ])
    });
    app.mount(host);
    expect(host.querySelector('.dsh-disclosure-summary')?.textContent).toContain(`历史消息 ${historyCount} 条`);
    expect(host.querySelector('.dsh-disclosure-summary')?.textContent).toContain(summary);
    const row = [...host.querySelectorAll<HTMLButtonElement>('.dsh-ledger-row')].find(
      button => button.textContent?.includes(`历史消息 ${historyCount} 条`)
    )!;
    expect(row.textContent).toContain(summary);
    row.click();
    await settle();
    const detail = host.querySelector('.dsh-trajectory-detail')!;
    const values = [...detail.querySelectorAll('dd')].map(item => item.textContent);
    expect(values).toContain(`${historyCount} 条`);
    expect(values).toContain(status);
    expect(detail.querySelector('pre')?.textContent).toContain(summary);
  });

  it('Hero 两个输入下拉向下展开，贴底状态都向上展开', async () => {
    const state = reactive({ hero: true });
    app = createApp({
      render: () =>
        h(InputBar, {
          modelValue: '',
          agents: [],
          agentId: 'm',
          attachments: [],
          disabled: false,
          running: false,
          stopping: false,
          uploading: 0,
          hero: state.hero,
          capabilities: { skills: [], subagents: [], models: ['Qwen'] },
          modelName: 'Qwen'
        })
    });
    app.mount(host);
    for (const hero of [true, false]) {
      state.hero = hero;
      await settle();
      for (const label of ['执行权限', '选择模型']) {
        const trigger = host.querySelector('button[aria-label="' + label + '"]') as HTMLButtonElement;
        trigger.closest<HTMLElement>('.dsh-select')!.getBoundingClientRect = () =>
          ({ top: 400, bottom: 428, left: 100, right: 200, width: 100, height: 28 }) as DOMRect;
        trigger.click();
        await settle();
        const menu = host.querySelector('[role=listbox]') as HTMLElement;
        expect(hero ? menu.style.top : menu.style.bottom).toBe(hero ? '434px' : window.innerHeight - 400 + 6 + 'px');
        expect(hero ? menu.style.bottom : menu.style.top).toBe('');
        document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
        await settle();
      }
    }
  });

  it.each([
    ['file_list', '列出文件'],
    ['file_read', '读取文件'],
    ['file_write', '写入文件'],
    ['file_edit', '编辑文件'],
    ['file_delete', '删除文件'],
    ['file_presign', '签发临时链接'],
    ['unknown', '文件操作']
  ])('文件工具 %s 使用准确标签 %s', async (toolName, label) => {
    app = createApp(ToolRow, {
      trace: { key: 'file', kind: 'FILE', title: toolName, meta: { toolName }, status: 'RUNNING' }
    });
    app.mount(host);
    expect(host.querySelector('.dsh-disclosure-title')?.textContent).toBe(label);
  });

  it('折叠工具行显示具体 MCP 工具名与实时进度摘要，更新时无需展开', async () => {
    const trace = reactive({
      key: 'mcp',
      kind: 'MCP',
      title: 'doc-parser / get_translation_status',
      summary: 'doc-parser / get_translation_status · 状态: running · 阶段: 翻译第 3 页',
      status: 'RUNNING'
    });
    app = createApp(ToolRow, { trace });
    app.mount(host);
    expect(host.querySelector('.dsh-disclosure')?.getAttribute('aria-expanded')).toBe('false');
    expect(host.querySelector('.dsh-disclosure-summary')?.textContent).toContain(trace.title);
    expect(host.querySelector('.dsh-disclosure-detail')?.textContent?.trim()).toBe(
      '· 状态: running · 阶段: 翻译第 3 页'
    );
    expect(host.querySelector('.dsh-tool-details')).toBeNull();
    trace.summary = '状态: running · 阶段: 翻译第 4 页';
    await settle();
    expect(host.querySelector('.dsh-disclosure-detail')?.textContent).toContain('翻译第 4 页');
  });

  it.each([
    ['recorded', ''],
    ['ok', ''],
    ['doc-parser / get_translation_status', ''],
    ['{"spanId":"mcp","durationMs":10}', ''],
    ['{"status":"ok"}', ''],
    ['{"content":[{"type":"text","text":"{broken"}]}', ''],
    ['{"status":"running","stage":"翻译第 3 页","progress":"30%"}', '状态: running · 阶段: 翻译第 3 页 · 进度: 30%'],
    ['{"状态":"running","阶段":"翻译第 3 页","进度":0}', '状态: running · 阶段: 翻译第 3 页 · 进度: 0'],
    [
      JSON.stringify({ content: [{ type: 'text', text: '{"status":"running","phase":"解析中","progress":15}' }] }),
      '状态: running · 阶段: 解析中 · 进度: 15'
    ],
    [JSON.stringify({ structuredContent: { data: { stage: '翻译第 3 页' } } }), '阶段: 翻译第 3 页'],
    ['摘要'.repeat(50), '摘要'.repeat(40)]
  ])('折叠工具摘要提炼 %s', async (summary, expected) => {
    app = createApp(ToolRow, {
      trace: { key: 'mcp', kind: 'MCP', title: 'doc-parser / get_translation_status', summary }
    });
    app.mount(host);
    const detail = host.querySelector('.dsh-disclosure-detail');
    if (expected) expect(detail?.textContent?.trim()).toBe('· ' + expected);
    else expect(detail).toBeNull();
  });

  it('运行中 stepCount 为零时，回合摘要和统计条都按模型序号兜底', async () => {
    const message = reactive({
      id: 'a',
      sessionId: 's',
      role: 'ASSISTANT',
      status: 'RUNNING',
      stepCount: 0,
      traces: [
        { key: 'm1', kind: 'MODEL', title: '第一步', meta: { stepIndex: 1 } },
        { key: 'm4', kind: 'MODEL', title: '第四步', meta: { stepIndex: 4 } },
        { key: 'f', kind: 'FILE', title: 'file_list' },
        { key: 's', kind: 'SKILL', title: '技能' }
      ]
    });
    app = createApp({
      render: () =>
        h('div', [
          h(ConversationMessage, { message, artifacts: [], disabled: false }),
          h(ComposerStatsDock, { messages: [message] })
        ])
    });
    app.mount(host);
    expect(host.querySelector('.dsh-turn-process-toggle')?.textContent).toContain('正在执行，共 4 步');
    expect(host.querySelector('.dsh-stats-dock')?.textContent).toContain('0 轮 4 步');
    message.stepCount = 7;
    await settle();
    expect(host.querySelector('.dsh-turn-process-toggle')?.textContent).toContain('共 7 步');
    expect(host.querySelector('.dsh-stats-dock')?.textContent).toContain('0 轮 7 步');
  });

  it('流式输出时用户轻微向上滚轮、拖动滚动条、触摸或按键均立即解除跟随，仅滚回底部或点击返回底部才恢复', () => {
    const scrollTo = vi.fn();
    const el = { scrollTop: 0, scrollHeight: 2000, clientHeight: 600, scrollTo };
    const follow = new WorkspaceScrollFollow();

    // 初始流式输出追到底部
    expect(follow.scrollToBottom(el, false)).toBe(true);
    expect(el.scrollTop).toBe(1400);

    // 1. 滚轮轻微向上（哪怕 10px，仍在旧 100px 阈值内）立即解除跟随，不再被后续流式输出拉回底部
    expect(follow.onWheel(-10, el)).toBe(false);
    el.scrollTop = 1360;
    expect(follow.onScroll(el)).toBe(false);
    el.scrollHeight = 2300;
    expect(follow.scrollToBottom(el, false)).toBe(false);
    expect(el.scrollTop).toBe(1360);

    // 2. 用户滚回距离底部 <=24px 时自动恢复跟随
    el.scrollTop = 1690;
    expect(follow.onScroll(el)).toBe(true);
    el.scrollHeight = 2500;
    expect(follow.scrollToBottom(el, false)).toBe(true);
    expect(el.scrollTop).toBe(1900);

    // 3. 拖动滚动条向上移动 30px（无 wheel 事件）同样立即解除跟随
    el.scrollTop = 1870;
    expect(follow.onScroll(el)).toBe(false);
    expect(follow.scrollToBottom(el, false)).toBe(false);

    // 4. 点击「返回底部」触发平滑滚动，中途向上滚轮可打断平滑动画
    follow.engage(el);
    expect(follow.scrollToBottom(el, true)).toBe(true);
    expect(scrollTo).toHaveBeenCalledWith({ top: 1900, behavior: 'smooth' });
    el.scrollTop = 1600;
    expect(follow.onWheel(-20, el)).toBe(false);
    expect(scrollTo).toHaveBeenLastCalledWith({ top: 1600, behavior: 'instant' });

    // 5. 触屏下拉与键盘 PageUp 立即解除跟随
    follow.engage(el);
    follow.onTouchStart(200);
    expect(follow.onTouchMove(220, el)).toBe(false);
    follow.onTouchEnd();
    follow.engage(el);
    expect(follow.onKeydown('PageUp', el)).toBe(false);
  });
});
