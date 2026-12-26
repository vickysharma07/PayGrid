import { useEffect, useState } from 'react';
import { createRoot } from 'react-dom/client';
import '@fontsource-variable/instrument-sans';
import './index.css';
import { AreaChart, Button, Card, Form, Notice, Stat, StatusBars, Status, Table, TestBanner, money, paise, request, store, useAction, useHash, useLoad } from './ui';

const API = import.meta.env.VITE_API_URL ?? `${window.location.protocol}//${window.location.hostname}:8080`;
type Session = { token: string; email: string; role: 'MERCHANT' | 'ADMIN' };
let session: Session | null = JSON.parse(store.get('pg_session') ?? 'null');
const api = <T = any,>(path: string, method = 'GET', body?: unknown, headers?: Record<string, string>) =>
  request<T>(API + path, method, body, headers, session?.token);

const Mark = ({ size = 28 }: { size?: number }) => (
  <svg width={size} height={size} viewBox="0 0 28 28" aria-hidden="true">
    <rect width="28" height="28" rx="8" fill="#5240f0" />
    {[8, 14, 20].flatMap((cx) => [8, 14, 20].map((cy) => <circle key={`${cx}${cy}`} cx={cx} cy={cy} r={cx === 14 && cy === 14 ? 2.6 : 1.6} fill="#fff" />))}
  </svg>
);

const FLOW = [
  ['Your server', 'Creates the payment with a secret key'],
  ['PayGrid', 'Checks risk, picks a healthy bank, records every attempt'],
  ['Nova · Vertex · Atlas', 'Debits the account exactly once'],
];

function Landing() {
  const go = (p: string) => (e: React.MouseEvent) => { e.preventDefault(); window.location.hash = p; };
  return (
    <div className="bg-white text-slate-900">
      <TestBanner />
      <header className="max-w-6xl mx-auto px-4 h-16 flex items-center justify-between">
        <a href="#/" className="flex items-center gap-2 font-bold text-lg"><Mark />PayGrid</a>
        <nav className="flex items-center gap-5 text-sm font-medium">
          <a href="#timeout" onClick={(e) => { e.preventDefault(); document.getElementById('timeout')?.scrollIntoView({ behavior: 'smooth' }); }} className="hidden sm:block text-slate-600 hover:text-slate-900">How it handles failures</a>
          <a href="#/login" onClick={go('/login')} className="rounded-xl bg-slate-900 text-white px-4 py-2 hover:bg-slate-700">Sign in</a>
        </nav>
      </header>

      <section className="max-w-6xl mx-auto px-4 pt-12 pb-16 grid lg:grid-cols-[1.05fr_1fr] gap-12 items-center">
        <div>
          <h1 className="text-5xl sm:text-6xl font-bold leading-[1.02] tracking-[-0.03em]">Take a payment once. Reconcile it every time.</h1>
          <p className="mt-6 text-lg text-slate-600 max-w-lg">Payments infrastructure that never charges a customer twice. Route across banks, recover from timeouts and keep a balanced ledger of every rupee.</p>
          <div className="mt-8 flex flex-wrap gap-3">
            <a href="#/login" onClick={go('/login')} className="rounded-xl bg-indigo-600 text-white font-semibold px-6 py-3 hover:bg-indigo-700">Open the dashboard</a>
            <a href="#/docs" onClick={go('/docs')} className="rounded-xl border border-slate-300 font-semibold px-6 py-3 hover:bg-slate-50">Read the API guide</a>
          </div>
        </div>
        <div className="rounded-3xl bg-[#0c1626] text-slate-200 p-5 sm:p-6 text-[13px] leading-relaxed shadow-2xl shadow-indigo-900/20">
          <p className="text-slate-400 mb-3">POST /v1/payments</p>
          <pre className="overflow-x-auto font-mono text-[#b7c3ff]">{`Idempotency-Key: order_101:1

{
  "amount_minor": 249900,
  "currency": "INR",
  "order_id": "order_101",
  "payment_method": "mock_bank"
}`}</pre>
          <div className="border-t border-white/10 my-4" />
          <p className="text-slate-400 mb-3">Same key, same payment, every time</p>
          <pre className="overflow-x-auto font-mono text-[#8ff0c4]">{`{
  "payment_id": "pay_8f3c…",
  "status": "CREATED",
  "amount_minor": 249900
}`}</pre>
        </div>
      </section>

      <section className="bg-slate-50 border-y border-slate-200">
        <div className="max-w-6xl mx-auto px-4 py-12">
          <h2 className="text-2xl font-bold tracking-tight mb-8">One path from checkout to ledger</h2>
          <ol className="grid md:grid-cols-3 gap-4 items-stretch">
            {FLOW.map(([title, text], n) => (
              <li key={title} className="relative bg-white rounded-2xl border border-slate-200 p-5">
                <p className="font-bold">{title}</p>
                <p className="text-sm text-slate-600 mt-1">{text}</p>
                {n < 2 && <span aria-hidden="true" className="hidden md:block absolute -right-3 top-1/2 -translate-y-1/2 text-slate-400 z-10 bg-slate-50 rounded-full px-1">▸</span>}
              </li>
            ))}
          </ol>
        </div>
      </section>

      <section id="timeout" className="max-w-6xl mx-auto px-4 py-16 grid lg:grid-cols-[1fr_1.2fr] gap-12">
        <div>
          <h2 className="text-3xl font-bold tracking-tight">What happens when the bank times out?</h2>
          <p className="text-slate-600 mt-4 max-w-md">The scariest moment in payments: the money may have left, but you never heard back. PayGrid does not guess and does not retry elsewhere.</p>
        </div>
        <ol className="space-y-5">
          {[
            ['The bank debits ₹2,499, but its reply never arrives.', 'The attempt was saved before the call, so PayGrid knows exactly which reference to ask about.'],
            ['The payment moves to pending verification.', 'No second bank is tried, so the customer cannot be charged twice.'],
            ['PayGrid asks the bank for that reference.', 'If the bank has no record, the reference is voided so a late request cannot debit.'],
            ['The bank confirms, and the payment succeeds.', 'State, ledger entries and the webhook are saved in one transaction. One debit, one journal.'],
          ].map(([t, d], n) => (
            <li key={t} className="flex gap-4">
              <span className="h-8 w-8 rounded-full bg-indigo-50 text-indigo-700 font-bold grid place-items-center shrink-0">{n + 1}</span>
              <div><p className="font-semibold">{t}</p><p className="text-sm text-slate-600">{d}</p></div>
            </li>
          ))}
        </ol>
      </section>

      <section className="border-t border-slate-200">
        <div className="max-w-6xl mx-auto px-4 py-14 grid sm:grid-cols-2 gap-x-12">
          {[
            ['Safe retries', 'Sending the same request twice returns the same payment, never a second charge.'],
            ['Failover only when it is safe', 'Banks switch only after one proves it never touched the money.'],
            ['Balanced books', 'Every transaction is recorded in a ledger that always adds up and cannot be edited.'],
            ['Reliable notifications', 'Signed event notifications with automatic retries and a full delivery log.'],
            ['Reconciliation', 'Compare PayGrid with the bank and flag every mismatch for review.'],
            ['Refunds and settlements', 'Refunds cannot exceed the payment or spend settled money.'],
          ].map(([t, d]) => (
            <div key={t} className="py-4 border-b border-slate-200"><p className="font-semibold">{t}</p><p className="text-sm text-slate-600">{d}</p></div>
          ))}
        </div>
      </section>

      <section className="bg-[#0c1626] text-white">
        <div className="max-w-6xl mx-auto px-4 py-14 flex flex-wrap items-center justify-between gap-6">
          <div><h2 className="text-3xl font-bold tracking-tight">See it in action</h2><p className="text-slate-300 mt-2">A demo merchant account is ready to explore. This is a demonstration project, not a live bank.</p></div>
          <a href="#/login" onClick={go('/login')} className="rounded-xl bg-white text-slate-900 font-semibold px-6 py-3 hover:bg-slate-200">Sign in to the demo</a>
        </div>
      </section>
    </div>
  );
}

function Login({ done }: { done: (s: Session) => void }) {
  const [register, setRegister] = useState(false);
  const { busy, run, notice } = useAction();
  return (
    <div className="min-h-screen bg-slate-50">
      <TestBanner />
      <div className="max-w-md mx-auto px-4 py-14">
        <a href="#/" className="flex items-center gap-2 font-bold text-lg mb-8"><Mark />PayGrid</a>
        <Card title={register ? 'Create a merchant account' : 'Sign in'}>
          <Form key={String(register)} busy={busy} submit={register ? 'Create account' : 'Sign in'}
            fields={[...(register ? [{ name: 'business_name', label: 'Business name' }] : []),
              { name: 'email', label: 'Email', type: 'email', value: register ? '' : 'merchant@novastore.test' },
              { name: 'password', label: 'Password', type: 'password', value: register ? '' : 'merchant12345' }]}
            onSubmit={(v) => run(async () => done(await api<Session>(register ? '/v1/auth/register' : '/v1/auth/login', 'POST', v)))} />
          {notice}
          <button type="button" className="mt-4 text-sm text-indigo-700 underline cursor-pointer" onClick={() => setRegister(!register)}>
            {register ? 'I already have an account' : 'Create a new merchant'}
          </button>
        </Card>
        <p className="text-sm text-slate-500">Demo merchant is filled in. For the admin console use admin@paygrid.test / admin12345.</p>
      </div>
    </div>
  );
}

function Overview() {
  const balance = useLoad(() => api('/v1/balance'));
  const stats = useLoad<any[]>(() => api('/v1/analytics'));
  const daily = useLoad<any[]>(() => api('/v1/analytics/daily'));
  const recent = useLoad(() => api('/v1/transactions?page=0&size=6'));
  const count = (s: string) => stats.data?.find((x) => x.status === s)?.count ?? 0;
  const finished = count('SUCCEEDED') + count('FAILED') + count('BLOCKED');
  const volume = daily.data?.reduce((s, d) => s + d.amount_minor, 0);
  return (
    <>
      <div className="grid grid-cols-2 lg:grid-cols-4 gap-4 mb-4">
        <Stat label="Volume, last 14 days" value={money(volume)} />
        <Stat label="Success rate" value={finished ? `${Math.round((count('SUCCEEDED') / finished) * 100)}%` : '—'} hint={finished ? `${finished} finished payments` : 'No finished payments yet'} />
        <Stat label="Payable balance" value={money(balance.data?.payable_minor)} />
        <Stat label="Available to settle" value={money(balance.data?.available_minor)} />
      </div>
      <div className="grid lg:grid-cols-[1.6fr_1fr] gap-4">
        <Card title="Successful volume, last 14 days">
          <AreaChart data={(daily.data ?? []).map((d) => ({ label: d.day.slice(5), value: d.amount_minor }))} format={(n) => money(n)}
            empty={<span>No successful payments yet.<br />Buy something in NovaStore (localhost:5175) and it will appear here.</span>} />
          <Notice error={daily.error} />
        </Card>
        <Card title="Payments by status">
          {stats.data?.length ? <StatusBars rows={stats.data} /> : <p className="text-sm text-slate-500">{stats.error || 'Nothing here yet.'}</p>}
        </Card>
      </div>
      <Card title="Recent payments" actions={<a href="#/transactions" className="text-sm text-indigo-700 underline">View all</a>}>
        <Table rows={recent.data?.items} error={recent.error} columns={['order_id', 'amount_minor', 'status', 'provider', 'created_at']} />
      </Card>
    </>
  );
}

function Transactions() {
  const [page, setPage] = useState(0);
  const list = useLoad(() => api(`/v1/transactions?page=${page}&size=20`), [page]);
  return (
    <Card title="Transactions" actions={<Button kind="plain" onClick={list.reload}>Refresh</Button>}>
      <Table rows={list.data?.items} error={list.error} columns={['payment_id', 'order_id', 'amount_minor', 'status', 'provider', 'refund_status', 'created_at']}
        action={(r) => <a className="text-indigo-700 underline" href={`#/transactions/${r.payment_id}`}>Details</a>} />
      <div className="mt-3 flex gap-2">
        <Button kind="plain" disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</Button>
        <Button kind="plain" disabled={(list.data?.items.length ?? 0) < 20} onClick={() => setPage(page + 1)}>Next</Button>
      </div>
    </Card>
  );
}

function Detail({ id }: { id: string }) {
  const p = useLoad(() => api(`/v1/transactions/${id}`), [id]);
  const { busy, run, notice } = useAction();
  if (!p.data) return <Card><Notice error={p.error} />{!p.error && 'Loading…'}</Card>;
  const d = p.data;
  return (
    <>
      <Card title={d.payment_id} actions={<Status value={d.status} />}>
        <p className="text-sm">{money(d.amount_minor)} · order {d.order_id} · {d.provider ?? 'not routed'} · refunded {money(d.refunded_minor)}{d.failure_code ? ` · ${d.failure_code}` : ''}</p>
      </Card>
      <Card title="Timeline"><Table rows={d.timeline} /></Card>
      <Card title="Provider attempts"><Table rows={d.attempts} /></Card>
      <Card title="Ledger entries"><Table rows={d.ledger} /></Card>
      {d.status === 'SUCCEEDED' && d.refund_status !== 'FULL' && (
        <Card title="Refund">
          <Form submit="Refund" busy={busy} fields={[{ name: 'amount', label: 'Amount (₹)' }]}
            onSubmit={(v) => run(async () => {
              const r = await api('/v1/refunds', 'POST', { payment_id: id, amount_minor: paise(v.amount) }, { 'Idempotency-Key': crypto.randomUUID() });
              p.reload();
              return `Refund ${r.refund_id}: ${r.status}`;
            })} />
          {notice}
        </Card>
      )}
    </>
  );
}

function Simple({ title, path }: { title: string; path: string }) {
  const l = useLoad(() => api(path), [path]);
  return <Card title={title} actions={<Button kind="plain" onClick={l.reload}>Refresh</Button>}><Table rows={l.data} error={l.error} /></Card>;
}

function Settlements() {
  const l = useLoad(() => api('/v1/settlements'));
  const { busy, run, notice } = useAction();
  return (
    <Card title="Simulated settlements" actions={<Button disabled={busy} onClick={() => run(async () => { const s = await api('/v1/settlements', 'POST', {}); l.reload(); return `Settled ${money(s.amount_minor)}`; })}>Settle available balance</Button>}>
      {notice}<Table rows={l.data} error={l.error} />
    </Card>
  );
}

function Providers() {
  const health = useLoad(() => api('/v1/providers'));
  const routing = useLoad(() => api('/v1/routing'));
  const { busy, run, notice } = useAction();
  return (
    <>
      <Card title="Provider health (observed since server start)" actions={<Button kind="plain" onClick={health.reload}>Refresh</Button>}><Table rows={health.data} error={health.error} /></Card>
      <Card title="Routing rules">
        {routing.data && <Form submit="Save" busy={busy}
          fields={[{ name: 'providers', label: 'Enabled providers (comma separated)', value: routing.data.providers },
            { name: 'w_success', label: 'Success weight', type: 'number', value: String(routing.data.w_success) },
            { name: 'w_fee', label: 'Fee weight', type: 'number', value: String(routing.data.w_fee) },
            { name: 'w_latency', label: 'Latency weight', type: 'number', value: String(routing.data.w_latency) }]}
          onSubmit={(v) => run(async () => { await api('/v1/routing', 'PUT', { providers: v.providers, w_success: Number(v.w_success), w_fee: Number(v.w_fee), w_latency: Number(v.w_latency) }); return 'Saved'; })} />}
        <Notice error={routing.error} />{notice}
        <p className="text-xs text-slate-500 mt-2">Only RAIL- accounts can be routed or failed over across banks.</p>
      </Card>
    </>
  );
}

function Keys() {
  const l = useLoad(() => api('/v1/api-keys'));
  const { busy, run, notice } = useAction();
  const create = (type: string) => run(async () => { const k = await api('/v1/api-keys', 'POST', { type }); l.reload(); return `Copy now, shown once: ${k.key}`; });
  return (
    <Card title="API keys" actions={<span className="flex gap-2"><Button disabled={busy} onClick={() => create('SECRET')}>New secret key</Button><Button kind="plain" disabled={busy} onClick={() => create('PUBLISHABLE')}>New publishable key</Button></span>}>
      {notice}
      <Table rows={l.data} error={l.error} columns={['type', 'prefix', 'scopes', 'created_at', 'revoked_at']}
        action={(r) => !r.revoked_at && <Button kind="danger" onClick={() => window.confirm('Revoke this key?') && run(async () => { await api(`/v1/api-keys/${r.id}`, 'DELETE'); l.reload(); return 'Revoked'; })}>Revoke</Button>} />
    </Card>
  );
}

function Hooks() {
  const endpoints = useLoad(() => api('/v1/webhooks'));
  const deliveries = useLoad(() => api('/v1/webhook-deliveries'));
  const { busy, run, notice } = useAction();
  return (
    <>
      <Card title="Webhook endpoints">
        <Form submit="Add endpoint" busy={busy} fields={[{ name: 'url', label: 'HTTPS URL' }]}
          onSubmit={(v) => run(async () => { const w = await api('/v1/webhooks', 'POST', v); endpoints.reload(); return `Signing secret, shown once: ${w.secret}`; })} />
        {notice}<Table rows={endpoints.data} error={endpoints.error} />
      </Card>
      <Card title="Delivery log" actions={<Button kind="plain" onClick={deliveries.reload}>Refresh</Button>}>
        <Table rows={deliveries.data} error={deliveries.error} action={(r) => <Button kind="plain" onClick={() => run(async () => { await api(`/v1/webhook-deliveries/${r.id}/replay`, 'POST', {}); deliveries.reload(); return 'Replay queued'; })}>Replay</Button>} />
      </Card>
    </>
  );
}

const AUTH_LABEL = (sec: any[]) => (!sec.length ? 'none' : sec.some((x) => 'ApiKey' in x) ? 'API key or dashboard' : sec.some((x) => 'AdminSession' in x) ? 'admin' : sec.some((x) => 'CheckoutToken' in x) ? 'checkout token' : 'dashboard');

function Docs() {
  const spec = useLoad<any>(() => request(`${API}/openapi.json`));
  const groups: Record<string, any[]> = {};
  Object.entries<any>(spec.data?.paths ?? {}).forEach(([path, ops]) => Object.entries<any>(ops).forEach(([method, op]) => {
    (groups[op.tags?.[0] ?? 'Other'] ??= []).push({ method: method.toUpperCase(), path, summary: op.summary, auth: AUTH_LABEL(op.security ?? []) });
  }));
  return (
    <>
      <Card title="Quick start">
        <p className="text-sm mb-2">1. Your server creates a payment. The secret key never leaves the server:</p>
        <pre className="bg-slate-900 text-slate-100 text-xs p-3 rounded-lg overflow-x-auto">{`POST ${API}/v1/payments
Authorization: Bearer pg_test_sk_...
Idempotency-Key: order_101:1

{"amount_minor":249900,"currency":"INR","order_id":"order_101","payment_method":"mock_bank"}`}</pre>
        <p className="text-sm my-2">2. The browser opens checkout with the returned session_id:</p>
        <pre className="bg-slate-900 text-slate-100 text-xs p-3 rounded-lg overflow-x-auto">{`<script src="${window.location.origin}/paygrid.js"></script>
new PayGrid({ key: 'pg_test_pk_...', paymentSessionId: session_id }).open()`}</pre>
        <p className="text-sm mt-2">3. Verify the <code>PayGrid-Signature</code> header (HMAC-SHA256 of <code>t.rawBody</code>), then call <code>GET /v1/payments/{'{id}'}</code> and compare status, amount, currency and order before fulfilling.</p>
      </Card>
      <Card title="API reference" actions={<a className="text-sm text-indigo-700 underline" href={`${API}/openapi.json`} target="_blank" rel="noreferrer">OpenAPI JSON</a>}>
        <p className="text-sm text-slate-600">Generated from the same OpenAPI file the server publishes, and checked against the real routes by a test. Amounts are integers in paise.</p>
        <Notice error={spec.error} />
      </Card>
      {Object.entries(groups).map(([tag, rows]) => <Card key={tag} title={tag}><Table rows={rows} columns={['method', 'path', 'summary', 'auth']} /></Card>)}
    </>
  );
}

function Customers() {
  const l = useLoad<any[]>(() => api('/v1/customers'));
  return (
    <Card title="Payers" actions={<Button kind="plain" onClick={l.reload}>Refresh</Button>}>
      <p className="text-sm text-slate-600 mb-3">Grouped by virtual bank account. Only the last 4 characters are kept, and no personal data is stored.</p>
      <Table rows={l.data} error={l.error} />
    </Card>
  );
}

function Reports() {
  const prov = useLoad<any[]>(() => api('/v1/reports/providers'));
  const fails = useLoad<any[]>(() => api('/v1/reports/failures'));
  const { busy, run, notice } = useAction();
  const download = () => run(async () => {
    const res = await fetch(`${API}/v1/transactions.csv`, { headers: { Authorization: `Bearer ${session?.token}` } });
    if (!res.ok) throw new Error('Export failed. Sign in again and retry.');
    const url = URL.createObjectURL(await res.blob());
    const link = document.createElement('a');
    link.href = url; link.download = 'transactions.csv'; link.click();
    URL.revokeObjectURL(url);
    return 'Downloaded transactions.csv';
  });
  const rows = prov.data?.map((p) => ({ ...p, success_rate: p.attempts ? `${Math.round((p.succeeded / p.attempts) * 100)}%` : '—' }));
  return (
    <>
      <Card title="Bank performance" actions={<Button kind="plain" onClick={prov.reload}>Refresh</Button>}>
        <Table rows={rows} error={prov.error} columns={['provider', 'attempts', 'succeeded', 'declined', 'errors', 'success_rate', 'avg_latency_ms']} />
        <p className="text-xs text-slate-500 mt-2">Declined means the bank said no (for example insufficient funds). Errors are timeouts or outages.</p>
      </Card>
      <Card title="Why payments did not complete">
        {fails.data?.length ? <StatusBars rows={fails.data.map((f) => ({ status: f.reason, count: f.count }))} /> : <p className="text-sm text-slate-500">{fails.error || 'No failed or blocked payments.'}</p>}
      </Card>
      <Card title="Export" actions={<Button disabled={busy} onClick={download}>Download CSV</Button>}>
        <p className="text-sm text-slate-600">Your latest 5,000 payments. Cells that start with a formula character are prefixed with an apostrophe so spreadsheets do not run them.</p>
        {notice}
      </Card>
    </>
  );
}

function Settings({ admin }: { admin: boolean }) {
  const s = useLoad(() => api('/v1/settings'));
  const rename = useAction();
  const pw = useAction();
  return (
    <>
      {!admin && (
        <Card title="Business">
          {s.data && (
            <>
              <dl className="grid sm:grid-cols-2 gap-x-8 gap-y-2 text-sm mb-4">
                <div><dt className="text-slate-500">Merchant ID</dt><dd className="font-mono break-all">{s.data.id}</dd></div>
                <div><dt className="text-slate-500">Platform fee (simulated)</dt><dd>{(s.data.fee_bps / 100).toFixed(2)}%</dd></div>
                <div><dt className="text-slate-500">Enabled banks</dt><dd>{s.data.providers.split(',').join(', ')}</dd></div>
                <div><dt className="text-slate-500">Active API keys · webhook endpoints</dt><dd>{s.data.active_api_keys} · {s.data.webhook_endpoints}</dd></div>
              </dl>
              <Form key={s.data.name} submit="Save name" busy={rename.busy} fields={[{ name: 'business_name', label: 'Business name', value: s.data.name }]}
                onSubmit={(v) => rename.run(async () => { await api('/v1/settings', 'PUT', v); s.reload(); return 'Saved.'; })} />
              {rename.notice}
            </>
          )}
          <Notice error={s.error} />
        </Card>
      )}
      <Card title="Change password">
        <Form submit="Change password" busy={pw.busy} fields={[{ name: 'current_password', label: 'Current password', type: 'password' }, { name: 'new_password', label: 'New password (8+ characters)', type: 'password' }, { name: 'repeat', label: 'Repeat new password', type: 'password' }]}
          onSubmit={(v) => pw.run(async () => {
            if (v.new_password !== v.repeat) throw new Error('The new passwords do not match.');
            await api('/v1/auth/password', 'POST', { current_password: v.current_password, new_password: v.new_password });
            return 'Password changed. Your other sessions were signed out.';
          })} />
        {pw.notice}
      </Card>
      <p className="text-sm text-slate-500">Demo environment: no real money is used.</p>
    </>
  );
}

function Admin() {
  const reviews = useLoad(() => api('/admin/reviews'));
  const rec = useLoad(() => api('/admin/reconciliation'));
  const health = useLoad(() => api('/admin/health'));
  const merchants = useLoad(() => api('/admin/merchants'));
  const audit = useLoad(() => api('/admin/audit'));
  const { busy, run, notice } = useAction();
  const decide = (id: string, approve: boolean) => run(async () => { await api(`/admin/reviews/${id}`, 'POST', { approve }); reviews.reload(); return approve ? 'Approved. The customer can retry checkout.' : 'Rejected'; });
  return (
    <>
      {notice}
      <Card title="System health" actions={<Button kind="plain" onClick={health.reload}>Refresh</Button>}>
        {health.data && <p className="text-sm mb-2">Pending verification: {health.data.pending_verification} · Unpublished events: {health.data.outbox_unpublished} · Dead webhooks: {health.data.dead_webhooks}</p>}
        <Table rows={health.data?.providers} error={health.error} />
      </Card>
      <Card title="Risk review queue"><Table rows={reviews.data} error={reviews.error} action={(r) => <span className="flex gap-1"><Button onClick={() => decide(r.payment_id, true)}>Approve</Button><Button kind="danger" onClick={() => decide(r.payment_id, false)}>Reject</Button></span>} /></Card>
      <Card title="Reconciliation" actions={<Button disabled={busy} onClick={() => run(async () => { const r = await api('/admin/reconciliation', 'POST', {}); rec.reload(); return `Checked ${r.checked}, mismatches ${r.mismatches}`; })}>Run now</Button>}>
        <Table rows={rec.data?.items} error={rec.error} columns={['reference', 'issue', 'expected', 'actual', 'resolution_note']}
          action={(r) => !r.resolved_at && <Button kind="plain" onClick={() => { const note = window.prompt('Resolution note'); if (note) run(async () => { await api(`/admin/reconciliation/items/${r.id}/resolve`, 'POST', { note }); rec.reload(); }); }}>Resolve</Button>} />
      </Card>
      <Card title="Merchants"><Table rows={merchants.data} error={merchants.error} /></Card>
      <Card title="Audit log"><Table rows={audit.data} error={audit.error} /></Card>
    </>
  );
}

/** Hosted checkout, shown inside the SDK iframe. Account details never reach the merchant's page. */
function Checkout({ route }: { route: string }) {
  const [path, query] = route.split('?');
  const sessionId = decodeURIComponent(path.split('/')[2] ?? '');
  const parent = new URLSearchParams(query).get('origin');
  const view = useLoad(() => api(`/v1/checkout/sessions/${encodeURIComponent(sessionId)}`), [sessionId]);
  const { busy, run, notice } = useAction();
  const d = view.data;
  const tell = (data: object) => parent && window.parent !== window && window.parent.postMessage(data, parent);
  useEffect(() => {
    if (d && d.status !== 'CREATED') tell({ type: 'paygrid:result', paymentId: d.payment_id, status: d.status });
    if (d?.status === 'PENDING_VERIFICATION') { const t = setTimeout(view.reload, 2000); return () => clearTimeout(t); }
  }, [d]); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => {
    if (d?.status !== 'SUCCEEDED') return;
    const t = setTimeout(() => tell({ type: 'paygrid:done' }), 1800);
    return () => clearTimeout(t);
  }, [d?.status]); // eslint-disable-line react-hooks/exhaustive-deps
  const device = () => { let v = store.get('pg_device'); if (!v) { v = crypto.randomUUID?.() ?? `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 12)}`; store.set('pg_device', v); } return v; };
  return (
    <div className="min-h-screen bg-white">
      <div className="p-5 max-w-md mx-auto">
        <Notice error={view.error} />
        {d && <>
          <p className="text-sm text-slate-500">{d.merchant_name}</p>
          <p className="text-3xl font-bold mb-4">{money(d.amount_minor)}</p>
          {d.status === 'CREATED' ? <>
            <Form submit={busy ? 'Processing…' : 'Pay now'} busy={busy}
              fields={[{ name: 'account_number', label: 'Virtual bank account', value: 'NOVA-1001' }, { name: 'approval_code', label: 'Approval code', type: 'password' }]}
              onSubmit={(v) => run(async () => {
                await api(`/v1/payments/${d.payment_id}/confirm`, 'POST', { ...v, device_id: device(), country: 'IN' }, { 'X-Checkout-Token': sessionId });
                view.reload();
              })} />
          </> : <div className="text-center pt-4" role="status">
            <div className={`mx-auto mb-3 h-14 w-14 rounded-full flex items-center justify-center text-2xl ${d.status === 'SUCCEEDED' ? 'bg-emerald-100 text-emerald-700' : d.status === 'PENDING_VERIFICATION' ? 'bg-amber-100 text-amber-700' : 'bg-red-100 text-red-700'}`}>{d.status === 'SUCCEEDED' ? '✓' : d.status === 'PENDING_VERIFICATION' ? '…' : '✕'}</div>
            <p className="text-lg font-semibold">{d.status === 'SUCCEEDED' ? 'Payment successful' : d.status === 'PENDING_VERIFICATION' ? 'Confirming your payment' : 'Payment failed'}</p>
            <p className="text-sm text-slate-500 mt-1">{d.status === 'SUCCEEDED' ? 'Taking you back to your order…' : d.status === 'PENDING_VERIFICATION' ? 'Please do not pay again.' : 'Close this window and try again.'}</p>
          </div>}
          {notice}
        </>}
      </div>
    </div>
  );
}

const ICON: Record<string, string> = {
  '/': 'M4 12l8-7 8 7M6 10v9h12v-9',
  '/transactions': 'M4 7h16M4 12h16M4 17h10',
  '/refunds': 'M9 14l-4-4 4-4M5 10h9a5 5 0 0 1 0 10h-3',
  '/settlements': 'M4 10l8-5 8 5M6 10v8M10 10v8M14 10v8M18 10v8M4 20h16',
  '/providers': 'M6 6h12v4H6zM6 14h12v4H6zM9 8h.01M9 16h.01',
  '/risk': 'M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6z',
  '/customers': 'M16 11a4 4 0 1 0-8 0M4 20a8 8 0 0 1 16 0',
  '/reports': 'M5 20V10M12 20V4M19 20v-7',
  '/settings': 'M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM19 12l2-1-2-4-2 1-2-1V5h-4v2l-2 1-2-1-2 4 2 1v2l-2 1 2 4 2-1 2 1v2h4v-2l2-1 2 1 2-4-2-1z',
  '/keys': 'M14 10a4 4 0 1 0-3 4l7 7h3v-3l-2-2v-2h-2l-1-1',
  '/webhooks': 'M8 12a4 4 0 0 1 8 0M12 16v5M5 20l3-4M19 20l-3-4',
  '/docs': 'M7 3h8l4 4v14H7zM14 3v5h5M10 13h6M10 17h6',
  '/admin': 'M4 5h7v7H4zM13 5h7v4h-7zM13 11h7v8h-7zM4 14h7v5H4z',
};

function Layout({ title, links, route, onSignOut, email, children }: { title: string; links: [string, string][]; route: string; onSignOut: () => void; email: string; children: React.ReactNode }) {
  const active = (p: string) => (p === '/' ? route === '/' : route.startsWith(p));
  return (
    <div className="min-h-screen md:flex">
      <aside className="md:w-60 md:min-h-screen bg-[#0c1626] text-slate-300 md:sticky md:top-0 md:h-screen flex md:flex-col">
        <a href="#/" className="flex items-center gap-2 text-white font-bold text-lg px-5 h-16 shrink-0"><Mark />PayGrid</a>
        <nav className="flex md:flex-col gap-1 px-2 md:px-3 overflow-x-auto md:flex-1" aria-label="Main">
          {links.map(([p, label]) => (
            <a key={p} href={`#${p}`} aria-current={active(p) ? 'page' : undefined}
              className={`flex items-center gap-3 rounded-xl px-3 py-2 text-sm font-medium whitespace-nowrap ${active(p) ? 'bg-white/10 text-white' : 'hover:bg-white/5 hover:text-white'}`}>
              <svg viewBox="0 0 24 24" className="h-[18px] w-[18px] shrink-0" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={ICON[p] ?? ICON['/']} /></svg>{label}
            </a>
          ))}
        </nav>
        <div className="hidden md:block p-4 text-xs border-t border-white/10">
          <p className="truncate text-slate-400">{email}</p>
          <button type="button" onClick={onSignOut} className="mt-1 text-white hover:underline cursor-pointer">Sign out</button>
        </div>
      </aside>
      <div className="flex-1 min-w-0">
        <TestBanner />
        <div className="max-w-5xl mx-auto px-4 sm:px-8 py-8">
          <div className="flex items-center justify-between mb-6">
            <h1 className="text-3xl font-bold tracking-tight">{title}</h1>
            <button type="button" onClick={onSignOut} className="md:hidden text-sm underline cursor-pointer">Sign out</button>
          </div>
          {children}
        </div>
      </div>
    </div>
  );
}

function App() {
  const route = useHash();
  const [user, setUser] = useState<Session | null>(session);
  const sign = (s: Session | null) => { session = s; store.set('pg_session', s && JSON.stringify(s)); setUser(s); window.location.hash = s ? (s.role === 'ADMIN' ? '/admin' : '/') : '/'; };
  useEffect(() => { const out = () => sign(null); window.addEventListener('signed-out', out); return () => window.removeEventListener('signed-out', out); }, []);
  if (route.startsWith('/checkout/')) return <Checkout route={route} />;
  if (!user) return route === '/login' ? <Login done={sign} /> : route === '/docs' ? <div className="max-w-3xl mx-auto p-6"><TestBanner /><a href="#/" className="underline text-sm">← Back</a><div className="mt-4"><Docs /></div></div> : <Landing />;
  const admin = user.role === 'ADMIN';
  const links: [string, string][] = admin ? [['/admin', 'Control center'], ['/settings', 'Account'], ['/docs', 'API docs']]
    : [['/', 'Overview'], ['/transactions', 'Transactions'], ['/refunds', 'Refunds'], ['/settlements', 'Settlements'], ['/customers', 'Customers'], ['/reports', 'Reports'], ['/providers', 'Routing'], ['/risk', 'Risk'], ['/keys', 'API keys'], ['/webhooks', 'Webhooks'], ['/settings', 'Settings'], ['/docs', 'API docs']];
  const titles: Record<string, string> = { '/': 'Overview', '/transactions': 'Transactions', '/refunds': 'Refunds', '/settlements': 'Settlements', '/providers': 'Routing and provider health', '/risk': 'Risk', '/customers': 'Customers', '/reports': 'Reports', '/settings': 'Settings', '/keys': 'API keys', '/webhooks': 'Webhooks', '/docs': 'API docs', '/admin': 'Control center' };
  const key = route.startsWith('/transactions/') ? '/transactions' : route in titles ? route : admin ? '/admin' : '/';
  const page = route === '/docs' ? <Docs /> : route === '/settings' ? <Settings admin={admin} /> : admin ? <Admin />
    : route.startsWith('/transactions/') ? <Detail id={route.split('/')[2]} />
    : route === '/transactions' ? <Transactions />
    : route === '/refunds' ? <Simple title="Refunds" path="/v1/refunds" />
    : route === '/settlements' ? <Settlements />
    : route === '/customers' ? <Customers />
    : route === '/reports' ? <Reports />
    : route === '/providers' ? <Providers />
    : route === '/risk' ? <Simple title="Risk decisions" path="/v1/risk-decisions" />
    : route === '/keys' ? <Keys />
    : route === '/webhooks' ? <Hooks />
    : <Overview />;
  return <Layout title={titles[key]} links={links} route={route} onSignOut={() => sign(null)} email={user.email}>{page}</Layout>;
}

createRoot(document.getElementById('root')!).render(<App />);
