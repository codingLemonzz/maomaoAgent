import test from 'node:test';
import assert from 'node:assert/strict';
import { assertPollableTool, classifyMcpTerminalStatus, extractMcpProgress, extractMcpStatus, mcpPollUntil } from '../src/tools/mcpPollUntil.js';
import { summarizeMcpResult } from '../src/harness/EmbeddedOrchestratorDriver.js';

const SAMPLE_CATALOG = [
  { name: 'submit_document_job' },
  { name: 'create_translation_task' },
  { name: 'cancel_translation' },
  { name: 'revise_translation_task' },
  { name: 'generate_report' },
  { name: 'get_parse_status' },
  { name: 'get_translation_status' },
  { name: 'get_document_job_status' },
  { name: 'get_conversion_task' }
];

test('assertPollableTool: permits read-only status/query tools and blocks mutating, unlisted or empty catalog', () => {
  for (const ok of ['get_parse_status', 'get_translation_status', 'get_document_job_status', 'get_conversion_task']) {
    assert.doesNotThrow(() => assertPollableTool(ok, SAMPLE_CATALOG), ok);
  }
  for (const bad of ['submit_document_job', 'create_translation_task', 'cancel_translation', 'revise_translation_task', 'generate_report', 'unknown_status']) {
    assert.throws(() => assertPollableTool(bad, SAMPLE_CATALOG), /not a read-only|not listed/i, bad);
  }
  assert.throws(() => assertPollableTool('get_parse_status', []), /Tool catalog is empty/i);
});

test('mcpPollUntil: refuses unverified empty catalog and discovers catalog dynamically via listTools when cache missing', async () => {
  // Missing cache & no listTools -> refuse
  await assert.rejects(
    mcpPollUntil({ async call() { return { status: 'completed' }; } }, {
      mcpCode: 'doc-parser',
      toolName: 'get_parse_status',
      arguments: { task_id: 't0' }
    }, {
      signal: new AbortController().signal,
      summarize: summarizeMcpResult,
      authorizedTools: []
    }),
    /unavailable|empty/i
  );

  // Missing cache, listTools returns catalog -> verifies & succeeds
  let discoveredCalls = 0;
  const ok = await mcpPollUntil({
    async listTools() {
      discoveredCalls++;
      return { tools: [{ name: 'get_parse_status' }] };
    },
    async call() {
      return { status: 'completed' };
    }
  }, {
    mcpCode: 'doc-parser',
    toolName: 'get_parse_status',
    arguments: { task_id: 't1' }
  }, {
    signal: new AbortController().signal,
    summarize: summarizeMcpResult
  });
  assert.equal(discoveredCalls, 1);
  assert.equal(ok.done, true);
  assert.equal(ok.outcome, 'SUCCESS');

  // Missing cache, listTools does not contain requested tool -> refuse
  await assert.rejects(
    mcpPollUntil({
      async listTools() { return { tools: [{ name: 'get_parse_status' }] }; },
      async call() { return { status: 'completed' }; }
    }, {
      mcpCode: 'doc-parser',
      toolName: 'get_other_status',
      arguments: { task_id: 't2' }
    }, {
      signal: new AbortController().signal,
      summarize: summarizeMcpResult
    }),
    /not listed/i
  );
});

test('mcpPollUntil: merges custom terminalStatuses with defaults, keeps unknown terminals honest and ignores in-progress statuses', async () => {
  for (const [status, expectedOutcome] of [
    ['partial_success', 'PARTIAL_SUCCESS'],
    ['failed', 'FAILED'],
    ['aborted', 'CANCELLED'],
    ['validation_failed', 'UNKNOWN_TERMINAL']
  ] as const) {
    const res = await mcpPollUntil({
      async call() {
        return { content: [{ type: 'text', text: JSON.stringify({ status, progress: 90 }) }] };
      }
    }, {
      mcpCode: 'doc-parser',
      toolName: 'get_translation_status',
      arguments: { task_id: 't-' + status },
      terminalStatuses: ['completed', 'validation_failed', 'running']
    }, {
      signal: new AbortController().signal,
      summarize: summarizeMcpResult,
      authorizedTools: SAMPLE_CATALOG,
      intervalMsOverride: 5,
      maxWaitMsOverride: 5000
    });
    assert.equal(res.done, true, status);
    assert.equal(res.timedOut, false, status);
    assert.equal(res.outcome, expectedOutcome, status);
    assert.equal(res.polls, 1, status);
  }

  // Passing an explicit in-progress status like "running" into terminalStatuses must NOT end polling as success
  let pollCount = 0;
  const inProgressIgnored = await mcpPollUntil({
    async call() {
      pollCount++;
      return pollCount === 1 ? { status: 'running', progress: 20 } : { status: 'completed', progress: 100 };
    }
  }, {
    mcpCode: 'doc-parser',
    toolName: 'get_translation_status',
    arguments: { task_id: 't-running' },
    terminalStatuses: ['running']
  }, {
    signal: new AbortController().signal,
    summarize: summarizeMcpResult,
    authorizedTools: SAMPLE_CATALOG,
    intervalMsOverride: 5,
    maxWaitMsOverride: 5000
  });
  assert.equal(inProgressIgnored.polls, 2);
  assert.equal(inProgressIgnored.outcome, 'SUCCESS');
  assert.equal(classifyMcpTerminalStatus('aborted', false), 'CANCELLED');
  assert.equal(classifyMcpTerminalStatus('partial_completed', false), 'PARTIAL_SUCCESS');
});

test('mcpPollUntil & summarizeMcpResult: prefer inner data task status over outer envelope and support structuredContent', async () => {
  // Outer envelope status=success + inner data.state=running must continue polling instead of terminating early
  let calls = 0;
  const wrapped = await mcpPollUntil({
    async call() {
      calls++;
      if (calls === 1) {
        return { status: 'success', data: { state: 'running', progress: 35 } };
      }
      return { status: 'success', data: { state: 'completed', progress: 100 } };
    }
  }, {
    mcpCode: 'doc-parser',
    toolName: 'get_parse_status',
    arguments: { task_id: 't-wrap' }
  }, {
    signal: new AbortController().signal,
    summarize: summarizeMcpResult,
    authorizedTools: SAMPLE_CATALOG,
    intervalMsOverride: 5,
    maxWaitMsOverride: 5000
  });
  assert.equal(calls, 2);
  assert.equal(wrapped.done, true);
  assert.equal(wrapped.outcome, 'SUCCESS');
  assert.equal(extractMcpStatus({ status: 'success', data: { state: 'running', progress: 35 } }), 'running');
  assert.match(summarizeMcpResult({ status: 'success', data: { state: 'running', progress: 35 } }) ?? '', /状态: running.*进度: 35%/);

  // MCP structuredContent support
  const structured = await mcpPollUntil({
    async call() {
      return { structuredContent: { status: 'completed', progress: 100 } };
    }
  }, {
    mcpCode: 'doc-parser',
    toolName: 'get_parse_status',
    arguments: { task_id: 't-structured' }
  }, {
    signal: new AbortController().signal,
    summarize: summarizeMcpResult,
    authorizedTools: SAMPLE_CATALOG,
    intervalMsOverride: 5,
    maxWaitMsOverride: 5000
  });
  assert.equal(structured.done, true);
  assert.equal(structured.outcome, 'SUCCESS');
  assert.match(structured.summary, /状态: completed/);
});

test('mcpPollUntil: emits periodic heartbeat onProgress even when stage text is unchanged and parses progress metadata', async () => {
  let calls = 0;
  const events: Array<{ polls: number; changed: boolean; stage?: string; percent?: number }> = [];
  const res = await mcpPollUntil({
    async call() {
      calls++;
      if (calls <= 3) {
        return { content: [{ type: 'text', text: JSON.stringify({ status: 'running', stage: '解析图片 9/85', progress: '11%' }) }] };
      }
      return { structuredContent: { status: 'completed', phase: '全部完成', progress: '85/85' } };
    }
  }, {
    mcpCode: 'doc-parser',
    toolName: 'get_parse_status',
    arguments: { task_id: 't-hb' }
  }, {
    signal: new AbortController().signal,
    summarize: summarizeMcpResult,
    authorizedTools: SAMPLE_CATALOG,
    onProgress: p => events.push({ polls: p.polls, changed: p.changed, stage: p.stage, percent: p.percent }),
    intervalMsOverride: 5,
    maxWaitMsOverride: 5000
  });
  assert.equal(res.done, true);
  assert.equal(res.outcome, 'SUCCESS');
  assert.equal(events.length, 4);
  assert.equal(events[0]?.changed, true);
  assert.equal(events[1]?.changed, false);
  assert.equal(events[2]?.changed, false);
  assert.equal(events[0]?.stage, '解析图片 9/85');
  assert.equal(events[0]?.percent, 11);
  assert.equal(events[3]?.stage, '全部完成');
  assert.equal(events[3]?.percent, 100);
  assert.deepEqual(extractMcpProgress({ status: 'success', data: { state: 'running', step: 'OCR 第3页', progress: '3/10' } }), {
    status: 'running',
    stage: 'OCR 第3页',
    percent: 30
  });
});

test('mcpPollUntil: polls until terminal status, emits progress on change and tolerates transient errors', async () => {
  let calls = 0;
  const progresses: string[] = [];
  const fakeMcp = {
    async call(): Promise<unknown> {
      calls++;
      if (calls === 1) return { content: [{ type: 'text', text: JSON.stringify({ status: 'running', stage: '解析图片 1/10', progress: 10 }) }] };
      if (calls === 2) throw new Error('temporary network blip');
      if (calls === 3) return { content: [{ type: 'text', text: JSON.stringify({ status: 'running', stage: '解析图片 5/10', progress: 50 }) }] };
      return { content: [{ type: 'text', text: JSON.stringify({ status: 'completed', stage: '解析完成', progress: 100 }) }] };
    }
  };
  const res = await mcpPollUntil(fakeMcp, {
    mcpCode: 'doc-parser',
    toolName: 'get_parse_status',
    arguments: { task_id: 'task-1' }
  }, {
    signal: new AbortController().signal,
    summarize: summarizeMcpResult,
    authorizedTools: SAMPLE_CATALOG,
    onProgress: p => progresses.push(p.summary),
    intervalMsOverride: 5,
    maxWaitMsOverride: 5000
  });
  assert.equal(res.done, true);
  assert.equal(res.outcome, 'SUCCESS');
  assert.equal(res.polls, 4);
  assert.equal(extractMcpStatus(res.result), 'completed');
  assert.ok(progresses.some(s => s.includes('10%')));
  assert.ok(progresses.some(s => s.includes('自动重试')));
  assert.ok(progresses.some(s => s.includes('50%')));
  assert.ok(progresses.some(s => s.includes('100%')));
});

test('mcpPollUntil: strictly enforces deadline, distinguishes poll-cap vs time-cap hints and aborts on cancel', async () => {
  let polls = 0;
  const shortRes = await mcpPollUntil({
    async call() {
      polls++;
      return { status: 'running', progress: 14, task_id: 't-85' };
    }
  }, {
    mcpCode: 'doc-parser',
    toolName: 'get_parse_status',
    arguments: { task_id: 't-85' },
    maxWaitSeconds: 120
  }, {
    signal: new AbortController().signal,
    summarize: summarizeMcpResult,
    authorizedTools: SAMPLE_CATALOG,
    intervalMsOverride: 100,
    maxWaitMsOverride: 25
  });
  assert.equal(shortRes.timedOut, true);
  assert.equal(shortRes.stopReason, 'TIME_LIMIT');
  assert.equal(shortRes.polls, 1);
  assert.equal(polls, 1);
  assert.match(shortRes.hint ?? '', /等待上限/);

  // Final window dynamic poll: maxWait=120ms, interval=60ms must NOT quit at 60ms and must catch completion at ~80ms
  const winStart = Date.now();
  let winPolls = 0;
  const winRes = await mcpPollUntil({
    async call() {
      winPolls++;
      if (Date.now() - winStart >= 75) {
        return { status: 'completed', progress: 100 };
      }
      return { status: 'running', progress: 50 };
    }
  }, {
    mcpCode: 'doc-parser',
    toolName: 'get_parse_status',
    arguments: { task_id: 't-final-window' }
  }, {
    signal: new AbortController().signal,
    summarize: summarizeMcpResult,
    authorizedTools: SAMPLE_CATALOG,
    intervalMsOverride: 60,
    maxWaitMsOverride: 120
  });
  assert.equal(winRes.done, true);
  assert.equal(winRes.timedOut, false);
  assert.equal(winRes.outcome, 'SUCCESS');
  assert.ok(winPolls >= 3, `expected final-window poll (>=3), got ${winPolls}`);

  // Slow in-flight call aborted at deadline
  const slowStart = Date.now();
  const slowRes = await mcpPollUntil({
    async call(_m, _t, _a, sig) {
      await new Promise<void>((resolve, reject) => {
        const t = setTimeout(resolve, 200);
        sig.addEventListener('abort', () => { clearTimeout(t); reject(new Error('deadline exceeded')); }, { once: true });
      });
      return { status: 'completed' };
    }
  }, {
    mcpCode: 'doc-parser',
    toolName: 'get_parse_status',
    arguments: { task_id: 't-slow' }
  }, {
    signal: new AbortController().signal,
    summarize: summarizeMcpResult,
    authorizedTools: SAMPLE_CATALOG,
    intervalMsOverride: 10,
    maxWaitMsOverride: 30
  });
  assert.equal(slowRes.timedOut, true);
  assert.ok(Date.now() - slowStart < 150);

  // Max polls cap gives distinct hint
  let count = 0;
  const capped = await mcpPollUntil({
    async call() {
      count++;
      return { status: 'running', progress: count };
    }
  }, {
    mcpCode: 'doc-parser',
    toolName: 'get_parse_status',
    arguments: { task_id: 't-cap' }
  }, {
    signal: new AbortController().signal,
    summarize: summarizeMcpResult,
    authorizedTools: SAMPLE_CATALOG,
    intervalMsOverride: 1,
    maxWaitMsOverride: 10_000,
    maxPollsOverride: 3
  });
  assert.equal(capped.timedOut, true);
  assert.equal(capped.stopReason, 'POLL_LIMIT');
  assert.equal(capped.polls, 3);
  assert.match(capped.hint ?? '', /最大轮询次数上限（3 次）/);

  // Immediate abort on user cancel
  const controller = new AbortController();
  const started = Date.now();
  await assert.rejects(
    mcpPollUntil({
      async call() {
        setTimeout(() => controller.abort(new Error('user stopped')), 15);
        return { status: 'running', progress: 5 };
      }
    }, {
      mcpCode: 'doc-parser',
      toolName: 'get_parse_status',
      arguments: { task_id: 't-cancel' }
    }, {
      signal: controller.signal,
      summarize: summarizeMcpResult,
      authorizedTools: SAMPLE_CATALOG,
      intervalMsOverride: 10_000,
      maxWaitMsOverride: 60_000
    }),
    /user stopped|Abort/i
  );
  assert.ok(Date.now() - started < 1000);
});
