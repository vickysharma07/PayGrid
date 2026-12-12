# PayGrid sandbox

Payment orchestration sandbox: **PayGrid** (platform), **Virtual Bank** (Nova, Vertex, Atlas), **NovaStore** (shop)
and a **checkout SDK**. All money is fictional. This is not a bank or a payment aggregator and is not production ready.

## 1. Setup

Extract `paygrid-complete.zip` into `C:\` so that the project is in `C:\paygrid`:

```powershell
Expand-Archive "$HOME\Downloads\paygrid-complete.zip" -DestinationPath C:\ -Force
```

`-Force` overwrites an older copy of these files, including any edits you made to them.

## 2. Run with Docker (recommended, Windows PowerShell)

Needs only Docker Desktop (running) and internet for the first build.

```powershell
cd C:\paygrid
docker compose up --build -d
docker compose ps
docker compose logs -f platform     # Ctrl+C stops following, not the app
```

The first build downloads images and libraries and takes several minutes.

| App | URL | Login |
|---|---|---|
| NovaStore | http://localhost:5175 | shopper@novastore.test / shopper12345 |
| PayGrid merchant | http://localhost:5173 | merchant@novastore.test / merchant12345 |
| PayGrid admin | http://localhost:5173 | admin@paygrid.test / admin12345 |
| Bank customer | http://localhost:5174 | customer@bank.test / customer12345 |
| Bank failure lab | http://localhost:5174 | admin@bank.test / admin12345 |

APIs: platform 8080, store 8090, banks 8101-8103 (`/health` on each).
Use `localhost`, not `127.0.0.1`, in the browser (CORS allowlist).

Stop: `docker compose down`. Wipe all data: `docker compose down -v`.

## 3. Demo

1. NovaStore: sign in, add headphones, Cart, Place order, **Pay with PayGrid**.
2. Account `NOVA-1001`, approval code `424242`. The order becomes PAID.
3. PayGrid merchant > Transactions > Details: timeline, bank attempt and ledger entries.
4. Bank customer: the statement shows the debit.
5. NovaStore > Orders > Request refund. Check the statement again.

**Timeout without double charge:** Bank failure lab (Nova Bank) > `TIMEOUT_AFTER_COMMIT`, delay 8000. Pay from NOVA-1001.
Status shows PENDING_VERIFICATION, then SUCCEEDED, with a single debit. Set `NONE` afterwards.

**Failover:** choose Vertex Bank in the failure lab > `OUTAGE`. Pay from `RAIL-1001`. The payment goes through another bank.

## 4. How the pieces connect

| From | To | Setting | Purpose |
|---|---|---|---|
| NovaStore backend | PayGrid | `PAYGRID_URL`, `SEED_SECRET_KEY` | create, verify and refund payments |
| PayGrid | NovaStore backend | `SEED_WEBHOOK_URL`, `SEED_WEBHOOK_SECRET` | signed events |
| PayGrid | Banks | `BANK_NOVA_URL`, `BANK_VERTEX_URL`, `BANK_ATLAS_URL`, `BANK_SERVICE_KEY` | debit, status, void, refund |
| Browser (shop) | PayGrid UI | `paygrid.js`, `SEED_PUBLISHABLE_KEY` | hosted checkout |

Compose already wires all of these. Two values must match on both sides: the secret key and the webhook secret.

### Connect your own website to PayGrid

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

## 5. Run without Docker (Windows)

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

## 6. Tests

End-to-end, on a freshly started stack (Python 3, no packages needed):

```powershell
python integration-tests\e2e.py
```

JUnit tests run in GitHub Actions on every push. To run them locally (JDK 21 and Maven), point them at an empty database:

```powershell
$env:TEST_DB_URL="jdbc:postgresql://localhost:5432/test_db"; $env:TEST_DB_PASSWORD="your_postgres_password"
cd paygrid-platform\backend; mvn test
```

Tests that need a database are skipped when `TEST_DB_URL` is not set. Load test: see `benchmarks/README.md`.

## 7. Push to GitHub

Create an empty repository on github.com, then:

```powershell
cd C:\paygrid
git init
git add .
git commit -m "PayGrid sandbox"
git branch -M main
git remote add origin https://github.com/YOUR_NAME/paygrid.git
git push -u origin main
```

Open the repository's **Actions** tab to see the build and tests.

## 8. Troubleshooting

* **Port already in use:** change the left side of that port in `docker-compose.yml` (UIs and CORS assume the defaults).
* **UI says it cannot reach the server:** `docker compose ps`, then `docker compose logs platform` (or the failing service).
* **Maven build error:** send the full error text.
* **Changed `init.sql` or want fresh seed data:** `docker compose down -v`.
* **Payment BLOCKED with VELOCITY:** more than 20 attempts from one account in 10 minutes; wait or use another account.

See `docs/IMPLEMENTATION_STATUS.md` for what is and is not built, and `docs/ARCHITECTURE.md` for design notes.
