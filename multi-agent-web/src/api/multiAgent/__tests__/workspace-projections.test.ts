import { describe, expect, it } from 'vitest';
import type { WorkspaceMessage, TrajectoryRecord } from '@/views/multiAgent/workspace/types';
import { parseCsv, previewKind, sandboxFileTree } from '@/views/multiAgent/workspace/filePreview';
import { inputTrigger, triggerOptions } from '@/views/multiAgent/workspace/inputTriggers';
import { deriveWorkspaceStats } from '@/views/multiAgent/workspace/metrics';
import { workspaceGroups, relativeSessionTime } from '@/views/multiAgent/workspace/presentation';
import {
  applyExecutionEvent,
  historyTrace,
  projectTimeline,
  projectTrajectory,
  trajectoryMatches,
  trajectorySummary
} from '@/views/multiAgent/workspace/trajectory';
import type { Session, SessionFile, SseEvent } from '../types';

describe('轨迹实时合并与持久化回放', () => {
  for (const skipped of [false, true]) {
    const questions = [{ id: 'language', header: '语言', question: '目标语言？' }];
    const answers = skipped ? [] : [{ id: 'language', selected: ['中文'], custom: '保留表格' }];

    it.each(['QUESTION', 'TOOL'])('历史 %s 确认记录保留问题、回答及跳过状态 ' + skipped, spanType => {
      const trace = historyTrace({
        id: 'q', sessionId: 's', spanId: 'question', spanType, targetName: 'ask_user_question', status: 'SUCCESS',
        metaJson: JSON.stringify({ questions, answers, skipped })
      });
      expect(trace).toMatchObject({ kind: 'QUESTION', title: '用户确认', meta: { questions, answers, skipped } });
      const record = projectTrajectory([{ id: 'a', sessionId: 's', role: 'ASSISTANT', traces: [trace] }])
        .find(item => item.traceKey === trace.key);
      expect(record).toMatchObject({ title: '用户确认', meta: { spanType: 'QUESTION', questions, answers, skipped } });
    });

    it.each(['before', 'after', 'missing', 'completed-only'])(
      '提问事件 %s 时完成事件仍投影为唯一 QUESTION，跳过状态 ' + skipped,
      order => {
        const message: WorkspaceMessage = { id: 'a', sessionId: 's', role: 'ASSISTANT', traces: [] };
        const question: SseEvent = { event: 'user.question', data: { spanId: 'q', questionId: 'request', questions } };
        if (order !== 'completed-only')
          applyExecutionEvent(message, { event: 'tool.started', data: { spanId: 'q', toolName: 'ask_user_question' } });
        if (order === 'before') applyExecutionEvent(message, question);
        applyExecutionEvent(message, { event: 'tool.completed', data: {
          spanId: 'q', toolName: 'ask_user_question', title: 'ask_user_question', status: 'SUCCESS',
          ...(order === 'before' ? {} : { questions }), answers, skipped
        } });
        if (order === 'after') applyExecutionEvent(message, question);
        applyExecutionEvent(message, { event: 'tool.completed', data: { spanId: 'q', toolName: 'ask_user_question' } });
        expect(message.traces).toHaveLength(1);
        expect(message.traces[0]).toMatchObject({
          kind: 'QUESTION', title: '用户确认', status: 'SUCCESS', meta: { questions, answers, skipped }
        });
        expect(projectTrajectory([message]).find(item => item.traceKey === message.traces[0].key))
          .toMatchObject({ meta: { spanType: 'QUESTION', questions, answers, skipped } });
      }
    );
  }

  it('实时压缩事件生成成功的上下文记录，同 span 不重复且不归属工具或模型调用', () => {
    const message: WorkspaceMessage = { id: 'a', sessionId: 's', role: 'ASSISTANT', traces: [] };
    applyExecutionEvent(message, { event: 'model.step.started', data: { spanId: 'm1', stepIndex: 1 } }, 1000);
    const data = {
      spanId: 'compact-1',
      compactedMessages: 24,
      originalTokens: 42000,
      compactedTokens: 6000,
      summary: '长篇压缩正文'.repeat(1000),
      meta: { trigger: 'token_limit', summary: '长篇压缩正文'.repeat(1000) },
      startedAt: 1100,
      durationMs: 80
    };
    expect(applyExecutionEvent(message, { event: 'context.compacted', data }, 1180)).toBe(true);
    applyExecutionEvent(message, { event: 'context.compacted', data }, 1180);
    expect(message.traces).toHaveLength(2);
    const trace = message.traces[1];
    expect(trace).toMatchObject({
      key: 'COMPACTION:compact-1',
      kind: 'COMPACTION',
      title: '上下文自动压缩',
      status: 'SUCCESS',
      summary: '已自动压缩早期上下文（24 条消息：约 42000 → 6000 tokens）',
      startedAtMs: 1100,
      durationMs: 80,
      meta: { compactedMessages: 24, originalTokens: 42000, compactedTokens: 6000, trigger: 'token_limit' }
    });
    expect(trace.parentSpanId).toBeUndefined();
    expect(trace.meta?.meta).toBeUndefined();
    expect(String(trace.meta?.summary)).toHaveLength(241);
    expect(trace.output).toBe(trace.summary);
    expect(data.summary).toHaveLength(6000);
    expect(message.stepCount).toBe(1);
    const record = projectTrajectory([message]).find(item => item.traceKey === trace.key)!;
    expect(record).toMatchObject({ kind: 'context', lane: 0, depth: 0, meta: { spanType: 'COMPACTION' } });
    expect(trajectorySummary(record)).toBe(trace.summary);
  });

  it.each(['plain', 'structured'])('持久化 COMPACTION 从 %s 摘要回放，指标和元数据不丢失', format => {
    const details = { compactedMessages: 12, originalTokens: 24000, compactedTokens: 3000, trigger: 'messages' };
    const trace = historyTrace({
      id: 'compact-history',
      sessionId: 's',
      spanId: 'c1',
      spanType: 'COMPACTION',
      targetName: 'context.compacted',
      status: 'SUCCESS',
      durationMs: 90,
      outputSummary:
        format === 'structured' ? JSON.stringify({ ...details, summary: '压缩正文'.repeat(1000) }) : 'recorded',
      metaJson: JSON.stringify(
        format === 'plain' ? { ...details, summary: '压缩正文'.repeat(1000) } : { source: 'gateway' }
      )
    });
    expect(trace).toMatchObject({
      key: 'COMPACTION:c1',
      title: '上下文自动压缩',
      status: 'SUCCESS',
      summary: '已自动压缩早期上下文（12 条消息：约 24000 → 3000 tokens）',
      durationMs: 90,
      meta: details
    });
    expect(String(trace.meta?.summary)).toHaveLength(241);
    const record = projectTrajectory([{ id: 'a', sessionId: 's', role: 'ASSISTANT', traces: [trace] }]).find(
      item => item.traceKey === trace.key
    )!;
    expect(trajectorySummary(record)).toBe(trace.summary);
    expect(trajectoryMatches(record, '24000 → 3000')).toBe(true);
  });

  it.each([
    [{}, '已自动压缩早期上下文'],
    [
      { compactedMessages: 0, originalTokens: 0, compactedTokens: 0 },
      '已自动压缩早期上下文（0 条消息：约 0 → 0 tokens）'
    ],
    [{ compactedMessages: 6 }, '已自动压缩早期上下文（6 条消息）'],
    [{ compactedMessages: -1, originalTokens: NaN, compactedTokens: Infinity }, '已自动压缩早期上下文']
  ])('压缩指标缺失或为零时仍可读 %j', (data, summary) => {
    const message: WorkspaceMessage = { id: 'a', sessionId: 's', role: 'ASSISTANT', traces: [] };
    applyExecutionEvent(message, { event: 'context.compacted', data }, 1000);
    applyExecutionEvent(message, { event: 'context.compacted', data }, 1100);
    expect(message.traces).toHaveLength(2);
    expect(message.traces[0]).toMatchObject({ status: 'SUCCESS', summary });
    expect(message.traces[0].key).not.toBe(message.traces[1].key);
  });

  it.each([
    [4, true, '历史消息 4 条 · 已注入压缩摘要'],
    [0, false, '历史消息 0 条 · 未注入压缩摘要'],
    [undefined, true, '已注入压缩摘要'],
    [2, undefined, '历史消息 2 条']
  ])('历史注入信息实时与回放一致（%s / %s）', (historyCount, hasCompactedSummary, details) => {
    const data = { spanId: 'ctx', summary: '已注入系统指令', historyCount, hasCompactedSummary };
    const message: WorkspaceMessage = { id: 'a', sessionId: 's', role: 'ASSISTANT', traces: [] };
    applyExecutionEvent(message, { event: 'context.injected', data });
    applyExecutionEvent(message, { event: 'context.injected', data });
    const history = historyTrace({
      id: 'ctx',
      sessionId: 's',
      spanType: 'CONTEXT',
      targetName: '上下文注入',
      outputSummary: data.summary,
      metaJson: JSON.stringify({ historyCount, hasCompactedSummary })
    });
    expect(message.traces).toHaveLength(1);
    expect(message.traces[0].summary).toBe('已注入系统指令 · ' + details);
    expect(history.summary).toBe(message.traces[0].summary);
    for (const trace of [message.traces[0], history]) {
      const record = projectTrajectory([{ ...message, traces: [trace] }]).find(
        item => item.traceKey === trace.key
      )!;
      expect(trajectorySummary(record)).toBe(trace.summary);
    }
  });

  it.each([
    [
      { toolName: 'mcp_call', title: 'doc-parser / get_translation_status' },
      'MCP',
      'doc-parser / get_translation_status'
    ],
    [{ toolName: 'script_exec', command: 'sleep 15' }, 'TOOL', 'sleep 15'],
    [{ toolName: 'mcp_call', title: 'mcp_call', command: 'sleep 15' }, 'MCP', 'sleep 15'],
    [{ toolName: 'file_presign', title: '下载翻译结果' }, 'FILE', '下载翻译结果'],
    [{ toolName: 'mcp_call', title: '   ', command: '  sleep 15  ' }, 'MCP', 'sleep 15'],
    [{ toolName: 'mcp_call', title: 'script_exec', agentCode: 'finance' }, 'MCP', 'finance'],
    [{ toolName: 'mcp_call', title: 'subagent_delegate', skillKey: 'translate' }, 'MCP', 'translate'],
    [{ toolName: 'mcp_call', title: 'mcp_call' }, 'MCP', 'mcp_call']
  ])('新工具步骤使用具体标题并按业务字段回退 %j', (data, kind, title) => {
    const message: WorkspaceMessage = { id: 'a', sessionId: 's', role: 'ASSISTANT', traces: [] };
    applyExecutionEvent(message, { event: 'tool.started', data: { spanId: 't', ...data } } as SseEvent);
    expect(message.traces).toHaveLength(1);
    expect(message.traces[0]).toMatchObject({ kind, title });
  });

  it.each([
    [
      'mcp_call',
      'tool.completed',
      { title: 'doc-parser / get_translation_status' },
      'MCP',
      'doc-parser / get_translation_status'
    ],
    ['script_exec', 'script.started', { command: 'sleep 15' }, 'SCRIPT', 'sleep 15'],
    ['script_exec', 'tool.completed', { command: 'sleep 15' }, 'TOOL', 'sleep 15'],
    ['subagent_delegate', 'tool.completed', { title: '财务分析 Agent' }, 'TOOL', '财务分析 Agent'],
    ['file_presign', 'tool.completed', { title: '签发 report.pdf 临时链接' }, 'FILE', '签发 report.pdf 临时链接']
  ])('同 span 的 %s 占位标题在 %s 到来时升级且不会被后续通用名覆盖', (toolName, event, data, kind, title) => {
    const message: WorkspaceMessage = { id: 'a', sessionId: 's', role: 'ASSISTANT', traces: [] };
    applyExecutionEvent(message, { event: 'tool.started', data: { spanId: 't', toolName } } as SseEvent);
    applyExecutionEvent(message, { event, data: { spanId: 't', toolName, ...data } } as SseEvent);
    applyExecutionEvent(message, {
      event: 'tool.completed',
      data: { spanId: 't', toolName, title: toolName }
    } as SseEvent);
    expect(message.traces).toHaveLength(1);
    expect(message.traces[0]).toMatchObject({ kind, title });
  });

  it('按网关实际协议合并跨类型 span，保留完整 stdout 和父子关系', () => {
    const assistant: WorkspaceMessage = { id: 'a', sessionId: 's', role: 'ASSISTANT', content: '完成', traces: [] };
    const events = [
      ['context.injected', { spanId: 'ctx', startedAt: 1000, summary: '系统与技能' }],
      ['model.step.started', { spanId: 'm1', parentSpanId: 'ctx', stepIndex: 1, startedAt: 1001, model: 'Qwen' }],
      [
        'model.step.completed',
        { spanId: 'm1', stepIndex: 1, startedAt: 1001, durationMs: 100, ttftMs: 20, thinkingPreview: '先分析' }
      ],
      ['script.started', { spanId: 't1', parentSpanId: 'm1', command: 'python report.py', startedAt: 1101 }],
      ['script.output', { spanId: 't1', stream: 'stdout', chunk: '完整日志\n' }],
      ['script.output', { spanId: 't1', stream: 'stderr', chunk: 'warning\n' }],
      [
        'tool.completed',
        {
          spanId: 't1',
          toolName: 'script_exec',
          inputSummary: '{"argv":["python","report.py"]}',
          outputSummary: '截断摘要',
          durationMs: 400,
          status: 'SUCCESS',
          exitCode: 0
        }
      ],
      ['tool.started', { spanId: 'sk', parentSpanId: 'm1', toolName: 'skill_load', startedAt: 1501 }],
      ['skill.loaded', { spanId: 'sk', skillKey: 'data-analysis' }],
      ['tool.completed', { spanId: 'sk', toolName: 'skill_load', status: 'SUCCESS', durationMs: 2 }],
      ['subagent.started', { spanId: 'sub', parentSpanId: 'm1', agentCode: 'finance', agentType: 'EXTERNAL' }],
      ['subagent.finished', { spanId: 'sub', agentCode: 'finance', summary: '外部结果', status: 'SUCCESS' }],
      ['tool.completed', { spanId: 'sub', toolName: 'subagent_delegate', status: 'SUCCESS', durationMs: 30 }]
    ] as const;
    for (const [event, data] of events)
      expect(applyExecutionEvent(assistant, { event, data } as SseEvent, 1600)).toBe(true);
    expect(assistant.traces).toHaveLength(5);
    expect(assistant.traces[2]).toMatchObject({
      kind: 'SCRIPT',
      status: 'SUCCESS',
      startedAtMs: 1101,
      durationMs: 400,
      output: '完整日志\n[stderr] warning\n'
    });
    expect(assistant.traces[3]).toMatchObject({ kind: 'SKILL', title: 'data-analysis' });
    expect(assistant.traces[4].kind).toBe('SUBAGENT');
    const records = projectTrajectory([
      { id: 'u', sessionId: 's', role: 'USER', content: '生成报告', traces: [] },
      assistant
    ]);
    expect(new Set(records.map(record => record.lane))).toEqual(new Set([0, 1, 2]));
    expect(records.find(record => record.traceKey === assistant.traces[1].key)).toMatchObject({
      depth: 0,
      thinking: '先分析'
    });
    expect(records.find(record => record.traceKey === assistant.traces[2].key)).toMatchObject({
      depth: 1,
      parentId: records[2].id
    });
    expect(trajectoryMatches(records[3], 'report.py')).toBe(true);
    expect(trajectoryMatches(records[3], 'warning')).toBe(true);
    expect(trajectoryMatches(records[3], '不存在')).toBe(false);
  });

  it('历史纯文本入出参不丢失，metaJson 保留模型统计和开始时间', () => {
    const trace = historyTrace({
      id: '1769000000000000061',
      sessionId: 's',
      spanType: 'MODEL',
      inputJson: '用户原文',
      outputSummary: '助手原文',
      metaJson: '{"startedAt":500,"ttftMs":12,"promptTokens":100,"thinkingPreview":"思考摘要"}'
    });
    expect(trace).toMatchObject({ input: '用户原文', output: '助手原文', startedAtMs: 500, meta: { ttftMs: 12 } });
    const records = projectTrajectory([
      { id: 'a', sessionId: 's', role: 'ASSISTANT', content: '助手原文', traces: [trace] }
    ]);
    expect(records[0]).toMatchObject({ lane: 1, ttftMs: 12, promptTokens: 100, thinking: '思考摘要' });
  });

  it('旧版无父节点的工具归属最近模型，嵌套调用保留深度', () => {
    const records = projectTrajectory([
      {
        id: 'a',
        sessionId: 's',
        role: 'ASSISTANT',
        traces: [
          { key: 'm', spanId: 'm', kind: 'MODEL', title: '模型' },
          { key: 't', spanId: 't', kind: 'SUBAGENT', title: '子 Agent' },
          { key: 'nested', parentSpanId: 't', kind: 'MCP', title: '嵌套 MCP' }
        ]
      }
    ]);
    expect(records.map(record => record.depth)).toEqual([0, 1, 2]);
  });

  it('真实耗时保留重叠、压缩空闲，顺序模式等宽，空历史也可投影', () => {
    const records: TrajectoryRecord[] = [
      { id: '1', turn: 1, kind: 'model', lane: 1, depth: 0, title: 'm', startedAtMs: 100, durationMs: 100 },
      { id: '2', turn: 1, kind: 'tool', lane: 2, depth: 1, title: 't', startedAtMs: 150, durationMs: 100 },
      { id: '3', turn: 2, kind: 'model', lane: 1, depth: 0, title: 'm2', startedAtMs: 1000, durationMs: 50 }
    ];
    expect(projectTimeline(records, true).spans.map(({ start, end }) => [start, end])).toEqual([
      [100, 200],
      [150, 250],
      [250, 300]
    ]);
    expect(projectTimeline(records, false).spans.map(({ start, end }) => [start, end])).toEqual([
      [0, 1],
      [1, 2],
      [2, 3]
    ]);
    expect(projectTimeline([], true)).toEqual({ start: 0, end: 1, spans: [] });
  });
});

describe('活动与 Token 统计', () => {
  it('缓存是输入子集，速率基于解码耗时，工具不重复计算嵌套调用', () => {
    const stats = deriveWorkspaceStats([
      { id: 'u', sessionId: 's', role: 'USER', traces: [] },
      {
        id: 'a',
        sessionId: 's',
        role: 'ASSISTANT',
        promptTokens: 1000,
        completionTokens: 100,
        cacheReadTokens: 800,
        stepCount: 2,
        costMs: 2000,
        contextWindow: 10000,
        traces: [
          {
            key: 'ctx',
            kind: 'CONTEXT',
            title: 'context',
            meta: { systemTokens: 100, toolsTokens: 200, messageTokens: 700, totalTokens: 1000 }
          },
          { key: 'm1', kind: 'MODEL', title: 'm1', durationMs: 600, meta: { ttftMs: 100, completionTokens: 50 } },
          { key: 'm2', kind: 'MODEL', title: 'm2', durationMs: 600, meta: { ttftMs: 100, completionTokens: 50 } },
          { key: 't1', spanId: 't1', kind: 'SUBAGENT', title: 'sub', durationMs: 500 },
          { key: 't2', parentSpanId: 't1', kind: 'MCP', title: 'nested', durationMs: 400 }
        ]
      }
    ]);
    expect(stats).toMatchObject({
      turns: 1,
      steps: 2,
      tokens: 1100,
      cached: 800,
      cachePercent: 80,
      speed: 100,
      averageTtft: 100,
      llmMs: 1200,
      toolMs: 500,
      totalMs: 2000,
      context: { percent: 10, used: 1000 }
    });
  });
  it('汇总多步 prompt 不能冒充当前上下文，缺失指标保持未知', () => {
    const stats = deriveWorkspaceStats([
      { id: 'a', sessionId: 's', role: 'ASSISTANT', promptTokens: 2000, stepCount: 2, contextWindow: 10000, traces: [] }
    ]);
    expect(stats.context.percent).toBeUndefined();
    expect(stats.speed).toBeUndefined();
    expect(stats.averageTtft).toBeUndefined();
    const live = deriveWorkspaceStats([
      {
        id: 'a',
        sessionId: 's',
        role: 'ASSISTANT',
        contextWindow: 10000,
        traces: [
          {
            key: 'm',
            kind: 'MODEL',
            title: 'model',
            meta: { promptTokens: 500, completionTokens: 20, cacheReadTokens: 100 }
          }
        ]
      }
    ]);
    expect(live).toMatchObject({ tokens: 520, cachePercent: 20, context: { used: 500, percent: 5 } });
  });
  it('历史会话从落库 CONTEXT 轨迹恢复三项分类，并识别模型未上报缓存命中状态', () => {
    const stats = deriveWorkspaceStats([
      {
        id: 'a',
        sessionId: 's',
        role: 'ASSISTANT',
        promptTokens: 1990,
        completionTokens: 200,
        cacheReadTokens: 0,
        contextWindow: 131072,
        traces: [
          {
            key: 'ctx',
            kind: 'CONTEXT',
            title: 'context',
            meta: { systemTokens: 620, toolsTokens: 870, messageTokens: 500, usedTokens: 1990, contextWindow: 131072 }
          },
          {
            key: 'm1',
            kind: 'MODEL',
            title: 'deepseek-chat · Step 1',
            meta: { promptTokens: 1990, completionTokens: 200, cacheReadTokens: 0, cacheReadReported: false }
          }
        ]
      }
    ]);
    expect(stats.cacheReported).toBe(false);
    expect(stats.context).toMatchObject({
      window: 131072,
      used: 1990,
      system: 620,
      tools: 870,
      conversation: 500
    });
  });
});

describe('工作区与输入引用', () => {
  it('自定义组在前、未分组在后，组内置顶优先并支持两种排序', () => {
    const sessions: Session[] = [
      {
        id: '1',
        mainAgentId: 'm',
        groupName: '研发',
        title: 'old',
        createTime: '2026-12-01 10:00:00',
        lastActiveTime: '2026-12-10 10:00:00'
      },
      {
        id: '2',
        mainAgentId: 'm',
        groupName: '研发',
        title: 'new',
        createTime: '2026-12-09 10:00:00',
        lastActiveTime: '2026-12-09 10:00:00'
      },
      { id: '1769000000000000061', mainAgentId: 'm', groupName: '研发', pinned: '1' },
      { id: '4', mainAgentId: 'm' }
    ];
    const active = workspaceGroups(sessions, ['空分组']);
    expect(active.at(-1)?.name).toBe('');
    expect(active.find(group => group.name === '研发')?.sessions.map(session => session.id)).toEqual([
      '1769000000000000061',
      '1',
      '2'
    ]);
    expect(workspaceGroups(sessions, [], 'created')[0].sessions.map(session => session.id)).toEqual([
      '1769000000000000061',
      '2',
      '1'
    ]);
    expect(relativeSessionTime('2026-12-10 09:00:00', new Date('2026-12-10T10:00:00').getTime())).toBe('1小时');
  });
  it('/ 与 @ 按光标识别，不误识别邮箱；只提供授权能力并保留精确文件 ID', () => {
    expect(inputTrigger('先 /data 后续', 7)).toMatchObject({ symbol: '/', query: 'data', start: 2, end: 7 });
    expect(inputTrigger('me@example.com', 14)).toBeUndefined();
    expect(inputTrigger('你好\n@fin', 7)).toMatchObject({ symbol: '@', query: 'fin' });
    const file: SessionFile = {
      id: '1769000000000000030',
      sessionId: 's',
      fileName: 'sales data.csv',
      direction: 'INPUT'
    };
    const capabilities = {
      skills: [{ id: 'sk', skillKey: 'data-analysis', skillName: '数据分析' }],
      subagents: [
        { id: 'sub', agentCode: 'finance', agentName: '财务', agentType: 'EXTERNAL' as const, protocol: 'A2A' as const }
      ]
    };
    expect(triggerOptions('/', 'data', capabilities, [file])[0].insertion).toBe('/data-analysis ');
    expect(triggerOptions('@', 'sales', capabilities, [file])[0]).toMatchObject({
      insertion: '@"sales data.csv" ',
      file: { id: file.id }
    });
    expect(triggerOptions('@', 'finance', capabilities, [file])[0].insertion).toBe('@finance ');
    expect(triggerOptions('/', '秘密', capabilities, [file])).toEqual([]);
  });
});

describe('沙箱文件预览投影', () => {
  it('CSV 支持逗号、双引号、跨行、CRLF，且限制预览行数', () => {
    expect(parseCsv('a,b\r\n"x,y","say ""hi""\nnext"\r\n')).toEqual([
      ['a', 'b'],
      ['x,y', 'say "hi"\nnext']
    ]);
    expect(parseCsv('a\nb\nc', ',', 2)).toEqual([['a'], ['b']]);
  });
  it('预览类型不执行 HTML，文件树保留 uploads/outputs 子目录与授权 ID', () => {
    const file: SessionFile = {
      id: '1769000000000000030',
      sessionId: 's',
      fileName: 'x.html',
      sandboxPath: '/workspace/outputs/reports/x.html',
      direction: 'OUTPUT'
    };
    expect(previewKind(file)).toBe('html');
    expect(previewKind({ ...file, fileName: 'x.pdf' })).toBe('pdf');
    expect(previewKind({ ...file, fileName: 'x.md' })).toBe('markdown');
    expect(sandboxFileTree([file])[1].children[0].children[0].file?.id).toBe(file.id);
  });
});

describe('台账人类可读摘要', () => {
  it('去除重复问题，并过滤上下文与模型的 span/timestamp 原始对象', () => {
    const base = { id: 'r', turn: 1, lane: 0 as const, depth: 0 };
    expect(trajectorySummary({ ...base, kind: 'user', title: '你好', input: '你好' })).toBe('');
    expect(
      trajectorySummary({
        ...base,
        kind: 'context',
        title: 'context',
        input: '{"spanId":"abc","timestampMs":100}',
        meta: { summary: '已注入系统指令、1 个技能、1 个附件' }
      })
    ).toBe('已注入系统指令、1 个技能、1 个附件');
    expect(
      trajectorySummary({
        ...base,
        kind: 'context',
        title: 'context',
        input: '{"spanId":"abc"}',
        meta: { skillCount: 2, inputFiles: ['a.csv'] }
      })
    ).toBe('已注入系统指令、2 个技能、1 个附件');
    expect(
      trajectorySummary({
        ...base,
        kind: 'model',
        title: 'Qwen · Step 1',
        input: '{"spanId":"abc","timestampMs":100}',
        meta: { textPreview: '已完成数据分析' }
      })
    ).toBe('已完成数据分析');
    expect(
      trajectorySummary({
        ...base,
        kind: 'model',
        title: 'Qwen · Step 1',
        input: '{"spanId":"abc"}',
        completionTokens: 30,
        meta: { toolCallCount: 2 }
      })
    ).toBe('2 个工具调用 · 30 tok');
  });
  it('工具优先提取命令、路径或摘要，原始元数据仍保留给详情', () => {
    const record: TrajectoryRecord = {
      id: 'r',
      turn: 1,
      lane: 2,
      depth: 0,
      kind: 'tool',
      title: 'script_exec',
      input: '{"spanId":"abc","argv":["python","report.py"]}',
      meta: { spanId: 'abc' }
    };
    expect(trajectorySummary(record)).toBe('python report.py');
    expect(record.meta?.spanId).toBe('abc');
    expect(trajectorySummary({ ...record, input: '{"path":"uploads/data.csv","timestampMs":100}' })).toBe(
      'uploads/data.csv'
    );
    expect(trajectorySummary({ ...record, input: '{"spanId":"abc","timestampMs":100}' })).toBe('');
  });
});

describe('实机轨迹与步数兜底', () => {
  it('截断工具 JSON 按 stderr/error/stdout 提取并反转义首行，否则回退退出码', () => {
    const cases: [string, string][] = [
      [
        '{"exitCode":1,"signal":null,"stdout":"","stderr":"Traceback (most recent call last):\\n File ...',
        'Traceback (most recent call last):'
      ],
      ['{"exitCode":1,"stdout":"other","stderr":"失败 \\"quoted\\" C:\\\\tmp\\nsecond', '失败 "quoted" C:\\tmp'],
      ['{"exitCode":1,"stderr":"","stdout":"other","error":"请求失败\\n细节', '请求失败'],
      ['{"stdout":"输出首行\\n后续', '输出首行'],
      ['{"exitCode":-1,"stderr":', '退出码 -1']
    ];
    for (const [output, expected] of cases) {
      const record: TrajectoryRecord = {
        id: 't',
        turn: 1,
        lane: 2,
        depth: 0,
        kind: 'tool',
        title: 'script_exec',
        output
      };
      expect(trajectorySummary(record)).toBe(expected);
      expect(record.output).toBe(output);
    }
    expect(
      trajectorySummary({
        id: 't',
        turn: 1,
        lane: 2,
        depth: 0,
        kind: 'tool',
        title: 'script_exec',
        output: '{"stderr":'
      })
    ).toBe('');
  });
  it('上下文和计划优先真实标题，忽略无意义状态词', () => {
    for (const word of ['recorded', 'ok', 'done', 'success']) {
      expect(
        trajectorySummary({
          id: 'p',
          turn: 1,
          lane: 0,
          depth: 0,
          kind: 'context',
          title: '确认上传文件与环境可用工具',
          output: word,
          meta: { summary: word }
        })
      ).toBe('确认上传文件与环境可用工具');
      const fallback = trajectorySummary({
        id: 'c',
        turn: 1,
        lane: 0,
        depth: 0,
        kind: 'context',
        title: 'context',
        output: word,
        meta: { summary: word, skillCount: 1 }
      });
      expect(fallback).toBe('已注入系统指令、1 个技能');
    }
  });
  it('工具结构化结果提取首行诊断与退出码，保留原始记录供详情查看', () => {
    const cases: [unknown, string][] = [
      ['{"exitCode":1,"stderr":"错误首行\\n错误后续","stdout":"正常输出"}', '错误首行'],
      [{ exitCode: 0, stdout: '输出首行\n输出后续' }, '输出首行'],
      [{ error: '请求失败\n失败详情' }, '请求失败'],
      [{ error: { message: '工具不可用' } }, '工具不可用'],
      ['{"exitCode":2,"stderr":"","stdout":""}', '退出码 2']
    ];
    for (const [value, expected] of cases) {
      for (const field of ['input', 'output']) {
        const record: TrajectoryRecord = {
          id: 't',
          turn: 1,
          lane: 2,
          depth: 0,
          kind: 'tool',
          title: 'script_exec',
          meta: { command: 'python run.py' },
          [field]: value
        };
        expect(trajectorySummary(record)).toBe(expected);
        expect(record[field as 'input' | 'output']).toBe(value);
      }
    }
  });
  it('步数空值或零按模型数/最大序号计算，非模型轨迹不充当模型步数', () => {
    const message: WorkspaceMessage = {
      id: 'a',
      sessionId: 's',
      role: 'ASSISTANT',
      stepCount: 0,
      traces: [
        { key: 'm1', kind: 'MODEL', title: '模型1' },
        { key: 'm2', kind: 'MODEL', title: '模型2' },
        { key: 't', kind: 'TOOL', title: '工具' },
        { key: 'f', kind: 'FILE', title: 'file_read' }
      ]
    };
    expect(deriveWorkspaceStats([message]).steps).toBe(2);
    message.stepCount = undefined;
    message.traces[1].meta = { step: 5 };
    expect(deriveWorkspaceStats([message]).steps).toBe(5);
    message.stepCount = 8;
    expect(deriveWorkspaceStats([message]).steps).toBe(8);
  });
});
