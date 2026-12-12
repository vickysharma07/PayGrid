# Implementation status

## Verified (executed)
Environment: Linux, JDK 21 `javac`, PostgreSQL 16, Chromium. Backends were run through a small JDK HTTP host
that calls the same Router the Spring Boot servlet calls.

- All Java sources compile. The Spring Boot bootstrap classes were only type-checked against stand-in interfaces.
- `integration-tests/e2e.py`: 16 of 16 checks passed.
- JUnit 5: 21 tests passed (bank 8, platform 11, store 2), compiled with `javac` and run with the JUnit console, not Maven.
- Reported by the owner (screenshots): the stack runs on Windows and the three UIs work.
- Second UI pass (redesigned shop, PayGrid landing + dashboard, bank cards): browser run of buy, pay and sign-in flows passed; no horizontal overflow at 375 px on the checked pages; e2e 16/16 re-run against the new backend endpoint.
- Manual crash test: platform killed after the bank debit and before its commit; on restart the payment
  converged to SUCCEEDED with one debit.
- All three frontends pass `tsc` and `vite build`; a browser run covered buy, pay, refund, merchant pages,
  admin reconciliation and bank funding.

## NOT verified
- Maven and Spring Boot cannot run in the author's environment. The owner's Docker run covers the earlier version; the added test dependencies are untried.
- GitHub Actions workflow, `mvn verify`, and the k6 load script (never run).
- No load test or benchmark was run. No throughput or latency claims.

## Built
Virtual bank (atomic transfers, authorization, refunds, void fence, freeze, statements, fault lab) ·
payments state machine, idempotency, routing, circuit breaker, safe failover, unknown-outcome recovery ·
double-entry ledger with DB triggers · refunds · simulated settlement · reconciliation · risk rules and review ·
outbox, signed webhooks, retry, replay · API keys, merchant and admin roles · NovaStore · checkout SDK · three web UIs.

## Not built, or different from the blueprint
| Blueprint | This build |
|---|---|
| JPA, Spring Security | plain JDBC; own router and auth on Spring Boot's embedded server |
| Argon2 / BCrypt | PBKDF2-HMAC-SHA256, 600k iterations |
| Kafka, Redis | PostgreSQL outbox and workers; in-memory rate limit and provider metrics |
| Testcontainers | JUnit against a database given by `TEST_DB_URL` |
| Prometheus, Grafana, OpenAPI | not built |
| k6 results | script provided, no measured numbers |
| Razorpay / Stripe / Cashfree adapters, ML fraud service | not built |
| Customers and settings pages, payment links | not built |
| Analytics | 14-day volume chart, status bars, success rate (real data from `/v1/analytics/daily`) |
| Readiness checks | `/health` is liveness only |
