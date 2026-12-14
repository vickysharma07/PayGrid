# Architecture and safety notes

```
NovaStore UI -> NovaStore API -> PayGrid API -> Nova / Vertex / Atlas bank APIs
     \-> paygrid.js iframe -> PayGrid hosted checkout        (one bank database)
PayGrid -> signed webhook -> NovaStore API
Databases: store_db, paygrid_db, bank_db (separate users, no cross-writes)
```

## Money rules
- Integer paise only. Fee = floor(amount x fee_bps / 10000), default 200 bps.
- Capture: debit PROCESSOR_CLEARING (amount); credit MERCHANT_PAYABLE (amount - fee), FEE_REVENUE (fee).
- Refund policy: the fee is returned in proportion to the refunded amount.
- Settlement: debit MERCHANT_PAYABLE, credit PROCESSOR_CLEARING. Refunds and settlement lock the merchant row.
- Posted entries cannot be updated or deleted; unbalanced journals fail at commit (triggers).

## Failure handling
| Event | Action |
|---|---|
| Bank says it did not process (503 `not_processed`) or connection refused | safe to fail over (RAIL accounts only) |
| Business decline | fail; never retried at another bank |
| Timeout, 500, unreadable answer | PENDING_VERIFICATION; query by reference |
| Bank has no record of the reference | VOID it (fence), then fail; a late request can no longer debit |
| Bank unreachable | stays pending until it answers |
| Platform crash mid-payment | stale PROCESSING rows are picked up by the same recovery |
| Webhook failure | backoff, 8 attempts, then DEAD; replay from the dashboard |

Delivery is at least once. The store deduplicates by event id and re-reads the payment before updating an order.

## Main API
Merchant: `POST /v1/payments`, `GET /v1/payments/{id}`, `POST /v1/payments/{id}/cancel`, `POST /v1/refunds`,
`GET /v1/refunds[/{id}]`, `GET /v1/transactions[/{id}]`, `GET /v1/balance`, `GET /v1/providers`.
Checkout: `GET /v1/checkout/sessions/{session}`, `POST /v1/payments/{id}/confirm` (`X-Checkout-Token`).
Dashboard: `/v1/auth/*`, `/v1/api-keys`, `/v1/routing`, `/v1/webhooks`, `/v1/webhook-deliveries`, `/v1/settlements`,
`/v1/analytics`, `/v1/risk-decisions`. Admin: `/admin/*`.
Bank: `/internal/transfers`, `/internal/operations/{ref}[/void]`, `/internal/refunds` (service key); `/api/*` (portal).

## Threats considered, and known gaps
Covered: tenant isolation, hashed keys and sessions, revocation, scoped checkout token, webhook HMAC with replay
window, SSRF checks on webhook URLs, admin-only fault controls, CORS allowlist, login lockout (5 failures per 15 minutes per email+IP; in memory, per process, reset on restart), webhook secrets encrypted with AES-256-GCM (key from `WEBHOOK_ENC_KEY`; rows written by older versions stay plaintext and still work), security headers on every response, CSV export neutralises formula cells.

Gaps: plain HTTP; public seed passwords and default secrets; encryption key defaults to a public sandbox value; `/metrics` is open unless `METRICS_TOKEN` is set;
dashboard tokens kept in localStorage; SSRF check is open to DNS rebinding; allowlisted local hosts accept any port;
per-process rate limit and routing metrics; one shared service key for all banks. Do not expose this to a network.
