import { applyEvent, newRun } from './agentRun';

describe('applyEvent', () => {
  it('folds a full successful stream into a run', () => {
    let r = newRun('Which film category has the most films?');
    r = applyEvent(r, 'step', { round: 0, type: 'route', name: null, input: null, output: 'COMPLEX', error: false });
    r = applyEvent(r, 'tool', { round: 1, name: 'schema_search', input: '{"query":"film category"}' });
    expect(r.timeline[1].status).toBe('running');
    r = applyEvent(r, 'step', { round: 1, type: 'tool_call', name: 'schema_search', input: '{}', output: '## orders', error: false });
    expect(r.timeline).toHaveLength(2);
    expect(r.timeline[1].status).toBe('ok');
    r = applyEvent(r, 'tool', { round: 2, name: 'execute_sql', input: '{"sql":"SELEC"}' });
    r = applyEvent(r, 'step', { round: 2, type: 'tool_call', name: 'execute_sql', input: '{}', output: '{"error":"SQL_REJECTED"}', error: true });
    expect(r.timeline[2].status).toBe('error');
    r = applyEvent(r, 'delta', { round: 3, text: 'Sports' });
    r = applyEvent(r, 'delta', { round: 3, text: ' has 74' });
    expect(r.liveText).toBe('Sports has 74');
    r = applyEvent(r, 'done', { conversationId: 'c', traceId: 7, success: true, answer: 'Sports has 74', sql: 'SELECT 1', queryResult: null, chartOption: null });
    expect(r.status).toBe('done');
    expect(r.liveText).toBe('');
    expect(r.done?.traceId).toBe(7);
  });

  it('moves interim streamed text out when a thought step arrives', () => {
    let r = newRun('q');
    r = applyEvent(r, 'delta', { round: 1, text: 'First I will look up the schema' });
    r = applyEvent(r, 'step', { round: 1, type: 'thought', name: null, input: null, output: 'First I will look up the schema', error: false });
    expect(r.liveText).toBe('');
    expect(r.timeline[0].kind).toBe('thought');
  });

  it('marks running tools as failed on stream error', () => {
    let r = newRun('q');
    r = applyEvent(r, 'tool', { round: 1, name: 'execute_sql', input: '{}' });
    r = applyEvent(r, 'error', { code: 'LLM_TIMEOUT', message: 'The model timed out', retryable: true });
    expect(r.status).toBe('error');
    expect(r.error?.code).toBe('LLM_TIMEOUT');
    expect(r.timeline[0].status).toBe('error');
  });
});
