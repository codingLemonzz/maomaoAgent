import type { ModelOption, Session, SessionCapabilities } from '@/api/multiAgent/types';

export function getAuthorizedModels(capabilities?: SessionCapabilities): ModelOption[] {
  // 新接口明确返回空数组时，不能用旧字段补回模型。
  const models =
    capabilities?.modelItems ??
    Array.from(new Set(capabilities?.models), modelCode => ({
      modelCode,
      modelName: modelCode
    }));
  return models.filter(item => item.modelCode?.trim());
}

export function formatFileSize(size?: number) {
  if (size == null) return '';
  if (size < 1024) return `${size} B`;
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`;
  return `${(size / 1024 / 1024).toFixed(1)} MB`;
}

export function groupSessions(sessions: Session[], now = new Date()) {
  const midnight = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
  const yesterday = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1).getTime();
  const week = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 6).getTime();
  const groups = ['今天', '昨天', '近 7 天', '更早'].map(label => ({ label, sessions: [] as Session[] }));
  const dated = sessions.map(session => ({
    session,
    time: new Date((session.lastActiveTime || session.createTime || '').replace(' ', 'T')).getTime() || 0
  }));
  for (const item of dated.toSorted((a, b) => b.time - a.time)) {
    groups[item.time >= midnight ? 0 : item.time >= yesterday ? 1 : item.time >= week ? 2 : 3].sessions.push(
      item.session
    );
  }
  return groups.filter(group => group.sessions.length);
}

export interface WorkspaceMenu {
  hidden?: boolean | string | number;
  path: string;
  children?: WorkspaceMenu[];
}
export function hasManagementMenu(menus: WorkspaceMenu[]): boolean {
  return menus.some(
    menu =>
      !menu.hidden &&
      (menu.children?.length ? hasManagementMenu(menu.children) : !/workspace|^#|^https?:/i.test(menu.path))
  );
}

export function canAccessManagement(roles: string[], permissions: string[], menus: WorkspaceMenu[]): boolean {
  return (
    roles.includes('superadmin') || roles.includes('admin') || permissions.includes('*:*:*') || hasManagementMenu(menus)
  );
}

export function workspaceGroups(sessions: Session[], extra: string[] = [], sort: 'active' | 'created' = 'active') {
  const names = [...new Set([...extra, ...sessions.map(session => session.groupName || '')].filter(Boolean))].toSorted(
    (a, b) => a.localeCompare(b, 'zh-CN')
  );
  return [...names, ''].map(name => ({
    name,
    label: name || '未分组',
    sessions: sessions
      .filter(session => (session.groupName || '') === name)
      .toSorted((a, b) => {
        const pin = Number(b.pinned === '1') - Number(a.pinned === '1');
        if (pin) return pin;
        const left = sort === 'created' ? a.createTime : a.lastActiveTime || a.createTime,
          right = sort === 'created' ? b.createTime : b.lastActiveTime || b.createTime;
        return (Date.parse((right || '').replace(' ', 'T')) || 0) - (Date.parse((left || '').replace(' ', 'T')) || 0);
      })
  }));
}
export function relativeSessionTime(time?: string, now = Date.now()) {
  const elapsed = Math.max(0, now - (Date.parse((time || '').replace(' ', 'T')) || now));
  if (elapsed < 3600000) return '刚刚';
  if (elapsed < 86400000) return `${Math.floor(elapsed / 3600000)}小时`;
  return `${Math.floor(elapsed / 86400000)}天`;
}
