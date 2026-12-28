import type { SessionCapabilities, SessionFile } from '@/api/multiAgent/types';
import type { WorkspaceTrace } from './types';

export type UserMentionKind = 'skill' | 'agent' | 'command' | 'file';

export interface UserMentionItem {
  kind: UserMentionKind;
  label: string;
  code: string;
  raw: string;
  description?: string;
  start: number;
  end: number;
}

export type UserMessageSegment =
  | { type: 'text'; text: string }
  | { type: 'mention'; mention: UserMentionItem };

export interface ParsedUserMessage {
  segments: UserMessageSegment[];
  hasMentions: boolean;
}

export interface ComposerLeadingSplit {
  leading: UserMentionItem[];
  prefix: string;
  body: string;
}

export interface MentionCatalog {
  capabilities?: SessionCapabilities;
  files?: SessionFile[];
  traces?: WorkspaceTrace[];
}

interface LookupMaps {
  skills: Map<string, { skillKey: string; skillName?: string; description?: string }>;
  agents: Map<string, { agentCode: string; agentName?: string; description?: string }>;
  files: Map<string, { fileName: string }>;
}

const VALID_PREFIX_RE = /[\s\u3000([（【]/;
const TRAILING_PUNCT_RE = /[，。！？；：、,.;!?）)\]】]+$/;

function buildLookup(catalog: MentionCatalog): LookupMaps {
  const skills = new Map<string, { skillKey: string; skillName?: string; description?: string }>();
  const agents = new Map<string, { agentCode: string; agentName?: string; description?: string }>();
  const files = new Map<string, { fileName: string }>();

  for (const skill of catalog.capabilities?.skills || []) {
    const key = skill.skillKey?.trim();
    if (!key) continue;
    skills.set(key.toLowerCase(), {
      skillKey: key,
      skillName: skill.skillName?.trim() || undefined,
      description: skill.whenToUse || skill.description || undefined
    });
  }
  for (const agent of catalog.capabilities?.subagents || []) {
    const code = agent.agentCode?.trim();
    if (!code) continue;
    agents.set(code.toLowerCase(), {
      agentCode: code,
      agentName: agent.agentName?.trim() || undefined,
      description: agent.description || undefined
    });
  }
  for (const file of catalog.files || []) {
    const name = file.fileName?.trim();
    if (!name) continue;
    files.set(name.toLowerCase(), { fileName: name });
  }
  for (const trace of catalog.traces || []) {
    if (trace.kind === 'SKILL') {
      const key = String(trace.meta?.skillKey || trace.title || '').trim();
      if (key && !skills.has(key.toLowerCase())) {
        skills.set(key.toLowerCase(), { skillKey: key });
      }
    } else if (trace.kind === 'SUBAGENT') {
      const code = String(trace.meta?.agentCode || '').trim();
      if (code && !agents.has(code.toLowerCase())) {
        agents.set(code.toLowerCase(), { agentCode: code });
      }
    }
  }
  return { skills, agents, files };
}

function resolveCandidate(
  symbol: '/' | '@',
  token: string,
  quoted: boolean,
  lookup: LookupMaps
): Omit<UserMentionItem, 'raw' | 'start' | 'end'> | undefined {
  if (!token) return undefined;
  const lower = token.toLowerCase();
  if (symbol === '/') {
    if (lower === 'plan') {
      return { kind: 'command', label: 'plan', code: '/plan', description: '先制定任务计划再逐步执行' };
    }
    const skill = lookup.skills.get(lower);
    if (skill) {
      return {
        kind: 'skill',
        label: skill.skillName || skill.skillKey,
        code: `/${skill.skillKey}`,
        description: skill.description
      };
    }
    return undefined;
  }

  if (!quoted) {
    const agent = lookup.agents.get(lower);
    if (agent) {
      return {
        kind: 'agent',
        label: agent.agentName || agent.agentCode,
        code: `@${agent.agentCode}`,
        description: agent.description
      };
    }
  }
  const file = lookup.files.get(lower);
  if (file) {
    return { kind: 'file', label: file.fileName, code: `@${file.fileName}`, description: '引用会话文件' };
  }
  return undefined;
}

/** 扫描文本中所有通过白名单校验的 /技能、/plan、@子Agent、@文件 引用，绝不误伤 URL/路径/邮箱/普通文字。 */
export function scanVerifiedMentions(content: string, catalog: MentionCatalog): UserMentionItem[] {
  if (!content) return [];
  const lookup = buildLookup(catalog);
  const mentions: UserMentionItem[] = [];
  let index = 0;

  while (index < content.length) {
    const ch = content[index];
    if ((ch === '/' || ch === '@') && (index === 0 || VALID_PREFIX_RE.test(content[index - 1]))) {
      if (ch === '@' && content[index + 1] === '"') {
        const close = content.indexOf('"', index + 2);
        if (close > index + 2) {
          const inner = content.slice(index + 2, close);
          const resolved = resolveCandidate('@', inner, true, lookup);
          if (resolved) {
            mentions.push({ ...resolved, raw: content.slice(index, close + 1), start: index, end: close + 1 });
            index = close + 1;
            continue;
          }
        }
      }
      let end = index + 1;
      while (end < content.length && !/[\s\u3000，。！？；：、（）【】]/.test(content[end])) end++;
      let rawToken = content.slice(index + 1, end);
      let resolved = resolveCandidate(ch, rawToken, false, lookup);
      let matchedEnd = end;
      if (!resolved) {
        const stripped = rawToken.replace(TRAILING_PUNCT_RE, '');
        if (stripped && stripped.length < rawToken.length) {
          resolved = resolveCandidate(ch, stripped, false, lookup);
          if (resolved) {
            matchedEnd = index + 1 + stripped.length;
            rawToken = stripped;
          }
        }
      }
      if (resolved) {
        mentions.push({ ...resolved, raw: content.slice(index, matchedEnd), start: index, end: matchedEnd });
        index = matchedEnd;
        continue;
      }
      index = end;
      continue;
    }
    index++;
  }
  return mentions;
}

/** 将用户消息拆分为内联文本与已校验令牌段，所有合法引用自然融在气泡正文内。 */
export function parseUserMessageContent(content: string | undefined, catalog: MentionCatalog): ParsedUserMessage {
  const source = content || '';
  const all = scanVerifiedMentions(source, catalog);
  if (!all.length) {
    return {
      segments: source ? [{ type: 'text', text: source }] : [],
      hasMentions: false
    };
  }

  const segments: UserMessageSegment[] = [];
  let pos = 0;
  for (const item of all) {
    if (item.start > pos) {
      segments.push({ type: 'text', text: source.slice(pos, item.start) });
    }
    segments.push({ type: 'mention', mention: item });
    pos = item.end;
  }
  if (pos < source.length) {
    segments.push({ type: 'text', text: source.slice(pos) });
  }

  return { segments, hasMentions: true };
}

/**
 * 输入框内联令牌拆解（Antigravity 风格）：
 * 仅当开头的 /技能、/plan 或 @子Agent 已确认（后面跟着空白分隔符）时转为原地内联令牌，
 * 并把剩余文本交给紧随其后的 textarea 编辑，避免原始文本重复显示。
 */
export function splitComposerLeadingInvocations(content: string, catalog: MentionCatalog): ComposerLeadingSplit {
  if (!content) return { leading: [], prefix: '', body: '' };
  const all = scanVerifiedMentions(content, catalog);
  if (!all.length) return { leading: [], prefix: '', body: content };

  const leading: UserMentionItem[] = [];
  let cursor = 0;
  for (const item of all) {
    if (item.kind === 'file') break;
    const gap = content.slice(cursor, item.start);
    if (!/^[\t \u3000]*$/.test(gap)) break;
    const nextChar = content[item.end];
    // 未敲空格确认前保持在 textarea 中，不打断用户输入或自动补全。
    if (nextChar !== ' ' && nextChar !== '\t' && nextChar !== '\u3000') break;
    leading.push(item);
    cursor = item.end + 1;
  }

  if (!leading.length) return { leading: [], prefix: '', body: content };
  return {
    leading,
    prefix: content.slice(0, cursor),
    body: content.slice(cursor)
  };
}

/** 从输入框文本中移除指定的已识别调用令牌并清理紧邻空格。 */
export function removeMentionToken(content: string, item: UserMentionItem): string {
  const before = content.slice(0, item.start);
  let after = content.slice(item.end);
  if ((before === '' || /\s$/.test(before)) && /^[ \t\u3000]/.test(after)) {
    after = after.slice(1);
  }
  return before + after;
}
