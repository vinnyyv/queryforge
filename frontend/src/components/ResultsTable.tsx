import { Download } from 'lucide-react';
import type { QueryResult } from '../api/types';
import { formatCell, isNumeric } from '../lib/format';

export default function ResultsTable({ result }: { result: QueryResult }) {
  const columns = result.rows.length ? Object.keys(result.rows[0]) : [];
  const numericCol = columns.map((c) => result.rows.every((r) => r[c] == null || isNumeric(r[c])));

  const exportCsv = () => {
    const esc = (v: string | null) => (v == null ? '' : /[",\n]/.test(v) ? `"${v.replace(/"/g, '""')}"` : v);
    const csv = [columns.join(','), ...result.rows.map((r) => columns.map((c) => esc(r[c])).join(','))].join('\n');
    const url = URL.createObjectURL(new Blob(['﻿' + csv], { type: 'text/csv;charset=utf-8' }));
    const a = Object.assign(document.createElement('a'), { href: url, download: 'query-result.csv' });
    a.click();
    URL.revokeObjectURL(url);
  };

  if (!columns.length) {
    return <p className="py-8 text-center text-sm text-slate-500">The query returned no rows.</p>;
  }
  return (
    <div>
      <div className="mb-2 flex items-center justify-between text-xs text-slate-500">
        <span>
          {result.rowCount} row{result.rowCount === 1 ? '' : 's'} · {columns.length} column{columns.length === 1 ? '' : 's'}
          {result.truncated && <span className="ml-2 rounded bg-amber-50 px-1.5 py-0.5 font-medium text-amber-700 ring-1 ring-amber-200">Truncated to 200 rows</span>}
        </span>
        <button type="button" onClick={exportCsv} className="flex items-center gap-1 rounded-md px-2 py-1 hover:bg-slate-100 hover:text-slate-900">
          <Download className="size-3.5" /> CSV
        </button>
      </div>
      <div className="max-h-[420px] overflow-auto rounded-lg border border-slate-200">
        <table className="w-full border-collapse text-sm">
          <thead className="sticky top-0 bg-slate-50">
            <tr>
              {columns.map((c, i) => (
                <th key={c} className={`border-b border-slate-200 px-3 py-2 text-xs font-medium whitespace-nowrap text-slate-500 ${numericCol[i] ? 'text-right' : 'text-left'}`}>{c}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {result.rows.map((row, ri) => (
              <tr key={ri} className="hover:bg-slate-50/70">
                {columns.map((c, i) => (
                  <td key={c} className={`border-b border-slate-100 px-3 py-2 whitespace-nowrap ${numericCol[i] ? 'text-right font-mono text-[13px] tabular-nums' : ''} ${row[c] == null ? 'text-slate-400 italic' : 'text-slate-700'}`}>
                    {formatCell(row[c])}
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  );
}
