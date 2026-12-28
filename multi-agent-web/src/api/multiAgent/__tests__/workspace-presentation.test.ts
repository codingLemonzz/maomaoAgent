import { readFileSync, readdirSync } from 'node:fs';
import postcss from 'postcss';
import { describe, expect, it } from 'vitest';
import { formatFileSize, groupSessions, hasManagementMenu } from '@/views/multiAgent/workspace/presentation';

describe('DSH workspace presentation contracts', () => {
  it('会话按本地自然日分组并按最新活动排序，保留字符串 ID', () => {
    const sessions = [
      { id: '1769000000000000001', mainAgentId: '1', lastActiveTime: '2026-12-10 09:00:00' },
      { id: '2', mainAgentId: '1', lastActiveTime: '2026-12-09 23:59:00' },
      { id: '3', mainAgentId: '1', lastActiveTime: '2026-12-05 12:00:00' },
      { id: '4', mainAgentId: '1', lastActiveTime: '2026-11-10 09:00:00' },
      { id: '5', mainAgentId: '1', lastActiveTime: '2026-12-10 11:00:00' }
    ];
    const groups = groupSessions(sessions, new Date(2026, 11, 10, 12));
    expect(groups.map(group => group.label)).toEqual(['今天', '昨天', '近 7 天', '更早']);
    expect(groups[0].sessions.map(session => session.id)).toEqual(['5', '1769000000000000001']);
    expect(sessions[0].id).toBe('1769000000000000001');
  });
  it('仅工作台权限不会显示后台入口，真正可见的后台菜单可以显示', () => {
    expect(hasManagementMenu([{ path: 'multiAgent', children: [{ path: 'workspace', hidden: true }] }])).toBe(false);
    expect(hasManagementMenu([{ path: 'multiAgent', children: [{ path: 'agent' }] }])).toBe(true);
    expect(hasManagementMenu([{ path: 'system', hidden: true, children: [{ path: 'user' }] }])).toBe(false);
  });
  it('文件大小展示覆盖空值和各单位', () => {
    expect([undefined, 12, 2048, 1048576].map(formatFileSize)).toEqual(['', '12 B', '2.0 KB', '1.0 MB']);
  });
  it('每个 CSS 选择器均限定在 workspace 根，完整保留浅深色关键 Token', () => {
    const css = readFileSync('src/views/multiAgent/workspace/dsh-theme.css', 'utf8');
    postcss.parse(css).walkRules(rule => {
      if (rule.parent?.type === 'atrule' && rule.parent.name.endsWith('keyframes')) return;
      for (const selector of rule.selectors)
        expect(selector.trim().startsWith('.dsh-workspace-root'), selector).toBe(true);
    });
    expect(css).toContain('.dsh-workspace-root[data-ds-dark-theme]');
    expect(css).toContain('--dsh-chat-content-width: clamp(680px, 64%, 920px)');
    expect(css).toContain('--dsh-composer-card-max-width: calc(var(--dsh-chat-content-width) + 32px)');
    expect(css).toContain('--dsw-radius-panel: 28px');
    expect(css).toContain('--dsw-elevation-soft:');
    expect(css).toContain('--dsw-specific-sidebar-fill: var(--dsw-static-neutral-bluish-900)');
  });
  it('SQL 隐藏工作台菜单并保留父子 RBAC 节点', () => {
    const sql = readFileSync('../docs/sql/multi_agent_mysql.sql', 'utf8');
    expect(sql).toMatch(/VALUES \(1769000000000000010,[^\n]+'C', '1', '0', 'multiAgent:session:use'/);
    expect(sql).toMatch(/VALUES \(1769000000000000011,[^\n]+1769000000000000010[^\n]+'multiAgent:session:use'/);
  });
});

describe('7B 原生选择器与图标清理契约', () => {
  it('整个工作台没有原生 select 或 Unicode 控制占位符', () => {
    const root = 'src/views/multiAgent/workspace';
    const files = readdirSync(root, { recursive: true }).filter(name => String(name).endsWith('.vue'));
    for (const file of files) {
      const source = readFileSync(root + '/' + file, 'utf8');
      expect(source, String(file)).not.toMatch(/<select\b/);
      expect(source, String(file)).not.toMatch(/[▱▾⇄◴⛶⊡⌄📌⊞⊟⏱⌖⌨]/u);
    }
  });
  it('任务菜单向右展开，思考动画只移动光泽且保留 48px 淡出', () => {
    const css = postcss.parse(readFileSync('src/views/multiAgent/workspace/dsh-theme.css', 'utf8'));
    const declarations: Record<string, string> = {};
    css.walkRules('.dsh-workspace-root .dsh-task-popover', rule =>
      rule.walkDecls(decl => {
        declarations[decl.prop] = decl.value;
      })
    );
    expect(declarations).toMatchObject({
      left: '0',
      right: 'auto',
      top: 'calc(100% + 6px)',
      'z-index': '40',
      'min-width': '300px'
    });
    const source = css.toString();
    expect(source).toContain('2.2s linear infinite');
    expect(source).toContain('black calc(100% - 48px)');
    expect(source).toContain('summary::-webkit-details-marker');
    expect(source).toContain('dsh-tree-chevron');
  });
});

it('窄轨更多按钮与上方按钮统一 36px 居中', () => {
  const declarations: Record<string, string> = {};
  postcss
    .parse(readFileSync('src/views/multiAgent/workspace/dsh-theme.css', 'utf8'))
    .walkRules('.dsh-workspace-root .is-collapsed .dsh-more-trigger', rule =>
      rule.walkDecls(decl => {
        declarations[decl.prop] = decl.value;
      })
    );
  expect(declarations).toMatchObject({
    width: '36px',
    height: '36px',
    padding: '0',
    'align-items': 'center',
    'justify-content': 'center'
  });
});
