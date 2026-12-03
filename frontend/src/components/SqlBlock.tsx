import { useState } from 'react';
import { Check, Copy } from 'lucide-react';

const KEYWORDS = new Set(('select from where group by order having limit offset join left right inner outer full cross on as and or not in is null ' +
  'with recursive union all distinct case when then else end between like exists asc desc interval over partition count sum avg min max round').split(' '));

/** Read-only display with light highlighting (built token by token as React nodes, never as HTML) */
export default function SqlBlock({ sql, compact = false }: { sql: string; compact?: boolean }) {
  const [copied, setCopied] = useState(false);
  const tokens = sql.split(/(\s+|'[^']*'|[(),;])/g).filter((t) => t !== '');
  return (
    <div className="group relative">
      <button type="button" aria-label="Copy SQL"
        onClick={() => { navigator.clipboard?.writeText(sql); setCopied(true); setTimeout(() => setCopied(false), 1200); }}
        className="absolute right-2 top-2 flex items-center gap-1 rounded-md border border-slate-200 bg-white/90 px-2 py-1 text-xs text-slate-500 opacity-0 shadow-sm transition group-hover:opacity-100 hover:text-slate-900">
        {copied ? <Check className="size-3.5 text-emerald-600" /> : <Copy className="size-3.5" />}{copied ? 'Copied' : 'Copy'}
      </button>
      <pre className={`overflow-x-auto rounded-lg border border-slate-200 bg-slate-50 font-mono text-[12.5px] leading-relaxed text-slate-800 ${compact ? 'max-h-40 p-3' : 'p-4'}`}>
        <code>
          {tokens.map((t, i) => {
            if (t.startsWith("'")) return <span key={i} className="text-emerald-700">{t}</span>;
            if (/^-?\d+(\.\d+)?$/.test(t)) return <span key={i} className="text-amber-700">{t}</span>;
            if (KEYWORDS.has(t.toLowerCase())) return <span key={i} className="font-medium text-brand-700">{t.toUpperCase()}</span>;
            return <span key={i}>{t}</span>;
          })}
        </code>
      </pre>
    </div>
  );
}
