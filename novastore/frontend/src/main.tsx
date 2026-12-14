import { useEffect, useState, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import '@fontsource-variable/figtree';
import '@fontsource-variable/bricolage-grotesque';
import './index.css';
import { Button, Form, Notice, Status, TestBanner, money, request, store, useAction, useHash, useLoad } from './ui';

const API = import.meta.env.VITE_STORE_URL ?? 'http://localhost:8090';
const CHECKOUT = import.meta.env.VITE_CHECKOUT_URL ?? 'http://localhost:5173';
let token = store.get('nova_token');
const api = <T = any,>(path: string, method = 'GET', body?: unknown) => request<T>(API + path, method, body, {}, token);
const cartChanged = () => window.dispatchEvent(new Event('cart-changed'));

/** Original line art per product, with its own colour pair. */
const ART: Record<string, string> = {
  p_headphones: 'M20 62V50a30 30 0 0 1 60 0v12M16 58h12v24H16zM72 58h12v24H72z',
  p_keyboard: 'M10 32h80v38H10zM20 43h4M33 43h4M46 43h4M59 43h4M72 43h4M20 52h4M33 52h4M46 52h4M59 52h4M72 52h4M30 61h40',
  p_mouse: 'M32 38a18 20 0 0 1 36 0v28a18 20 0 0 1-36 0zM50 28v18',
  p_watch: 'M36 30l4-18h20l4 18M36 70l4 18h20l4-18M30 30h40v40H30zM50 39v12h9',
  p_speaker: 'M28 14h44v72H28zM50 28v1M50 46a15 15 0 1 0 .1 0M50 56a5 5 0 1 0 .1 0',
  p_webcam: 'M50 14a28 28 0 1 0 .1 0M50 30a12 12 0 1 0 .1 0M40 70l-8 16h36l-8-16',
};
const META: Record<string, { cat: string; tint: string; ink: string }> = {
  p_headphones: { cat: 'Audio', tint: '#dde5ff', ink: '#2748f0' },
  p_speaker: { cat: 'Audio', tint: '#ffe3d6', ink: '#d9441a' },
  p_keyboard: { cat: 'Desk setup', tint: '#dff3ea', ink: '#0b8a5f' },
  p_mouse: { cat: 'Desk setup', tint: '#eee4ff', ink: '#7a3fe0' },
  p_webcam: { cat: 'Desk setup', tint: '#fff0c4', ink: '#a87100' },
  p_watch: { cat: 'Wearables', tint: '#ffdce6', ink: '#d1255a' },
};
const CATEGORIES = ['All', 'Audio', 'Desk setup', 'Wearables'];

function Art({ id, className = 'h-40' }: { id: string; className?: string }) {
  const m = META[id];
  return (
    <svg viewBox="0 0 100 100" role="img" aria-label="" className={`w-full ${className} rounded-xl`} style={{ background: m.tint, color: m.ink }}>
      <path d={ART[id]} fill="none" stroke="currentColor" strokeWidth="3" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

function loadSdk() {
  return new Promise<void>((resolve, reject) => {
    if ('PayGrid' in window) return resolve();
    const s = document.createElement('script');
    s.src = `${CHECKOUT}/paygrid.js`;
    s.onload = () => resolve();
    s.onerror = () => { s.remove(); reject(new Error('Could not load the checkout. Is the PayGrid app running on port 5173?')); };
    document.head.appendChild(s);
  });
}

const Wordmark = () => (
  <a href="#/" className="font-display text-xl sm:text-2xl font-extrabold tracking-tight text-white">nova<span className="text-[#6f8bff]">.</span>store</a>
);

function Header({ signedIn, count, onSignOut }: { signedIn: boolean; count: number; onSignOut: () => void }) {
  const link = 'rounded-lg px-2 sm:px-3 py-1.5 text-sm font-medium text-slate-300 hover:text-white';
  return (
    <header className="bg-[#12151c] sticky top-0 z-20">
      <div className="max-w-6xl mx-auto px-4 h-16 flex items-center gap-2 sm:gap-4">
        <Wordmark />
        <nav className="flex gap-0 sm:gap-1 sm:ml-4 flex-1" aria-label="Main">
          <a className={link} href="#/">Shop</a>
          <a className={link} href="#/orders">Orders</a>
        </nav>
        <a href="#/cart" aria-label="Cart" className="relative rounded-xl bg-white/10 hover:bg-white/20 text-white px-3 py-2 text-sm font-semibold flex items-center gap-2">
          <svg viewBox="0 0 24 24" className="h-5 w-5" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d="M3 4h3l2.4 11h9.2L20 7H7" /><circle cx="9.5" cy="19" r="1.2" /><circle cx="17" cy="19" r="1.2" /></svg>
          <span className="hidden sm:inline">Cart</span>
          {count > 0 && <span className="bg-[#ff6a3d] text-white rounded-full text-xs min-w-5 h-5 px-1 grid place-items-center">{count}</span>}
        </a>
        {signedIn
          ? <button type="button" onClick={onSignOut} className="text-sm text-slate-300 hover:text-white cursor-pointer">Sign out</button>
          : <a href="#/login" className="text-sm font-semibold text-white">Sign in</a>}
      </div>
    </header>
  );
}

function Hero({ featured }: { featured?: any }) {
  return (
    <section className="bg-[#12151c] text-white">
      <div className="max-w-6xl mx-auto px-4 py-12 sm:py-16 grid md:grid-cols-2 gap-10 items-center">
        <div>
          <h1 className="font-display text-5xl sm:text-6xl font-extrabold leading-[1.02] tracking-tight">Desk gear that earns its place.</h1>
          <p className="mt-5 text-lg text-slate-300 max-w-md">Six carefully picked devices. Pay with a virtual bank account and watch the payment settle in real time.</p>
          <div className="mt-7 flex flex-wrap gap-3">
            <a href="#/product/p_headphones" className="rounded-xl bg-[#ff6a3d] text-[#12151c] font-bold px-5 py-3 hover:bg-[#ff8560]">Shop the headphones</a>
            <a href="#products" onClick={(e) => { e.preventDefault(); document.getElementById('products')?.scrollIntoView({ behavior: 'smooth' }); }} className="rounded-xl border border-white/25 px-5 py-3 font-semibold hover:bg-white/10">Browse all six</a>
          </div>
        </div>
        <a href="#/product/p_headphones" className="block relative rounded-3xl p-8 pb-6" style={{ background: 'linear-gradient(145deg,#2748f0,#1a2fa8)' }} aria-label="Aurora Wireless Headphones">
          <svg viewBox="0 0 100 100" className="w-full max-h-72 text-white" aria-hidden="true">
            <path d={ART.p_headphones} fill="none" stroke="currentColor" strokeWidth="2.4" strokeLinecap="round" strokeLinejoin="round" />
          </svg>
          <div className="flex items-end justify-between mt-2">
            <div><p className="font-display text-xl font-bold">Aurora Wireless Headphones</p><p className="text-sm text-white/70">Over-ear, 30 hour battery</p></div>
            <p className="font-display text-2xl font-extrabold bg-white text-[#1a2fa8] rounded-xl px-3 py-1">{money(featured?.price_minor ?? 249900)}</p>
          </div>
        </a>
      </div>
    </section>
  );
}

const Perks = () => (
  <div className="border-b border-slate-200 bg-white">
    <ul className="max-w-6xl mx-auto px-4 py-4 grid sm:grid-cols-3 gap-3 text-sm text-slate-600">
      <li><strong className="text-slate-900">Prices set by the server.</strong> Your browser can't change what you pay.</li>
      <li><strong className="text-slate-900">Payments verified twice.</strong> Orders turn paid only after PayGrid confirms.</li>
      <li><strong className="text-slate-900">Refunds in one click.</strong> Money returns to your virtual account.</li>
    </ul>
  </div>
);

function Home({ signedIn }: { signedIn: boolean }) {
  const products = useLoad<any[]>(() => api('/products'));
  const [cat, setCat] = useState('All');
  const { run, notice } = useAction();
  const list = (products.data ?? []).filter((p) => cat === 'All' || META[p.id]?.cat === cat);
  const add = (p: any) => run(async () => {
    if (!signedIn) { window.location.hash = '/login'; return; }
    await api(`/cart/${p.id}`, 'PUT', { quantity: 1 });
    cartChanged();
    return `${p.name} added to your cart.`;
  });
  return (
    <>
      <Hero featured={products.data?.find((p) => p.id === 'p_headphones')} />
      <Perks />
      <main id="products" className="max-w-6xl mx-auto px-4 py-10">
        <div className="flex flex-wrap items-end justify-between gap-4 mb-6">
          <h2 className="font-display text-3xl font-extrabold tracking-tight">All products</h2>
          <div role="group" aria-label="Filter by category" className="flex flex-wrap gap-2">
            {CATEGORIES.map((c) => (
              <button key={c} type="button" onClick={() => setCat(c)} aria-pressed={cat === c}
                className={`rounded-full px-4 py-1.5 text-sm font-semibold cursor-pointer border ${cat === c ? 'bg-[#12151c] text-white border-[#12151c]' : 'bg-white border-slate-300 hover:border-slate-500'}`}>{c}</button>
            ))}
          </div>
        </div>
        <Notice error={products.error} text={notice.props.text} />
        {notice.props.error && notice}
        {!products.data && !products.error && <p className="text-slate-500">Loading products…</p>}
        <div className="grid sm:grid-cols-2 lg:grid-cols-3 gap-5">
          {list.map((p) => (
            <article key={p.id} className="lift bg-white rounded-2xl p-3 border border-slate-200/70">
              <a href={`#/product/${p.id}`} aria-label={p.name}><Art id={p.id} className="h-48" /></a>
              <div className="px-2 pt-4 pb-2">
                <p className="text-xs font-semibold" style={{ color: META[p.id]?.ink }}>{META[p.id]?.cat}</p>
                <a href={`#/product/${p.id}`} className="font-display text-xl font-bold block hover:underline">{p.name}</a>
                <p className="text-sm text-slate-500 mt-1">{p.description}</p>
                <div className="flex items-center justify-between mt-4">
                  <strong className="font-display text-xl">{money(p.price_minor)}</strong>
                  <Button onClick={() => add(p)}>Add to cart</Button>
                </div>
              </div>
            </article>
          ))}
        </div>
      </main>
    </>
  );
}

function Product({ id, signedIn }: { id: string; signedIn: boolean }) {
  const products = useLoad<any[]>(() => api('/products'));
  const [qty, setQty] = useState(1);
  const { busy, run, notice } = useAction();
  const p = products.data?.find((x) => x.id === id);
  if (!p) return <Page><Notice error={products.error || (products.data ? 'Product not found.' : '')} />{!products.data && !products.error && <p>Loading…</p>}<a href="#/" className="underline">Back to the shop</a></Page>;
  const add = (thenCart: boolean) => run(async () => {
    if (!signedIn) { window.location.hash = '/login'; return; }
    await api(`/cart/${p.id}`, 'PUT', { quantity: qty });
    cartChanged();
    if (thenCart) { window.location.hash = '/cart'; return; }
    return `${qty} × ${p.name} added to your cart.`;
  });
  return (
    <Page>
      <a href="#/" className="text-sm text-slate-600 hover:underline">← All products</a>
      <div className="grid md:grid-cols-2 gap-10 mt-4">
        <Art id={p.id} className="h-80 md:h-[26rem]" />
        <div>
          <p className="text-sm font-semibold" style={{ color: META[p.id]?.ink }}>{META[p.id]?.cat}</p>
          <h1 className="font-display text-4xl font-extrabold tracking-tight">{p.name}</h1>
          <p className="text-slate-600 mt-3 text-lg">{p.description}</p>
          <p className="font-display text-4xl font-extrabold mt-6">{money(p.price_minor)}</p>
          <p className="text-sm text-slate-500">Inclusive of all taxes. Free shipping (demo).</p>
          <div className="flex items-center gap-3 mt-6">
            <div className="flex items-center rounded-xl border border-slate-300 bg-white" role="group" aria-label="Quantity">
              <button type="button" aria-label="Decrease quantity" className="px-3 py-2 cursor-pointer disabled:opacity-40" disabled={qty <= 1} onClick={() => setQty(qty - 1)}>−</button>
              <span className="w-8 text-center font-semibold" aria-live="polite">{qty}</span>
              <button type="button" aria-label="Increase quantity" className="px-3 py-2 cursor-pointer disabled:opacity-40" disabled={qty >= 10} onClick={() => setQty(qty + 1)}>+</button>
            </div>
            <Button disabled={busy} kind="plain" onClick={() => add(false)}>Add to cart</Button>
            <Button disabled={busy} onClick={() => add(true)}>Buy now</Button>
          </div>
          {notice}
          <ul className="mt-8 space-y-2 text-sm text-slate-600 border-t border-slate-200 pt-5">
            <li>Test-mode checkout with a virtual bank account. No real money moves.</li>
            <li>Refundable from your order page after payment.</li>
          </ul>
        </div>
      </div>
    </Page>
  );
}

const Page = ({ children, narrow }: { children: ReactNode; narrow?: boolean }) => (
  <main className={`mx-auto px-4 py-10 ${narrow ? 'max-w-md' : 'max-w-6xl'}`}>{children}</main>
);

function Cart() {
  const cart = useLoad<any[]>(() => api('/cart'));
  const { busy, run, notice } = useAction();
  const rows = cart.data ?? [];
  const total = rows.reduce((s, i) => s + i.price_minor * i.quantity, 0);
  const set = (i: any, quantity: number) => run(async () => { await api(`/cart/${i.product_id}`, 'PUT', { quantity }); cart.reload(); cartChanged(); });
  const remove = (i: any) => run(async () => { await api(`/cart/${i.product_id}`, 'DELETE'); cart.reload(); cartChanged(); });
  return (
    <Page>
      <h1 className="font-display text-3xl font-extrabold tracking-tight mb-6">Your cart</h1>
      <Notice error={cart.error} />
      {cart.data && rows.length === 0 && (
        <div className="bg-white rounded-2xl border border-slate-200/70 p-10 text-center">
          <p className="font-display text-2xl font-bold">Your cart is empty</p>
          <p className="text-slate-500 mt-1 mb-5">Add a product and it will show up here.</p>
          <a href="#/" className="rounded-xl bg-indigo-600 text-white font-semibold px-5 py-2.5 inline-block">Browse products</a>
        </div>
      )}
      {rows.length > 0 && (
        <div className="grid lg:grid-cols-[1fr_22rem] gap-6 items-start">
          <ul className="space-y-3">
            {rows.map((i) => (
              <li key={i.product_id} className="bg-white rounded-2xl border border-slate-200/70 p-3 flex items-center gap-4">
                <div className="w-24 shrink-0"><Art id={i.product_id} className="h-20" /></div>
                <div className="flex-1 min-w-0">
                  <a href={`#/product/${i.product_id}`} className="font-display font-bold hover:underline">{i.name}</a>
                  <p className="text-sm text-slate-500">{money(i.price_minor)} each</p>
                  <div className="flex items-center gap-3 mt-2">
                    <div className="flex items-center rounded-lg border border-slate-300 text-sm" role="group" aria-label={`Quantity of ${i.name}`}>
                      <button type="button" aria-label="Decrease" className="px-2.5 py-1 cursor-pointer disabled:opacity-40" disabled={busy || i.quantity <= 1} onClick={() => set(i, i.quantity - 1)}>−</button>
                      <span className="w-6 text-center">{i.quantity}</span>
                      <button type="button" aria-label="Increase" className="px-2.5 py-1 cursor-pointer disabled:opacity-40" disabled={busy || i.quantity >= 10} onClick={() => set(i, i.quantity + 1)}>+</button>
                    </div>
                    <button type="button" className="text-sm text-rose-700 hover:underline cursor-pointer" onClick={() => remove(i)}>Remove</button>
                  </div>
                </div>
                <strong className="font-display text-lg pr-2">{money(i.price_minor * i.quantity)}</strong>
              </li>
            ))}
          </ul>
          <aside className="bg-white rounded-2xl border border-slate-200/70 p-5 lg:sticky lg:top-24">
            <h2 className="font-display text-xl font-bold mb-4">Order summary</h2>
            <dl className="space-y-2 text-sm">
              <div className="flex justify-between"><dt className="text-slate-600">Subtotal</dt><dd>{money(total)}</dd></div>
              <div className="flex justify-between"><dt className="text-slate-600">Shipping</dt><dd>Free (demo)</dd></div>
              <div className="flex justify-between border-t border-slate-200 pt-3 text-base font-bold"><dt>Total</dt><dd>{money(total)}</dd></div>
            </dl>
            <Button className="w-full mt-5 !py-3" disabled={busy} onClick={() => run(async () => { const o = await api('/orders', 'POST', {}); cartChanged(); window.location.hash = `/orders/${o.id}`; })}>Place order</Button>
            <p className="text-xs text-slate-500 mt-3">You pay on the next screen. The total is calculated again on the server.</p>
            {notice}
          </aside>
        </div>
      )}
    </Page>
  );
}

function Progress({ status }: { status: string }) {
  const done = status === 'PENDING_PAYMENT' ? 1 : 3;
  const steps = ['Order placed', 'Payment', status === 'REFUNDED' ? 'Refunded' : status === 'PARTIALLY_REFUNDED' ? 'Partly refunded' : 'Paid'];
  return (
    <ol className="flex items-center gap-2 my-5" aria-label="Order progress">
      {steps.map((label, n) => (
        <li key={label} className="flex items-center gap-2 flex-1 last:flex-none">
          <span className={`h-7 w-7 rounded-full grid place-items-center text-xs font-bold shrink-0 ${n < done ? 'bg-indigo-600 text-white' : 'bg-slate-200 text-slate-500'}`}>{n < done ? '✓' : n + 1}</span>
          <span className={`text-sm ${n < done ? 'font-semibold' : 'text-slate-500'}`}>{label}</span>
          {n < steps.length - 1 && <span className={`h-0.5 flex-1 ${n + 1 < done ? 'bg-indigo-600' : 'bg-slate-200'}`} aria-hidden="true" />}
        </li>
      ))}
    </ol>
  );
}

function Order({ id }: { id: string }) {
  const order = useLoad(() => api(`/orders/${id}`), [id]);
  const { busy, run, notice } = useAction();
  const o = order.data;
  useEffect(() => { // a payment can finish after the checkout window closes
    if (o?.status === 'PENDING_PAYMENT' && o.payment_id) { const t = setTimeout(order.reload, 3000); return () => clearTimeout(t); }
  }, [o]); // eslint-disable-line react-hooks/exhaustive-deps
  if (!o) return <Page><Notice error={order.error} />{!order.error && <p>Loading…</p>}</Page>;
  const pay = () => run(async () => {
    await loadSdk();
    const s = await api(`/orders/${id}/checkout`, 'POST', {});
    new PayGrid({ key: s.publishable_key, paymentSessionId: s.payment_session_id, checkoutUrl: CHECKOUT, onClose: order.reload }).open();
  });
  return (
    <Page>
      <a href="#/orders" className="text-sm text-slate-600 hover:underline">← All orders</a>
      <div className="bg-white rounded-2xl border border-slate-200/70 p-6 mt-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h1 className="font-display text-2xl font-extrabold break-all">Order {o.id.replace('order_', '#').slice(0, 10).toUpperCase()}</h1>
          <Status value={o.status} />
        </div>
        <Progress status={o.status} />
        <ul className="divide-y divide-slate-100">
          {o.items.map((i: any) => (
            <li key={i.product_id} className="flex items-center gap-4 py-3">
              <div className="w-16"><Art id={i.product_id} className="h-14" /></div>
              <span className="flex-1 font-semibold">{i.name} <span className="text-slate-500 font-normal">× {i.quantity}</span></span>
              <span>{money(i.price_minor * i.quantity)}</span>
            </li>
          ))}
        </ul>
        <p className="flex justify-between font-display text-xl font-bold border-t border-slate-200 pt-4 mt-2"><span>Total</span><span>{money(o.total_minor)}</span></p>
        {o.refunded_minor > 0 && <p className="text-sm text-slate-600 mt-1">Refunded so far: {money(o.refunded_minor)}</p>}
        <div className="flex flex-wrap gap-2 mt-5">
          {o.status === 'PENDING_PAYMENT' && <Button disabled={busy} onClick={pay}>Pay with PayGrid</Button>}
          {o.status === 'PAID' && <Button kind="danger" disabled={busy} onClick={() => window.confirm('Refund this order?') && run(async () => { const r = await api(`/orders/${id}/refund`, 'POST', {}); order.reload(); return `Refund ${r.status.toLowerCase()}.`; })}>Request refund</Button>}
          <Button kind="plain" onClick={order.reload}>Refresh status</Button>
        </div>
        {notice}
      </div>
    </Page>
  );
}

function Orders() {
  const list = useLoad<any[]>(() => api('/orders'));
  return (
    <Page>
      <h1 className="font-display text-3xl font-extrabold tracking-tight mb-6">Your orders</h1>
      <Notice error={list.error} />
      {list.data?.length === 0 && <p className="text-slate-600">No orders yet. <a href="#/" className="underline">Start shopping</a>.</p>}
      <ul className="space-y-3">
        {list.data?.map((o) => (
          <li key={o.id}><a href={`#/orders/${o.id}`} className="lift flex items-center justify-between gap-3 bg-white rounded-2xl border border-slate-200/70 p-4">
            <span><strong className="font-display">{o.id.replace('order_', '#').slice(0, 10).toUpperCase()}</strong><br /><span className="text-sm text-slate-500">{new Date(o.created_at).toLocaleString()}</span></span>
            <span className="flex items-center gap-4"><Status value={o.status} /><strong>{money(o.total_minor)}</strong></span>
          </a></li>
        ))}
      </ul>
    </Page>
  );
}

function App() {
  const route = useHash();
  const [signedIn, setSignedIn] = useState(!!token);
  const [count, setCount] = useState(0);
  const [register, setRegister] = useState(false);
  const { busy, run, notice } = useAction();
  const sign = (t: string | null) => { token = t; store.set('nova_token', t); setSignedIn(!!t); setCount(0); };
  useEffect(() => { const out = () => sign(null); window.addEventListener('signed-out', out); return () => window.removeEventListener('signed-out', out); }, []);
  useEffect(() => {
    const refresh = () => { if (token) api<any[]>('/cart').then((c) => setCount(c.reduce((s, i) => s + i.quantity, 0))).catch(() => undefined); };
    refresh();
    window.addEventListener('cart-changed', refresh);
    return () => window.removeEventListener('cart-changed', refresh);
  }, [signedIn]);
  useEffect(() => { window.scrollTo(0, 0); }, [route]);
  const login = (
    <Page narrow>
      <div className="bg-white rounded-2xl border border-slate-200/70 p-6">
        <h1 className="font-display text-2xl font-extrabold mb-4">{register ? 'Create your account' : 'Welcome back'}</h1>
        <Form key={String(register)} busy={busy} submit={register ? 'Create account' : 'Sign in'}
          fields={[{ name: 'email', label: 'Email', type: 'email', value: register ? '' : 'shopper@novastore.test' }, { name: 'password', label: 'Password', type: 'password', value: register ? '' : 'shopper12345' }]}
          onSubmit={(v) => run(async () => { const r = await api(register ? '/auth/register' : '/auth/login', 'POST', v); sign(r.token); window.location.hash = '/'; })} />
        {notice}
        <button type="button" className="mt-4 text-sm text-indigo-700 underline cursor-pointer" onClick={() => setRegister(!register)}>{register ? 'I already have an account' : 'New here? Create an account'}</button>
        {!register && <p className="text-xs text-slate-500 mt-3">Demo shopper is filled in for you.</p>}
      </div>
    </Page>
  );
  const [, section, id] = route.split('/');
  const gate = (page: ReactNode) => (signedIn ? page : login);
  const page = section === 'product' ? <Product id={id} signedIn={signedIn} />
    : section === 'cart' ? gate(<Cart />)
    : section === 'orders' ? gate(id ? <Order id={id} /> : <Orders />)
    : section === 'login' ? login
    : <Home signedIn={signedIn} />;
  return (
    <div className="min-h-screen flex flex-col">
      <TestBanner />
      <Header signedIn={signedIn} count={count} onSignOut={() => sign(null)} />
      <div className="flex-1">{page}</div>
      <footer className="bg-[#12151c] text-slate-400 text-sm">
        <div className="max-w-6xl mx-auto px-4 py-8 flex flex-wrap items-center justify-between gap-3">
          <Wordmark />
          <p>A demo store. Payments are processed by PayGrid; no real money is used.</p>
        </div>
      </footer>
    </div>
  );
}

createRoot(document.getElementById('root')!).render(<App />);
