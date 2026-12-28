import { resolve } from 'node:path';
import { tmpdir } from 'node:os';
import { createGateway } from './server.js';
import { LocalIsolatedSandboxProvider } from './sandbox/LocalIsolatedSandboxProvider.js';
import { DockerSandboxProvider } from './sandbox/DockerSandboxProvider.js';
import { EmbeddedOrchestratorDriver } from './harness/EmbeddedOrchestratorDriver.js';
import { DshSdkRuntimeDriver } from './harness/DshSdkRuntimeDriver.js';
import { PythonEnvManager } from './runtime/PythonEnvManager.js';

function positiveIntEnv(name: string): number | undefined {
  const raw = process.env[name]?.trim();
  if (!raw) return undefined;
  const value = Number(raw);
  return Number.isSafeInteger(value) && value > 0 ? value : undefined;
}
function positiveFloatEnv(name: string): number | undefined {
  const raw = process.env[name]?.trim();
  if (!raw) return undefined;
  const value = Number(raw);
  return Number.isFinite(value) && value > 0 ? value : undefined;
}

const mode = process.env.DSH_RUNTIME_MODE ?? 'mock';
const sandboxMode = process.env.SANDBOX_MODE ?? 'local';
if (!['mock', 'embedded', 'sdk'].includes(mode) || !['local', 'docker'].includes(sandboxMode)) throw new Error('Invalid runtime/sandbox mode');
const root = process.env.SANDBOX_ROOT ?? resolve(tmpdir(), 'dsh-sandboxes');
const pythonPackagesDir = process.env.SANDBOX_PYTHON_PACKAGES_DIR?.trim() ? resolve(process.env.SANDBOX_PYTHON_PACKAGES_DIR.trim()) : undefined;
const sandboxProvider = sandboxMode === 'docker'
  ? new DockerSandboxProvider({
      root,
      image: process.env.SANDBOX_IMAGE,
      user: process.env.SANDBOX_USER,
      cpus: positiveFloatEnv('SANDBOX_CPUS'),
      memory: process.env.SANDBOX_MEMORY?.trim() || undefined,
      pidsLimit: positiveIntEnv('SANDBOX_PIDS_LIMIT'),
      maxContainers: positiveIntEnv('SANDBOX_MAX_CONTAINERS'),
      idleTtlMs: positiveIntEnv('SANDBOX_IDLE_TTL_MS'),
      pythonPackagesDir
    })
  : new LocalIsolatedSandboxProvider({ root });
const gatewayPythonEnv = sandboxMode === 'docker' && pythonPackagesDir
  ? new PythonEnvManager({
      dockerImage: process.env.SANDBOX_IMAGE ?? 'node:22-bookworm-slim',
      dockerUser: process.env.SANDBOX_USER ?? '1000:1000',
      packagesDir: pythonPackagesDir
    })
  : undefined;
const driver = mode === 'sdk' ? new DshSdkRuntimeDriver() : new EmbeddedOrchestratorDriver({ mode: mode as 'mock' | 'embedded' });
const gateway = createGateway({ jwt: { secret: process.env.INTERNAL_JWT_SECRET ?? '', issuer: process.env.INTERNAL_JWT_ISSUER ?? 'multi-agent-control-plane' }, sandboxProvider, driver, sandboxMode, pythonEnv: gatewayPythonEnv });
gateway.server.listen(Number(process.env.PORT ?? 8787), process.env.HOST ?? '127.0.0.1', () => console.log(`dsh-enterprise-gateway listening; runtime=${mode}, sandbox=${sandboxMode}`));
for (const signal of ['SIGINT', 'SIGTERM'] as const) process.once(signal, () => { void gateway.close().then(() => process.exit(0), error => { console.error(error); process.exit(1); }); });
