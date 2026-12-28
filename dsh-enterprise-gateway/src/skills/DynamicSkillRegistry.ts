import { randomUUID } from 'node:crypto';
import type { AuthorizedSkill, Emit, TraceSpan } from '../types.js';
import type { SandboxInstance } from '../sandbox/types.js';
import type { SkillPackageManager } from './SkillPackageManager.js';
export class DynamicSkillRegistry {
  private readonly skills = new Map<string, AuthorizedSkill>();
  constructor(skills: readonly AuthorizedSkill[], private readonly emit: Emit) {
    for (const skill of skills) {
      if (!/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(skill.skillKey) || this.skills.has(skill.skillKey)) throw new Error('Invalid or duplicate authorized skill key');
      this.skills.set(skill.skillKey, { ...skill });
    }
  }
  get(skillKey: string): AuthorizedSkill | undefined {
    return this.skills.get(skillKey);
  }
  catalog(): (Omit<AuthorizedSkill, 'skillMd' | 'packageUrl'> & { hasPackage: boolean })[] {
    return [...this.skills.values()].map(({ skillKey, description, whenToUse, hasScripts, packageUrl }) =>
      ({ skillKey, description: description ?? skillKey, whenToUse, hasScripts, hasPackage: Boolean(packageUrl) }));
  }
  load(skillKey: string, trace?: TraceSpan): AuthorizedSkill {
    const startedAt = trace?.startedAt ?? Date.now();
    const skill = this.skills.get(skillKey);
    if (!skill) throw new Error(`Skill is not authorized: ${skillKey}`);
    const completedAt = Date.now();
    this.emit('skill.loaded', { skillKey, spanId: trace?.spanId ?? randomUUID(), parentSpanId: trace?.parentSpanId,
      startedAt, completedAt, durationMs: Math.max(0, completedAt - startedAt), status: 'SUCCESS' });
    const { packageUrl: _packageUrl, ...loaded } = skill;
    return loaded;
  }
  async loadAsync(skillKey: string, options: { sandbox?: SandboxInstance; jwt?: string; signal?: AbortSignal; packageManager?: SkillPackageManager; trace?: TraceSpan } = {}) {
    const skill = this.skills.get(skillKey);
    if (!skill) throw new Error(`Skill is not authorized: ${skillKey}`);
    if (!skill.packageUrl || !options.sandbox || !options.packageManager || !options.jwt) return this.load(skillKey, options.trace);
    const startedAt = options.trace?.startedAt ?? Date.now();
    let mounted;
    try {
      mounted = await options.packageManager.materializeToSandbox(options.sandbox, skill, options.jwt, options.signal ?? new AbortController().signal);
    } catch { throw new Error(`Skill package could not be loaded: ${skillKey}`); }
    const completedAt = Date.now();
    this.emit('skill.loaded', { skillKey, spanId: options.trace?.spanId ?? randomUUID(), parentSpanId: options.trace?.parentSpanId,
      startedAt, completedAt, durationMs: Math.max(0, completedAt - startedAt), status: 'SUCCESS', baseDir: mounted.baseDir, fileCount: mounted.files.length });
    const { packageUrl: _packageUrl, ...loaded } = skill;
    return { ...loaded, ...mounted,
      resourceHint: `本技能附带文件已挂载至 /workspace/.skills/${skill.skillKey}，请基于该目录解析相对路径；可通过 script_exec 使用 python3 运行脚本，最终交付物仍写入 outputs/。` };
  }
}
