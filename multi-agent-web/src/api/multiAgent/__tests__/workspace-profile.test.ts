// @vitest-environment happy-dom
import { readFileSync } from 'node:fs';
import { createPinia } from 'pinia';
import postcss from 'postcss';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, type App } from 'vue';
import { createMemoryHistory, createRouter } from 'vue-router';
import * as userApi from '@/api/system/user';
import { useUserStore } from '@/store/modules/user';
import ProfileModal from '@/views/multiAgent/workspace/components/ProfileModal.vue';
import Workspace from '@/views/multiAgent/workspace/index.vue';

const mocks = vi.hoisted(() => ({ request: vi.fn(), success: vi.fn() }));
vi.mock('@/utils/request', () => ({ default: mocks.request }));
vi.mock('@/utils/auth', () => ({ getToken: () => 'token', setToken: vi.fn(), removeToken: vi.fn() }));
vi.mock('element-plus', () => ({ ElMessage: { success: mocks.success }, ElMessageBox: {} }));
vi.mock('@/store/modules/permission', () => ({ usePermissionStore: () => ({ topbarRouters: [] }) }));
vi.mock('@/api/multiAgent/agent', () => ({ listAvailableMain: vi.fn().mockResolvedValue({ data: [] }) }));
vi.mock('@/api/multiAgent/session', () => ({
  list: vi.fn().mockResolvedValue({ data: { rows: [], total: 0 } }),
  getCapabilities: vi.fn().mockResolvedValue({ data: { skills: [], subagents: [], models: [] } })
}));
vi.mock('@/api/multiAgent/memory', () => ({ list: vi.fn().mockResolvedValue({ data: [] }) }));

let app: App | undefined;
let host: HTMLDivElement;
let store: ReturnType<typeof useUserStore>;
const profile = {
  user: {
    userName: 'employee',
    nickName: '原昵称',
    phoneNumber: '13800138000',
    email: 'user@example.com',
    gender: '2',
    deptName: '研发部'
  },
  roleGroup: '工作区用户'
};
async function settle() {
  for (let i = 0; i < 15; i++) {
    await Promise.resolve();
    await nextTick();
  }
}
async function mount(workspace = false) {
  const pinia = createPinia();
  store = useUserStore(pinia);
  store.$patch({
    nickname: '原昵称',
    avatar: '/old.png',
    userId: '42',
    roles: ['workspace_user'],
    permissions: ['multiAgent:session:use']
  });
  app = createApp({ render: () => h(workspace ? Workspace : ProfileModal) });
  app.use(pinia);
  if (workspace) {
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [{ path: '/workspace', component: Workspace }]
    });
    await router.push('/workspace');
    app.use(router);
  }
  app.mount(host);
  await settle();
}
async function click(text: string) {
  const button = [...host.querySelectorAll<HTMLButtonElement>('button')].find(
    item => item.textContent?.trim() === text
  );
  expect(button, text).toBeTruthy();
  button!.click();
  await settle();
}
async function fill(label: string, value: string) {
  const input = host.querySelector<HTMLInputElement>(`input[aria-label="${label}"]`)!;
  input.value = value;
  input.dispatchEvent(new Event('input', { bubbles: true }));
  await settle();
}
async function submit() {
  host.querySelector('form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
  await settle();
}
async function upload(file: File) {
  const input = host.querySelector<HTMLInputElement>('input[type="file"]')!;
  Object.defineProperty(input, 'files', { configurable: true, value: [file] });
  input.dispatchEvent(new Event('change', { bubbles: true }));
  await settle();
}
beforeEach(() => {
  vi.clearAllMocks();
  localStorage.clear();
  sessionStorage.clear();
  mocks.request.mockImplementation(async ({ url }) => ({
    data: url === '/system/user/profile' ? structuredClone(profile) : { imgUrl: '/new.png', ossId: '123' }
  }));
  vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:avatar-preview');
  vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => undefined);
  host = document.createElement('div');
  host.className = 'dsh-workspace-root';
  document.body.append(host);
});
afterEach(() => {
  app?.unmount();
  app = undefined;
  host.remove();
  vi.restoreAllMocks();
});

describe('工作区个人信息', () => {
  it('普通用户从侧栏打开资料，保存昵称后真实 store 和侧栏立即更新', async () => {
    await mount(true);
    await click('更多');
    await click('个人信息');
    expect(host.querySelector('[role="dialog"][aria-label="个人信息"]')).not.toBeNull();
    expect(host.querySelector('.dsh-more-popover')).toBeNull();
    expect(mocks.request).toHaveBeenCalledWith({ url: '/system/user/profile', method: 'get' });
    expect(host.textContent).toContain('employee');
    expect(host.textContent).toContain('研发部');
    expect(host.textContent).toContain('工作区用户');
    await fill('用户昵称', '新昵称');
    await submit();
    expect(mocks.request).toHaveBeenCalledWith({
      url: '/system/user/profile',
      method: 'put',
      data: { nickName: '新昵称', phoneNumber: '13800138000', email: 'user@example.com', gender: '2' }
    });
    expect(store.nickname).toBe('新昵称');
    host.querySelector<HTMLButtonElement>('[aria-label="关闭个人信息"]')!.click();
    await settle();
    await click('更多');
    expect(host.querySelector('.dsh-user')?.textContent).toContain('新昵称');
    host.querySelector<HTMLButtonElement>('.dsh-user')!.click();
    await settle();
    expect(host.querySelector('[role="dialog"]')).not.toBeNull();
  });

  it('头像即时预览，通过个人接口上传并更新真实 store，释放预览 URL', async () => {
    await mount();
    let resolveUpload!: (value: unknown) => void;
    mocks.request.mockImplementation(({ method }) =>
      method === 'post'
        ? new Promise(resolve => {
            resolveUpload = resolve;
          })
        : Promise.resolve({ data: profile })
    );
    const file = new File(['image'], 'avatar.png', { type: 'image/png' });
    await upload(file);
    expect(host.querySelector('.dsh-profile-avatar img')?.getAttribute('src')).toBe('blob:avatar-preview');
    const call = mocks.request.mock.calls.at(-1)![0];
    expect(call).toMatchObject({
      url: '/system/user/profile/avatar',
      method: 'post',
      headers: { 'Content-Type': 'multipart/form-data', repeatSubmit: false }
    });
    expect(call.data.get('file').name).toBe('avatar.png');
    resolveUpload({ data: { imgUrl: '/new.png', ossId: '123' } });
    await settle();
    expect(store.avatar).toBe('/new.png');
    expect(host.querySelector('.dsh-profile-avatar img')?.getAttribute('src')).toBe('/new.png');
    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:avatar-preview');
    expect(mocks.success).toHaveBeenCalledWith('头像已更新');
  });

  it('拒绝非图片与超大头像，失败上传保持原头像并恢复按钮', async () => {
    await mount();
    mocks.request.mockClear();
    await upload(new File(['text'], 'avatar.svg', { type: 'image/svg+xml' }));
    expect(mocks.request).not.toHaveBeenCalled();
    await upload(new File([new Uint8Array(5 * 1024 * 1024 + 1)], 'large.png', { type: 'image/png' }));
    expect(mocks.request).not.toHaveBeenCalled();
    mocks.request.mockRejectedValueOnce(new Error('上传失败'));
    await upload(new File(['image'], 'avatar.png', { type: 'image/png' }));
    expect(store.avatar).toBe('/old.png');
    expect(host.querySelector('[role="alert"]')?.textContent).toBe('上传失败');
    expect(host.querySelector<HTMLButtonElement>('[aria-label="更换头像"]')?.disabled).toBe(false);
  });

  it('密码校验拒绝短密码和不一致确认，成功后发送加密请求并清空字段', async () => {
    await mount();
    await click('修改密码');
    mocks.request.mockClear();
    await fill('旧密码', 'old123');
    await fill('新密码', '123');
    await fill('确认新密码', '123');
    await submit();
    expect(mocks.request).not.toHaveBeenCalled();
    await fill('新密码', 'new123');
    await fill('确认新密码', 'other123');
    await submit();
    expect(mocks.request).not.toHaveBeenCalled();
    expect(host.textContent).toContain('两次输入的新密码不一致');
    await fill('确认新密码', 'new123');
    await submit();
    expect(mocks.request).toHaveBeenCalledWith({
      url: '/system/user/profile/updatePwd',
      method: 'put',
      headers: { isEncrypt: true, repeatSubmit: false },
      data: { oldPassword: 'old123', newPassword: 'new123' }
    });
    expect([...host.querySelectorAll<HTMLInputElement>('input[type="password"]')].map(input => input.value)).toEqual([
      '',
      '',
      ''
    ]);
  });

  it('加载失败允许重试，昵称为空或保存失败时不更新 store', async () => {
    mocks.request.mockRejectedValueOnce(new Error('加载失败'));
    await mount();
    expect(host.textContent).toContain('加载失败');
    await click('重新加载');
    await fill('用户昵称', '   ');
    mocks.request.mockClear();
    await submit();
    expect(mocks.request).not.toHaveBeenCalled();
    await fill('用户昵称', '新昵称');
    mocks.request.mockRejectedValueOnce(new Error('保存失败'));
    await submit();
    expect(store.nickname).toBe('原昵称');
    expect(host.textContent).toContain('保存失败');
  });

  it('资料与密码 API 保持个人接口契约，工作区样式均限定作用域且只引用已定义 token', async () => {
    const data = new FormData();
    await userApi.uploadProfileAvatar(data);
    expect(mocks.request).toHaveBeenLastCalledWith(
      expect.objectContaining({ url: '/system/user/profile/avatar', data })
    );
    const css = readFileSync('src/views/multiAgent/workspace/dsh-theme.css', 'utf8');
    const ast = postcss.parse(css);
    const tokens = new Set<string>();
    ast.walkDecls(decl => {
      if (decl.prop.startsWith('--dsw-')) tokens.add(decl.prop);
    });
    ast.walkRules(rule => {
      if (!rule.selector.includes('.dsh-profile-')) return;
      expect(rule.selectors.every(selector => selector.startsWith('.dsh-workspace-root '))).toBe(true);
      rule.walkDecls(decl => {
        for (const match of decl.value.matchAll(/var\((--dsw-[\w-]+)/g))
          expect(tokens.has(match[1]), match[1]).toBe(true);
      });
    });
  });
});
