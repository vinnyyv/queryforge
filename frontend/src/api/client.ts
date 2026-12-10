import { createSseParser } from './sse';
import type { ChatRequest, StreamHandlers, TraceSummary, TraceView } from './types';

export class ApiError extends Error {
  constructor(message: string, public status?: number, public code?: string) {
    super(message);
  }
}

async function getJson<T>(url: string): Promise<T> {
  const resp = await fetch(url, { headers: { Accept: 'application/json' } });
  if (!resp.ok) {
    let body: { code?: string; message?: string } = {};
    try { body = await resp.json(); } catch { /* non-JSON response */ }
    throw new ApiError(body.message || `HTTP ${resp.status}`, resp.status, body.code);
  }
  return resp.json() as Promise<T>;
}

/** POST /api/chat/stream: calls back per event; when it returns, the stream has ended */
export async function streamChat(body: ChatRequest, handlers: StreamHandlers, signal?: AbortSignal): Promise<void> {
  const resp = await fetch('/api/chat/stream', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream' },
    body: JSON.stringify(body),
    signal,
  });
  if (!resp.ok || !resp.body) {
    // Rejections before the stream opens (400 bad question, 429 demo quota) carry a JSON body with a readable message
    let err: { code?: string; message?: string } = {};
    try { err = await resp.json(); } catch { /* non-JSON response */ }
    throw new ApiError(err.message || `Request failed (HTTP ${resp.status})`, resp.status, err.code);
  }
  const parser = createSseParser(({ event, data }) => {
    const handler = handlers[event as keyof StreamHandlers] as ((d: unknown) => void) | undefined;
    if (!handler) return;
    try {
      handler(JSON.parse(data));
    } catch (e) {
      console.warn('Malformed SSE payload', event, e);
    }
  });
  const reader = resp.body.getReader();
  const decoder = new TextDecoder('utf-8');
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    parser.push(decoder.decode(value, { stream: true }));
  }
  parser.flush();
}

export const getTrace = (id: number) => getJson<TraceView>(`/api/traces/${id}`);
export const listTraces = (conversationId: string) =>
  getJson<TraceSummary[]>(`/api/traces?conversationId=${encodeURIComponent(conversationId)}`);
export const listRecentTraces = (limit = 50) => getJson<TraceSummary[]>(`/api/traces/recent?limit=${limit}`);

export interface DemoStatus { enabled: boolean; remainingToday: number; perIpPerHour: number; }
export const getDemoStatus = () => getJson<DemoStatus>('/api/demo');
