import { useEffect, useState } from 'react';
import { createRoot } from 'react-dom/client';
import '@fontsource-variable/instrument-sans';
import './index.css';
import { Button, Card, Form, Notice, Table, TestBanner, money, paise, request, store, useAction, useHash, useLoad } from './ui';

const BANKS: Record<string, string> = {
  'Nova Bank': import.meta.env.VITE_NOVA_URL ?? 'http://localhost:8101',
  'Vertex Bank': import.meta.env.VITE_VERTEX_URL ?? 'http://localhost:8102',
  'Atlas Bank': import.meta.env.VITE_ATLAS_URL ?? 'http://localhost:8103',
};
type Session = { token: string; email: string; role: string };
let session: Session | null = JSON.parse(store.get('bank_session') ?? 'null');
let bank = store.get('bank_choice') ?? 'Nova Bank';
const api = <T = any,>(path: string, method = 'GET', body?: unknown) => request<T>(BANKS[bank] + path, method, body, {}, session?.token);

const BANK_STYLE: Record<string, { name: string; color: string }> = {
  NOVA: { name: 'Nova Bank', color: '#2748f0' },
  VERTEX: { name: 'Vertex Bank', color: '#0b8a5f' },
  ATLAS: { name: 'Atlas Bank', color: '#d9441a' },
};

function AccountCard({ a, onStatement, onFreeze, active }: { a: any; onStatement: () => void; onFreeze: () => void; active: boolean }) {
  const st = BANK_STYLE[a.bank_id] ?? BANK_STYLE.NOVA;
  return (
    <article className={`rounded-2xl bg-white border overflow-hidden ${active ? 'border-slate-900' : 'border-slate-200/70'}`}>
      <div className="px-5 py-3 text-white flex items-center justify-between" style={{ background: st.color }}>
        <span className="font-semibold">{st.name}</span>
        {a.frozen && <span className="text-xs font-bold bg-white/90 text-rose-700 rounded-full px-2 py-0.5">Frozen</span>}
      </div>
      <div className="p-5">
        <p className="text-sm text-slate-500">{a.account_number}{a.account_number.startsWith('RAIL-') ? ' · shared rail' : ''}</p>
        <p className="text-3xl font-bold tracking-tight mt-1">{money(a.balance_minor)}</p>
        <div className="flex gap-2 mt-4">
          <Button kind="plain" onClick={onStatement}>Statement</Button>
          <Button kind={a.frozen ? 'plain' : 'danger'} onClick={onFreeze}>{a.frozen ? 'Unfreeze' : 'Freeze'}</Button>
        </div>
      </div>
    </article>
  );
}

function Accounts() {
  const list = useLoad<any[]>(() => api('/api/accounts'), [bank]);
  const { busy, run, notice } = useAction();
  const [selected, setSelected] = useState('');
  const [tab, setTab] = useState<'fund' | 'transfer'>('fund');
  const statement = useLoad<any[]>(() => (selected ? api(`/api/accounts/${selected}/statement`) : Promise.resolve([])), [selected, bank]);
  const numbers = list.data?.map((a) => a.account_number) ?? [];
  const total = list.data?.reduce((s, a) => s + a.balance_minor, 0);
  const refresh = () => { list.reload(); statement.reload(); };
  const open = (shared: boolean) => run(async () => { const a = await api('/api/accounts', 'POST', { shared_rail: shared }); refresh(); return `Opened ${a.account_number}. Approval code (shown once): ${a.approval_code}`; });
  return (
    <>
      <div className="flex flex-wrap items-end justify-between gap-4 mb-6">
        <div><p className="text-sm text-slate-600">Total across your accounts</p><p className="text-4xl font-bold tracking-tight">{money(total)}</p></div>
        <div className="flex gap-2"><Button disabled={busy} onClick={() => open(false)}>Open account at {BANK_STYLE[bank.split(' ')[0].toUpperCase()]?.name ?? bank}</Button><Button kind="plain" disabled={busy} onClick={() => open(true)}>Open shared-rail account</Button></div>
      </div>
      {notice}
      <Notice error={list.error} />
      <div className="grid lg:grid-cols-[1fr_22rem] gap-6 items-start">
        <div>
          {list.data?.length === 0 && <p className="text-slate-600">No accounts at this bank yet. Open one to get started.</p>}
          <div className="grid sm:grid-cols-2 gap-4">
            {list.data?.map((a) => (
              <AccountCard key={a.account_number} a={a} active={selected === a.account_number} onStatement={() => setSelected(a.account_number)}
                onFreeze={() => run(async () => { await api(`/api/accounts/${a.account_number}/freeze`, 'POST', { frozen: !a.frozen }); refresh(); })} />
            ))}
          </div>
          {selected && (
            <Card title={`Statement for ${selected}`} actions={<Button kind="plain" onClick={statement.reload}>Refresh</Button>}>
              <Table rows={statement.data} error={statement.error} columns={['reference', 'type', 'direction', 'amount_minor', 'created_at']} />
            </Card>
          )}
        </div>
        {numbers.length > 0 && (
          <aside className="bg-white rounded-2xl border border-slate-200/70 p-5 lg:sticky lg:top-6">
            <div role="tablist" className="flex gap-1 bg-slate-100 rounded-xl p-1 mb-4">
              {(['fund', 'transfer'] as const).map((t) => (
                <button key={t} type="button" role="tab" aria-selected={tab === t} onClick={() => setTab(t)}
                  className={`flex-1 rounded-lg py-1.5 text-sm font-semibold cursor-pointer ${tab === t ? 'bg-white shadow-sm' : 'text-slate-600'}`}>{t === 'fund' ? 'Add test funds' : 'Transfer'}</button>
              ))}
            </div>
            {tab === 'fund'
              ? <Form key="f" busy={busy} submit="Add funds" fields={[{ name: 'account', label: 'Account', options: numbers }, { name: 'amount', label: 'Amount (₹)', value: '1000' }]}
                  onSubmit={(v) => run(async () => { const r = await api(`/api/accounts/${v.account}/fund`, 'POST', { amount_minor: paise(v.amount), operation_id: crypto.randomUUID() }); refresh(); return r.outcome === 'SUCCEEDED' ? 'Funds added.' : `Declined: ${r.decline_code}`; })} />
              : <Form key="t" busy={busy} submit="Send money" fields={[{ name: 'from', label: 'From', options: numbers }, { name: 'to', label: 'To account number' }, { name: 'amount', label: 'Amount (₹)' }]}
                  onSubmit={(v) => run(async () => { const r = await api('/api/transfers', 'POST', { from: v.from, to: v.to.trim().toUpperCase(), amount_minor: paise(v.amount), operation_id: crypto.randomUUID() }); refresh(); return r.outcome === 'SUCCEEDED' ? `Sent ${money(r.amount_minor)}.` : `Declined: ${r.decline_code}`; })} />}
            <p className="text-xs text-slate-500 mt-3">Test money only. Funding is limited to ₹1,00,000 per request.</p>
          </aside>
        )}
      </div>
    </>
  );
}

const FAULTS: [string, string][] = [
  ['NONE', 'Normal behaviour.'],
  ['OUTAGE', 'Rejects before any debit. Shared-rail payments can safely fail over to another bank.'],
  ['LATENCY', 'Answers slowly, then completes normally.'],
  ['TIMEOUT_BEFORE_COMMIT', 'Waits, then debits. PayGrid gives up first and voids the reference.'],
  ['TIMEOUT_AFTER_COMMIT', 'Debits, then answers late. PayGrid verifies instead of charging again.'],
  ['ERROR_AFTER_COMMIT', 'Debits, then returns an error. PayGrid verifies the result.'],
  ['MISREPORT_AMOUNT', 'Reports a wrong amount, so reconciliation flags a mismatch.'],
];

function FailureLab() {
  const fault = useLoad(() => api('/api/admin/fault'), [bank]);
  const { busy, run, notice } = useAction();
  const [delay, setDelay] = useState('8000');
  const active = fault.data?.mode;
  return (
    <>
      <Notice error={fault.error} />
      <div className="flex flex-wrap items-end justify-between gap-3 mb-5">
        <p className="text-slate-700">Active fault at {bank}: <strong className={active && active !== 'NONE' ? 'text-rose-700' : ''}>{active ?? '…'}</strong></p>
        <label className="text-sm font-medium">Delay in ms (0 to 30000) <input type="number" min={0} max={30000} value={delay} onChange={(e) => setDelay(e.target.value)} className="ml-2 w-28 rounded-lg border border-slate-300 px-2 py-1" /></label>
      </div>
      {notice}
      <ul className="grid sm:grid-cols-2 gap-3">
        {FAULTS.map(([mode, text]) => (
          <li key={mode}>
            <button type="button" disabled={busy} aria-pressed={active === mode}
              onClick={() => run(async () => { await api('/api/admin/fault', 'PUT', { mode, delay_ms: Number(delay) }); fault.reload(); return `${mode} applied.`; })}
              className={`w-full text-left rounded-2xl border p-4 cursor-pointer disabled:opacity-50 ${active === mode ? 'bg-slate-900 text-white border-slate-900' : 'bg-white border-slate-200/70 hover:border-slate-400'}`}>
              <span className="font-semibold block">{mode}</span>
              <span className={`text-sm ${active === mode ? 'text-slate-300' : 'text-slate-600'}`}>{text}</span>
            </button>
          </li>
        ))}
      </ul>
      <p className="text-xs text-slate-500 mt-4">Set NONE when you finish, so normal payments work again.</p>
    </>
  );
}

function App() {
  const route = useHash();
  const [user, setUser] = useState<Session | null>(session);
  const [choice, setChoice] = useState(bank);
  const [register, setRegister] = useState(false);
  const { busy, run, notice } = useAction();
  const sign = (s: Session | null) => { session = s; store.set('bank_session', s && JSON.stringify(s)); setUser(s); window.location.hash = '/'; };
  useEffect(() => { const out = () => sign(null); window.addEventListener('signed-out', out); return () => window.removeEventListener('signed-out', out); }, []);
  const picker = (
    <div role="group" aria-label="Bank instance" className="inline-flex gap-1 bg-white border border-slate-200 rounded-xl p-1">
      {Object.keys(BANKS).map((b) => {
        const st = BANK_STYLE[b.split(' ')[0].toUpperCase()];
        return (
          <button key={b} type="button" aria-pressed={choice === b} onClick={() => { bank = b; store.set('bank_choice', bank); setChoice(bank); }}
            className={`flex items-center gap-2 rounded-lg px-3 py-1.5 text-sm font-semibold cursor-pointer ${choice === b ? 'bg-slate-900 text-white' : 'text-slate-600 hover:bg-slate-100'}`}>
            <span className="h-2.5 w-2.5 rounded-full" style={{ background: st.color }} aria-hidden="true" />{b}
          </button>
        );
      })}
    </div>
  );
  const frame = (children: React.ReactNode, title: string) => (
    <div className="min-h-screen">
      <TestBanner />
      <header className="bg-[#10201c] text-white">
        <div className="max-w-5xl mx-auto px-4 h-16 flex items-center justify-between">
          <span className="font-bold text-lg tracking-tight">PayGrid Virtual Bank</span>
          {user && <button type="button" onClick={() => sign(null)} className="text-sm text-slate-300 hover:text-white cursor-pointer">Sign out</button>}
        </div>
      </header>
      <main className="max-w-5xl mx-auto px-4 py-8">
        <div className="flex flex-wrap items-center justify-between gap-3 mb-6"><h1 className="text-3xl font-bold tracking-tight">{title}</h1>{picker}</div>
        {children}
      </main>
    </div>
  );
  if (!user) {
    return frame(
      <div className="max-w-md">
        <Card title={register ? 'Open a test login' : 'Sign in to the bank'}>
          <Form key={String(register)} busy={busy} submit={register ? 'Register' : 'Sign in'}
            fields={[{ name: 'email', label: 'Email', type: 'email', value: register ? '' : 'customer@bank.test' }, { name: 'password', label: 'Password', type: 'password', value: register ? '' : 'customer12345' }]}
            onSubmit={(v) => run(async () => sign(await api<Session>(register ? '/api/register' : '/api/login', 'POST', v)))} />
          {notice}
          <button type="button" className="mt-3 text-sm text-indigo-700 underline cursor-pointer" onClick={() => setRegister(!register)}>{register ? 'Back to sign in' : 'Register a new login'}</button>
        </Card>
        <p className="text-sm text-slate-600">Demo customer is filled in. For the failure lab use admin@bank.test / admin12345.</p>
      </div>, 'Welcome');
  }
  return user.role === 'ADMIN' ? frame(<FailureLab key={choice} />, 'Failure lab') : frame(<Accounts key={choice} />, 'Your accounts');
}

createRoot(document.getElementById('root')!).render(<App />);
