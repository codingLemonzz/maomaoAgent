import { readFileSync } from 'node:fs';
import postcss from 'postcss';
// @vitest-environment happy-dom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, reactive, type App, type Component } from 'vue';
import { createMemoryHistory, createRouter } from 'vue-router';
import type { WorkspaceMessage } from '@/views/multiAgent/workspace/types';
import type { UserMemory, UserMemoryAudit, UserMemorySetting } from '../memory';
import type { Session, SseEvent } from '../types';

const mocks = vi.hoisted(() => ({
  request: vi.fn(),
  confirm: vi.fn(),
  stream: vi.fn(),
  addSession: vi.fn(),
  items: [] as UserMemory[],
  audits: [] as UserMemoryAudit[],
  sessions: [] as Session[],
  setting: { memoryEnabled: '1', autoExtractEnabled: '1', maxCoreItems: 25 } as UserMemorySetting,
  messages: vi.fn(),
  traces: vi.fn(),
  getSession: vi.fn(),
  subscribe: vi.fn()
}));
vi.mock('@/utils/request', () => ({ default: mocks.request }));
vi.mock('element-plus', () => ({
  ElMessageBox: { confirm: mocks.confirm },
  ElMessage: { error: vi.fn(), success: vi.fn() }
}));
vi.mock('@/store/modules/user', () => ({
  useUserStore: () => ({
    userId: 'user-1',
    nickname: '测试员工',
    avatar: '',
    permissions: ['multiAgent:session:use'],
    roles: ['employee']
  })
}));
vi.mock('@/store/modules/permission', () => ({ usePermissionStore: () => ({ topbarRouters: [] }) }));
vi.mock('@/api/multiAgent/agent', () => ({
  listAvailableMain: vi.fn().mockResolvedValue({
    data: [{ id: 'agent-1', agentName: '企业主脑', agentCode: 'main', modelName: 'Qwen' }]
  })
}));
vi.mock('@/api/multiAgent/session', () => ({
  list: vi.fn(async () => ({ data: { rows: [...mocks.sessions], total: mocks.sessions.length } })),
  get: mocks.getSession,
  add: mocks.addSession,
  getCapabilities: vi.fn().mockResolvedValue({ data: { skills: [], subagents: [], models: ['Qwen'] } }),
  listFiles: vi.fn().mockResolvedValue({ data: [] }),
  listMessages: mocks.messages,
  listTraces: mocks.traces,
  chatStream: mocks.stream,
  subscribeStream: mocks.subscribe,
  downloadFile: vi.fn()
}));

import ConversationMessage from '@/views/multiAgent/workspace/components/ConversationMessage.vue';
import MemoryDrawer from '@/views/multiAgent/workspace/components/MemoryDrawer.vue';
import WorkspaceSidebar from '@/views/multiAgent/workspace/components/WorkspaceSidebar.vue';
import Workspace from '@/views/multiAgent/workspace/index.vue';
import { applyExecutionEvent, historyTrace } from '@/views/multiAgent/workspace/trajectory';
import * as api from '../memory';

const id = '1769000000000000011',
  auditId = '1769000000000000099';
const mounted: Array<{ app: App; root: HTMLElement }> = [];
async function settle() {
  for (let i = 0; i < 12; i++) {
    await Promise.resolve();
    await nextTick();
  }
}
async function mount(component: Component, props: Record<string, unknown> = {}) {
  const root = document.createElement('div');
  root.className = 'dsh-workspace-root';
  document.body.append(root);
  const app = createApp({ render: () => h(component, props) });
  mounted.push({ app, root });
  app.mount(root);
  await settle();
  return root;
}
async function mountWorkspace() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/workspace', component: Workspace }]
  });
  await router.push('/workspace');
  const root = document.createElement('div');
  document.body.append(root);
  const app = createApp({ template: '<router-view />' });
  app.use(router);
  mounted.push({ app, root });
  app.mount(root);
  await settle();
  return root;
}
async function click(root: ParentNode, text: string) {
  const button = [...root.querySelectorAll<HTMLButtonElement>('button')].find(
    item => item.textContent?.trim() === text
  );
  expect(button, text).toBeTruthy();
  button!.click();
  await settle();
}
async function input(root: ParentNode, label: string, value: string) {
  const element = root.querySelector<HTMLInputElement | HTMLTextAreaElement>(`[aria-label="${label}"]`)!;
  element.value = value;
  element.dispatchEvent(new Event('input', { bubbles: true }));
  await settle();
}
async function pick(root: ParentNode, label: string, text: string) {
  root.querySelector<HTMLButtonElement>(`button[aria-label="${label}"]`)!.click();
  await settle();
  const options = root.querySelector(`[role="listbox"][aria-label="${label}选项"]`)!;
  const option = [...options.querySelectorAll<HTMLButtonElement>('[role="option"]')].find(
    item => item.querySelector('strong')?.textContent === text
  )!;
  option.click();
  await settle();
}

beforeEach(() => {
  vi.clearAllMocks();
  for (const value of Object.values(mocks)) if (vi.isMockFunction(value)) value.mockReset();
  localStorage.clear();
  sessionStorage.clear();
  mocks.items = [
    {
      id,
      content: '输出表格默认带中文表头和汇总行',
      category: 'PREFERENCE',
      tier: 'CORE',
      pinned: '0',
      status: '0',
      keywords: '表格 table',
      sourceType: 'AGENT_TOOL',
      hitCount: 7
    },
    {
      id: '1769000000000000012',
      content: '长期参与研发项目',
      category: 'PROJECT',
      tier: 'ARCHIVAL',
      pinned: '1',
      status: '0',
      sourceType: 'AUTO_EXTRACT'
    }
  ];
  mocks.audits = [
    {
      id: auditId,
      memoryId: id,
      action: 'UPDATE',
      sourceType: 'AGENT_TOOL',
      beforeContent: '旧偏好',
      afterContent: '新偏好',
      beforeCategory: 'FACT',
      afterCategory: 'PREFERENCE',
      beforeTier: 'ARCHIVAL',
      afterTier: 'CORE',
      reason: '用户明确更新',
      createTime: '2026-12-21 10:00:00'
    }
  ];
  mocks.setting = { memoryEnabled: '1', autoExtractEnabled: '1', maxCoreItems: 25 };
  mocks.sessions = [];
  mocks.confirm.mockResolvedValue('confirm');
  mocks.messages.mockResolvedValue({ data: [] });
  mocks.traces.mockResolvedValue({ data: [] });
  mocks.getSession.mockImplementation(async () => ({ data: mocks.sessions[0] }));
  mocks.stream.mockImplementation(() => new Promise<void>(() => {}));
  mocks.subscribe.mockImplementation(() => new Promise<void>(() => {}));
  mocks.addSession.mockImplementation(async data => {
    const session = { ...data, id: 'new-session' };
    mocks.sessions.push(session);
    return { data: session };
  });
  mocks.request.mockImplementation(async ({ url, method, data }) => {
    if (url === '/multiAgent/memory/list') return { data: mocks.items.map(item => ({ ...item })) };
    if (url === '/multiAgent/memory/audits') return { data: mocks.audits.map(item => ({ ...item })) };
    if (url === '/multiAgent/memory/setting') {
      if (method === 'put') mocks.setting = { ...data };
      return { data: { ...mocks.setting } };
    }
    if (url === '/multiAgent/memory' && method === 'post')
      mocks.items.push({ ...data, id: 'new-memory', sourceType: 'MANUAL' });
    else if (url === '/multiAgent/memory' && method === 'put') {
      const index = mocks.items.findIndex(item => item.id === data.id);
      mocks.items[index] = { ...mocks.items[index], ...data };
    } else if (url.endsWith('/pin')) {
      const item = mocks.items.find(item => url === `/multiAgent/memory/${item.id}/pin`)!;
      item.pinned = item.pinned === '1' ? '0' : '1';
      if (item.pinned === '1') item.tier = 'CORE';
    } else if (url === '/multiAgent/memory/clear') mocks.items = [];
    else if (url === `/multiAgent/memory/audits/${auditId}/rollback`) mocks.items[0].content = '旧偏好';
    else if (method === 'delete') mocks.items = mocks.items.filter(item => url !== `/multiAgent/memory/${item.id}`);
    return { data: undefined };
  });
});
afterEach(() => {
  for (const { app, root } of mounted.splice(0).toReversed()) {
    app.unmount();
    root.remove();
  }
});

describe('个人记忆 REST 契约', () => {
  it('覆盖全部接口、筛选参数和字符串 ID，正文写入不缓存到 sessionStorage', async () => {
    const query = { category: 'PREFERENCE', tier: 'CORE', keyword: '表格', status: '0' } as const;
    const form = { content: '简洁回复', category: 'PREFERENCE', tier: 'CORE', pinned: '0', status: '0' } as const;
    await api.list(query);
    await api.add(form);
    await api.update({ ...form, id });
    await api.pin(id);
    await api.remove(id);
    await api.clear();
    await api.getSetting();
    await api.updateSetting(mocks.setting);
    await api.audits();
    // 独立断言 URL，避免模拟业务操作依赖已清空的记忆。
    mocks.request.mockResolvedValueOnce({});
    await api.rollback(auditId);
    expect(mocks.request.mock.calls.map(([config]) => [config.method, config.url])).toEqual([
      ['get', '/multiAgent/memory/list'],
      ['post', '/multiAgent/memory'],
      ['put', '/multiAgent/memory'],
      ['put', `/multiAgent/memory/${id}/pin`],
      ['delete', `/multiAgent/memory/${id}`],
      ['delete', '/multiAgent/memory/clear'],
      ['get', '/multiAgent/memory/setting'],
      ['put', '/multiAgent/memory/setting'],
      ['get', '/multiAgent/memory/audits'],
      ['post', `/multiAgent/memory/audits/${auditId}/rollback`]
    ]);
    expect(mocks.request.mock.calls[0][0].params).toEqual(query);
    expect(mocks.request.mock.calls[1][0]).toMatchObject({ data: form, headers: { repeatSubmit: false } });
    expect(mocks.request.mock.calls[2][0]).toMatchObject({ data: { ...form, id }, headers: { repeatSubmit: false } });
    expect(mocks.request.mock.calls[7][0].data).toEqual(mocks.setting);
  });
});

describe('MemoryDrawer 个人记忆管理', () => {
  it('展示来源、分类、层级、命中次数、置顶排序和总数', async () => {
    const count = vi.fn();
    const root = await mount(MemoryDrawer, { onCount: count });
    expect(count).toHaveBeenLastCalledWith(2);
    expect(root.querySelectorAll('.dsh-memory-card')[0].textContent).toContain('研发项目');
    expect(root.textContent).toContain('对话记住');
    expect(root.textContent).toContain('自动学习');
    expect(root.textContent).toContain('核心常驻');
    expect(root.textContent).toContain('命中 7 次');
  });
  it('实时保存两个开关，关闭总开关后禁用自动学习，保留核心配额', async () => {
    const root = await mount(MemoryDrawer);
    const memory = root.querySelector<HTMLButtonElement>('[aria-label="启用个人记忆"]')!;
    const learning = root.querySelector<HTMLButtonElement>('[aria-label="对话后自动学习"]')!;
    learning.click();
    await settle();
    expect(mocks.setting).toEqual({ memoryEnabled: '1', autoExtractEnabled: '0', maxCoreItems: 25 });
    memory.click();
    await settle();
    expect(memory.getAttribute('aria-checked')).toBe('false');
    expect(learning.disabled).toBe(true);
    memory.click();
    await settle();
    learning.click();
    await settle();
    expect(mocks.setting).toEqual({ memoryEnabled: '1', autoExtractEnabled: '1', maxCoreItems: 25 });
  });
  it('开关保存失败保留原值并显示可重试错误', async () => {
    const root = await mount(MemoryDrawer);
    mocks.request.mockRejectedValueOnce(new Error('设置保存失败'));
    const toggle = root.querySelector<HTMLButtonElement>('[aria-label="启用个人记忆"]')!;
    toggle.click();
    await settle();
    expect(toggle.getAttribute('aria-checked')).toBe('true');
    expect(root.querySelector('[role=alert]')?.textContent).toContain('设置保存失败');
    toggle.click();
    await settle();
    expect(toggle.getAttribute('aria-checked')).toBe('false');
  });
  it('内容、关键词、分类、层级组合筛选，不影响总数', async () => {
    const root = await mount(MemoryDrawer);
    await input(root, '搜索个人记忆', 'TABLE');
    expect(root.querySelectorAll('.dsh-memory-card')).toHaveLength(1);
    await pick(root, '记忆分类筛选', '项目');
    expect(root.querySelectorAll('.dsh-memory-card')).toHaveLength(0);
    expect(root.textContent).toContain('没有匹配的记忆');
    await pick(root, '记忆分类筛选', '偏好');
    await pick(root, '记忆层级筛选', '归档');
    expect(root.querySelectorAll('.dsh-memory-card')).toHaveLength(0);
    await pick(root, '记忆层级筛选', '核心常驻');
    expect(root.querySelectorAll('.dsh-memory-card')).toHaveLength(1);
    expect(root.querySelector('.dsh-memory-header')?.textContent).toContain('2 条');
  });
  it('新增后编辑内容、分类、层级、关键词和启停状态', async () => {
    const root = await mount(MemoryDrawer);
    await click(root, '新增记忆');
    await input(root, '记忆内容', '  默认中文回答  ');
    await input(root, '记忆关键词', '中文 语言');
    await pick(root, '记忆分类', '规则');
    await pick(root, '记忆层级', '归档');
    await click(root, '保存记忆');
    const card = root.querySelector<HTMLElement>('[data-memory-id="new-memory"]')!;
    expect(card.textContent).toContain('默认中文回答');
    expect(card.textContent).toContain('手动');
    card.querySelector<HTMLButtonElement>('[aria-label="编辑记忆"]')!.click();
    await settle();
    await input(root, '记忆内容', '默认简体中文回答');
    await pick(root, '记忆状态', '停用');
    await click(root, '保存记忆');
    expect(mocks.items.find(item => item.id === 'new-memory')).toMatchObject({
      content: '默认简体中文回答',
      category: 'RULE',
      tier: 'ARCHIVAL',
      keywords: '中文 语言',
      status: '1'
    });
    expect(root.querySelector('[data-memory-id="new-memory"]')?.textContent).toContain('已停用');
  });
  it('拒绝空白和超长内容，保存失败保留编辑草稿', async () => {
    const root = await mount(MemoryDrawer);
    await click(root, '新增记忆');
    for (const value of ['   ', '字'.repeat(501)]) {
      await input(root, '记忆内容', value);
      root.querySelector('form')!.dispatchEvent(new Event('submit', { cancelable: true }));
      await settle();
      expect(root.querySelector('[role=alert]')?.textContent).toContain('1–500');
    }
    expect(mocks.request.mock.calls.some(([config]) => config.method === 'post')).toBe(false);
    await input(root, '记忆内容', '保留我的草稿');
    mocks.request.mockRejectedValueOnce(new Error('内容未保存'));
    await click(root, '保存记忆');
    expect(root.querySelector<HTMLTextAreaElement>('textarea')?.value).toBe('保留我的草稿');
    expect(root.querySelector('[role=alert]')?.textContent).toContain('内容未保存');
  });
  it('置顶与取消置顶刷新服务器状态，置顶归档记忆提升为核心常驻', async () => {
    mocks.items[1].pinned = '0';
    const root = await mount(MemoryDrawer);
    const card = root.querySelector<HTMLElement>('[data-memory-id="1769000000000000012"]')!;
    card.querySelector<HTMLButtonElement>('[aria-label="置顶记忆"]')!.click();
    await settle();
    expect(mocks.items[1]).toMatchObject({ pinned: '1', tier: 'CORE' });
    root.querySelector<HTMLButtonElement>('[aria-label="取消置顶记忆"]')!.click();
    await settle();
    expect(mocks.items[1].pinned).toBe('0');
  });
  it('删除和清空均二次确认，取消不发请求；确认框属于隔离主题根', async () => {
    const root = await mount(MemoryDrawer);
    mocks.confirm.mockRejectedValueOnce('cancel');
    await click(root, '清空全部');
    expect(mocks.items).toHaveLength(2);
    expect(mocks.request.mock.calls.some(([config]) => config.method === 'delete')).toBe(false);
    root.querySelector<HTMLButtonElement>('[data-memory-id="' + id + '"] [aria-label="删除记忆"]')!.click();
    await settle();
    expect(mocks.items).toHaveLength(1);
    expect(mocks.confirm.mock.calls.at(-1)?.[2].appendTo).toBe(root);
    await click(root, '清空全部');
    expect(mocks.items).toHaveLength(0);
    expect(root.textContent).toContain('还没有个人记忆');
  });
  it('审计时间线显示前后内容、分类、层级、原因，确认回滚后刷新记忆', async () => {
    const root = await mount(MemoryDrawer);
    await click(root, '变更历史');
    expect(root.textContent).toContain('旧偏好');
    expect(root.textContent).toContain('新偏好');
    expect(root.textContent).toContain('用户明确更新');
    expect(root.textContent).toContain('2026-12-21 10:00:00');
    expect(root.textContent).toContain('归档');
    expect(root.textContent).toContain('偏好');
    mocks.confirm.mockRejectedValueOnce('close');
    await click(root, '回滚');
    expect(mocks.request.mock.calls.some(([config]) => config.url.endsWith('/rollback'))).toBe(false);
    await click(root, '回滚');
    await click(root, '我的记忆');
    expect(root.textContent).toContain('旧偏好');
    expect(mocks.request).toHaveBeenCalledWith(
      expect.objectContaining({ url: `/multiAgent/memory/audits/${auditId}/rollback`, method: 'post' })
    );
  });
  it('加载失败显示错误、禁用未加载设置，刷新恢复；Escape 可关闭', async () => {
    const close = vi.fn();
    mocks.request.mockRejectedValueOnce(new Error('记忆加载失败'));
    const root = await mount(MemoryDrawer, { onClose: close });
    expect(root.querySelector('[role=alert]')?.textContent).toContain('记忆加载失败');
    expect(root.querySelector<HTMLButtonElement>('[aria-label="启用个人记忆"]')?.disabled).toBe(true);
    await click(root, '刷新');
    expect(root.querySelectorAll('.dsh-memory-card')).toHaveLength(2);
    root.querySelector('[role=dialog]')!.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    expect(close).toHaveBeenCalledOnce();
  });
  it('抽屉打开期间收到记忆事件会刷新列表', async () => {
    const state = reactive({ revision: 0 });
    const root = await mount(MemoryDrawer, state);
    mocks.items.push({ ...mocks.items[0], id: 'event-memory', content: '新学习的偏好' });
    state.revision++;
    await settle();
    expect(root.querySelectorAll('.dsh-memory-card')).toHaveLength(3);
    expect(root.textContent).toContain('新学习的偏好');
  });
  it('保存期间阻止重复提交，失败后允许重试', async () => {
    const root = await mount(MemoryDrawer);
    await click(root, '新增记忆');
    await input(root, '记忆内容', '默认简洁回答');
    const pending = Promise.withResolvers<{ data: undefined }>();
    mocks.request.mockReturnValueOnce(pending.promise);
    await click(root, '保存记忆');
    root.querySelector('form')!.dispatchEvent(new Event('submit', { cancelable: true }));
    await settle();
    expect(mocks.request.mock.calls.filter(([config]) => config.method === 'post')).toHaveLength(1);
    pending.reject(new Error('稍后重试'));
    await settle();
    await click(root, '保存记忆');
    expect(root.querySelector('[data-memory-id="new-memory"]')?.textContent).toContain('默认简洁回答');
  });
  it('抽屉循环管理键盘焦点，筛选菜单的 Escape 不会误关抽屉', async () => {
    const onClose = vi.fn();
    const root = await mount(MemoryDrawer, { onClose });
    const dialog = root.querySelector<HTMLElement>('[role=dialog]')!;
    const controls = dialog.querySelectorAll<HTMLElement>(
      'button:not(:disabled), input:not(:disabled), textarea:not(:disabled)'
    );
    controls[controls.length - 1].focus();
    controls[controls.length - 1].dispatchEvent(
      new KeyboardEvent('keydown', { key: 'Tab', bubbles: true, cancelable: true })
    );
    expect(document.activeElement).toBe(controls[0]);
    controls[0].dispatchEvent(
      new KeyboardEvent('keydown', { key: 'Tab', shiftKey: true, bubbles: true, cancelable: true })
    );
    expect(document.activeElement).toBe(controls[controls.length - 1]);
    const select = root.querySelector<HTMLButtonElement>('[aria-label="记忆分类筛选"]')!;
    select.click();
    await settle();
    select.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await settle();
    expect(root.querySelector('[role=listbox]')).toBeNull();
    expect(onClose).not.toHaveBeenCalled();
  });
});

describe('记忆披露与工作台无痕状态', () => {
  it.each(['ADD', 'UPDATE', 'DELETE'] as const)(
    '实时 %s 与历史 MEMORY 均显示可点击胶囊，普通工具行不重复',
    async action => {
      const message: WorkspaceMessage = {
        id: 'message-1',
        sessionId: 's',
        role: 'ASSISTANT',
        status: 'RUNNING',
        traces: []
      };
      const data = { spanId: 'memory-span', action, memoryId: id, content: '默认中文表头', status: 'SUCCESS' };
      applyExecutionEvent(message, { event: 'tool.started', data: { spanId: 'memory-span', toolName: 'memory_save' } });
      expect(applyExecutionEvent(message, { event: 'memory.updated', data })).toBe(true);
      applyExecutionEvent(message, { event: 'tool.completed', data: { spanId: 'memory-span', status: 'SUCCESS' } });
      expect(message.traces).toHaveLength(1);
      expect(message.traces[0]).toMatchObject({ kind: 'MEMORY', status: 'SUCCESS' });
      const historical = historyTrace({
        id: 'trace-1',
        sessionId: 's',
        spanType: 'MEMORY',
        status: 'SUCCESS',
        metaJson: JSON.stringify(data)
      });
      expect(historical.kind).toBe('MEMORY');
      const onMemory = vi.fn();
      const root = await mount(ConversationMessage, { message, artifacts: [], disabled: false, onMemory });
      const capsule = root.querySelector<HTMLButtonElement>('.dsh-memory-capsule')!;
      expect(capsule.textContent).toContain(
        `${action === 'ADD' ? '已记住' : action === 'UPDATE' ? '已更新记忆' : '已遗忘'}：默认中文表头`
      );
      expect(root.querySelector('.dsh-tool-row')).toBeNull();
      capsule.click();
      expect(onMemory).toHaveBeenCalledOnce();
      const historyRoot = await mount(ConversationMessage, {
        message: { ...message, status: 'SUCCESS', traces: [historical] },
        artifacts: [],
        disabled: false
      });
      expect(historyRoot.querySelector('.dsh-memory-capsule')?.textContent).toContain('默认中文表头');
    }
  );
  it('失败记忆事件不谎报已记住', async () => {
    const message: WorkspaceMessage = { id: 'm', sessionId: 's', role: 'ASSISTANT', traces: [] };
    applyExecutionEvent(message, {
      event: 'memory.updated',
      data: { action: 'ADD', status: 'FAILED', content: '失败内容' }
    });
    const root = await mount(ConversationMessage, { message, artifacts: [], disabled: false });
    expect(root.querySelector('.dsh-memory-capsule')).toBeNull();
  });
  it.each([false, true])('侧栏展开/收起状态 %s 都有计数入口、无痕徽标、更多入口', async collapsed => {
    const onMemory = vi.fn();
    const root = await mount(WorkspaceSidebar, {
      sessions: [{ id: 's', mainAgentId: 'a', title: '私密会话', incognito: '1' }],
      total: 1,
      loading: false,
      search: '',
      collapsed,
      nickname: '员工',
      avatar: '',
      dark: false,
      canManage: false,
      memoryCount: 2,
      onMemory
    });
    root.querySelector<HTMLButtonElement>('[title="个人记忆"]')!.click();
    expect(onMemory).toHaveBeenCalledOnce();
    expect(root.querySelector('.dsh-memory-count')?.textContent).toBe('2');
    if (!collapsed) expect(root.querySelector('[aria-label="无痕会话"]')).not.toBeNull();
    root.querySelector<HTMLButtonElement>('[aria-label="更多"]')!.click();
    await settle();
    await click(root.querySelector('.dsh-more-popover')!, '个人记忆');
    expect(onMemory).toHaveBeenCalledTimes(2);
  });
  it.each([false, true])('新建会话将无痕状态 %s 传至创建 API、顶栏和会话列表，新会话恢复默认', async incognito => {
    const root = await mountWorkspace();
    if (incognito) root.querySelector<HTMLButtonElement>('[role=switch][aria-label="无痕会话"]')!.click();
    await settle();
    expect(Boolean(root.querySelector('.dsh-incognito-label'))).toBe(incognito);
    await input(root, '输入任务', '记住偏好');
    root.querySelector<HTMLButtonElement>('[aria-label="发送"]')!.click();
    await settle();
    expect(mocks.addSession).toHaveBeenCalledWith(expect.objectContaining({ incognito: incognito ? '1' : '0' }));
    expect(root.querySelector('[role=switch][aria-label="无痕会话"]')).toBeNull();
    expect(root.querySelector('.dsh-incognito-label')?.textContent?.trim() || '').toBe(
      incognito ? '无痕模式 · 不使用个人记忆' : ''
    );
    expect(Boolean(root.querySelector('.dsh-incognito-marker'))).toBe(incognito);
    root.querySelector<HTMLButtonElement>('.dsh-new-session')!.click();
    await settle();
    expect(root.querySelector('[role=switch][aria-label="无痕会话"]')?.getAttribute('aria-checked')).toBe('false');
  });
  it('切换已有普通/无痕会话和刷新恢复时展示后端状态，不暴露更改开关', async () => {
    mocks.sessions = [
      { id: 's1', mainAgentId: 'agent-1', title: '已有无痕会话', incognito: '1' },
      { id: 's2', mainAgentId: 'agent-1', title: '普通会话', incognito: '0' }
    ];
    sessionStorage.setItem('dsh-workspace-active-session:user-1', 's1');
    const root = await mountWorkspace();
    expect(root.querySelector('.dsh-incognito-label')?.textContent).toContain('不使用个人记忆');
    expect(root.querySelector('[role=switch][aria-label="无痕会话"]')).toBeNull();
    await click(root, '普通会话');
    expect(root.querySelector('.dsh-incognito-label')).toBeNull();
    await click(root, '已有无痕会话');
    expect(root.querySelector('.dsh-incognito-label')).not.toBeNull();
  });
  it('实时流的胶囊直接打开抽屉，记忆数随事件刷新', async () => {
    let receive!: (event: SseEvent) => void;
    mocks.stream.mockImplementation((_data, callback) => {
      receive = callback;
      return new Promise<void>(() => {});
    });
    const root = await mountWorkspace();
    await input(root, '输入任务', '以后这样回答');
    root.querySelector<HTMLButtonElement>('[aria-label="发送"]')!.click();
    await settle();
    mocks.items.push({ ...mocks.items[0], id: 'learned', content: '新增长期偏好' });
    receive({
      event: 'memory.updated',
      data: { spanId: 'm1', action: 'ADD', memoryId: 'learned', content: '新增长期偏好', status: 'SUCCESS' }
    });
    await settle();
    expect(root.querySelector('.dsh-memory-count')?.textContent).toBe('3');
    root.querySelector<HTMLButtonElement>('.dsh-memory-capsule')!.click();
    await settle();
    expect(root.querySelector('[role=dialog][aria-label="个人记忆"]')).not.toBeNull();
    expect(root.querySelectorAll('.dsh-memory-card')).toHaveLength(3);
  });
  it('历史 MEMORY 胶囊打开真实抽屉，并可进入历史回滚', async () => {
    mocks.sessions = [{ id: 'history-session', mainAgentId: 'agent-1', title: '历史记忆会话' }];
    mocks.messages.mockResolvedValue({
      data: [
        { id: 'assistant-1', sessionId: 'history-session', role: 'ASSISTANT', content: '已按要求记住', status: 'DONE' }
      ]
    });
    mocks.traces.mockResolvedValue({
      data: [
        {
          id: 'trace-1',
          sessionId: 'history-session',
          messageId: 'assistant-1',
          spanType: 'MEMORY',
          status: 'SUCCESS',
          metaJson: JSON.stringify({ action: 'UPDATE', content: '新偏好', memoryId: id })
        }
      ]
    });
    const root = await mountWorkspace();
    await click(root, '历史记忆会话');
    root.querySelector<HTMLButtonElement>('.dsh-memory-capsule')!.click();
    await settle();
    const dialog = root.querySelector<HTMLElement>('[role=dialog][aria-label="个人记忆"]')!;
    expect(dialog).not.toBeNull();
    await click(dialog, '变更历史');
    await click(dialog, '回滚');
    await click(dialog, '我的记忆');
    expect(dialog.textContent).toContain('旧偏好');
  });
  it('恢复运行中会话订阅的 memory.updated 同样显示胶囊并更新抽屉', async () => {
    mocks.sessions = [
      { id: 'running-session', mainAgentId: 'agent-1', title: '后台运行会话', sandboxStatus: 'RUNNING' }
    ];
    mocks.messages.mockResolvedValue({
      data: [{ id: 'assistant-running', sessionId: 'running-session', role: 'ASSISTANT', status: 'RUNNING' }]
    });
    let receive!: (event: SseEvent) => void;
    mocks.subscribe.mockImplementation((_id, callback) => {
      receive = callback;
      return new Promise<void>(() => {});
    });
    const root = await mountWorkspace();
    await click(root, '后台运行会话');
    expect(mocks.subscribe).toHaveBeenCalled();
    receive({
      event: 'memory.updated',
      data: { spanId: 'recovered-memory', action: 'UPDATE', memoryId: id, content: '订阅流偏好', status: 'SUCCESS' }
    });
    await settle();
    expect(root.querySelector('.dsh-memory-capsule')?.textContent).toContain('已更新记忆：订阅流偏好');
    root.querySelector<HTMLButtonElement>('.dsh-memory-capsule')!.click();
    await settle();
    expect(root.querySelector('[role=dialog][aria-label="个人记忆"]')).not.toBeNull();
  });
  it('新增样式限定 workspace 根且只引用既有 dsw 变量', () => {
    const source = readFileSync('src/views/multiAgent/workspace/dsh-theme.css', 'utf8');
    const css = postcss.parse(source);
    const defined = new Set<string>();
    css.walkDecls(decl => {
      if (decl.prop.startsWith('--')) defined.add(decl.prop);
    });
    css.walkRules(rule => {
      if (!rule.selector.includes('memory') && !rule.selector.includes('incognito')) return;
      rule.selectors.forEach(selector => expect(selector.startsWith('.dsh-workspace-root')).toBe(true));
      rule.walkDecls(decl => {
        for (const match of decl.value.matchAll(/var\((--[^,)]+)/g)) {
          expect(match[1].startsWith('--dsw-')).toBe(true);
          expect(defined.has(match[1]), match[1]).toBe(true);
        }
      });
    });
  });
});
