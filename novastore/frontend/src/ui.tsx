import { useCallback, useEffect, useState, type FormEvent, type ReactNode } from 'react';

export const store = {
  get: (k: string) => { try { return localStorage.getItem(k); } catch { return null; } },
  set: (k: string, v: string | null) => { try { v === null ? localStorage.removeItem(k) : localStorage.setItem(k, v); } catch { /* private mode */ } },
};

export async function request<T = any>(url: string, method = 'GET', body?: unknown, headers: Record<string, string> = {}, token?: string | null): Promise<T> {
  let res: Response;
  try {
    res = await fetch(url, {
      method,
      headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}), ...headers },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch {
    throw new Error('Cannot reach the server. Is the backend running?');
  }
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    if (res.status === 401 && token) window.dispatchEvent(new Event('signed-out'));
    throw new Error(data?.error?.message ?? `Request failed (${res.status})`);
  }
  return data as T;
}

export function useHash() {
  const [hash, setHash] = useState(window.location.hash.slice(1) || '/');
  useEffect(() => {
    const on = () => setHash(window.location.hash.slice(1) || '/');
    window.addEventListener('hashchange', on);
    return () => window.removeEventListener('hashchange', on);
  }, []);
  return hash;
}

export function useLoad<T = any>(fn: () => Promise<T>, deps: unknown[] = []) {
  const [data, setData] = useState<T>();
  const [error, setError] = useState('');
  const reload = useCallback(() => {
    fn().then((d) => { setData(d); setError(''); }).catch((e) => setError(e.message));
  }, deps); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { setData(undefined); reload(); }, [reload]);
  return { data, error, reload };
}

export const money = (minor?: number | null) =>
  minor == null ? '—' : new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' }).format(minor / 100);

/** Parses rupees typed by a user into paise without floating-point maths. */
export function paise(text: string): number {
  const m = /^(\d{1,7})(?:\.(\d{1,2}))?$/.exec(text.trim());
  if (!m) throw new Error('Enter an amount like 250 or 250.50');
  return Number(m[1]) * 100 + Number((m[2] ?? '').padEnd(2, '0'));
}

export const TestBanner = () => (
  <div className="bg-amber-300 text-amber-950 text-center text-xs font-bold py-1 tracking-widest">TEST MODE · FICTIONAL MONEY ONLY</div>
);

export const Card = ({ title, children, actions }: { title?: string; children: ReactNode; actions?: ReactNode }) => (
  <section className="bg-white rounded-2xl border border-slate-200/70 p-4 sm:p-6 mb-4">
    {(title || actions) && (
      <div className="flex flex-wrap items-center justify-between gap-2 mb-3"><h2 className="font-semibold text-slate-900">{title}</h2>{actions}</div>
    )}
    {children}
  </section>
);

export const Button = ({ children, kind = 'primary', ...p }: React.ButtonHTMLAttributes<HTMLButtonElement> & { kind?: 'primary' | 'plain' | 'danger' }) => (
  <button type="button" {...p} className={`rounded-xl px-4 py-2 text-sm font-semibold disabled:opacity-50 cursor-pointer ${
    kind === 'primary' ? 'bg-indigo-600 text-white hover:bg-indigo-700' : kind === 'danger' ? 'bg-rose-600 text-white hover:bg-rose-700' : 'border border-slate-300 bg-white hover:bg-slate-50'} ${p.className ?? ''}`}>
    {children}
  </button>
);

export const Notice = ({ error, text }: { error?: string; text?: string }) =>
  error ? <p role="alert" className="rounded-lg bg-rose-50 text-rose-800 text-sm p-3 my-2 break-words">{error}</p>
    : text ? <p role="status" className="rounded-lg bg-emerald-50 text-emerald-800 text-sm p-3 my-2 break-all">{text}</p> : null;

/** Runs an action once at a time and shows its outcome. */
export function useAction() {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [message, setMessage] = useState('');
  const run = async (fn: () => Promise<string | void>) => {
    setBusy(true); setError(''); setMessage('');
    try { setMessage((await fn()) || ''); } catch (e) { setError((e as Error).message); }
    setBusy(false);
  };
  return { busy, run, notice: <Notice error={error} text={message} /> };
}

export type Field = { name: string; label: string; type?: string; value?: string; options?: string[] };

export function Form({ fields, submit, onSubmit, busy }: { fields: Field[]; submit: string; busy?: boolean; onSubmit: (v: Record<string, string>) => void }) {
  const [values, setValues] = useState<Record<string, string>>(() => Object.fromEntries(fields.map((f) => [f.name, f.value ?? f.options?.[0] ?? ''])));
  const send = (e: FormEvent) => { e.preventDefault(); onSubmit(values); };
  return (
    <form onSubmit={send} className="flex flex-wrap gap-3 items-end">
      {fields.map((f) => (
        <label key={f.name} className="text-xs font-medium text-slate-600 flex-1 min-w-40">
          {f.label}
          {f.options ? (
            <select className="mt-1 w-full rounded-lg border border-slate-300 px-2 py-1.5 text-sm text-slate-900 bg-white" value={values[f.name]} onChange={(e) => setValues({ ...values, [f.name]: e.target.value })}>
              {f.options.map((o) => <option key={o}>{o}</option>)}
            </select>
          ) : (
            <input required className="mt-1 w-full rounded-lg border border-slate-300 px-2 py-1.5 text-sm text-slate-900" type={f.type ?? 'text'} value={values[f.name]} onChange={(e) => setValues({ ...values, [f.name]: e.target.value })} />
          )}
        </label>
      ))}
      <button disabled={busy} className="rounded-lg bg-indigo-600 text-white px-4 py-1.5 text-sm font-medium disabled:opacity-50 cursor-pointer">{submit}</button>
    </form>
  );
}

const badge: Record<string, string> = {
  SUCCEEDED: 'bg-emerald-100 text-emerald-800', PAID: 'bg-emerald-100 text-emerald-800', DELIVERED: 'bg-emerald-100 text-emerald-800', CLOSED: 'bg-emerald-100 text-emerald-800',
  FAILED: 'bg-rose-100 text-rose-800', BLOCKED: 'bg-rose-100 text-rose-800', DEAD: 'bg-rose-100 text-rose-800', OPEN: 'bg-rose-100 text-rose-800',
  PENDING_VERIFICATION: 'bg-amber-100 text-amber-800', PENDING_PAYMENT: 'bg-amber-100 text-amber-800', REVIEW_REQUIRED: 'bg-amber-100 text-amber-800',
};
export const Status = ({ value }: { value: string }) => <span className={`inline-block rounded-full px-2 py-0.5 text-xs font-semibold ${badge[value] ?? 'bg-slate-100 text-slate-700'}`}>{value}</span>;

/** Table over API rows: money, status and time columns are formatted by name. */
export function Table({ rows, error, columns, action }: { rows?: any[]; error?: string; columns?: string[]; action?: (row: any) => ReactNode }) {
  if (error) return <Notice error={error} />;
  if (!rows) return <p className="text-sm text-slate-500">Loading…</p>;
  if (!rows.length) return <p className="text-sm text-slate-500">Nothing here yet.</p>;
  const cols = columns ?? Object.keys(rows[0]);
  const cell = (key: string, v: any) =>
    v == null ? '—' : key.endsWith('_minor') ? money(v) : ['status', 'outcome', 'decision', 'circuit'].includes(key) ? <Status value={String(v)} />
      : key.endsWith('_at') ? new Date(v).toLocaleString() : String(v);
  return (
    <div className="overflow-x-auto">
      <table className="w-full text-sm text-left">
        <thead><tr className="text-xs uppercase text-slate-500 border-b border-slate-200">{cols.map((c) => <th key={c} className="py-2 pr-4 whitespace-nowrap">{c.replace(/_minor$/, '').replace(/_/g, ' ')}</th>)}{action && <th />}</tr></thead>
        <tbody>{rows.map((r, i) => (
          <tr key={i} className="border-b border-slate-100">{cols.map((c) => <td key={c} className="py-2 pr-4 whitespace-nowrap">{cell(c, r[c])}</td>)}{action && <td className="py-1 text-right whitespace-nowrap">{action(r)}</td>}</tr>
        ))}</tbody>
      </table>
    </div>
  );
}

export function Shell({ title, links, current, onSignOut, children }: { title: string; links: [string, string][]; current: string; onSignOut?: () => void; children: ReactNode }) {
  return (
    <div className="min-h-screen bg-slate-50 text-slate-800">
      <TestBanner />
      <header className="bg-slate-900 text-white">
        <div className="max-w-6xl mx-auto px-4 py-3 flex flex-wrap items-center gap-x-4 gap-y-2">
          <strong className="mr-2">{title}</strong>
          <nav className="flex flex-wrap gap-1 flex-1">{links.map(([path, label]) => (
            <a key={path} href={`#${path}`} className={`rounded-md px-2.5 py-1 text-sm ${current === path ? 'bg-white text-slate-900' : 'text-slate-300 hover:text-white'}`}>{label}</a>
          ))}</nav>
          {onSignOut && <button type="button" onClick={onSignOut} className="text-sm text-slate-300 hover:text-white cursor-pointer">Sign out</button>}
        </div>
      </header>
      <main className="max-w-6xl mx-auto px-4 py-6">{children}</main>
    </div>
  );
}
