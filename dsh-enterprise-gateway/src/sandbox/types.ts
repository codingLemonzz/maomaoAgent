import type { InputFile } from '../types.js';
export interface FileEntry { path: string; name: string; type: 'file' | 'directory'; size: number; version: string }
export interface OutputFile { fileName: string; sandboxPath: string; size: number; sha256: string }
export interface ExecOptions {
  cwd?: string; timeoutMs?: number; maxOutputBytes?: number; signal?: AbortSignal;
  env?: Record<string, string>; stdin?: string;
  onOutput?: (stream: 'stdout' | 'stderr', chunk: string) => void;
}
export interface ExecResult { exitCode: number | null; signal: NodeJS.Signals | null; stdout: string; stderr: string; truncated: boolean }
export interface SandboxInstance {
  readonly id: string; readonly workspacePath: string; readonly mode: 'local' | 'docker';
  readFile(path: string): Promise<Buffer>;
  openFileBlob?(path: string): Promise<Blob>;
  writeFile(path: string, content: string | Uint8Array): Promise<void>;
  removeFile(path: string): Promise<void>;
  mountSkillFiles(skillKey: string, sourceDir: string): Promise<string[]>;
  listFiles(path?: string): Promise<FileEntry[]>;
  exec(argv: readonly string[], options?: ExecOptions): Promise<ExecResult>;
  injectInputFiles(files: readonly InputFile[], signal?: AbortSignal, authHeaders?: Record<string, string>): Promise<void>;
  restoreWorkspaceFiles?(files: readonly InputFile[], signal?: AbortSignal, authHeaders?: Record<string, string>): Promise<number>;
  collectOutputFiles(onError?: (path: string, error: unknown) => void): Promise<OutputFile[]>;
  /** Keep pooled sandboxes alive for the whole run; release in finally. */
  retain?(): () => void;
  destroy(): Promise<void>;
}
export interface SandboxProvider {
  create(userId: string, sessionId: string): Promise<SandboxInstance>;
  destroy(userId: string, sessionId: string): Promise<void>;
  close(): Promise<void>;
}
