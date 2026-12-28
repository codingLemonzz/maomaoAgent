// @vitest-environment happy-dom
import { afterEach, describe, expect, it, vi } from 'vitest';
import { copyTextToClipboard, createRandomId } from '@/views/multiAgent/workspace/browserCompat';

describe('非 HTTPS 内网 IP 浏览器兼容兜底', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('缺少 crypto.randomUUID 时仍能生成标准 UUID v4', () => {
    const originalCrypto = globalThis.crypto;
    Object.defineProperty(globalThis, 'crypto', {
      configurable: true,
      value: {
        getRandomValues: (arr: Uint8Array) => {
          for (let i = 0; i < arr.length; i++) arr[i] = i + 1;
          return arr;
        }
      }
    });
    try {
      const id = createRandomId();
      expect(id).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
    } finally {
      Object.defineProperty(globalThis, 'crypto', { configurable: true, value: originalCrypto });
    }
  });

  it('缺少 navigator.clipboard 时回退到 execCommand 复制', async () => {
    const originalClipboard = navigator.clipboard;
    Object.defineProperty(navigator, 'clipboard', { configurable: true, value: undefined });
    const execSpy = vi.fn().mockReturnValue(true);
    Object.defineProperty(document, 'execCommand', { configurable: true, value: execSpy });
    try {
      await copyTextToClipboard('hello-lan-http');
      expect(execSpy).toHaveBeenCalledWith('copy');
    } finally {
      Object.defineProperty(navigator, 'clipboard', { configurable: true, value: originalClipboard });
    }
  });
});
