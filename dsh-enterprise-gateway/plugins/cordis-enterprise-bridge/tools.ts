import { BridgeClient, type BridgeConfig } from './client.js';
export const name = 'enterprise-tools';
export const inject = ['tools'];
interface Tool { name: string; description: string; parameters: Record<string, unknown>; environment: 'independent';
  output: { schema: Record<string, unknown>; render(args: unknown, value: unknown): { type: string; text: string }[] };
  execute(args: unknown, exec: { signal: AbortSignal }): Promise<unknown> }
export function apply(ctx: { tools: { register(tool: Tool): unknown } }, config: BridgeConfig & { mcpCodes: string[] }): void {
  const client = new BridgeClient(config);
  const output = { schema: {}, render: (_args: unknown, value: unknown) => [{ type: 'text', text: JSON.stringify(value) }] };
  ctx.tools.register({ name: 'enterprise_script', description: 'Run batch argv in the session sandbox. Use relative paths or WORKSPACE env; save artifacts in outputs/.', environment: 'independent',
    parameters: { type: 'object', properties: { argv: { type: 'array', items: { type: 'string' }, minItems: 1 }, cwd: { type: 'string' } }, required: ['argv'], additionalProperties: false }, output,
    execute: async (args, exec) => client.call('process.exec', { ...(args as Record<string, unknown>), cwd: (args as { cwd?: string }).cwd ?? '/workspace' }, exec.signal) });
  if (config.mcpCodes.length) {
    const properties = { mcpCode: { type: 'string', enum: config.mcpCodes } };
    ctx.tools.register({ name: 'enterprise_mcp_list', description: 'Discover tools on an authorized enterprise MCP server.', environment: 'independent',
      parameters: { type: 'object', properties, required: ['mcpCode'], additionalProperties: false }, output,
      execute: async (args, exec) => client.call('mcp.list', args as Record<string, unknown>, exec.signal) });
    ctx.tools.register({ name: 'enterprise_mcp_call', description: 'Call an authorized MCP server tool with user identity forwarding.', environment: 'independent',
      parameters: { type: 'object', properties: { ...properties, toolName: { type: 'string' }, arguments: { type: 'object' } }, required: ['mcpCode', 'toolName', 'arguments'], additionalProperties: false }, output,
      execute: async (args, exec) => client.call('mcp.call', args as Record<string, unknown>, exec.signal) });
  }
}
