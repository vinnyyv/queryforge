import { useEffect, useState } from 'react';
import { CheckCircle2, Loader2, RefreshCw, XCircle } from 'lucide-react';
import { getTrace, listRecentTraces } from '../api/client';
import type { QueryResult, TraceSummary, TraceView } from '../api/types';
import { PageHeader } from '../components/AppShell';
import ChartPanel from '../components/ChartPanel';
import Markdown from '../components/Markdown';
import ResultsTable from '../components/ResultsTable';
import SqlBlock from '../components/SqlBlock';
import { formatDuration, parseJson, parseToolError, relativeTime } from '../lib/format';

export default function HistoryPage() {
  const [items, setItems] = useState<TraceSummary[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [selected, setSelected] = useState<TraceView | null>(null);
  const [loadingId, setLoadingId] = useState<number | null>(null);

  const load = () => {
    setError(null);
    listRecentTraces(100).then(setItems).catch((e: Error) => setError(e.message));
  };
  useEffect(load, []);

  const open = (id: number) => {
    setLoadingId(id);
    getTrace(id).then(setSelected).catch((e: Error) => setError(e.message)).finally(() => setLoadingId(null));
  };

  return (
    <div className="min-h-full">
      <PageHeader title="Query History" description="Every question the agent has answered, with its SQL, results and execution trace."
        actions={<button type="button" onClick={load} className="flex items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-sm font-medium text-slate-700 shadow-sm hover:bg-slate-50"><RefreshCw className="size-4" /> Refresh</button>} />
      <div className="mx-auto grid max-w-7xl gap-5 px-4 py-6 lg:grid-cols-[minmax(0,5fr)_minmax(0,7fr)] lg:px-8">
        <div className="overflow-hidden rounded-xl border border-slate-200 bg-white shadow-sm">
          {error && <p className="border-b border-rose-200 bg-rose-50 px-4 py-2 text-sm text-rose-700">{error}</p>}
          {!items && !error && <p className="flex items-center gap-2 p-6 text-sm text-slate-500"><Loader2 className="size-4 animate-spin" /> Loading…</p>}
          {items?.length === 0 && <p className="p-6 text-sm text-slate-500">No queries yet. Ask one in the SQL Workspace.</p>}
          <ul className="max-h-[calc(100vh-180px)] divide-y divide-slate-100 overflow-y-auto">
            {items?.map((t) => (
              <li key={t.id}>
                <button type="button" onClick={() => open(t.id)}
                  className={`flex w-full items-start gap-3 px-4 py-3 text-left hover:bg-slate-50 ${selected?.id === t.id ? 'bg-brand-50/60' : ''}`}>
                  {loadingId === t.id ? <Loader2 className="mt-0.5 size-4 shrink-0 animate-spin text-brand-600" />
                    : t.success ? <CheckCircle2 className="mt-0.5 size-4 shrink-0 text-emerald-600" /> : <XCircle className="mt-0.5 size-4 shrink-0 text-rose-600" />}
                  <span className="min-w-0 flex-1">
                    <span className="block truncate text-sm font-medium text-slate-800">{t.question}</span>
                    <span className="mt-0.5 block text-xs text-slate-500">{relativeTime(t.createdAt)} · {formatDuration(t.durationMs)} · {t.stepCount} steps</span>
                  </span>
                  <span className="shrink-0 font-mono text-xs text-slate-400">#{t.id}</span>
                </button>
              </li>
            ))}
          </ul>
        </div>
        <div>{selected ? <TraceDetail trace={selected} /> : (
          <div className="grid h-64 place-items-center rounded-xl border border-dashed border-slate-300 text-sm text-slate-500">Select a query to see its details.</div>
        )}</div>
      </div>
    </div>
  );
}

function TraceDetail({ trace }: { trace: TraceView }) {
  // Results and chart come from the last successful tool outputs in the trace (the real execution result, not a re-run query)
  const lastOk = (name: string) => [...trace.steps].reverse().find((s) => s.toolName === name && !s.error);
  const result = parseJson<QueryResult>(lastOk('execute_sql')?.output);
  const chart = parseJson<Record<string, unknown>>(lastOk('render_chart')?.output);
  const sqlErrors = trace.steps.filter((s) => s.toolName === 'execute_sql' && s.error);
  return (
    <section className="space-y-4 rounded-xl border border-slate-200 bg-white p-5 shadow-sm">
      <div className="flex items-start justify-between gap-3">
        <h2 className="text-[15px] font-medium text-slate-900">{trace.question}</h2>
        <span className={`shrink-0 rounded-full px-2.5 py-1 text-xs font-medium ring-1 ${trace.success ? 'bg-emerald-50 text-emerald-700 ring-emerald-200' : 'bg-rose-50 text-rose-700 ring-rose-200'}`}>
          {trace.success ? 'Completed' : 'Failed'} · {formatDuration(trace.durationMs)}
        </span>
      </div>
      {trace.answer && <Markdown text={trace.answer} />}
      {trace.finalSql && <div><Label>SQL</Label><SqlBlock sql={trace.finalSql} /></div>}
      {sqlErrors.length > 0 && (
        <div><Label>Execution errors ({sqlErrors.length})</Label>
          {sqlErrors.map((s) => { const e = parseToolError(s.output); return (
            <p key={s.stepIndex} className="mb-1.5 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700">
              <span className="mr-1.5 font-mono font-medium">round {s.round}{e.code ? ` · ${e.code}` : ''}</span>{e.message}</p>); })}
        </div>
      )}
      {chart && <div><Label>Chart</Label><ChartPanel option={chart} height={300} /></div>}
      {result && <div><Label>Results</Label><ResultsTable result={result} /></div>}
    </section>
  );
}

const Label = ({ children }: { children: React.ReactNode }) =>
  <p className="mb-1.5 text-xs font-medium tracking-wide text-slate-400 uppercase">{children}</p>;
