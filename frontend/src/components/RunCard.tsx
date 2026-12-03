import { useEffect, useState } from 'react';
import { AlertTriangle, BarChart3, CheckCircle2, Clock, Code2, Loader2, Table2, XCircle } from 'lucide-react';
import type { QueryResult } from '../api/types';
import type { Run } from '../lib/agentRun';
import { formatDuration, parseJson } from '../lib/format';
import AgentTimeline from './AgentTimeline';
import ChartPanel from './ChartPanel';
import Markdown from './Markdown';
import ResultsTable from './ResultsTable';
import SqlBlock from './SqlBlock';

type Tab = 'results' | 'chart' | 'sql';

export default function RunCard({ run }: { run: Run }) {
  const result = parseJson<QueryResult>(run.done?.queryResult);
  const chart = parseJson<Record<string, unknown>>(run.done?.chartOption);
  const sql = run.done?.sql ?? null;
  const tabs = ([['results', 'Results', Table2, !!result], ['chart', 'Chart', BarChart3, !!chart], ['sql', 'SQL', Code2, !!sql]] as const)
    .filter(([, , , has]) => has);
  const [tab, setTab] = useState<Tab | null>(null);
  const activeTab = tab ?? (chart ? 'chart' : tabs[0]?.[0] ?? null);

  return (
    <section className="overflow-hidden rounded-xl border border-slate-200 bg-white shadow-sm">
      <header className="flex items-start gap-3 border-b border-slate-100 px-5 py-4">
        <div className="min-w-0 flex-1">
          <p className="text-[15px] font-medium text-slate-900">{run.question}</p>
          {run.image && <img src={run.image} alt="attachment" className="mt-2 max-h-28 rounded-md border border-slate-200" />}
        </div>
        <StatusBadge run={run} />
      </header>

      <div className="grid gap-0 lg:grid-cols-[300px_1fr]">
        <div className="border-b border-slate-100 p-3 lg:border-r lg:border-b-0">
          <p className="px-2 pb-1.5 text-xs font-medium tracking-wide text-slate-400 uppercase">Agent steps</p>
          {run.timeline.length ? <AgentTimeline items={run.timeline} /> : (
            <p className="flex items-center gap-2 px-2 py-1.5 text-sm text-slate-500"><Loader2 className="size-4 animate-spin text-brand-600" /> Starting…</p>
          )}
        </div>

        <div className="min-w-0 p-5">
          {run.error && (
            <div className="mb-4 flex gap-3 rounded-lg border border-rose-200 bg-rose-50 p-3.5 text-sm text-rose-800">
              <AlertTriangle className="mt-0.5 size-4 shrink-0" />
              <div>
                <p className="font-medium">{run.error.message}</p>
                <p className="mt-0.5 text-xs text-rose-700/80">
                  {run.error.code && <span className="font-mono">{run.error.code}</span>}
                  {run.error.retryable && ' · Temporary — try again in a moment'}
                </p>
              </div>
            </div>
          )}

          {(run.done?.answer || run.liveText) && (
            <div className="mb-4">
              <Markdown text={run.done?.answer ?? run.liveText} />
              {run.status === 'running' && <span className="ml-0.5 inline-block h-4 w-1.5 animate-pulse bg-brand-500 align-middle" />}
            </div>
          )}
          {run.status === 'running' && !run.liveText && (
            <p className="text-sm text-slate-500">The agent is retrieving schema and writing SQL…</p>
          )}

          {tabs.length > 0 && (
            <div className="mt-2">
              <div className="mb-3 flex gap-1 border-b border-slate-200">
                {tabs.map(([key, label, Icon]) => (
                  <button key={key} type="button" onClick={() => setTab(key)}
                    className={`-mb-px flex items-center gap-1.5 border-b-2 px-3 py-2 text-sm ${activeTab === key ? 'border-brand-600 font-medium text-slate-900' : 'border-transparent text-slate-500 hover:text-slate-800'}`}>
                    <Icon className="size-4" />{label}
                  </button>
                ))}
              </div>
              {activeTab === 'results' && result && <ResultsTable result={result} />}
              {activeTab === 'chart' && chart && <ChartPanel option={chart} />}
              {activeTab === 'sql' && sql && <SqlBlock sql={sql} />}
            </div>
          )}
        </div>
      </div>
    </section>
  );
}

function StatusBadge({ run }: { run: Run }) {
  const [now, setNow] = useState(Date.now());
  useEffect(() => {
    if (run.status !== 'running') return;
    const t = setInterval(() => setNow(Date.now()), 200);
    return () => clearInterval(t);
  }, [run.status]);
  // After completion, prefer the duration recorded by the server in the trace
  const ms = run.trace?.durationMs ?? ((run.endedAt ?? now) - run.startedAt);
  const cls = run.status === 'running' ? 'bg-brand-50 text-brand-700 ring-brand-200'
    : run.status === 'done' ? 'bg-emerald-50 text-emerald-700 ring-emerald-200' : 'bg-rose-50 text-rose-700 ring-rose-200';
  const Icon = run.status === 'running' ? Loader2 : run.status === 'done' ? CheckCircle2 : XCircle;
  return (
    <div className="flex shrink-0 flex-col items-end gap-1">
      <span className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-xs font-medium ring-1 ${cls}`}>
        <Icon className={`size-3.5 ${run.status === 'running' ? 'animate-spin' : ''}`} />
        {run.status === 'running' ? 'Running' : run.status === 'done' ? 'Completed' : 'Failed'}
      </span>
      <span className="flex items-center gap-1 text-xs text-slate-400 tabular-nums"><Clock className="size-3" />{formatDuration(ms)}</span>
    </div>
  );
}
