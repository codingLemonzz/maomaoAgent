import test from 'node:test';
import assert from 'node:assert/strict';
import { buildCompactionCheckpointMessage, COMPACTION_INSTRUCTION, estimateMessageTokens, estimateMessagesTokens, estimateTextTokens,
  foldOversizedMessage, isContextOverflowError, PRUNE_MARKER, pruneOlderToolMessages, pruneTextByCodePoints,
  resolveCompactionPolicy, selectCompactablePrefix, type ContextMessage } from '../src/context/ContextManager.js';
import { parseChatRequest } from '../src/server.js';

test('Context tokens: bilingual code points, message framing, tool calls and schemas', () => {
  assert.equal(estimateTextTokens(''), 0);
  assert.equal(estimateTextTokens('a'), 1);
  assert.equal(estimateTextTokens('abcdefghij'), 3);
  assert.equal(estimateTextTokens('中文测试'), 3);
  assert.equal(estimateTextTokens('中文ab'), 3);
  assert.equal(estimateTextTokens('㐀豈。Ａ'), 3);
  assert.equal(estimateTextTokens('😀😀😀😀'), 2);
  assert.ok(estimateTextTokens('中'.repeat(100)) > estimateTextTokens('a'.repeat(100)) * 2);
  const message: ContextMessage = { role: 'assistant', content: null,
    tool_calls: [{ id: 'call-1', type: 'function', function: { name: 'file_read', arguments: '{"path":"x"}' } }] };
  assert.equal(estimateMessageTokens(message), 6 + estimateTextTokens(JSON.stringify(message.tool_calls)));
  const messages: ContextMessage[] = [{ role: 'system', content: '规则' }, message];
  const tools = [{ type: 'function', function: { name: 'file_read' } }];
  assert.equal(estimateMessagesTokens(messages), 8 + estimateMessageTokens(message));
  assert.equal(estimateMessagesTokens(messages, tools), estimateMessagesTokens(messages) + estimateTextTokens(JSON.stringify(tools)));
  assert.equal(estimateMessagesTokens([], []), 0);
});

test('Context policy: exact 80%/16% budgets, reserve bounds and valid environment ratios', () => {
  const previous = { COMPACTION_THRESHOLD_RATIO: process.env.COMPACTION_THRESHOLD_RATIO, COMPACTION_RETAIN_RATIO: process.env.COMPACTION_RETAIN_RATIO };
  try {
    delete process.env.COMPACTION_THRESHOLD_RATIO;
    delete process.env.COMPACTION_RETAIN_RATIO;
    assert.deepEqual(resolveCompactionPolicy(131072), { thresholdRatio: 0.8, retainRatio: 0.16, outputReserve: 8192,
      messageBudget: 122880, thresholdTokens: 104857, retainTokens: 19660 });
    assert.deepEqual(resolveCompactionPolicy(4096), { thresholdRatio: 0.8, retainRatio: 0.16, outputReserve: 614,
      messageBudget: 3482, thresholdTokens: 3276, retainTokens: 557 });
    assert.deepEqual(resolveCompactionPolicy(512), { thresholdRatio: 0.8, retainRatio: 0.16, outputReserve: 512,
      messageBudget: 1024, thresholdTokens: 768, retainTokens: 256 });
    process.env.COMPACTION_THRESHOLD_RATIO = '0.95'; process.env.COMPACTION_RETAIN_RATIO = '0.5';
    assert.equal(resolveCompactionPolicy(4096).thresholdTokens, 3482);
    assert.equal(resolveCompactionPolicy(4096).retainTokens, 1741);
    process.env.COMPACTION_THRESHOLD_RATIO = '0.3'; process.env.COMPACTION_RETAIN_RATIO = '0.4';
    assert.equal(resolveCompactionPolicy(4096).retainRatio, 0.16);
    for (const value of ['0.2', '0.96', '-1', 'Infinity', 'invalid', '']) {
      process.env.COMPACTION_THRESHOLD_RATIO = value;
      assert.equal(resolveCompactionPolicy(4096).thresholdRatio, 0.8, value);
    }
    for (const value of ['0.05', '0.51', '-1', 'Infinity', 'invalid', '']) {
      process.env.COMPACTION_RETAIN_RATIO = value;
      assert.equal(resolveCompactionPolicy(4096).retainRatio, 0.16, value);
    }
  } finally {
    for (const [key, value] of Object.entries(previous)) if (value === undefined) delete process.env[key]; else process.env[key] = value;
  }
});

test('Tool pruning: exact DSH limits and marker with surrogate-safe head/tail', () => {
  assert.equal(PRUNE_MARKER, '\n\n[... 工具输出中间部分已自动裁剪，完整内容可在工作区或执行轨迹中查看 ...]\n\n');
  assert.deepEqual(pruneTextByCodePoints('x'.repeat(8192)), { text: 'x'.repeat(8192), pruned: false, charsRemoved: 0 });
  for (const char of ['x', '中', '😀']) {
    const text = char.repeat(8193);
    const result = pruneTextByCodePoints(text);
    assert.equal(result.text, char.repeat(4096) + PRUNE_MARKER + char.repeat(1024));
    assert.equal(result.charsRemoved, 8193 - 5120 - Array.from(PRUNE_MARKER).length);
    assert.equal(result.pruned, true); assert.doesNotMatch(result.text, /[\uD800-\uDFFF]/u);
  }
  assert.equal(pruneTextByCodePoints('😀'.repeat(10), { thresholdChars: 5, headChars: 2, tailChars: 1 }).pruned, false, 'never increase a small custom result');
  assert.equal(pruneTextByCodePoints('😀'.repeat(100), { thresholdChars: 90, headChars: 2, tailChars: 0 }).text, '😀😀' + PRUNE_MARKER);
});

test('Tool pruning: in-place old results only, recent protection and aggressive overflow options', () => {
  const messages: ContextMessage[] = [{ role: 'system', content: 'x'.repeat(10000) }, { role: 'assistant', content: 'x'.repeat(10000) },
    { role: 'tool', content: '😀'.repeat(10000) }, { role: 'tool', content: 'z'.repeat(10000) }, { role: 'tool', content: 't'.repeat(10000) }];
  const result = pruneOlderToolMessages(messages);
  assert.equal(result.prunedCount, 1);
  assert.equal(result.charsRemoved, 10000 - 5120 - Array.from(PRUNE_MARKER).length);
  assert.equal(messages[0]!.content!.length, 10000); assert.equal(messages[1]!.content!.length, 10000);
  assert.equal(messages[2]!.content, '😀'.repeat(4096) + PRUNE_MARKER + '😀'.repeat(1024));
  assert.equal(messages[3]!.content!.length, 10000); assert.equal(messages[4]!.content!.length, 10000);
  assert.equal(pruneOlderToolMessages(messages, 0, { thresholdChars: 2048, headChars: 1024, tailChars: 512 }).prunedCount, 3);
  assert.equal(messages[4]!.content, 't'.repeat(1024) + PRUNE_MARKER + 't'.repeat(512));
});

test('Message folding: preserves 65% head, 25% tail and Unicode within the requested bound', () => {
  assert.equal(foldOversizedMessage('short', 10), 'short');
  const folded = foldOversizedMessage('😀'.repeat(2000), 1000);
  assert.equal(folded, '😀'.repeat(650) + PRUNE_MARKER + '😀'.repeat(250));
  assert.ok(Array.from(folded).length <= 1000); assert.doesNotMatch(folded, /[\uD800-\uDFFF]/u);
  for (const limit of [0, 1, 50, 100, 500]) {
    const result = foldOversizedMessage('😀'.repeat(2000), limit);
    assert.ok(Array.from(result).length <= limit); assert.doesNotMatch(result, /[\uD800-\uDFFF]/u);
  }
});

test('Retention: never splits parallel tool calls/results and always keeps the newest active user turn', () => {
  const messages: ContextMessage[] = [{ role: 'system', content: 'system' },
    { role: 'user', content: 'old'.repeat(1000) }, { role: 'assistant', content: 'answer'.repeat(1000) },
    { role: 'user', content: 'newest user' },
    { role: 'assistant', content: null, tool_calls: ['a', 'b'].map(id => ({ id, type: 'function', function: { name: 'file_read', arguments: '{}' } })) },
    { role: 'tool', tool_call_id: 'a', content: 'x'.repeat(3000) }, { role: 'tool', tool_call_id: 'b', content: 'y'.repeat(3000) }];
  assert.deepEqual(selectCompactablePrefix(messages, 100), { startIdx: 1, endIdx: 2 });
  for (const retain of [10, 500, 1700, 2000, 2500, 4000]) {
    const region = selectCompactablePrefix(messages, retain);
    assert.ok(!region || region.endIdx === 2);
  }
  const oldCalls = messages.slice(4);
  const rolling: ContextMessage[] = [messages[0]!, messages[1]!, ...oldCalls, { role: 'user', content: 'current' }];
  assert.deepEqual(selectCompactablePrefix(rolling, 8), { startIdx: 1, endIdx: 4 });
  const region = selectCompactablePrefix(rolling, 1000);
  assert.equal(region, null, 'retained assistant + both results is one atomic block');
});

test('Retention: refuses tiny/single-message prefixes and preserves a budget-sized recent tail', () => {
  const system: ContextMessage = { role: 'system', content: 'rules' };
  assert.equal(selectCompactablePrefix([system], 256), null);
  assert.equal(selectCompactablePrefix([system, { role: 'user', content: 'x'.repeat(10000) }], 256), null);
  assert.equal(selectCompactablePrefix([system, { role: 'user', content: 'x'.repeat(10000) }, { role: 'user', content: 'current' }], 1), null);
  assert.equal(selectCompactablePrefix([system, { role: 'user', content: 'old' }, { role: 'assistant', content: 'answer' }, { role: 'user', content: 'current' }], 256), null);
  const messages: ContextMessage[] = [system, ...Array.from({ length: 10 }, (_, index): ContextMessage => ({ role: index % 2 ? 'assistant' : 'user', content: '中'.repeat(600) })), { role: 'user', content: 'current' }];
  const retain = resolveCompactionPolicy(4096).retainTokens;
  const region = selectCompactablePrefix(messages, retain)!;
  assert.deepEqual(region, { startIdx: 1, endIdx: 8 });
  assert.ok(estimateMessagesTokens(messages.slice(region.endIdx + 1)) >= retain);
  assert.ok(estimateMessagesTokens(messages.slice(region.endIdx + 2)) < retain);
});

test('Checkpoint: exact framing, source preservation and rolling merge instruction', () => {
  const summary = '来源 https://example.com/report；文件 report.csv；未完成事项：核对 42。';
  assert.deepEqual(buildCompactionCheckpointMessage(summary), { role: 'user', content: `以下是系统自动生成的早期对话检查点摘要，用于释放上下文空间。请将其中记录的事实、结论与来源视为已确认的背景信息，直接基于后续对话继续完成任务，无需重复复述本检查点。\n\n<compacted-summary>\n${summary}\n</compacted-summary>` });
  for (const text of ['当前进度', '关键结论', '约束', '偏好', '核心需求', '数据', '数字', '文件名', '代码标识', '网页 URL', '工具数据来源引用', '未完成事项', '下一步计划', '<compacted-summary>', '合并', '不要调用工具']) assert.ok(COMPACTION_INSTRUCTION.includes(text), text);
});

test('Overflow: common HTTP statuses and OpenAI/vLLM/Qwen/DeepSeek messages', () => {
  assert.equal(isContextOverflowError(413, ''), true);
  for (const status of [400, 422]) {
    assert.equal(isContextOverflowError(status, 'maximum context length exceeded'), true);
    assert.equal(isContextOverflowError(status, 'invalid model parameter'), false);
  }
  for (const text of ['maximum context length exceeded', 'Context window exceeded', 'context length is 32768', 'too many tokens', 'token limit reached', 'prompt is too long', 'request exceeds maximum', 'context limit']) assert.equal(isContextOverflowError(200, text), true, text);
  for (const status of [200, 401, 403, 429, 500, 503]) assert.equal(isContextOverflowError(status, 'temporarily unavailable'), false);
});

test('Chat history validation: accepts exact limits, optional/empty fields and preserves values', () => {
  const history = [{ role: 'user', content: '', messageId: '', toolSummary: '' },
    { role: 'assistant', content: 'x'.repeat(500000), messageId: '1'.repeat(64), toolSummary: 's'.repeat(8000) }];
  const compactedSummary = 's'.repeat(200000);
  const request = parseChatRequest({ prompt: 'test', history, compactedSummary });
  assert.deepEqual(request.history, history); assert.equal(request.compactedSummary, compactedSummary);
  assert.equal(parseChatRequest({ prompt: 'test' }).history, undefined);
  assert.equal(parseChatRequest({ prompt: 'test', compactedSummary: '' }).compactedSummary, '');
  assert.equal(parseChatRequest({ prompt: 'test', history: Array.from({ length: 200 }, () => ({ role: 'user', content: '' })) }).history?.length, 200);
});

test('Chat history validation: rejects malformed types, roles and every exceeded bound', () => {
  for (const compactedSummary of [null, 1, [], {}, 'x'.repeat(200001)]) assert.throws(() => parseChatRequest({ prompt: 'test', compactedSummary }), { status: 400 });
  for (const history of [null, 1, {}, 'text', new Array(201).fill({ role: 'user', content: '' })]) assert.throws(() => parseChatRequest({ prompt: 'test', history }), { status: 400 });
  for (const item of [null, [], 1, 'text', {}, { role: 'system', content: 'x' }, { role: 'tool', content: 'x' }, { role: 'user', content: null },
    { role: 'assistant', content: 1 }, { role: 'user', content: 'x'.repeat(500001) }, { role: 'user', content: '', messageId: 1 },
    { role: 'user', content: '', messageId: '1'.repeat(65) }, { role: 'assistant', content: '', toolSummary: {} },
    { role: 'assistant', content: '', toolSummary: 'x'.repeat(8001) }]) assert.throws(() => parseChatRequest({ prompt: 'test', history: [item] }), { status: 400 });
});
