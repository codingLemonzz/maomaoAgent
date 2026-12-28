import { BridgeClient, type BridgeConfig } from './client.js';
interface Candidate { name: string; description: string; whenToUse?: string; invocation: { modelInvocable: boolean; userInvocable: boolean }; source: string; provider: string; rank: number; locator: unknown }
export const name = 'enterprise-skill-loader';
export const inject = ['skills'];
export function apply(ctx: { skills: { registerProvider(create: (control: unknown) => { name: string; list(): Promise<Candidate[]>; get(candidate: Candidate): Promise<unknown> }): () => void } }, config: BridgeConfig): void {
  const client = new BridgeClient(config);
  ctx.skills.registerProvider(() => ({ name,
    async list() {
      const skills = await client.call<{ skillKey: string; description?: string; whenToUse?: string }[]>('skill.list');
      return skills.map(skill => ({ name: skill.skillKey, description: skill.description ?? skill.skillKey, whenToUse: skill.whenToUse,
        invocation: { modelInvocable: true, userInvocable: true }, source: 'enterprise', provider: name, rank: 0, locator: skill.skillKey }));
    },
    async get(candidate) {
      const skill = await client.call<{ skillKey: string; skillMd: string; description?: string; whenToUse?: string; packageUrl?: string }>('skill.get', { skillKey: candidate.name });
      return { ...candidate, content: skill.skillMd, ...(skill.packageUrl ? { resourceBase: { kind: 'url', url: skill.packageUrl } } : {}) };
    }
  }));
}
