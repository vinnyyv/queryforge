/**
 * SSE parser for POST requests (EventSource only supports GET): splits event blocks on blank lines and joins `event:` and multi-line `data:` within a block.
 * Matches the output format of Spring's SseEmitter; handles \r\n line endings and chunk boundaries that cut an event in half.
 */
export interface SseMessage {
  event: string;
  data: string;
}

export function createSseParser(onMessage: (m: SseMessage) => void) {
  let buf = '';
  const dispatch = (block: string) => {
    let event = 'message';
    const data: string[] = [];
    for (const line of block.split('\n')) {
      if (line.startsWith('event:')) event = line.slice(6).trim();
      else if (line.startsWith('data:')) data.push(line.slice(5).replace(/^ /, ''));
    }
    if (data.length) onMessage({ event, data: data.join('\n') });
  };
  return {
    push(chunk: string) {
      buf += chunk.replace(/\r/g, '');
      let sep: number;
      while ((sep = buf.indexOf('\n\n')) >= 0) {
        const block = buf.slice(0, sep);
        buf = buf.slice(sep + 2);
        if (block.trim()) dispatch(block);
      }
    },
    flush() {
      if (buf.trim()) dispatch(buf);
      buf = '';
    },
  };
}
