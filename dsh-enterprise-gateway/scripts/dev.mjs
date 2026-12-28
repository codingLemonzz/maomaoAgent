import { spawnSync } from 'node:child_process';

// Node watches source directories; each restart compiles before loading the gateway.
const compiled = spawnSync(process.execPath, ['node_modules/typescript/bin/tsc'], { stdio: 'inherit' });
if (compiled.status !== 0) process.exit(compiled.status ?? 1);
await import('../dist/src/main.js');
