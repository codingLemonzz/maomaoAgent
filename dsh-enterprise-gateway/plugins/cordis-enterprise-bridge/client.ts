export interface BridgeConfig { endpoint: string; capability: string }
export class BridgeClient {
  constructor(private readonly config: BridgeConfig) {}
  async call<T>(method: string, params: Record<string, unknown> = {}, signal?: AbortSignal): Promise<T> {
    const response = await fetch(this.config.endpoint, { method: 'POST', headers: { Authorization: `Bearer ${this.config.capability}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ method, params }), signal: signal ? AbortSignal.any([signal, AbortSignal.timeout(130_000)]) : AbortSignal.timeout(130_000), redirect: 'error' });
    const payload = await response.json() as { result: T; error?: { message: string; code?: string } };
    if (!response.ok || payload.error) throw Object.assign(new Error(payload.error?.message ?? `Bridge HTTP ${response.status}`), { code: payload.error?.code ?? 'FS_IO_ERROR' });
    return payload.result;
  }
}
