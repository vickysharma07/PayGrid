// k6 load test: create and confirm small payments, then check the ledger and the bank balance.
import http from 'k6/http';
import exec from 'k6/execution';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const PLATFORM = __ENV.PLATFORM_URL || 'http://localhost:8080';
const BANK = __ENV.BANK_URL || 'http://localhost:8101';
const SK = __ENV.SEED_SECRET_KEY || 'pg_test_sk_novastore_sandbox_only';
const AMOUNT = 100; // paise
const captured = new Counter('payments_succeeded');

export const options = {
  scenarios: {
    pay: { executor: 'shared-iterations', vus: Number(__ENV.VUS || 10), iterations: Number(__ENV.ITERATIONS || 500), maxDuration: '10m' },
  },
  thresholds: { checks: ['rate==1.0'], http_req_failed: ['rate==0'] },
};

const json = (headers) => ({ headers: { 'Content-Type': 'application/json', ...headers } });
const login = (url, email, password) => http.post(url, JSON.stringify({ email, password }), json({})).json('token');

function balance() {
  const token = login(`${BANK}/api/login`, 'customer@bank.test', 'customer12345');
  const accounts = http.get(`${BANK}/api/accounts`, json({ Authorization: `Bearer ${token}` })).json();
  return accounts.find((a) => a.account_number === 'NOVA-1001').balance_minor;
}

export function setup() {
  return { before: balance(), run: Date.now() };
}

export default function (data) {
  const key = `load-${data.run}-${exec.scenario.iterationInTest}`;
  const created = http.post(`${PLATFORM}/v1/payments`,
    JSON.stringify({ amount_minor: AMOUNT, currency: 'INR', order_id: key, payment_method: 'mock_bank' }),
    json({ Authorization: `Bearer ${SK}`, 'Idempotency-Key': key }));
  if (!check(created, { created: (r) => r.status === 200 })) return;
  const paid = http.post(`${PLATFORM}/v1/payments/${created.json('payment_id')}/confirm`,
    JSON.stringify({ account_number: 'NOVA-1001', approval_code: '424242', device_id: 'k6', country: 'IN' }),
    json({ 'X-Checkout-Token': created.json('session_id') }));
  if (check(paid, { succeeded: (r) => r.status === 200 && r.json('status') === 'SUCCEEDED' })) captured.add(1);
}

export function teardown(data) {
  const iterations = Number(__ENV.ITERATIONS || 500);
  const admin = login(`${PLATFORM}/v1/auth/login`, 'admin@paygrid.test', 'admin12345');
  const ledger = http.get(`${PLATFORM}/admin/ledger-check`, json({ Authorization: `Bearer ${admin}` }));
  check(ledger, { 'ledger balanced': (r) => r.json('unbalanced_journals') === 0 });
  // Assumes nothing else used NOVA-1001 during the run.
  check(balance(), { 'debited exactly once per payment': (after) => data.before - after === iterations * AMOUNT });
}
