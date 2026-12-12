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
  <section className="bg-white rounded-2xl border border-slate-200/70 p-4 sm:p-5 mb-4">
    {(title || actions) && (
      <div className="flex flex-wrap items-center justify-between gap-2 mb-3"><h2 className="font-semibold text-slate-900">{title}</h2>{actions}</div>
    )}
    {children}
  </section>
);

export const Button = ({ children, kind = 'primary', ...p }: React.ButtonHTMLAttributes<HTMLButtonElement> & { kind?: 'primary' | 'plain' | 'danger' }) => (
  <button type="button" {...p} className={`rounded-lg px-3 py-1.5 text-sm font-medium disabled:opacity-50 cursor-pointer ${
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

export type Point = { label: string; value: number };

/** Area chart of real data. Each point has a native tooltip; an empty series shows guidance instead. */
export function AreaChart({ data, format = String, empty }: { data: Point[]; format?: (n: number) => string; empty: ReactNode }) {
  const max = Math.max(...data.map((d) => d.value), 0);
  if (!data.length || max === 0) return <div className="h-48 grid place-items-center text-sm text-slate-500 text-center px-4">{empty}</div>;
  const W = 600, H = 190, L = 8, R = 8, T = 14, B = 26;
  const x = (i: number) => L + (i * (W - L - R)) / Math.max(1, data.length - 1);
  const y = (v: number) => T + (1 - v / max) * (H - T - B);
  const line = data.map((d, i) => `${i ? 'L' : 'M'}${x(i).toFixed(1)} ${y(d.value).toFixed(1)}`).join(' ');
  const area = `${line} L${x(data.length - 1)} ${H - B} L${x(0)} ${H - B} Z`;
  return (
    <svg viewBox={`0 0 ${W} ${H}`} className="w-full h-auto" role="img" aria-label={`Chart from ${data[0].label} to ${data[data.length - 1].label}, peak ${format(max)}`}>
      <defs><linearGradient id="area" x1="0" x2="0" y1="0" y2="1"><stop offset="0" stopColor="#5240f0" stopOpacity=".22" /><stop offset="1" stopColor="#5240f0" stopOpacity="0" /></linearGradient></defs>
      {[0, 0.5, 1].map((f) => <line key={f} x1={L} x2={W - R} y1={y(max * f)} y2={y(max * f)} stroke="#e3e8f0" />)}
      <path d={area} fill="url(#area)" />
      <path d={line} fill="none" stroke="#5240f0" strokeWidth="2.5" strokeLinejoin="round" strokeLinecap="round" />
      {data.map((d, i) => <circle key={d.label} cx={x(i)} cy={y(d.value)} r="4" fill="#fff" stroke="#5240f0" strokeWidth="2"><title>{`${d.label}: ${format(d.value)}`}</title></circle>)}
      {[0, Math.floor((data.length - 1) / 2), data.length - 1].map((i) => <text key={i} x={x(i)} y={H - 6} fontSize="11" fill="#64748b" textAnchor={i === 0 ? 'start' : i === data.length - 1 ? 'end' : 'middle'}>{data[i].label}</text>)}
      <text x={W - R} y={T - 3} fontSize="11" fill="#64748b" textAnchor="end">peak {format(max)}</text>
    </svg>
  );
}

const tone: Record<string, string> = { SUCCEEDED: '#12a36e', FAILED: '#e0364f', BLOCKED: '#e0364f', REVIEW_REQUIRED: '#e8a200', PENDING_VERIFICATION: '#e8a200', CREATED: '#94a3b8', PROCESSING: '#5240f0', CANCELLED: '#94a3b8' };

export function StatusBars({ rows }: { rows: { status: string; count: number }[] }) {
  const total = rows.reduce((s, r) => s + r.count, 0);
  return (
    <ul className="space-y-3">
      {rows.map((r) => (
        <li key={r.status}>
          <div className="flex justify-between text-sm mb-1"><span>{r.status.replace(/_/g, ' ').toLowerCase()}</span><span className="font-semibold">{r.count}</span></div>
          <div className="h-2 rounded-full bg-slate-100" role="presentation"><div className="h-2 rounded-full" style={{ width: `${(r.count / total) * 100}%`, background: tone[r.status] ?? '#94a3b8' }} /></div>
        </li>
      ))}
    </ul>
  );
}

export const Stat = ({ label, value, hint }: { label: string; value: ReactNode; hint?: string }) => (
  <div className="bg-white rounded-2xl border border-slate-200/70 p-5">
    <p className="text-sm text-slate-500">{label}</p>
    <p className="text-2xl sm:text-3xl font-bold mt-1 tracking-tight">{value}</p>
    {hint && <p className="text-xs text-slate-500 mt-1">{hint}</p>}
  </div>
);
