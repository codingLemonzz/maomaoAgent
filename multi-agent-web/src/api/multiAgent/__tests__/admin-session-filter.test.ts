// @vitest-environment happy-dom
import ElementPlus from 'element-plus';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, type App } from 'vue';
import AdminSessions from '@/views/multiAgent/session/index.vue';

const mocks = vi.hoisted(() => ({ request: vi.fn() }));
vi.mock('@/utils/request', () => ({ default: mocks.request }));
vi.mock('@/utils/auth', () => ({ getToken: () => 'token' }));

const user = { userId: '1769000000000000011', nickName: '测试员工', userName: 'employee', sessionCount: 3 };
let app: App | undefined;
let host: HTMLDivElement;
async function settle() {
  for (let i = 0; i < 15; i++) {
    await Promise.resolve();
    await nextTick();
  }
  await new Promise(resolve => setTimeout(resolve, 0));
}
async function mount() {
  app = createApp({ render: () => h(AdminSessions) });
  app.use(ElementPlus);
  app.component('RightToolbar', { render: () => h('div') });
  app.component('Pagination', { render: () => h('div') });
  app.directive('hasPermi', () => undefined);
  app.mount(host);
  await settle();
}
beforeEach(() => {
  vi.clearAllMocks();
  mocks.request.mockImplementation(async ({ url }) => ({
    data: {
      rows: url.endsWith('/users') ? [{ ...user }] : [{ id: 'session-1', title: '工作会话', ...user }],
      total: 1
    }
  }));
  host = document.createElement('div');
  document.body.append(host);
});
afterEach(() => {
  app?.unmount();
  app = undefined;
  host.remove();
  document.querySelectorAll('.el-popper').forEach(element => element.remove());
});

describe('历史会话用户筛选', () => {
  it('初始化与打开下拉加载用户，选择昵称按精确 userId 查询，重置后恢复默认选项', async () => {
    await mount();
    expect(mocks.request).toHaveBeenCalledWith({
      url: '/multiAgent/admin/session/users',
      method: 'get',
      params: { pageNum: 1, pageSize: 50, keyword: undefined }
    });
    expect(host.querySelector('.el-table__body')?.textContent).toContain('测试员工');
    expect(host.querySelector('.el-table__body')?.textContent).not.toContain(user.userId);
    const select = host.querySelector('.session-search-form .el-select')!;
    select.querySelector<HTMLElement>('.el-select__wrapper')!.click();
    await settle();
    const option = [...document.querySelectorAll<HTMLElement>('.el-select-dropdown__item')].find(item =>
      item.textContent?.includes('测试员工')
    )!;
    expect(option.textContent).toContain('employee');
    option.click();
    await settle();
    const search = [...host.querySelectorAll<HTMLButtonElement>('button')].find(
      button => button.textContent?.trim() === '搜索'
    )!;
    search.click();
    await settle();
    expect(mocks.request).toHaveBeenLastCalledWith(
      expect.objectContaining({
        url: '/multiAgent/admin/session/list',
        params: expect.objectContaining({ userId: user.userId, pageNum: 1 })
      })
    );
    [...host.querySelectorAll<HTMLButtonElement>('button')]
      .find(button => button.textContent?.trim() === '重置')!
      .click();
    await settle();
    expect(mocks.request).toHaveBeenLastCalledWith(
      expect.objectContaining({
        url: '/multiAgent/admin/session/list',
        params: expect.objectContaining({ userId: undefined, pageNum: 1 })
      })
    );
    expect(
      mocks.request.mock.calls.filter(([request]) => request.url.endsWith('/users')).length
    ).toBeGreaterThanOrEqual(3);
  });

  it('输入昵称防抖搜索，清空选择后加载默认用户', async () => {
    await mount();
    const select = host.querySelector('.session-search-form .el-select')!;
    select.querySelector<HTMLElement>('.el-select__wrapper')!.click();
    await settle();
    const input = select.querySelector<HTMLInputElement>('input')!;
    mocks.request.mockClear();
    input.value = '测';
    input.dispatchEvent(new Event('input', { bubbles: true }));
    input.value = '测试';
    input.dispatchEvent(new Event('input', { bubbles: true }));
    await settle();
    expect(mocks.request).not.toHaveBeenCalled();
    await new Promise(resolve => setTimeout(resolve, 650));
    await settle();
    expect(mocks.request).toHaveBeenCalledTimes(1);
    expect(mocks.request).toHaveBeenLastCalledWith(
      expect.objectContaining({ params: { pageNum: 1, pageSize: 50, keyword: '测试' } })
    );
    const option = [...document.querySelectorAll<HTMLElement>('.el-select-dropdown__item')].find(item =>
      item.textContent?.includes('测试员工')
    )!;
    option.click();
    await settle();
    select.dispatchEvent(new MouseEvent('mouseenter', { bubbles: true }));
    await settle();
    select.querySelector<HTMLElement>('.el-select__clear')!.click();
    await settle();
    expect(mocks.request).toHaveBeenLastCalledWith(
      expect.objectContaining({ params: { pageNum: 1, pageSize: 50, keyword: undefined } })
    );
  });
});
