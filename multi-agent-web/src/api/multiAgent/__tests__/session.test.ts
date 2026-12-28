import { afterEach, describe, expect, it, vi } from 'vitest';
import request from '@/utils/request';
import type { SseEvent } from '../types';
import { chatStream, downloadFile, getCapabilities } from '../session';

vi.mock('@/utils/auth', () => ({ getToken: () => 'test-token' }));
vi.mock('@/utils/request', () => ({ default: vi.fn() }));
afterEach(() => vi.unstubAllGlobals());

function streamResponse(text: string, byteByByte = false) {
  const bytes = new TextEncoder().encode(text);
  return new Response(
    new ReadableStream<Uint8Array>({
      start(controller) {
        if (byteByByte) for (const byte of bytes) controller.enqueue(new Uint8Array([byte]));
        else controller.enqueue(bytes);
        controller.close();
      }
    }),
    { headers: { 'Content-Type': 'text/event-stream;charset=UTF-8' } }
  );
}

describe('multiAgent SSE transport', () => {
  it('保留中文 UTF-8、跨分片 CRLF、多行 data、事件 ID 和 Snowflake 字符串', async () => {
    const response = streamResponse(
      ': heartbeat\r\n\r\nid: event-1\r\nevent: assistant.delta\r\ndata: {\r\ndata: "delta":"你好，主脑"}\r\n\r\nevent: session.completed\r\ndata: {"messageId":"1769000000000000010"}\r\n\r\n',
      true
    );
    const fetchMock = vi.fn().mockResolvedValue(response);
    vi.stubGlobal('fetch', fetchMock);
    const events: SseEvent[] = [];
    const controller = new AbortController();
    await chatStream(
      {
        sessionId: '1769000000000000020',
        prompt: '问题',
        fileIds: ['1769000000000000030'],
        executionMode: 'READ_ONLY',
        modelName: 'deepseek-reasoner'
      },
      event => events.push(event),
      controller.signal
    );
    expect(events).toEqual([
      { event: 'assistant.delta', id: 'event-1', data: { delta: '你好，主脑' } },
      { event: 'session.completed', id: undefined, data: { messageId: '1769000000000000010' } }
    ]);
    const options = fetchMock.mock.calls[0][1];
    expect(options.headers.Authorization).toBe('Bearer test-token');
    expect(options.headers.Accept).toBe('text/event-stream');
    expect(options.signal).toBe(controller.signal);
    expect(JSON.parse(options.body).fileIds[0]).toBe('1769000000000000030');
    expect(JSON.parse(options.body).executionMode).toBe('READ_ONLY');
    expect(JSON.parse(options.body).modelName).toBe('deepseek-reasoner');
  });

  it('支持裸 CR、LF 和 data envelope，正常转发执行失败终态', async () => {
    vi.stubGlobal(
      'fetch',
      vi
        .fn()
        .mockResolvedValue(
          streamResponse(
            'event: message\rdata: {"type":"script.output","data":{"spanId":"sp-1","chunk":"日志"}}\r\revent: session.error\ndata: {"code":"CANCELLED","message":"已取消"}\n\n',
            true
          )
        )
    );
    const events: SseEvent[] = [];
    await chatStream({ sessionId: '1', prompt: '问题' }, event => events.push(event), new AbortController().signal);
    expect(events[0]).toMatchObject({ event: 'script.output', data: { spanId: 'sp-1', chunk: '日志' } });
    expect(events[1]).toMatchObject({ event: 'session.error', data: { code: 'CANCELLED' } });
  });

  it('收到终态后主动关闭仍保持连接的 reader', async () => {
    const cancelled = vi.fn();
    const response = new Response(
      new ReadableStream({
        start(controller) {
          controller.enqueue(new TextEncoder().encode('event: session.completed\ndata: {}\n\n'));
        },
        cancel: cancelled
      }),
      { headers: { 'Content-Type': 'text/event-stream' } }
    );
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response));
    await chatStream({ sessionId: '1', prompt: '问题' }, vi.fn(), new AbortController().signal);
    expect(cancelled).toHaveBeenCalledOnce();
  });

  it('未收到完成事件的断流必须报错，保留已接收增量', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(streamResponse('event: assistant.delta\ndata: {"delta":"部分回答"}\n\n'))
    );
    const onEvent = vi.fn();
    await expect(chatStream({ sessionId: '1', prompt: '问题' }, onEvent, new AbortController().signal)).rejects.toThrow(
      '服务端未返回完成状态'
    );
    expect(onEvent).toHaveBeenCalledOnce();
  });

  it.each(['not-json', 'null', '[]'])('拒绝损坏事件 %s', async raw => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(streamResponse(`event: assistant.delta\ndata: ${raw}\n\n`)));
    await expect(chatStream({ sessionId: '1', prompt: '问题' }, vi.fn(), new AbortController().signal)).rejects.toThrow(
      '无效的 SSE'
    );
  });

  it('显示 HTTP 200 登录失效 JSON 的具体业务错误', async () => {
    vi.stubGlobal(
      'fetch',
      vi
        .fn()
        .mockResolvedValue(
          new Response('{"code":401,"msg":"登录已失效"}', { headers: { 'Content-Type': 'application/json' } })
        )
    );
    await expect(chatStream({ sessionId: '1', prompt: '问题' }, vi.fn(), new AbortController().signal)).rejects.toThrow(
      '登录已失效'
    );
  });

  it('取消信号透传给 fetch，AbortError 不被吞掉', async () => {
    const controller = new AbortController();
    const fetchMock = vi.fn(
      (_url, options) =>
        new Promise((_resolve, reject) => {
          options.signal.addEventListener('abort', () => reject(new DOMException('Aborted', 'AbortError')));
        })
    );
    vi.stubGlobal('fetch', fetchMock);
    const promise = chatStream({ sessionId: '1', prompt: '问题' }, vi.fn(), controller.signal);
    controller.abort();
    await expect(promise).rejects.toMatchObject({ name: 'AbortError' });
  });
});

describe('multiAgent capabilities', () => {
  it('从员工会话 API 获取授权 Skill 与子 Agent，不在前端请求管理列表', () => {
    getCapabilities();
    expect(request).toHaveBeenCalledWith({ url: '/multiAgent/session/capabilities', method: 'get' });
  });
});

describe('multiAgent authenticated downloads', () => {
  it('带附件响应头的 JSON 示例代码不会被误判为业务错误', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response('{"code":404,"msg":"示例"}', {
          headers: {
            'Content-Type': 'application/json',
            'Content-Disposition': 'attachment; filename="example.json"'
          }
        })
      )
    );
    expect(await (await downloadFile('1')).text()).toBe('{"code":404,"msg":"示例"}');
  });
  it('下载携带登录头，业务失败 JSON 不保存为文件', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValue(
        new Response('{"code":403,"msg":"无权下载"}', { headers: { 'Content-Type': 'application/json' } })
      );
    vi.stubGlobal('fetch', fetchMock);
    await expect(downloadFile('1769000000000000010')).rejects.toThrow('无权下载');
    expect(fetchMock.mock.calls[0][1].headers.Authorization).toBe('Bearer test-token');
    expect(fetchMock.mock.calls[0][0]).toContain('/multiAgent/file/download/1769000000000000010');
  });

  it('允许正常 JSON 产物与二进制产物', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(new Response('{"rows":[1,2]}', { headers: { 'Content-Type': 'application/json' } }))
    );
    expect(await (await downloadFile('1')).text()).toBe('{"rows":[1,2]}');
  });
});
