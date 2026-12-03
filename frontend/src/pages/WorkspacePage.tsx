import { ArrowUp, ImagePlus, MessageSquarePlus, Square, X } from 'lucide-react';
import { PageHeader } from '../components/AppShell';
import RunCard from '../components/RunCard';
import { useWorkspace } from '../lib/WorkspaceContext';

const EXAMPLES = [
  'Which film was rented the most times?',
  'Which film category generated the most rental revenue?',
  'Who are the top 3 customers by total payments?',
  'How many rentals were made each month?',
];

export default function WorkspacePage() {
  // State lives in WorkspaceProvider (above the router), so it survives navigating to History and back
  const { runs, question, setQuestion, image, setImage, conversationId, busy, ask, stop, reset } = useWorkspace();

  const pickImage = (file?: File) => {
    if (!file || !file.type.startsWith('image/')) return;
    const reader = new FileReader();
    reader.onload = () => setImage(reader.result as string);
    reader.readAsDataURL(file);
  };

  return (
    <div className="min-h-full">
      <PageHeader
        title="SQL Workspace"
        description="Ask a question in plain language. The agent finds the right tables, writes read-only SQL, runs it and charts the result."
        actions={
          <button type="button" disabled={busy}
            onClick={reset}
            className="flex items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-sm font-medium text-slate-700 shadow-sm hover:bg-slate-50 disabled:opacity-50">
            <MessageSquarePlus className="size-4" /> New conversation
          </button>
        }
      />

      <div className="mx-auto max-w-6xl space-y-5 px-4 py-6 lg:px-8">
        <form
          onSubmit={(e) => { e.preventDefault(); ask(question); }}
          className="rounded-xl border border-slate-200 bg-white p-3 shadow-sm focus-within:border-brand-500 focus-within:ring-4 focus-within:ring-brand-100">
          {image && (
            <div className="mb-2 flex items-center gap-2">
              <img src={image} alt="attachment" className="h-14 rounded-md border border-slate-200" />
              <button type="button" onClick={() => setImage(null)} className="rounded p-1 text-slate-400 hover:bg-slate-100" aria-label="Remove image"><X className="size-4" /></button>
            </div>
          )}
          <textarea
            value={question}
            onChange={(e) => setQuestion(e.target.value)}
            onKeyDown={(e) => { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); ask(question); } }}
            rows={2} maxLength={500}
            placeholder={conversationId ? 'Ask a follow-up… (the agent remembers this conversation)' : 'e.g. Which film was rented the most times?'}
            className="w-full resize-none bg-transparent px-1 text-[15px] outline-none placeholder:text-slate-400"
          />
          <div className="flex items-center justify-between gap-2">
            <label className="flex cursor-pointer items-center gap-1.5 rounded-md px-2 py-1 text-xs text-slate-500 hover:bg-slate-100" title="Attach a dashboard or table screenshot">
              <ImagePlus className="size-4" /> Image
              <input type="file" accept="image/*" hidden onChange={(e) => pickImage(e.target.files?.[0])} />
            </label>
            {busy ? (
              <button type="button" onClick={stop}
                className="flex items-center gap-1.5 rounded-lg bg-slate-900 px-3 py-1.5 text-sm font-medium text-white hover:bg-slate-700">
                <Square className="size-3.5" /> Stop
              </button>
            ) : (
              <button type="submit" disabled={!question.trim()}
                className="flex items-center gap-1.5 rounded-lg bg-brand-600 px-3 py-1.5 text-sm font-medium text-white shadow-sm hover:bg-brand-700 disabled:bg-slate-200 disabled:text-slate-400">
                Run <ArrowUp className="size-4" />
              </button>
            )}
          </div>
        </form>

        {runs.length === 0 && (
          <div className="flex flex-wrap items-center gap-2 text-sm">
            <span className="text-slate-500">Try:</span>
            {EXAMPLES.map((ex) => (
              <button key={ex} type="button" onClick={() => ask(ex)}
                className="rounded-full border border-slate-200 bg-white px-3 py-1 text-slate-700 shadow-sm hover:border-brand-500 hover:text-brand-700">
                {ex}
              </button>
            ))}
          </div>
        )}

        {runs.map((r) => <RunCard key={r.id} run={r} />)}
      </div>
    </div>
  );
}
