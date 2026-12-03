export function formatDuration(ms: number | null | undefined): string {
  if (ms == null) return '—';
  if (ms < 1000) return `${Math.round(ms)} ms`;
  return `${(ms / 1000).toFixed(ms < 10_000 ? 1 : 0)} s`;
}

export function parseJson<T>(text: string | null | undefined): T | null {
  if (!text) return null;
  try { return JSON.parse(text) as T; } catch { return null; }
}

/** Structured execute_sql error {error, code, message}; older plain-text errors are returned unchanged */
export function parseToolError(output: string | null): { code?: string; message: string } {
  const j = parseJson<{ code?: string; message?: string; error?: string }>(output);
  if (j && j.message) return { code: j.code ?? j.error, message: j.message };
  return { message: output ?? 'Unknown error' };
}

export function isNumeric(v: string | null): boolean {
  return v != null && /^-?\d+(\.\d+)?$/.test(v);
}

export function formatCell(v: string | null): string {
  if (v == null) return 'NULL';
  if (isNumeric(v) && v.includes('.') && v.split('.')[1].length > 4) return Number(v).toFixed(2);
  return v;
}

export function relativeTime(iso: string): string {
  const t = new Date(iso).getTime();
  if (Number.isNaN(t)) return iso;
  const s = Math.round((Date.now() - t) / 1000);
  if (s < 60) return 'just now';
  if (s < 3600) return `${Math.floor(s / 60)}m ago`;
  if (s < 86400) return `${Math.floor(s / 3600)}h ago`;
  return new Date(iso).toLocaleDateString();
}
