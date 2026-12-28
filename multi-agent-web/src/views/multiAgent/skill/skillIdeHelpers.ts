import type { SkillFileEntry } from '@/api/multiAgent/types';

export interface SkillTreeNode extends SkillFileEntry {
  name: string;
  children?: SkillTreeNode[];
}
export function isValidRelativePath(path: string): boolean {
  return (
    !!path &&
    path.length <= 240 &&
    !/[\\:]/.test(path) &&
    !Array.from(path).some(char => char.charCodeAt(0) < 32 || char.charCodeAt(0) === 127) &&
    path.split('/').every(part => !!part && part !== '.' && part !== '..' && part.trim() === part)
  );
}
export function buildFileTree(files: SkillFileEntry[]): SkillTreeNode[] {
  const nodes = new Map<string, SkillTreeNode>();
  const roots: SkillTreeNode[] = [];
  for (const file of files) {
    const path = file.directory ? file.path.replace(/\/$/, '') : file.path;
    if (!isValidRelativePath(path)) continue;
    const parts = path.split('/');
    let siblings = roots;
    for (let i = 0; i < parts.length; i++) {
      const key = parts.slice(0, i + 1).join('/');
      const directory = i < parts.length - 1 || file.directory;
      let node = nodes.get(key);
      if (!node) {
        node = {
          path: key,
          name: parts[i],
          directory,
          size: 0,
          text: false,
          script: false,
          ...(directory ? { children: [] } : {})
        };
        nodes.set(key, node);
        siblings.push(node);
      }
      if (i === parts.length - 1) Object.assign(node, file, { path: key });
      if (directory) siblings = node.children ||= [];
    }
  }
  const pending = [roots];
  while (pending.length) {
    const level = pending.pop()!;
    level.sort((a, b) => Number(b.directory) - Number(a.directory) || a.name.localeCompare(b.name, 'en'));
    for (const node of level) if (node.children) pending.push(node.children);
  }
  return roots;
}
export function detectLanguage(
  path: string
): 'python' | 'markdown' | 'json' | 'yaml' | 'javascript' | 'typescript' | 'text' {
  const extension = path.split('.').pop()?.toLowerCase();
  if (extension === 'py') return 'python';
  if (extension === 'md' || extension === 'markdown') return 'markdown';
  if (extension === 'json') return 'json';
  if (extension === 'yml' || extension === 'yaml') return 'yaml';
  if (extension === 'ts' || extension === 'tsx') return 'typescript';
  if (['js', 'jsx', 'mjs', 'cjs'].includes(extension || '')) return 'javascript';
  return 'text';
}
export function isDirty(tab: { content?: string | null; savedContent?: string | null }): boolean {
  return (tab.content ?? '') !== (tab.savedContent ?? '');
}
export function isProtectedSkillFile(path: string): boolean {
  return path === 'SKILL.md';
}
export function isProtectedPythonPackage(name: string): boolean {
  return ['pip', 'setuptools', 'wheel'].includes(name.toLowerCase().replace(/[-_.]+/g, '-'));
}
const requirementName = '[A-Za-z0-9][A-Za-z0-9._-]*';
const requirementVersion = '(?:===|~=|==|!=|<=|>=|<|>)\\s*[A-Za-z0-9][A-Za-z0-9.*+!_-]*';
const requirementVersions = requirementVersion + '(?:\\s*,\\s*' + requirementVersion + ')*';
const markerVariable =
  '(?:python_version|python_full_version|os_name|sys_platform|platform_release|platform_system|platform_version|platform_machine|platform_python_implementation|implementation_name|implementation_version|extra)';
const markerLiteral = '(?:\'[^\'\\r\\n;`$&|<>\\\\]*\'|"[^"\\r\\n;`$&|<>\\\\]*")';
const markerOperand = '(?:' + markerVariable + '|' + markerLiteral + ')';
const requirementMarker = markerOperand + '\\s*(?:===|~=|==|!=|<=|>=|<|>|not\\s+in|in)\\s*' + markerOperand;
const markerGroup =
  '(?:' +
  requirementMarker +
  '|\\(\\s*' +
  requirementMarker +
  '(?:\\s+(?:and|or)\\s+' +
  requirementMarker +
  ')*\\s*\\))';
const requirementSpec = new RegExp(
  '^' +
    requirementName +
    '(?:\\s*\\[\\s*' +
    requirementName +
    '(?:\\s*,\\s*' +
    requirementName +
    ')*\\s*\\])?' +
    '(?:\\s*(?:' +
    requirementVersions +
    '|\\(\\s*' +
    requirementVersions +
    '\\s*\\)))?' +
    '(?:\\s*;\\s*' +
    markerGroup +
    '(?:\\s+(?:and|or)\\s+' +
    markerGroup +
    ')*)?$'
);
export function parseRequirements(text: string) {
  const lines = text.split(/\r?\n/);
  const specs: string[] = [];
  const invalidLines: number[] = [];
  let ignoredLines = 0;
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i].trim();
    if (!line || line.startsWith('#')) {
      ignoredLines++;
      continue;
    }
    // 与沙箱接口一致，支持命名 PEP 508 依赖、extras 和环境标记。
    if (line.length > 1000 || !requirementSpec.test(line)) {
      invalidLines.push(i + 1);
    } else specs.push(line);
  }
  return { specs, invalidLines, ignoredLines };
}
export function validateSkillZip(file: File): string | undefined {
  if (!/\.zip$/i.test(file.name)) return '请选择 .zip 技能包';
  if (file.size > 20 * 1024 * 1024) return '技能包不能超过 20MB';
  if (!file.size) return '技能包不能为空';
}
export function formatFileSize(size: number): string {
  if (size >= 1024 * 1024) return `${(size / 1024 / 1024).toFixed(1)} MB`;
  if (size >= 1024) return `${(size / 1024).toFixed(1)} KB`;
  return `${size} B`;
}
