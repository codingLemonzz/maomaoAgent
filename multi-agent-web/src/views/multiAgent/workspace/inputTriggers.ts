import type { SessionCapabilities, SessionFile } from '@/api/multiAgent/types';
export interface InputTriggerOption {
  key: string;
  kind: 'skill' | 'command' | 'agent' | 'file';
  label: string;
  description?: string;
  insertion: string;
  file?: SessionFile;
}
export function inputTrigger(text: string, caret: number) {
  const match = /(?:^|\s)([/@])([^\s/@]*)$/.exec(text.slice(0, caret));
  return match ? { symbol: match[1], query: match[2], start: caret - match[2].length - 1, end: caret } : undefined;
}
export function triggerOptions(
  symbol: string,
  query: string,
  capabilities: SessionCapabilities,
  files: SessionFile[]
): InputTriggerOption[] {
  const options: InputTriggerOption[] =
    symbol === '/'
      ? [
          { key: 'command:plan', kind: 'command', label: '/plan', description: '先制定任务计划', insertion: '/plan ' },
          ...capabilities.skills.map(skill => ({
            key: `skill:${skill.id ?? skill.skillKey}`,
            kind: 'skill' as const,
            label: skill.skillName || skill.skillKey,
            description: skill.whenToUse || skill.description || skill.skillKey,
            insertion: `/${skill.skillKey} `
          }))
        ]
      : [
          ...files.map(file => ({
            key: `file:${file.id}`,
            kind: 'file' as const,
            label: file.fileName,
            description: file.direction === 'INPUT' ? '会话上传文件' : '沙箱产物',
            insertion: `@${file.fileName.includes(' ') ? JSON.stringify(file.fileName) : file.fileName} `,
            file
          })),
          ...capabilities.subagents.map(agent => ({
            key: `agent:${agent.id ?? agent.agentCode}`,
            kind: 'agent' as const,
            label: agent.agentName || agent.agentCode,
            description: agent.description || agent.agentCode,
            insertion: `@${agent.agentCode} `
          }))
        ];
  const keyword = query.toLowerCase();
  return options
    .filter(option => `${option.label} ${option.description} ${option.insertion}`.toLowerCase().includes(keyword))
    .slice(0, 50);
}
