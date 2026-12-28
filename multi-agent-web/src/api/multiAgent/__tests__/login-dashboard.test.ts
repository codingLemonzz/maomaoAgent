import { ElAlert, ElButton, ElCheckbox, ElEmpty, ElForm, ElFormItem, ElInput, ElOption, ElSelect } from 'element-plus';
// @vitest-environment happy-dom
import { readFileSync } from 'node:fs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, type App } from 'vue';
import { createMemoryHistory, createRouter, RouterView } from 'vue-router';
import { getDashboardOverview, type DashboardOverview } from '@/api/multiAgent/dashboard';
import Dashboard from '@/views/index.vue';
import Login from '@/views/login.vue';
import Register from '@/views/register.vue';

const mocks = vi.hoisted(() => ({
  request: vi.fn(),
  login: vi.fn(),
  register: vi.fn(),
  alert: vi.fn(),
  charts: [] as {
    setOption: ReturnType<typeof vi.fn>;
    resize: ReturnType<typeof vi.fn>;
    dispose: ReturnType<typeof vi.fn>;
  }[],
  observe: vi.fn(),
  disconnect: vi.fn(),
  resizeCallback: undefined as (() => void) | undefined
}));
vi.mock('@/utils/request', () => ({ default: mocks.request }));
vi.mock('@/store/modules/user', () => ({ useUserStore: () => ({ login: mocks.login }) }));
vi.mock('@/api/login', () => ({ register: mocks.register }));
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (key: string) => key }) }));
vi.mock('element-plus', async importOriginal => ({
  ...(await importOriginal<typeof import('element-plus')>()),
  ElMessageBox: { alert: mocks.alert }
}));
vi.mock('echarts/core', () => ({
  use: vi.fn(),
  init: vi.fn(() => {
    const chart = { setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() };
    mocks.charts.push(chart);
    return chart;
  })
}));
const fixture: DashboardOverview = {
  summary: {
    totalSessions: 120,
    todaySessions: 8,
    totalMessages: 640,
    todayMessages: 42,
    activeUsers7d: 15,
    totalPromptTokens: 1250000,
    totalCompletionTokens: 180000,
    totalCacheReadTokens: 320000,
    cacheHitRate: 25.6,
    avgCostMs: 4820,
    agentCount: 3,
    skillCount: 6,
    mcpCount: 2,
    modelCount: 1,
    memoryCount: 24
  },
  dailyTrend: [{ date: '2026-12-21', sessions: 5, messages: 28, promptTokens: 45000, completionTokens: 6200 }],
  modelDistribution: [
    { modelName: 'deepseek-chat', calls: 180, promptTokens: 980000, completionTokens: 140000, totalTokens: 1120000 }
  ],
  toolUsageTop: [{ name: 'script_exec', spanType: 'SCRIPT', calls: 45, successRate: 95.6, avgDurationMs: 1320 }],
  recentSessions: [
    {
      id: '1769000000000000010',
      title: '周报整理',
      userId: '1769000000000000011',
      nickName: '测试员工',
      userName: 'employee',
      sandboxStatus: 'IDLE',
      lastActiveTime: '2026-12-21 10:30:00'
    }
  ]
};
let app: App | undefined;
let host: HTMLDivElement;
let formRules: any;
async function settle() {
  await new Promise(resolve => setTimeout(resolve, 0));
  for (let index = 0; index < 12; index++) {
    await Promise.resolve();
    await nextTick();
  }
}
async function mount(path: string) {
  const placeholder = { render: () => h('div', '目标页面') };
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/login', component: Login },
      { path: '/register', component: Register },
      { path: '/index', component: Dashboard },
      { path: '/:pathMatch(.*)*', component: placeholder }
    ]
  });
  await router.push(path);
  app = createApp({ render: () => h(RouterView) });
  app.use(router);
  app.mixin({
    mounted() {
      if (this.$options.name === 'ElForm') formRules = this.$props.rules;
    }
  });
  for (const component of [ElAlert, ElButton, ElCheckbox, ElEmpty, ElForm, ElFormItem, ElInput, ElOption, ElSelect])
    app.component(component.name!, component);
  app.directive('hasPermi', () => undefined);
  app.mount(host);
  await settle();
  return router;
}
async function fill(index: number, value: string) {
  const input = host.querySelectorAll<HTMLInputElement>('.auth-form input')[index];
  input.value = value;
  input.dispatchEvent(new Event('input', { bubbles: true }));
  await nextTick();
}
async function submit() {
  host.querySelector('form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
  await settle();
}
beforeEach(() => {
  vi.clearAllMocks();
  mocks.charts.length = 0;
  mocks.request.mockResolvedValue({ data: structuredClone(fixture) });
  mocks.login.mockResolvedValue(undefined);
  mocks.register.mockResolvedValue(undefined);
  mocks.alert.mockResolvedValue('confirm');
  vi.stubGlobal(
    'ResizeObserver',
    class {
      constructor(private callback: () => void) {}
      observe = (element: Element) => {
        mocks.observe(element);
        if (element.classList.contains('chart')) mocks.resizeCallback = this.callback;
      };
      unobserve = vi.fn();
      disconnect = mocks.disconnect;
    }
  );
  localStorage.clear();
  host = document.createElement('div');
  document.body.append(host);
});
afterEach(() => {
  app?.unmount();
  app = undefined;
  host.remove();
  vi.unstubAllGlobals();
});

describe('浅色登录与注册', () => {
  it.each(['login', 'register'])('%s 移除验证码、第三方登录、页脚与框架宣传', async page => {
    const source = readFileSync(`src/views/${page}.vue`, 'utf8');
    expect(source).not.toMatch(
      /getCodeImg|captcha|doSocialLogin|authRouterUrl|Copyright|RuoYi|技术栈全面升级|动态菜单|多主题布局|深浅色主题|动态权限控制|全栈技术集成|卡片式/
    );
    await mount(`/${page}`);
    expect(host.textContent).toContain('MaoMaoAgent 智能工作台');
    expect(host.querySelector('img[alt="MaoMaoAgent"]')).not.toBeNull();
    expect(host.querySelectorAll('.auth-form input[type="text"], .auth-form input[type="password"]').length).toBe(
      page === 'login' ? 2 : 3
    );
    expect(host.querySelector('.auth-page')).not.toBeNull();
  });
  it('默认开放立即注册，密码为空，注册用户名优先回填', async () => {
    localStorage.setItem('username', '旧账号');
    localStorage.setItem('rememberMe', 'true');
    localStorage.setItem('password', 'legacy-password');
    await mount('/login?username=new_employee');
    expect(host.querySelector<HTMLAnchorElement>('a[href="/register"]')?.textContent).toBe('立即注册');
    expect(host.querySelector<HTMLInputElement>('input[autocomplete="username"]')?.value).toBe('new_employee');
    expect(host.querySelector<HTMLInputElement>('input[type="password"]')?.value).toBe('');
    expect(localStorage.getItem('password')).toBeNull();
    expect(readFileSync('src/views/login.vue', 'utf8')).not.toContain('admin123');
  });
  it('未勾选记住我时不回填历史用户名', async () => {
    localStorage.setItem('username', '旧账号');
    await mount('/login');
    expect(host.querySelector<HTMLInputElement>('input[autocomplete="username"]')?.value).toBe('');
  });
  it.each([
    ['%2Fworkspace%3Fsession%3D123', '/workspace?session=123'],
    ['%2Fsystem%2Fuser', '/system/user'],
    ['%2Flogin%3Fredirect%3D%2Findex', '/'],
    ['https%3A%2F%2Fexample.com', '/'],
    ['%2F%2Fexample.com', '/'],
    ['%25E0%25A4%25A', '/']
  ])('登录后处理 redirect=%s', async (redirect, target) => {
    const router = await mount(`/login?redirect=${redirect}`);
    await fill(0, 'employee');
    await fill(1, 'work-password');
    await submit();
    expect(mocks.login).toHaveBeenCalledWith(
      expect.objectContaining({ username: 'employee', password: 'work-password' })
    );
    expect(mocks.login.mock.calls[0][0]).not.toHaveProperty('code');
    expect(router.currentRoute.value.fullPath).toBe(target);
  });
  it('注册校验确认密码，通过后不带验证码并返回带用户名的登录页', async () => {
    const router = await mount('/register');
    await fill(0, 'new_employee');
    await fill(1, 'work-password');
    const validatePassword = formRules.confirmPassword[1].validator;
    const callback = vi.fn();
    validatePassword({}, 'different', callback);
    expect(callback).toHaveBeenCalledWith(
      expect.objectContaining({ message: 'register.rule.confirmPassword.equalToPassword' })
    );
    callback.mockClear();
    validatePassword({}, 'work-password', callback);
    expect(callback).toHaveBeenCalledWith(undefined);
    await fill(2, 'work-password');
    await submit();
    expect(mocks.register).toHaveBeenCalledOnce();
    expect(mocks.register.mock.calls[0][0]).not.toHaveProperty('code');
    expect(mocks.alert).toHaveBeenCalledOnce();
    expect(router.currentRoute.value.path).toBe('/login');
    expect(router.currentRoute.value.query.username).toBe('new_employee');
    expect(host.querySelector<HTMLInputElement>('input[autocomplete="username"]')?.value).toBe('new_employee');
  });
  it('Navbar 删除 GitHub 和项目文档按钮，Logo 使用不受全局覆盖的 flex 与间距', () => {
    const navbar = readFileSync('src/layout/components/Navbar.vue', 'utf8');
    expect(navbar).not.toMatch(/ruo-yi-git|ruo-yi-doc|Github|navbar\.document/);
    const logo = readFileSync('src/layout/components/Sidebar/Logo.vue', 'utf8');
    expect(logo).toMatch(/display:\s*flex\s*!important/);
    expect(logo).toMatch(/gap:\s*11px/);
    expect(logo).toMatch(/padding:\s*0 12px/);
    expect(logo).toMatch(/\.sidebar-logo-link\s*\{\s*gap:\s*0;\s*padding:\s*0;/);
  });
});

describe('MaoMaoAgent 运营统计大盘', () => {
  it('API 默认请求 14 天，并传递指定天数', async () => {
    await getDashboardOverview();
    expect(mocks.request).toHaveBeenLastCalledWith({
      url: '/multiAgent/dashboard/overview',
      method: 'get',
      params: { days: 14 }
    });
    await getDashboardOverview(30);
    expect(mocks.request).toHaveBeenLastCalledWith(expect.objectContaining({ params: { days: 30 } }));
  });
  it('渲染真实 KPI、最近会话并移除了快捷管理，且将多行工具名清洗为单行防止 Top 10 重叠', async () => {
    const multilineFixture = structuredClone(fixture);
    multilineFixture.toolUsageTop = [
      {
        name: "bash -c 'cd $WORKSPACE\nimport fitz\ndoc = fitz.open(\"output.pdf\")'",
        spanType: 'SCRIPT',
        calls: 45,
        successRate: 95.6,
        avgDurationMs: 1320
      }
    ];
    mocks.request.mockResolvedValue({ data: multilineFixture });
    await mount('/index');
    const cards = [...host.querySelectorAll('.kpi-card strong')].map(item => item.textContent);
    expect(cards).toEqual(['120', '640', '1,430,000', '15', '36']);
    expect(host.textContent).toContain('缓存命中率 25.6%');
    expect(host.textContent).toContain('平均响应 4.82 秒');
    expect(host.textContent).toContain('今日新增 8');
    expect(host.textContent).toContain('周报整理');
    expect(host.textContent).toContain('用户昵称');
    expect(host.textContent).toContain('测试员工');
    expect(host.textContent).not.toContain('1769000000000000011');
    expect(host.textContent).not.toContain('用户 ID');
    expect(host.querySelector('.quick-panel')).toBeNull();
    expect(host.textContent).not.toContain('快捷管理');
    expect(host.querySelector('a[href="/historyAndData/session"]')?.textContent).toContain('查看全部历史会话');
    expect(host.querySelector('a[href="/historyAndData/usage"]')?.textContent).toContain('查看用量统计');
    expect(host.querySelector('a[href="/workspace"]')?.textContent).toContain('进入 AI 工作台');
    expect(mocks.charts).toHaveLength(4);
    const options = mocks.charts.map(chart => chart.setOption.mock.calls.at(-1)![0]);
    expect(options[0].series.map((item: any) => item.data)).toEqual([[5], [28]]);
    expect(options[1].series.map((item: any) => item.data)).toEqual([[45000], [6200]]);
    expect(options[2].series[0].data).toEqual([{ name: 'deepseek-chat', value: 180 }]);
    expect(options[3].series[0].data).toEqual([45]);
    expect(options[3].yAxis.data[0]).not.toMatch(/[\r\n]/);
    expect(options[3].yAxis.data[0]).toContain('… · SCRIPT');
  });
  it('昵称缺失时回退账号，账号也缺失时显示占位符，不展示用户 ID', async () => {
    const data = structuredClone(fixture);
    data.recentSessions = [
      { ...data.recentSessions[0], nickName: '' },
      { ...data.recentSessions[0], id: 'other', nickName: '', userName: '' }
    ];
    mocks.request.mockResolvedValue({ data });
    await mount('/index');
    const users = [...host.querySelectorAll('tbody tr')].map(row => row.children[1].textContent);
    expect(users).toEqual(['employee', '—']);
    expect(host.textContent).not.toContain('1769000000000000011');
  });
  it('切换范围和刷新会重新请求，复用图表，窗口变化后 resize，卸载时清理', async () => {
    await mount('/index');
    const select = host.querySelector('.range-select')!;
    select.dispatchEvent(new Event('click', { bubbles: true }));
    await settle();
    const option = [...document.querySelectorAll<HTMLElement>('.el-select-dropdown__item')].find(
      item => item.textContent === '近 7 天'
    )!;
    option.click();
    await settle();
    expect(mocks.request).toHaveBeenLastCalledWith(expect.objectContaining({ params: { days: 7 } }));
    [...host.querySelectorAll<HTMLButtonElement>('button')]
      .find(button => button.textContent?.trim() === '刷新')!
      .click();
    await settle();
    expect(mocks.request).toHaveBeenCalledTimes(3);
    expect(mocks.charts).toHaveLength(4);
    const chart = mocks.charts[0];
    const count = chart.resize.mock.calls.length;
    window.dispatchEvent(new Event('resize'));
    mocks.resizeCallback!();
    expect(chart.resize.mock.calls.length).toBe(count + 2);
    app!.unmount();
    app = undefined;
    expect(mocks.disconnect).toHaveBeenCalled();
    mocks.charts.forEach(item => expect(item.dispose).toHaveBeenCalledOnce());
    const afterUnmount = chart.resize.mock.calls.length;
    window.dispatchEvent(new Event('resize'));
    expect(chart.resize.mock.calls.length).toBe(afterUnmount);
  });
  it('空库显示零指标与友好空态，不创建空图表', async () => {
    const empty = structuredClone(fixture);
    for (const key of Object.keys(empty.summary) as (keyof DashboardOverview['summary'])[]) empty.summary[key] = 0;
    empty.dailyTrend = [{ date: '2026-12-21', sessions: 0, messages: 0, promptTokens: 0, completionTokens: 0 }];
    empty.modelDistribution = [{ ...empty.modelDistribution[0], calls: 0 }];
    empty.toolUsageTop = [];
    empty.recentSessions = [];
    mocks.request.mockResolvedValue({ data: empty });
    await mount('/index');
    expect([...host.querySelectorAll('.kpi-card strong')].map(item => item.textContent)).toEqual([
      '0',
      '0',
      '0',
      '0',
      '0'
    ]);
    expect(host.querySelectorAll('.el-empty')).toHaveLength(7);
    expect(host.textContent).toContain('部门 Token 消耗排行 Top 10');
    expect(host.textContent).toContain('用户 Token 消耗排行 Top 10');
    expect(host.textContent).not.toMatch(/NaN|undefined/);
    expect(mocks.charts).toHaveLength(0);
  });
  it('请求失败展示重试提示，刷新后恢复真实数据', async () => {
    mocks.request.mockRejectedValueOnce(new Error('unavailable'));
    await mount('/index');
    expect(host.textContent).toContain('运营数据加载失败，请点击刷新重试');
    expect(host.querySelectorAll('.kpi-card')).toHaveLength(0);
    [...host.querySelectorAll<HTMLButtonElement>('button')]
      .find(button => button.textContent?.trim() === '刷新')!
      .click();
    await settle();
    expect(host.querySelectorAll('.kpi-card')).toHaveLength(5);
    expect(host.querySelector('.load-error')).toBeNull();
  });
});
