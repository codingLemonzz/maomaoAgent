import { createPinia } from 'pinia';
import { describe, expect, it, vi } from 'vitest';
import { usePermissionStore } from '@/store/modules/permission';

const mocks = vi.hoisted(() => ({ getRouters: vi.fn(), addRoute: vi.fn() }));
vi.mock('@/api/menu', () => ({ getRouters: mocks.getRouters }));
vi.mock('@/router', () => ({ default: { addRoute: mocks.addRoute }, constantRoutes: [], dynamicRoutes: [] }));
vi.mock('@/layout/index.vue', () => ({ default: { name: 'ManagementLayout' } }));
vi.mock('@/components/ParentView/index.vue', () => ({ default: { name: 'ParentView' } }));
vi.mock('@/layout/components/InnerLink/index.vue', () => ({ default: { name: 'InnerLink' } }));
vi.mock('@/plugins/auth', () => ({ default: { hasPermiOr: () => true, hasRoleOr: () => true } }));
vi.mock('@/utils/createCustomNameComponent', () => ({ createCustomNameComponent: () => ({ name: 'LoadedView' }) }));

describe('legacy workspace menu conversion', () => {
  it('旧数据库菜单仍可授权，但路由和侧栏均改为隐藏重定向，管理页面保持原样', async () => {
    mocks.getRouters.mockResolvedValue({
      data: [
        {
          path: '/multiAgent',
          name: 'MultiAgent',
          component: 'Layout',
          children: [
            { path: 'workspace', name: 'Workspace', hidden: false, component: 'multiAgent/workspace/index' },
            { path: 'agent', name: 'Agent', hidden: false, component: 'multiAgent/agent/index' }
          ]
        }
      ]
    });
    const store = usePermissionStore(createPinia());
    const routes = await store.generateRoutes();
    const workspace = routes[0].children?.find(route => route.path === 'workspace');
    expect(workspace).toMatchObject({ redirect: '/workspace', hidden: true });
    expect(workspace?.component).toBeUndefined();
    expect(routes[0].children?.find(route => route.path === 'agent')?.component).toBeDefined();
    expect(store.sidebarRouters[0].children?.find(route => route.path === 'workspace')?.hidden).toBe(true);
  });
});
