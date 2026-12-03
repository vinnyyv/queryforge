import { createSseParser, type SseMessage } from './sse';

describe('createSseParser', () => {
  const collect = () => {
    const out: SseMessage[] = [];
    return { out, parser: createSseParser((m) => out.push(m)) };
  };

  it('parses Spring SseEmitter events split across chunks', () => {
    const { out, parser } = collect();
    parser.push('event:meta\ndata:{"conversationId":"c1"}\n\nevent:del');
    parser.push('ta\ndata:{"round":1,"text":"Last month"}\n\n');
    expect(out).toEqual([
      { event: 'meta', data: '{"conversationId":"c1"}' },
      { event: 'delta', data: '{"round":1,"text":"Last month"}' },
    ]);
  });

  it('handles CRLF and multi-line data', () => {
    const { out, parser } = collect();
    parser.push('event:step\r\ndata:{"a":\r\ndata:1}\r\n\r\n');
    expect(out).toEqual([{ event: 'step', data: '{"a":\n1}' }]);
  });

  it('defaults event name and flushes trailing block', () => {
    const { out, parser } = collect();
    parser.push('data:{"x":1}');
    expect(out).toHaveLength(0);
    parser.flush();
    expect(out).toEqual([{ event: 'message', data: '{"x":1}' }]);
  });

  it('ignores blocks without data', () => {
    const { out, parser } = collect();
    parser.push(':heartbeat\n\nevent:ping\n\n');
    expect(out).toHaveLength(0);
  });
});
