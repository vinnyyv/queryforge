import type { AgentStep, StreamDone, StreamError, ToolStartEvent, TraceView } from '../api/types';

export type ItemStatus = 'running' | 'ok' | 'error';

export interface TimelineItem {
  id: string;
  kind: 'route' | 'tool' | 'thought' | 'guardrail' | 'reflection';
  round: number;
  name?: string;
  input?: string | null;
  output?: string | null;
  status: ItemStatus;
  startedAt: number;
  endedAt?: number;
}

export interface Run {
  id: string;
  question: string;
  image?: string | null;
  status: 'running' | 'done' | 'error';
  startedAt: number;
  endedAt?: number;
  liveText: string;
  timeline: TimelineItem[];
  done?: StreamDone;
  error?: StreamError;
  trace?: TraceView;
}

let seq = 0;
const nextId = () => `i${++seq}`;

/**
 * Pure reducer that folds SSE events into a Run, so it is easy to unit test. Semantics match the backend AgentExecutor:
 * a tool event means the tool started; step(tool_call) means that tool finished; when a thought step arrives, the text streamed in this
 * round was interim thinking and moves from the live answer area into the timeline; done carries the final answer.
 */
export function applyEvent(run: Run, event: string, data: unknown, now = Date.now()): Run {
  switch (event) {
    case 'delta': {
      const d = data as { text: string };
      return { ...run, liveText: run.liveText + d.text };
    }
    case 'tool': {
      const d = data as ToolStartEvent;
      return {
        ...run,
        timeline: [...run.timeline, { id: nextId(), kind: 'tool', round: d.round, name: d.name, input: d.input, status: 'running', startedAt: now }],
      };
    }
    case 'step': {
      const s = data as AgentStep;
      if (s.type === 'tool_call') {
        const idx = findLastIndex(run.timeline, (t) => t.kind === 'tool' && t.status === 'running' && t.name === s.name);
        const finished: TimelineItem = {
          id: idx >= 0 ? run.timeline[idx].id : nextId(), kind: 'tool', round: s.round, name: s.name ?? undefined,
          input: s.input, output: s.output, status: s.error ? 'error' : 'ok',
          startedAt: idx >= 0 ? run.timeline[idx].startedAt : now, endedAt: now,
        };
        const timeline = [...run.timeline];
        if (idx >= 0) timeline[idx] = finished; else timeline.push(finished);
        return { ...run, timeline };
      }
      const kind = (['route', 'thought', 'guardrail', 'reflection'].includes(s.type) ? s.type : 'thought') as TimelineItem['kind'];
      const item: TimelineItem = { id: nextId(), kind, round: s.round, output: s.output, status: 'ok', startedAt: now, endedAt: now };
      // Interim thinking: the streamed text is now final as a thought step, so clear the live area
      return { ...run, timeline: [...run.timeline, item], liveText: kind === 'thought' ? '' : run.liveText };
    }
    case 'done': {
      const d = data as StreamDone;
      return { ...run, done: d, status: d.success ? 'done' : 'error', endedAt: now, liveText: '' };
    }
    case 'error': {
      const e = data as StreamError;
      return { ...run, error: e, status: 'error', endedAt: now, timeline: closeRunning(run.timeline, now) };
    }
    default:
      return run;
  }
}

function closeRunning(items: TimelineItem[], now: number): TimelineItem[] {
  return items.map((t) => (t.status === 'running' ? { ...t, status: 'error', endedAt: now } : t));
}

function findLastIndex<T>(arr: T[], pred: (t: T) => boolean): number {
  for (let i = arr.length - 1; i >= 0; i--) if (pred(arr[i])) return i;
  return -1;
}

export function newRun(question: string, image?: string | null): Run {
  return { id: `run-${Date.now()}-${++seq}`, question, image, status: 'running', startedAt: Date.now(), liveText: '', timeline: [] };
}
