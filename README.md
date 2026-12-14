# PayGrid

A payment platform that takes a payment once and reconciles it every time. PayGrid routes payments across banks,
recovers safely from timeouts, and records every rupee in a balanced ledger. This repository contains the whole system:
the platform, three virtual banks, a demo store and a drop-in checkout script.

> **Demonstration project.** Everything runs on simulated banks with test money. It is not a bank or a payment
> processor and is not meant to handle real payments.

![PayGrid home](docs/screenshots/paygrid-home.png)

## What is in the repository

| Project | What it does |
|---|---|
| `paygrid-platform` | The payment platform: payments, refunds, settlements, risk checks, webhooks, merchant dashboard and admin console |
| `paygrid-virtual-bank` | Three simulated banks (Nova, Vertex, Atlas) with accounts, transfers, statements and a failure lab for testing outages and timeouts |
| `novastore` | A demo online store that accepts payments through PayGrid |
| `paygrid-js-sdk` | `paygrid.js`, the script that opens hosted checkout inside any website |
| `integration-tests` | An end-to-end test script that exercises the whole system |

## Highlights

- **Never charges twice.** Repeating a request returns the same payment; a changed request is rejected.
- **Safe with slow banks.** If a bank does not answer, PayGrid asks it what happened instead of guessing or trying another bank.
- **Balanced books.** Every transaction is written to a double-entry ledger that cannot be edited and always adds up.
- **Reliable notifications.** Signed webhooks with replay protection, automatic retries and a delivery log.
- **Reconciliation.** Compare PayGrid with each bank and flag every mismatch for review.
- **Merchant dashboard.** Transactions, refunds, settlements, customers, reports with CSV export, routing, risk rules, API keys and settings.
- **Documented API.** An OpenAPI description at `/openapi.json`, also shown inside the dashboard.
- **Observable.** Health and readiness endpoints, Prometheus metrics and structured logs on every service.

## Screenshots

| Dashboard | Reports |
|---|---|
| ![Dashboard](docs/screenshots/paygrid-dashboard.png) | ![Reports](docs/screenshots/paygrid-reports.png) |

| NovaStore | Virtual bank |
|---|---|
| ![NovaStore](docs/screenshots/novastore-home.png) | ![Virtual bank](docs/screenshots/bank-accounts.png) |

## Architecture

```
 Shopper's browser ──► NovaStore ──► PayGrid ──► Nova Bank / Vertex Bank / Atlas Bank
        │                  ▲            │
        └── hosted checkout┘            ├── PostgreSQL (ledger, payments, outbox)
              (paygrid.js)              └── signed webhooks back to the store
```

- **Backend:** Java 21 and Spring Boot, PostgreSQL 16, Flyway migrations.
- **Frontend:** React 18, TypeScript, Vite and Tailwind CSS.
- **Design notes:** see [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for money rules, failure handling and known limitations.

## Quick start

Requirements: Docker Desktop (running) and an internet connection for the first build.

```powershell
git clone https://github.com/YOUR_NAME/paygrid.git
cd paygrid
docker compose up --build -d
```

The first build takes several minutes. Then open:

| App | URL | Demo login |
|---|---|---|
| NovaStore | http://localhost:5175 | shopper@novastore.test / shopper12345 |
| PayGrid merchant | http://localhost:5173 | merchant@novastore.test / merchant12345 |
| PayGrid admin | http://localhost:5173 | admin@paygrid.test / admin12345 |
| Virtual bank customer | http://localhost:5174 | customer@bank.test / customer12345 |
| Bank failure lab | http://localhost:5174 | admin@bank.test / admin12345 |

Stop with `docker compose down`. To also delete all data, use `docker compose down -v`.

## Try it

1. In NovaStore, sign in, add an item to the cart and choose **Place order**, then **Pay with PayGrid**.
2. Pay from account `NOVA-1001` with approval code `424242`. The order becomes paid.
3. In the PayGrid merchant dashboard, open Transactions and then Details to see the timeline, bank attempt and ledger entries.
4. In the virtual bank, the account statement shows the debit.
5. Back in NovaStore, open Orders and request a refund, then check the statement again.

**A timeout without a double charge.** In the bank failure lab (Nova Bank) set `TIMEOUT_AFTER_COMMIT` with a delay of 8000 ms, then pay from `NOVA-1001`.
The payment shows *pending verification* and then *succeeded*, with a single debit. Set the mode back to `NONE` afterwards.

**Failover.** Choose Vertex Bank in the failure lab, set `OUTAGE`, then pay from `RAIL-1001`. The payment goes through another bank.

## Using PayGrid from your own website

1. Register a merchant at http://localhost:5173. Create a secret and a publishable key; add a webhook URL
   (public HTTPS, or a hostname listed in the platform's `WEBHOOK_ALLOWED_HOSTS`).
2. On your server:

```powershell
$h = @{ Authorization = "Bearer pg_test_sk_YOUR_KEY"; "Idempotency-Key" = "order_101:1" }
$body = @{ amount_minor = 249900; currency = "INR"; order_id = "order_101"; payment_method = "mock_bank" } | ConvertTo-Json
Invoke-RestMethod http://localhost:8080/v1/payments -Method Post -Headers $h -Body $body -ContentType "application/json"
```

3. In your page, include `http://localhost:5173/paygrid.js` and open checkout with the returned `session_id` (see `paygrid-js-sdk/README.md`).
4. On the webhook, verify `PayGrid-Signature` (`t=...,v1=HMAC_SHA256(secret, t + "." + rawBody)`), reject old timestamps,
   deduplicate by event id, then `GET /v1/payments/{id}` and compare status, amount, currency and order id before fulfilling.
   `novastore/backend/.../StoreApp.java` is a working example.

## API, health and metrics
- API reference: the PayGrid dashboard has an "API docs" page; raw OpenAPI JSON at http://localhost:8080/openapi.json
- `/health` (alive), `/ready` (database reachable), `/metrics` (Prometheus text) on every backend. Set `METRICS_TOKEN` in `.env` to require a bearer token.
- Optional monitoring (configuration provided; not yet run by the author):

```powershell
docker compose -f docker-compose.yml -f docker-compose.monitoring.yml up -d
```
Prometheus http://localhost:9090, Grafana http://localhost:3000 (admin / admin). The "PayGrid overview" dashboard is preloaded.


## Running without Docker

Needs JDK 21, Maven 3.9+, Node 22+ and PostgreSQL 16 (with `psql` on PATH).

```powershell
cd C:\paygrid
psql -U postgres -f infrastructure\postgres\init.sql     # once
```

Open one PowerShell window per command below, each starting in the `paygrid` folder.

```powershell
cd paygrid-virtual-bank\backend; $env:BANK_ID="NOVA";   $env:PORT="8101"; mvn spring-boot:run
cd paygrid-virtual-bank\backend; $env:BANK_ID="VERTEX"; $env:PORT="8102"; mvn spring-boot:run
cd paygrid-virtual-bank\backend; $env:BANK_ID="ATLAS";  $env:PORT="8103"; mvn spring-boot:run
cd paygrid-platform\backend; mvn spring-boot:run
cd novastore\backend; mvn spring-boot:run
cd paygrid-platform\frontend; npm ci; npm run dev
cd paygrid-virtual-bank\frontend; npm ci; npm run dev
cd novastore\frontend; npm ci; npm run dev
```

If the three bank windows share one `target` folder and Maven complains, build once with `mvn -DskipTests package`
and start each with `java -jar target\app.jar`.

## Tests

End-to-end, on a freshly started stack (Python 3, no packages needed):

```powershell
python integration-tests\e2e.py
```

JUnit tests run in GitHub Actions on every push. To run them locally (JDK 21 and Maven), point them at an empty database:

```powershell
$env:TEST_DB_URL="jdbc:postgresql://localhost:5432/test_db"; $env:TEST_DB_PASSWORD="your_postgres_password"
cd paygrid-platform\backend; mvn test
```

The end-to-end script runs 20 checks. Tests that need a database are skipped when `TEST_DB_URL` is not set. Load test: see `benchmarks/README.md`.

## Configuration

Defaults work out of the box. To change them, copy `.env.example` to `.env`. Replace every default secret before exposing the system to anyone else.

## Troubleshooting

* **Port already in use:** change the left side of that port in `docker-compose.yml` (UIs and CORS assume the defaults).
* **UI says it cannot reach the server:** `docker compose ps`, then `docker compose logs platform` (or the failing service).
* **Build error:** run `docker compose build --no-cache` and read the first error in the output.
* **Changed `init.sql` or want fresh seed data:** `docker compose down -v`.
* **Payment BLOCKED with VELOCITY:** more than 20 attempts from one account in 10 minutes; wait or use another account.

## Project status and limitations

This is a demonstration. Notable limits: plain HTTP, built-in demo credentials, simulated banks only, and in-memory rate limiting and login lockout. The full list of what is built, what is tested and what differs from a production design is in [docs/IMPLEMENTATION_STATUS.md](docs/IMPLEMENTATION_STATUS.md) and [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).
