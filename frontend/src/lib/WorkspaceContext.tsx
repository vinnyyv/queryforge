import { createContext, useCallback, useContext, useEffect, useRef, useState, type ReactNode } from 'react';
import { ApiError, getTrace, streamChat } from '../api/client';
import type { StreamDone } from '../api/types';
import { applyEvent, newRun, type Run } from './agentRun';

/**
 * Workspace state lives above the router so it survives navigation (e.g. Workspace → History → Workspace).
 * The streaming request also lives here, so a question keeps running while another page is shown.
 * The state is saved to sessionStorage, so it also survives a page refresh within the same browser tab.
 */
interface WorkspaceState {
  runs: Run[];
  question: string;
  image: string | null;
  conversationId: string | null;
  busy: boolean;
  setQuestion: (q: string) => void;
  setImage: (img: string | null) => void;
  ask: (q: string) => Promise<void>;
  stop: () => void;
  reset: () => void;
}

const STORAGE_KEY = 'queryforge.workspace.v1';
const MAX_STORED_RUNS = 20;
const MAX_STORED_IMAGE_CHARS = 300_000; // keep sessionStorage well under its ~5 MB limit

interface Stored {
  runs: Run[];
  question: string;
  conversationId: string | null;
}

export function loadStored(storage: Storage | undefined = safeSession()): Stored {
  const empty: Stored = { runs: [], question: '', conversationId: null };
  if (!storage) return empty;
  try {
    const raw = storage.getItem(STORAGE_KEY);
    if (!raw) return empty;
    const s = JSON.parse(raw) as Stored;
    // A run that was still streaming when the page unloaded cannot be resumed
    const runs = (s.runs ?? []).map((r) => (r.status === 'running'
      ? applyEvent(r, 'error', {
        code: 'INTERRUPTED',
        message: 'The page was reloaded while the agent was running. The result may still appear in Query History.',
      })
      : r));
    return { runs, question: s.question ?? '', conversationId: s.conversationId ?? null };
  } catch {
    return empty;
  }
}

export function saveStored(state: Stored, storage: Storage | undefined = safeSession()) {
  if (!storage) return;
  const runs = state.runs.slice(0, MAX_STORED_RUNS).map((r) =>
    r.image && r.image.length > MAX_STORED_IMAGE_CHARS ? { ...r, image: null } : r);
  try {
    storage.setItem(STORAGE_KEY, JSON.stringify({ ...state, runs }));
  } catch {
    // Quota exceeded or storage disabled: in-memory state still works for navigation
  }
}

function safeSession(): Storage | undefined {
  try {
    return typeof window !== 'undefined' ? window.sessionStorage : undefined;
  } catch {
    return undefined;
  }
}

const Ctx = createContext<WorkspaceState | null>(null);

export function WorkspaceProvider({ children }: { children: ReactNode }) {
  const [initial] = useState(loadStored);
  const [runs, setRuns] = useState<Run[]>(initial.runs);
  const [question, setQuestion] = useState(initial.question);
  const [image, setImage] = useState<string | null>(null);
  const [conversationId, setConversationId] = useState<string | null>(initial.conversationId);
  const abortRef = useRef<AbortController | null>(null);
  const busy = runs[0]?.status === 'running';

  useEffect(() => {
    saveStored({ runs, question, conversationId });
  }, [runs, question, conversationId]);

  const update = useCallback((id: string, fn: (r: Run) => Run) => {
    setRuns((rs) => rs.map((r) => (r.id === id ? fn(r) : r)));
  }, []);

  const ask = async (q: string) => {
    const text = q.trim();
    if (!text || busy) return;
    const run = newRun(text, image);
    setRuns((rs) => [run, ...rs]);
    setQuestion('');
    setImage(null);
    const ctrl = new AbortController();
    abortRef.current = ctrl;
    let finished = false;
    const on = (event: string) => (d: unknown) => {
      if (event === 'done' || event === 'error') finished = true;
      update(run.id, (r) => applyEvent(r, event, d));
    };
    try {
      await streamChat({ question: text, conversationId, image: run.image }, {
        meta: (d) => setConversationId(d.conversationId),
        delta: on('delta'), tool: on('tool'), step: on('step'), error: on('error'),
        done: (d: StreamDone) => {
          on('done')(d);
          // Server-side duration and full trace come from the saved trace
          if (d.traceId != null) getTrace(d.traceId).then((t) => update(run.id, (r) => ({ ...r, trace: t }))).catch(() => {});
        },
      }, ctrl.signal);
      if (!finished) update(run.id, (r) => applyEvent(r, 'error', { code: 'STREAM_CLOSED', message: 'Connection closed before the agent finished.' }));
    } catch (e) {
      const aborted = (e as Error).name === 'AbortError';
      update(run.id, (r) => applyEvent(r, 'error', {
        code: aborted ? 'CANCELLED' : ((e as ApiError).code ?? 'NETWORK_ERROR'),
        message: aborted ? 'Stopped. The server may still finish and save this query to history.' : (e as Error).message,
        retryable: !aborted && (e as ApiError).code !== 'DAILY_LIMIT' && (e as ApiError).status !== 400,
      }));
    }
  };

  const value: WorkspaceState = {
    runs, question, image, conversationId, busy,
    setQuestion, setImage, ask,
    stop: () => abortRef.current?.abort(),
    reset: () => { setConversationId(null); setRuns([]); setQuestion(''); setImage(null); },
  };
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function useWorkspace(): WorkspaceState {
  const v = useContext(Ctx);
  if (!v) throw new Error('useWorkspace must be used inside <WorkspaceProvider>');
  return v;
}
