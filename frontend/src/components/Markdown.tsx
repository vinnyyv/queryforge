import { Fragment, type ReactNode } from 'react';

/**
 * Minimal Markdown rendering (the model's answers only use: paragraphs, lists, **bold**, `inline code`, > quotes, *italic notes*).
 * Everything becomes React nodes and innerHTML is never used, so model output cannot inject scripts.
 */
export default function Markdown({ text }: { text: string }) {
  const blocks: ReactNode[] = [];
  const lines = text.replace(/\r/g, '').split('\n');
  let list: { ordered: boolean; items: string[] } | null = null;
  const flushList = () => {
    if (!list) return;
    const Tag = list.ordered ? 'ol' : 'ul';
    blocks.push(
      <Tag key={blocks.length} className={`my-2 space-y-1 pl-5 ${list.ordered ? 'list-decimal' : 'list-disc'} marker:text-slate-400`}>
        {list.items.map((it, i) => <li key={i}>{inline(it)}</li>)}
      </Tag>,
    );
    list = null;
  };
  for (const raw of lines) {
    const line = raw.trimEnd();
    const ul = /^\s*[-*•]\s+(.*)$/.exec(line);
    const ol = /^\s*\d+[.)]\s+(.*)$/.exec(line);
    if (ul || ol) {
      const ordered = !!ol;
      if (list && list.ordered !== ordered) flushList();
      list ??= { ordered, items: [] };
      list.items.push((ul ?? ol)![1]);
      continue;
    }
    flushList();
    if (!line.trim()) continue;
    const quote = /^>\s?(.*)$/.exec(line);
    if (quote) {
      blocks.push(<p key={blocks.length} className="my-2 border-l-2 border-slate-200 pl-3 text-slate-500">{inline(quote[1])}</p>);
    } else {
      blocks.push(<p key={blocks.length} className="my-2">{inline(line)}</p>);
    }
  }
  flushList();
  return <div className="text-[14.5px] leading-relaxed text-slate-700">{blocks}</div>;
}

function inline(s: string): ReactNode {
  const parts = s.split(/(\*\*[^*]+\*\*|`[^`]+`|\*[^*]+\*)/g).filter(Boolean);
  return parts.map((p, i) => {
    if (p.startsWith('**') && p.endsWith('**')) return <strong key={i} className="font-semibold text-slate-900">{p.slice(2, -2)}</strong>;
    if (p.startsWith('`') && p.endsWith('`')) return <code key={i} className="rounded bg-slate-100 px-1 py-0.5 font-mono text-[12.5px] text-slate-800">{p.slice(1, -1)}</code>;
    if (p.startsWith('*') && p.endsWith('*') && p.length > 2) return <em key={i} className="text-slate-500">{p.slice(1, -1)}</em>;
    return <Fragment key={i}>{p}</Fragment>;
  });
}
