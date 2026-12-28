// @vitest-environment happy-dom
import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import router, { constantRoutes } from '@/router';
import { canAccessManagement } from '@/views/multiAgent/workspace/presentation';

const state = vi.hoisted(() => ({
  token: '',
  user: { roles: [] as string[], permissions: [] as string[], getInfo: vi.fn(), logout: vi.fn() },
  permission: {
    generateRoutes: vi.fn(),
    topbarRouters: [] as { path: string; hidden?: boolean; children?: { path: string }[] }[]
  },
  setTitle: vi.fn()
}));
vi.mock('@/layout/index.vue', () => ({ default: { name: 'ManagementLayout' } }));
vi.mock('@/utils/auth', () => ({ getToken: () => state.token }));
vi.mock('@/store/modules/user', () => ({ useUserStore: () => state.user }));
vi.mock('@/store/modules/permission', () => ({ usePermissionStore: () => state.permission }));
vi.mock('@/store/modules/settings', () => ({ useSettingsStore: () => ({ setTitle: state.setTitle }) }));
vi.mock('@/utils/request', () => ({ isHandledRequestError: () => false, isRelogin: { show: false } }));
vi.mock('@/utils/validate', () => ({
  isHttp: (value: string) => value.startsWith('http'),
  isPathMatch: (pattern: string, value: string) => pattern === value
}));
vi.mock('nprogress', () => ({ default: { start: vi.fn(), done: vi.fn(), configure: vi.fn() } }));
vi.mock('element-plus/es', () => ({ ElMessage: { error: vi.fn() } }));
let guard: (...args: any[]) => any;
beforeAll(async () => {
  const spy = vi.spyOn(router, 'beforeEach').mockImplementation(callback => {
    guard = callback;
    return () => undefined;
  });
  await import('@/permission');
  spy.mockRestore();
});
beforeEach(() => {
  vi.clearAllMocks();
  state.token = 'token';
  state.user.roles = ['workspace_user'];
  state.user.permissions = ['multiAgent:session:use'];
  state.permission.topbarRouters = [{ path: '/multiAgent', children: [{ path: 'workspace' }] }];
  state.user.getInfo.mockImplementation(async () => {
    state.user.roles = ['workspace_user'];
  });
  state.permission.generateRoutes.mockResolvedValue([]);
});
describe('standalone workspace routing and login', () => {
  it('独立路由只匹配工作台本身，无后台 Layout 父节点，旧路径重定向', () => {
    expect(router.resolve('/workspace').matched.map(route => route.name)).toEqual(['MultiAgentWorkspace']);
    const workspace = constantRoutes.find(route => route.path === '/workspace')!;
    expect(workspace.hidden).toBe(true);
    expect(workspace.meta?.noCache).toBe(true);
    expect(constantRoutes.find(route => route.path === '/multiAgent/workspace')?.redirect).toBe('/workspace');
  });
  it('未登录访问工作台保留精确登录后跳转地址', async () => {
    state.token = '';
    expect(await guard({ path: '/workspace', fullPath: '/workspace', meta: {} }, {})).toBe(
      '/login?redirect=%2Fworkspace'
    );
  });
  it('首次已登录访问先加载用户信息和菜单，再返回独立路由', async () => {
    state.user.roles = [];
    const result = await guard(
      { path: '/workspace', name: 'MultiAgentWorkspace', meta: { title: '智能问答工作台' } },
      {}
    );
    expect(state.user.getInfo).toHaveBeenCalledOnce();
    expect(state.permission.generateRoutes).toHaveBeenCalledOnce();
    expect(result).toMatchObject({ path: '/workspace', replace: true, name: 'MultiAgentWorkspace' });
    expect(await guard({ path: '/workspace', meta: {} }, {})).toBe(true);
  });
  it.each(['/', '/index', '/system/user', '/multiAgent/agent', '/user/profile', '/redirect/index', '/unknown'])(
    '普通用户后续访问 %s 强制回工作台',
    async path => {
      expect(await guard({ path, meta: {} }, {})).toEqual({ path: '/workspace', replace: true });
      expect(state.user.getInfo).not.toHaveBeenCalled();
    }
  );
  it.each(['/', '/index', '/system/user'])('首次加载普通用户访问 %s 也强制回工作台', async path => {
    state.user.roles = [];
    expect(await guard({ path, meta: {} }, {})).toEqual({ path: '/workspace', replace: true });
    expect(state.permission.generateRoutes).toHaveBeenCalledOnce();
  });
  it.each(['/workspace', '/401', '/404', '/register', '/social-callback'])('普通用户可访问 %s', async path => {
    expect(await guard({ path, meta: {} }, {})).toBe(true);
  });
  it.each(['admin', 'superadmin'])('%s 正常进入后台首页', async role => {
    state.user.roles = [role];
    expect(await guard({ path: '/index', meta: {} }, {})).toBe(true);
    expect(await guard({ path: '/login', meta: {} }, {})).toEqual({ path: '/' });
    expect(router.resolve('/').matched.at(-1)?.redirect).toBe('/index');
  });
  it('已有权限的普通用户访问登录页返回工作台', async () => {
    expect(await guard({ path: '/login', meta: {} }, {})).toEqual({ path: '/workspace' });
  });
  it('刷新后直接进入登录页也先拉取角色与菜单', async () => {
    state.user.roles = [];
    expect(await guard({ path: '/login', meta: {} }, {})).toEqual({ path: '/workspace' });
    expect(state.user.getInfo).toHaveBeenCalledOnce();
    expect(state.permission.generateRoutes).toHaveBeenCalledOnce();
  });
  it('新分配管理菜单的用户首次登录可进入管理页并保留查询与 hash', async () => {
    state.user.roles = [];
    state.permission.generateRoutes.mockImplementation(async () => {
      state.permission.topbarRouters = [{ path: '/system/user' }];
      return [];
    });
    expect(await guard({ path: '/system/user', query: { page: '2' }, hash: '#users', meta: {} }, {})).toMatchObject({
      path: '/system/user',
      replace: true,
      query: { page: '2' },
      hash: '#users'
    });
  });
  it('统一判定兼容角色、通配权限与管理菜单，并排除隐藏菜单和工作台', () => {
    expect(canAccessManagement(['superadmin'], [], [])).toBe(true);
    expect(canAccessManagement(['admin'], [], [])).toBe(true);
    expect(canAccessManagement([], ['*:*:*'], [])).toBe(true);
    expect(canAccessManagement(['manager'], [], [{ path: '/system', children: [{ path: 'user' }] }])).toBe(true);
    expect(
      canAccessManagement(
        ['workspace_user'],
        ['multiAgent:session:use'],
        [{ path: '/system/user', hidden: true }, { path: '/workspace' }]
      )
    ).toBe(false);
  });
});
