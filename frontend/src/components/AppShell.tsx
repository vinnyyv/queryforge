import { useEffect, useState } from 'react';
import { NavLink, Outlet } from 'react-router-dom';
import { History, Sparkles, type LucideIcon } from 'lucide-react';
import { getDemoStatus, type DemoStatus } from '../api/client';

interface NavItem { to: string; label: string; icon: LucideIcon; }

export const NAV: NavItem[] = [
  { to: '/workspace', label: 'SQL Workspace', icon: Sparkles },
  { to: '/history', label: 'Query History', icon: History },
];

export default function AppShell() {
  return (
    <div className="flex h-full">
      <aside className="hidden w-60 shrink-0 flex-col border-r border-slate-200 bg-white md:flex">
        <div className="flex h-14 items-center gap-2.5 border-b border-slate-200 px-5">
          <Logo />
          <span className="text-[15px] font-semibold tracking-tight">QueryForge</span>
        </div>
        <nav className="flex-1 space-y-0.5 p-3">
          {NAV.map((item) => <SideLink key={item.to} {...item} />)}
        </nav>
        <div className="border-t border-slate-200 p-4 text-xs leading-relaxed text-slate-500">
          Natural language → SQL on a read-only MySQL warehouse, powered by Gemini.
        </div>
      </aside>

      <div className="flex min-w-0 flex-1 flex-col">
        {/* Top navigation on mobile */}
        <header className="flex h-14 items-center gap-2 overflow-x-auto border-b border-slate-200 bg-white px-4 md:hidden">
          <Logo />
          {NAV.map((item) => (
            <NavLink key={item.to} to={item.to}
              className={({ isActive }) => `shrink-0 rounded-md px-2.5 py-1.5 text-sm ${isActive ? 'bg-slate-100 font-medium text-slate-900' : 'text-slate-600'}`}>
              {item.label}
            </NavLink>
          ))}
        </header>
        <DemoBanner />
        <main className="min-h-0 flex-1 overflow-y-auto">
          <Outlet />
        </main>
      </div>
    </div>
  );
}

function SideLink({ to, label, icon: Icon }: NavItem) {
  return (
    <NavLink to={to}
      className={({ isActive }) =>
        `group flex items-center gap-2.5 rounded-md px-2.5 py-2 text-sm transition-colors ${
          isActive ? 'bg-slate-100 font-medium text-slate-900' : 'text-slate-600 hover:bg-slate-50 hover:text-slate-900'}`}>
      <Icon className="size-4 text-slate-400 group-[.active]:text-brand-600" strokeWidth={2} />
      {label}
    </NavLink>
  );
}

export function Logo() {
  return (
    <span className="grid size-7 shrink-0 place-items-center rounded-md bg-brand-600 shadow-sm shadow-brand-600/30">
      <svg viewBox="0 0 32 32" className="size-4"><path d="M9 11h14M9 16h10M9 21h6" stroke="#fff" strokeWidth="3" strokeLinecap="round" /></svg>
    </span>
  );
}

export function PageHeader({ title, description, actions }: { title: string; description?: string; actions?: React.ReactNode }) {
  return (
    <div className="flex flex-wrap items-end justify-between gap-4 border-b border-slate-200 bg-white px-6 py-5 lg:px-8">
      <div>
        <h1 className="text-lg font-semibold tracking-tight">{title}</h1>
        {description && <p className="mt-1 text-sm text-slate-500">{description}</p>}
      </div>
      {actions}
    </div>
  );
}

/** Shown only on the public demo deployment (DEMO_MODE=true): sets expectations about limits before anyone hits one */
function DemoBanner() {
  const [status, setStatus] = useState<DemoStatus | null>(null);
  useEffect(() => { getDemoStatus().then(setStatus).catch(() => {}); }, []);
  if (!status?.enabled) return null;
  return (
    <div className="border-b border-amber-200 bg-amber-50 px-4 py-1.5 text-center text-xs text-amber-900">
      Public demo on the read-only Sakila DVD-rental database · {status.perIpPerHour} questions per hour per visitor
      · {status.remainingToday} left today for everyone
    </div>
  );
}
