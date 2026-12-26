package com.paygrid.platform;

import com.paygrid.kit.*;
import com.paygrid.kit.Db.Row;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import javax.sql.DataSource;

/** HTTP routes, authentication, tenant isolation and background workers. */
public final class PlatformApp {
    private final Db db;
    private final Function<String, String> env;
    private final BankClient bank;
    private final ProviderRouter router;
    private final PaymentService payments;
    private final MoneyService money;
    private final Webhooks webhooks;
    private final LoginGuard guard = new LoginGuard(5, 900_000, 900_000);
    private final String encKey;
    private static volatile String openApiText;
    private final ScheduledExecutorService workers = Executors.newScheduledThreadPool(3);

    public PlatformApp(DataSource ds, Function<String, String> env) {
        this.env = env;
        encKey = get("WEBHOOK_ENC_KEY", "sandbox-webhook-enc-key-change-me");
        db = new Db(ds);
        bank = new BankClient(Map.of(
                "NOVA", get("BANK_NOVA_URL", "http://localhost:8101"),
                "VERTEX", get("BANK_VERTEX_URL", "http://localhost:8102"),
                "ATLAS", get("BANK_ATLAS_URL", "http://localhost:8103")),
                get("BANK_SERVICE_KEY", "sandbox-service-key-change-me"), Duration.ofMillis(number("BANK_TIMEOUT_MS", 3000)));
        router = new ProviderRouter(number("CIRCUIT_OPEN_MS", 15000));
        Risk risk = new Risk(number("RISK_REVIEW_AMOUNT", 10_000_000), number("RISK_BLOCK_AMOUNT", 50_000_000),
                number("RISK_NEW_DEVICE_AMOUNT", 5_000_000), (int) number("RISK_VELOCITY_LIMIT", 20));
        long delay = number("RECOVERY_DELAY_MS", 5000);
        payments = new PaymentService(db, bank, router, risk, get("SESSION_SECRET", "sandbox-session-secret-change-me"),
                delay, number("STALE_PROCESSING_MS", 30000));
        money = new MoneyService(db, bank, delay);
        webhooks = new Webhooks(db, get("WEBHOOK_ALLOWED_HOSTS", "localhost,127.0.0.1,store"), stored -> Crypto.decrypt(encKey, stored));
    }

    private String get(String key, String def) {
        String v = env.apply(key);
        return v == null || v.isBlank() ? def : v;
    }

    private long number(String key, long def) { return Long.parseLong(get(key, Long.toString(def))); }

    public void start() {
        seed();
        every(500, webhooks::publish);
        every(1000, webhooks::deliver);
        every(2000, () -> { payments.recover(); money.recover(); });
    }

    public void stop() { workers.shutdownNow(); }

    private void every(long millis, Runnable job) {
        workers.scheduleWithFixedDelay(() -> {
            try { job.run(); }
            catch (Throwable t) { System.err.println("worker failed: " + t); } // keep the schedule alive
        }, millis, millis, TimeUnit.MILLISECONDS);
    }

    private void seed() {
        db.exec("INSERT INTO merchants(id,name) VALUES('mer_novastore','Twiggy') ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name");
        user("admin@paygrid.test", "admin12345", null, "ADMIN");
        user("merchant@novastore.test", "merchant12345", "mer_novastore", "MERCHANT");
        key("mer_novastore", "SECRET", get("SEED_SECRET_KEY", "pg_test_sk_novastore_sandbox_only"));
        key("mer_novastore", "PUBLISHABLE", get("SEED_PUBLISHABLE_KEY", "pg_test_pk_novastore_sandbox_only"));
        String url = get("SEED_WEBHOOK_URL", "http://localhost:8090/webhooks/paygrid");
        db.exec("INSERT INTO webhook_endpoints(id,merchant_id,url,secret) VALUES('we_seed','mer_novastore',?,?) "
                + "ON CONFLICT (id) DO UPDATE SET url=EXCLUDED.url, secret=EXCLUDED.secret",
                url, Crypto.encrypt(encKey, get("SEED_WEBHOOK_SECRET", "whsec_sandbox_only_change_me")));
    }

    private void user(String email, String password, String merchant, String role) {
        if (db.one("SELECT 1 AS x FROM users WHERE email=?", email) != null) return;
        db.exec("INSERT INTO users(id,merchant_id,email,password_hash,role) VALUES(?::uuid,?,?,?,?) ON CONFLICT (email) DO NOTHING",
                UUID.randomUUID().toString(), merchant, email, Crypto.hashPassword(password), role);
    }

    private void key(String merchant, String type, String secret) {
        db.exec("INSERT INTO api_keys(id,merchant_id,type,prefix,key_hash,scopes) VALUES(?::uuid,?,?,?,?,?) ON CONFLICT (key_hash) DO NOTHING",
                UUID.randomUUID().toString(), merchant, type, secret.substring(0, Math.min(14, secret.length())),
                Crypto.sha256(secret), type.equals("SECRET") ? "payments,refunds,read" : "checkout");
    }

    // ---- authentication ----

    private Row session(Req q) {
        if (q.bearer() == null || !q.bearer().startsWith("pgs_")) throw ApiException.unauthorized();
        Row u = db.one("SELECT u.* FROM sessions s JOIN users u ON u.id=s.user_id WHERE s.token_hash=? AND s.expires_at > now()",
                Crypto.sha256(q.bearer()));
        if (u == null) throw ApiException.unauthorized();
        return u;
    }

    private String admin(Req q) {
        Row u = session(q);
        if (!u.str("role").equals("ADMIN")) throw ApiException.forbidden();
        return u.str("email");
    }

    /** Merchant id from a secret API key (with the scope) or from a merchant dashboard login. */
    private String merchant(Req q, String scope) {
        String token = q.bearer();
        if (token != null && token.startsWith("pg_test_sk_")) {
            Row k = db.one("SELECT merchant_id,scopes FROM api_keys WHERE key_hash=? AND type='SECRET' AND revoked_at IS NULL",
                    Crypto.sha256(token));
            if (k == null) throw ApiException.unauthorized();
            if (!Arrays.asList(k.str("scopes").split(",")).contains(scope)) throw ApiException.forbidden();
            return k.str("merchant_id");
        }
        return dashboard(q);
    }

    private String dashboard(Req q) {
        Row u = session(q);
        if (u.str("merchant_id") == null) throw ApiException.forbidden();
        return u.str("merchant_id");
    }

    private Object login(String email, String password, String ip) {
        String attempt = email + "|" + ip;
        guard.check(attempt);
        Row u = db.one("SELECT * FROM users WHERE email=?", email);
        if (!Crypto.verify(password, u == null ? null : u.str("password_hash"))) {
            guard.failure(attempt);
            throw new ApiException(401, "bad_credentials", "Wrong email or password");
        }
        guard.success(attempt);
        String token = Crypto.token("pgs_");
        db.exec("INSERT INTO sessions(token_hash,user_id,expires_at) VALUES(?,?::uuid, now() + interval '8 hours')",
                Crypto.sha256(token), u.str("id"));
        return Json.map("token", token, "email", email, "role", u.str("role"), "merchant_id", u.str("merchant_id"));
    }

    private Map<String, Object> newKey(String merchant, String type) {
        String secret = Crypto.token(type.equals("SECRET") ? "pg_test_sk_" : "pg_test_pk_");
        key(merchant, type, secret);
        return Json.map("type", type, "key", secret, "note", "Shown once");
    }

    private void audit(String actor, String action, String detail) {
        db.exec("INSERT INTO audit_logs(actor,action,detail) VALUES(?,?,?)", actor, action, detail);
    }

    private Object checkoutView(String paymentId) {
        Row p = db.one("SELECT p.*, m.name AS merchant_name FROM payments p JOIN merchants m ON m.id=p.merchant_id WHERE p.id=?", paymentId);
        Map<String, Object> out = payments.present(p);
        out.put("merchant_name", p.str("merchant_name"));
        return out;
    }

    public Router router() {
        Router r = new Router(get("CORS_ORIGINS", "http://localhost:5173,http://localhost:5175"), (int) number("RATE_LIMIT_PER_MINUTE", 600));
        r.metrics("platform", get("METRICS_TOKEN", ""), this::businessMetrics);
        r.get("/ready", q -> { db.one("SELECT 1 AS ok"); return Json.map("status", "READY"); });
        r.get("/openapi.json", q -> new Router.Raw("application/json", openApi()));

        r.post("/v1/auth/register", q -> {
            String email = q.text("email").toLowerCase(), password = q.text("password"), name = q.text("business_name");
            if (password.length() < 8) throw ApiException.invalid("password needs at least 8 characters");
            String id = "mer_" + Crypto.token("").substring(0, 20), hash = Crypto.hashPassword(password);
            db.tx(tx -> {
                tx.exec("INSERT INTO merchants(id,name) VALUES(?,?)", id, name);
                if (tx.exec("INSERT INTO users(id,merchant_id,email,password_hash,role) VALUES(?::uuid,?,?,?,'MERCHANT') "
                        + "ON CONFLICT (email) DO NOTHING", UUID.randomUUID().toString(), id, email, hash) == 0)
                    throw ApiException.conflict("email already registered");
                return null;
            });
            return login(email, password, q.ip);
        });
        r.post("/v1/auth/login", q -> login(q.text("email").toLowerCase(), q.text("password"), q.ip));

        r.get("/v1/api-keys", q -> db.query("SELECT id,type,prefix,scopes,created_at,revoked_at FROM api_keys "
                + "WHERE merchant_id=? ORDER BY created_at DESC", dashboard(q)));
        r.post("/v1/api-keys", q -> {
            String m = dashboard(q), type = q.text("type");
            if (!Set.of("SECRET", "PUBLISHABLE").contains(type)) throw ApiException.invalid("type must be SECRET or PUBLISHABLE");
            audit(m, "api_key.create", type);
            return newKey(m, type);
        });
        r.delete("/v1/api-keys/{id}", q -> {
            String m = dashboard(q);
            if (!q.param("id").matches("[0-9a-f-]{36}") || db.exec("UPDATE api_keys SET revoked_at=now() "
                    + "WHERE id=?::uuid AND merchant_id=? AND revoked_at IS NULL", q.param("id"), m) == 0) throw ApiException.notFound();
            audit(m, "api_key.revoke", q.param("id"));
            return Json.map("revoked", true);
        });

        r.post("/v1/payments", q -> payments.create(merchant(q, "payments"), q.header("idempotency-key"),
                q.amount("amount_minor"), q.text("currency"), q.text("order_id"), q.text("payment_method")));
        r.get("/v1/payments/{id}", q -> payments.view(merchant(q, "read"), q.param("id")));
        r.post("/v1/payments/{id}/cancel", q -> {
            String m = merchant(q, "payments");
            db.tx(tx -> {
                Row p = PaymentService.lock(tx, q.param("id"));
                if (!p.str("merchant_id").equals(m)) throw ApiException.notFound();
                PaymentService.transition(tx, p, "CANCELLED", "MERCHANT_CANCELLED");
                return null;
            });
            return payments.view(m, q.param("id"));
        });
        r.get("/v1/checkout/sessions/{session}", q -> checkoutView(payments.paymentForSession(q.param("session"))));
        r.post("/v1/payments/{id}/confirm", q -> {
            String id = payments.paymentForSession(q.header("x-checkout-token"));
            if (!id.equals(q.param("id"))) throw ApiException.forbidden();
            String device = Optional.ofNullable(q.optText("device_id")).orElse("unknown");
            payments.confirm(id, q.text("account_number").toUpperCase(), q.text("approval_code"), device, q.optText("country"));
            return checkoutView(id);
        });

        r.post("/v1/refunds", q -> money.refund(merchant(q, "refunds"), q.header("idempotency-key"),
                q.text("payment_id"), q.amount("amount_minor")));
        r.get("/v1/refunds/{id}", q -> money.view(merchant(q, "read"), q.param("id")));
        r.get("/v1/refunds", q -> db.query("SELECT id AS refund_id,payment_id,amount_minor,currency,status,created_at FROM refunds "
                + "WHERE merchant_id=? ORDER BY created_at DESC LIMIT 100", merchant(q, "read")));

        r.get("/v1/transactions", q -> {
            String m = merchant(q, "read"), status = q.query.getOrDefault("status", "");
            int size = Math.max(1, q.queryInt("size", 20, 100)), page = q.queryInt("page", 0, 100_000);
            List<Map<String, Object>> items = db.query("SELECT * FROM payments WHERE merchant_id=? AND (?='' OR status=?) "
                    + "ORDER BY created_at DESC LIMIT ? OFFSET ?", m, status, status, size, page * size)
                    .stream().map(p -> { Map<String, Object> x = payments.present(p); x.remove("session_id"); return x; }).toList();
            return Json.map("page", page, "size", size, "items", items);
        });
        r.get("/v1/transactions/{id}", q -> {
            String m = merchant(q, "read");
            Map<String, Object> out = payments.view(m, q.param("id"));
            out.remove("session_id");
            out.put("timeline", db.query("SELECT type,detail,created_at FROM payment_events WHERE payment_id=? ORDER BY id", q.param("id")));
            out.put("attempts", db.query("SELECT reference,provider,status,error,latency_ms,created_at FROM payment_attempts "
                    + "WHERE payment_id=? ORDER BY created_at", q.param("id")));
            out.put("ledger", db.query("SELECT j.source_type,e.account,e.direction,e.amount_minor,e.currency FROM ledger_entries e "
                    + "JOIN journals j ON j.id=e.journal_id WHERE j.merchant_id=? AND (j.source_id=? OR j.source_id IN "
                    + "(SELECT id FROM refunds WHERE payment_id=?)) ORDER BY e.id", m, q.param("id"), q.param("id")));
            return out;
        });
        r.get("/v1/balance", q -> money.balance(merchant(q, "read")));
        r.post("/v1/settlements", q -> money.settle(dashboard(q)));
        r.get("/v1/settlements", q -> db.query("SELECT id AS settlement_id,amount_minor,currency,created_at FROM settlements "
                + "WHERE merchant_id=? ORDER BY created_at DESC LIMIT 100", merchant(q, "read")));
        r.get("/v1/analytics", q -> db.query("SELECT status, COUNT(*) AS count, COALESCE(SUM(amount_minor),0)::bigint AS amount_minor "
                + "FROM payments WHERE merchant_id=? GROUP BY status ORDER BY status", merchant(q, "read")));
        r.get("/v1/analytics/daily", q -> db.query("SELECT to_char(d::date,'YYYY-MM-DD') AS day, COALESCE(c.n,0)::bigint AS count, "
                + "COALESCE(c.s,0)::bigint AS amount_minor FROM generate_series(current_date - 13, current_date, interval '1 day') d "
                + "LEFT JOIN (SELECT created_at::date AS day, COUNT(*) AS n, SUM(amount_minor) AS s FROM payments "
                + "WHERE merchant_id=? AND status='SUCCEEDED' GROUP BY 1) c ON c.day = d::date ORDER BY d", merchant(q, "read")));
        r.get("/v1/risk-decisions", q -> db.query("SELECT payment_id,decision,reasons,created_at FROM risk_decisions "
                + "WHERE merchant_id=? ORDER BY id DESC LIMIT 100", dashboard(q)));

        r.get("/v1/providers", q -> { merchant(q, "read"); return router.snapshot(); });
        r.get("/v1/routing", q -> db.one("SELECT providers,w_success,w_fee,w_latency,fee_bps FROM merchants WHERE id=?", dashboard(q)));
        r.put("/v1/routing", q -> {
            String m = dashboard(q), providers = q.text("providers");
            if (!ProviderRouter.PROVIDERS.containsAll(Arrays.asList(providers.split(",")))) throw ApiException.invalid("unknown provider");
            long s = q.integer("w_success"), f = q.integer("w_fee"), l = q.integer("w_latency");
            if (Math.min(s, Math.min(f, l)) < 0 || Math.max(s, Math.max(f, l)) > 100) throw ApiException.invalid("weights must be 0..100");
            db.exec("UPDATE merchants SET providers=?, w_success=?, w_fee=?, w_latency=? WHERE id=?",
                    providers, (int) s, (int) f, (int) l, m);
            audit(m, "routing.update", providers);
            return Json.map("saved", true);
        });

        r.post("/v1/webhooks", q -> {
            String m = dashboard(q), url = q.text("url"), secret = Crypto.token("whsec_");
            webhooks.validate(url);
            String id = "we_" + Crypto.token("").substring(0, 20);
            if (db.exec("INSERT INTO webhook_endpoints(id,merchant_id,url,secret) VALUES(?,?,?,?) ON CONFLICT DO NOTHING",
                    id, m, url, Crypto.encrypt(encKey, secret)) == 0) throw ApiException.conflict("endpoint already registered");
            return Json.map("id", id, "url", url, "secret", secret, "note", "Shown once");
        });
        r.get("/v1/webhooks", q -> db.query("SELECT id,url,created_at FROM webhook_endpoints WHERE merchant_id=?", dashboard(q)));
        r.get("/v1/webhook-deliveries", q -> db.query("SELECT d.id,d.event_id,o.type,w.url,d.status,d.attempts,d.response_code,d.last_error "
                + "FROM webhook_deliveries d JOIN outbox_events o ON o.id=d.event_id JOIN webhook_endpoints w ON w.id=d.endpoint_id "
                + "WHERE w.merchant_id=? ORDER BY d.id DESC LIMIT 100", dashboard(q)));
        r.post("/v1/webhook-deliveries/{id}/replay", q -> {
            String m = dashboard(q);
            if (!q.param("id").matches("\\d{1,18}") || db.exec("UPDATE webhook_deliveries SET status='PENDING', attempts=0, "
                    + "next_attempt_at=now() WHERE id=? AND endpoint_id IN (SELECT id FROM webhook_endpoints WHERE merchant_id=?)",
                    Long.parseLong(q.param("id")), m) == 0) throw ApiException.notFound();
            return Json.map("queued", true);
        });

        r.post("/v1/auth/password", q -> {
            Row u = session(q);
            String attempt = "pw|" + u.str("email") + "|" + q.ip;
            guard.check(attempt);
            String current = q.text("current_password"), next = q.text("new_password");
            if (next.length() < 8) throw ApiException.invalid("password needs at least 8 characters");
            if (!Crypto.checkPassword(current, u.str("password_hash"))) {
                guard.failure(attempt);
                throw ApiException.invalid("Current password is wrong");
            }
            guard.success(attempt);
            String hash = Crypto.hashPassword(next);
            db.tx(tx -> { // other sessions are signed out; this one stays
                tx.exec("UPDATE users SET password_hash=? WHERE id=?::uuid", hash, u.str("id"));
                tx.exec("DELETE FROM sessions WHERE user_id=?::uuid AND token_hash<>?", u.str("id"), Crypto.sha256(q.bearer()));
                return null;
            });
            audit(u.str("email"), "password.change", null);
            return Json.map("changed", true);
        });
        r.get("/v1/settings", q -> {
            String m = dashboard(q);
            Row s = db.one("SELECT id,name,fee_bps,providers,created_at FROM merchants WHERE id=?", m);
            s.put("active_api_keys", db.one("SELECT COUNT(*) AS n FROM api_keys WHERE merchant_id=? AND revoked_at IS NULL", m).num("n"));
            s.put("webhook_endpoints", db.one("SELECT COUNT(*) AS n FROM webhook_endpoints WHERE merchant_id=?", m).num("n"));
            return s;
        });
        r.put("/v1/settings", q -> {
            String m = dashboard(q), name = q.text("business_name");
            if (name.length() > 100) throw ApiException.invalid("business_name is too long");
            db.exec("UPDATE merchants SET name=? WHERE id=?", name, m);
            audit(m, "settings.update", name);
            return Json.map("saved", true);
        });
        r.get("/v1/customers", q -> db.query("SELECT instrument_last4 AS account_ending, COUNT(*) AS payments, "
                + "COALESCE(SUM(CASE WHEN status='SUCCEEDED' THEN amount_minor ELSE 0 END),0)::bigint AS total_paid_minor, "
                + "MAX(created_at) AS last_payment_at FROM payments WHERE merchant_id=? AND instrument_hash IS NOT NULL "
                + "GROUP BY instrument_hash, instrument_last4 ORDER BY MAX(created_at) DESC LIMIT 100", merchant(q, "read")));
        r.get("/v1/reports/providers", q -> db.query("SELECT a.provider, COUNT(*) AS attempts, "
                + "COUNT(*) FILTER (WHERE a.status='SUCCEEDED') AS succeeded, COUNT(*) FILTER (WHERE a.status='DECLINED') AS declined, "
                + "COUNT(*) FILTER (WHERE a.status NOT IN ('SUCCEEDED','DECLINED','STARTED')) AS errors, "
                + "COALESCE(ROUND(AVG(a.latency_ms)),0)::bigint AS avg_latency_ms FROM payment_attempts a "
                + "JOIN payments p ON p.id=a.payment_id WHERE p.merchant_id=? GROUP BY a.provider ORDER BY a.provider", merchant(q, "read")));
        r.get("/v1/reports/failures", q -> db.query("SELECT COALESCE(failure_code,'UNKNOWN') AS reason, COUNT(*) AS count FROM payments "
                + "WHERE merchant_id=? AND status IN ('FAILED','BLOCKED','REVIEW_REQUIRED') GROUP BY 1 ORDER BY 2 DESC LIMIT 20", merchant(q, "read")));
        r.get("/v1/transactions.csv", q -> {
            String[] cols = {"payment_id", "order_id", "amount_minor", "currency", "status", "provider", "failure_code", "refunded_minor", "created_at"};
            List<Row> rows = db.query("SELECT id AS payment_id,order_id,amount_minor,currency,status,provider,failure_code,refunded_minor,created_at "
                    + "FROM payments WHERE merchant_id=? ORDER BY created_at DESC LIMIT 5000", merchant(q, "read"));
            StringBuilder b = new StringBuilder(String.join(",", cols)).append("\r\n");
            for (Row row : rows) {
                for (int i = 0; i < cols.length; i++) {
                    if (i > 0) b.append(',');
                    Object v = row.get(cols[i]);
                    b.append(csvCell(v == null ? null : v.toString()));
                }
                b.append("\r\n");
            }
            return new Router.Raw("text/csv; charset=utf-8", b.toString());
        });

        r.get("/admin/merchants", q -> { admin(q); return db.query("SELECT id,name,fee_bps,providers,created_at FROM merchants ORDER BY created_at"); });
        r.get("/admin/reviews", q -> { admin(q); return db.query("SELECT p.id AS payment_id,p.merchant_id,p.amount_minor,p.currency,"
                + "p.failure_code AS reasons,p.created_at FROM payments p WHERE p.status='REVIEW_REQUIRED' ORDER BY p.created_at"); });
        r.post("/admin/reviews/{id}", q -> {
            String actor = admin(q);
            boolean approve = q.flag("approve");
            db.tx(tx -> {
                Row p = PaymentService.lock(tx, q.param("id"));
                if (!p.str("status").equals("REVIEW_REQUIRED")) throw ApiException.conflict("payment is not awaiting review");
                PaymentService.transition(tx, p, approve ? "CREATED" : "BLOCKED", approve ? "APPROVED" : "REJECTED_BY_REVIEWER");
                if (approve) tx.exec("UPDATE payments SET risk_override=true, expires_at=now() + interval '30 minutes' WHERE id=?", p.str("id"));
                return null;
            });
            audit(actor, approve ? "risk.approve" : "risk.reject", q.param("id"));
            return Json.map("payment_id", q.param("id"), "approved", approve);
        });
        r.post("/admin/reconciliation", q -> { audit(admin(q), "reconciliation.run", null); return money.reconcile(); });
        r.get("/admin/reconciliation", q -> {
            admin(q);
            return Json.map("runs", db.query("SELECT * FROM reconciliation_runs ORDER BY created_at DESC LIMIT 20"),
                    "items", db.query("SELECT * FROM reconciliation_items ORDER BY id DESC LIMIT 100"));
        });
        r.post("/admin/reconciliation/items/{id}/resolve", q -> {
            String actor = admin(q), note = q.text("note");
            if (!q.param("id").matches("\\d{1,18}") || db.exec("UPDATE reconciliation_items SET resolved_by=?, resolution_note=?, "
                    + "resolved_at=now() WHERE id=? AND resolved_at IS NULL", actor, note, Long.parseLong(q.param("id"))) == 0)
                throw ApiException.notFound();
            audit(actor, "reconciliation.resolve", q.param("id"));
            return Json.map("resolved", true);
        });
        r.get("/admin/health", q -> {
            admin(q);
            return Json.map("providers", router.snapshot(),
                    "outbox_unpublished", db.one("SELECT COUNT(*) AS n FROM outbox_events WHERE published_at IS NULL").num("n"),
                    "dead_webhooks", db.one("SELECT COUNT(*) AS n FROM webhook_deliveries WHERE status='DEAD'").num("n"),
                    "pending_verification", db.one("SELECT COUNT(*) AS n FROM payments WHERE status='PENDING_VERIFICATION'").num("n"));
        });
        r.get("/admin/ledger-check", q -> { admin(q); return db.one("SELECT COUNT(*) AS unbalanced_journals FROM (SELECT journal_id FROM ledger_entries "
                + "GROUP BY journal_id, currency HAVING SUM(CASE direction WHEN 'D' THEN amount_minor ELSE -amount_minor END) <> 0) x"); });
        r.get("/admin/audit", q -> { admin(q); return db.query("SELECT actor,action,detail,created_at FROM audit_logs ORDER BY id DESC LIMIT 200"); });
        return r;
    }

    /** CSV cell escaping. A leading = + - @ is neutralised so spreadsheets do not run it as a formula. */
    static String csvCell(String v) {
        if (v == null) return "";
        if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0) v = "'" + v;
        if (v.contains(",") || v.contains("\"") || v.contains("\n") || v.contains("\r")) return "\"" + v.replace("\"", "\"\"") + "\"";
        return v;
    }

    private static String openApi() {
        if (openApiText == null) {
            try (var in = PlatformApp.class.getResourceAsStream("/openapi.json")) {
                openApiText = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            } catch (Exception e) { throw new IllegalStateException("openapi.json is missing", e); }
        }
        return openApiText;
    }

    private String businessMetrics() {
        StringBuilder b = new StringBuilder("# HELP paygrid_payments Payments by status.\n# TYPE paygrid_payments gauge\n");
        for (Row r : db.query("SELECT status, COUNT(*) AS n FROM payments GROUP BY status ORDER BY status"))
            b.append("paygrid_payments{status=\"").append(Router.esc(r.str("status"))).append("\"} ").append(r.num("n")).append('\n');
        b.append("# HELP paygrid_outbox_unpublished Events waiting to be published.\n# TYPE paygrid_outbox_unpublished gauge\n")
                .append("paygrid_outbox_unpublished ").append(db.one("SELECT COUNT(*) AS n FROM outbox_events WHERE published_at IS NULL").num("n")).append('\n');
        b.append("# HELP paygrid_webhooks_dead Webhook deliveries that ran out of retries.\n# TYPE paygrid_webhooks_dead gauge\n")
                .append("paygrid_webhooks_dead ").append(db.one("SELECT COUNT(*) AS n FROM webhook_deliveries WHERE status='DEAD'").num("n")).append('\n');
        b.append("# HELP paygrid_provider_circuit_open 1 when the circuit for a provider is open.\n# TYPE paygrid_provider_circuit_open gauge\n");
        for (Map<String, Object> p : router.snapshot())
            b.append("paygrid_provider_circuit_open{provider=\"").append(p.get("provider")).append("\"} ").append("OPEN".equals(p.get("circuit")) ? 1 : 0).append('\n');
        return b.toString();
    }
}
