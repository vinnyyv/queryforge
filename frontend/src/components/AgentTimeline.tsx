import { AlertCircle, Brain, CheckCircle2, Compass, Database, Loader2, PieChart, Search, ShieldAlert, type LucideIcon } from 'lucide-react';
import type { TimelineItem } from '../lib/agentRun';
import { formatDuration, parseJson, parseToolError } from '../lib/format';
import SqlBlock from './SqlBlock';

const TOOL: Record<string, { label: string; running: string; icon: LucideIcon }> = {
  schema_search: { label: 'Searched schema', running: 'Searching schema', icon: Search },
  execute_sql: { label: 'Executed SQL', running: 'Executing SQL', icon: Database },
  render_chart: { label: 'Rendered chart', running: 'Rendering chart', icon: PieChart },
};

export default function AgentTimeline({ items }: { items: TimelineItem[] }) {
  if (!items.length) return null;
  return (
    <ol className="space-y-1">
      {items.map((it) => <Row key={it.id} item={it} />)}
    </ol>
  );
}

function Row({ item }: { item: TimelineItem }) {
  const meta = describe(item);
  const Icon = item.status === 'running' ? Loader2 : item.status === 'error' ? AlertCircle : meta.icon;
  const tone = item.status === 'error' ? 'text-rose-600' : item.status === 'running' ? 'text-brand-600' : 'text-slate-400';
  const sql = item.name === 'execute_sql' ? parseJson<{ sql?: string }>(item.input)?.sql : undefined;
  const err = item.status === 'error' && item.kind === 'tool' ? parseToolError(item.output ?? null) : null;
  return (
    <li className="rounded-lg px-2 py-1.5">
      <div className="flex items-center gap-2.5 text-sm">
        <Icon className={`size-4 shrink-0 ${tone} ${item.status === 'running' ? 'animate-spin' : ''}`} />
        <span className="shrink-0 font-medium whitespace-nowrap text-slate-800">{meta.label}</span>
        {meta.detail && <span className="truncate text-slate-500">{meta.detail}</span>}
        <span className="ml-auto shrink-0 text-xs text-slate-400 tabular-nums">
          {item.endedAt && item.kind === 'tool' ? formatDuration(item.endedAt - item.startedAt) : item.round > 0 ? `round ${item.round}` : ''}
        </span>
      </div>
      {sql && <div className="mt-1.5 ml-6.5"><SqlBlock sql={sql} compact /></div>}
      {err && (
        <div className="mt-1.5 ml-6.5 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700">
          {err.code && <span className="mr-1.5 font-mono font-medium">{err.code}</span>}{err.message}
        </div>
      )}
      {(item.kind === 'guardrail' || item.kind === 'reflection' || item.kind === 'thought') && item.output && (
        <p className="mt-1 ml-6.5 line-clamp-3 text-xs leading-relaxed text-slate-500">{item.output}</p>
      )}
    </li>
  );
}

function describe(it: TimelineItem): { label: string; icon: LucideIcon; detail?: string } {
  switch (it.kind) {
    case 'route': {
      // The route step reads like "Route: COMPLEX (tools=true, critic=true, maxRounds=10)"
      const tier = /Route: (\w+)/.exec(it.output ?? '')?.[1];
      return { label: 'Planned', icon: Compass, detail: tier ? `${tier.toLowerCase()} question` : undefined };
    }
    case 'tool': {
      const t = TOOL[it.name ?? ''] ?? { label: it.name ?? 'Tool', running: it.name ?? 'Tool', icon: CheckCircle2 };
      const q = it.name === 'schema_search' ? parseJson<{ query?: string }>(it.input)?.query : undefined;
      const rows = it.name === 'execute_sql' && it.status === 'ok' ? parseJson<{ rowCount?: number }>(it.output)?.rowCount : undefined;
      const label = it.status === 'running' ? t.running : t.label;
      return { label, icon: t.icon, detail: q ? `“${q}”` : rows != null ? `${rows} rows` : undefined };
    }
    case 'reflection':
      return { label: /approved/.test(it.output ?? '') ? 'Critic approved' : 'Critic requested revision', icon: ShieldAlert };
    case 'guardrail':
      return { label: 'Guardrail', icon: ShieldAlert };
    default:
      return { label: 'Reasoning', icon: Brain };
  }
}
