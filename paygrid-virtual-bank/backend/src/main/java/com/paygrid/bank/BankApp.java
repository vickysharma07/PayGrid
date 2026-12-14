package com.paygrid.bank;

import com.paygrid.kit.*;
import com.paygrid.kit.Db.Row;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;

/** HTTP routes of one virtual bank instance (Nova, Vertex or Atlas). */
public final class BankApp {
    static final Set<String> FAULTS = Set.of("NONE", "OUTAGE", "LATENCY", "TIMEOUT_BEFORE_COMMIT",
            "TIMEOUT_AFTER_COMMIT", "ERROR_AFTER_COMMIT", "MISREPORT_AMOUNT");

    private final Db db;
    private final String bankId, serviceKey, corsOrigins;
    private final int rateLimit;
    private final BankService bank;
    private final LoginGuard guard = new LoginGuard(5, 900_000, 900_000);
    private final String metricsToken;

    public BankApp(DataSource ds, Function<String, String> env) {
        db = new Db(ds);
        bankId = value(env, "BANK_ID", "NOVA");
        serviceKey = value(env, "BANK_SERVICE_KEY", "sandbox-service-key-change-me");
        corsOrigins = value(env, "CORS_ORIGINS", "http://localhost:5174");
        rateLimit = Integer.parseInt(value(env, "RATE_LIMIT_PER_MINUTE", "6000"));
        bank = new BankService(db, bankId);
        metricsToken = value(env, "METRICS_TOKEN", "");
    }

    private static String value(Function<String, String> env, String key, String def) {
        String v = env.apply(key);
        return v == null || v.isBlank() ? def : v;
    }

    /** Idempotent sandbox seed data. All money is fictional. */
    public void start() {
        seedUser("admin@bank.test", "admin12345", "ADMIN");
        seedUser("customer@bank.test", "customer12345", "CUSTOMER");
        db.exec("INSERT INTO fault_profiles(bank_id) VALUES(?) ON CONFLICT DO NOTHING", bankId);
        system("TREASURY", "TREASURY");
        system("PG-CLEARING", "CLEARING");
        String owner = db.one("SELECT id FROM users WHERE email='customer@bank.test'").str("id");
        for (String[] a : new String[][] {{"NOVA-1001", "NOVA"}, {"VRTX-1001", "VERTEX"},
                {"ATLS-1001", "ATLAS"}, {"RAIL-1001", "NOVA"}}) {
            String id = UUID.randomUUID().toString();
            db.exec("INSERT INTO accounts(id,account_number,bank_id,owner_id,kind,currency,approval_hash) "
                    + "VALUES(?::uuid,?,?,?::uuid,'CUSTOMER','INR',?) ON CONFLICT (account_number) DO NOTHING",
                    id, a[0], a[1], owner, Crypto.sha256(id + ":424242"));
            bank.transfer(new BankService.Transfer("seed:" + a[0], "FUNDING", "TREASURY", a[0], 5_000_000, "INR", null, false));
        }
    }

    private void seedUser(String email, String password, String role) {
        if (db.one("SELECT 1 AS x FROM users WHERE email=?", email) != null) return;
        db.exec("INSERT INTO users(id,email,password_hash,role) VALUES(?::uuid,?,?,?) ON CONFLICT (email) DO NOTHING",
                UUID.randomUUID().toString(), email, Crypto.hashPassword(password), role);
    }

    private void system(String number, String kind) {
        db.exec("INSERT INTO accounts(id,account_number,bank_id,kind,currency) VALUES(?::uuid,?,'SYSTEM',?,'INR') "
                + "ON CONFLICT (account_number) DO NOTHING", UUID.randomUUID().toString(), number, kind);
    }

    public Router router() {
        Router r = new Router(corsOrigins, rateLimit);
        r.metrics("bank-" + bankId.toLowerCase(), metricsToken, this::businessMetrics);
        r.get("/ready", q -> { db.one("SELECT 1 AS ok"); return Json.map("status", "READY", "bank", bankId); });
        r.get("/internal/health", q -> { service(q); return Json.map("bank", bankId, "mode", fault().str("mode")); });
        r.post("/internal/transfers", q -> {
            service(q);
            String ref = platformRef(q.text("reference"));
            return faulty(() -> bank.transfer(new BankService.Transfer(ref, "PAYMENT", q.text("account_number"),
                    "PG-CLEARING", q.amount("amount_minor"), q.text("currency"), q.text("approval_code"), true)));
        });
        r.post("/internal/refunds", q -> {
            service(q);
            String ref = platformRef(q.text("reference"));
            return faulty(() -> bank.refund(ref, q.text("original_reference"), q.amount("amount_minor"), q.text("currency")));
        });
        r.get("/internal/operations/{ref}", q -> {
            service(q);
            Row op = bank.operation(q.param("ref"));
            if (fault().str("mode").equals("MISREPORT_AMOUNT")) op.put("amount_minor", op.num("amount_minor") + 100);
            return op;
        });
        r.post("/internal/operations/{ref}/void", q -> { service(q); return bank.voidReference(platformRef(q.param("ref"))); });

        r.post("/api/register", q -> {
            String email = q.text("email").toLowerCase(), password = q.text("password");
            if (password.length() < 8) throw ApiException.invalid("password needs at least 8 characters");
            if (db.exec("INSERT INTO users(id,email,password_hash,role) VALUES(?::uuid,?,?,'CUSTOMER') ON CONFLICT DO NOTHING",
                    UUID.randomUUID().toString(), email, Crypto.hashPassword(password)) == 0)
                throw ApiException.conflict("email already registered");
            return login(email, password, q.ip);
        });
        r.post("/api/login", q -> login(q.text("email").toLowerCase(), q.text("password"), q.ip));

        r.get("/api/accounts", q -> db.query("SELECT account_number,bank_id,currency,balance_minor,frozen,created_at "
                + "FROM accounts WHERE owner_id=?::uuid ORDER BY account_number", user(q).str("id")));
        r.post("/api/accounts", q -> {
            Row u = user(q);
            String prefix = q.body().get("shared_rail") == Boolean.TRUE ? "RAIL"
                    : Map.of("NOVA", "NOVA", "VERTEX", "VRTX", "ATLAS", "ATLS").getOrDefault(bankId, "BANK");
            String number = prefix + "-" + Crypto.token("").substring(0, 10).toUpperCase();
            String id = UUID.randomUUID().toString(), code = String.format("%06d", new java.security.SecureRandom().nextInt(1_000_000));
            db.exec("INSERT INTO accounts(id,account_number,bank_id,owner_id,kind,currency,approval_hash) "
                    + "VALUES(?::uuid,?,?,?::uuid,'CUSTOMER','INR',?)", id, number, bankId, u.str("id"), Crypto.sha256(id + ":" + code));
            return Json.map("account_number", number, "approval_code", code, "note", "Shown once. Sandbox only.");
        });
        r.post("/api/accounts/{number}/fund", q -> {
            Row u = user(q), a = owned(u, q.param("number"));
            long amount = q.amount("amount_minor");
            if (amount > 10_000_000) throw ApiException.invalid("test funding limit is INR 1,00,000 per request");
            return bank.transfer(new BankService.Transfer("ui:" + u.str("id") + ":" + q.text("operation_id"), "FUNDING",
                    "TREASURY", a.str("account_number"), amount, "INR", null, false));
        });
        r.post("/api/transfers", q -> {
            Row u = user(q), a = owned(u, q.text("from"));
            return bank.transfer(new BankService.Transfer("ui:" + u.str("id") + ":" + q.text("operation_id"), "TRANSFER",
                    a.str("account_number"), customerTarget(q.text("to")), q.amount("amount_minor"), "INR", null, false));
        });
        r.post("/api/accounts/{number}/freeze", q -> {
            Row u = user(q), a = owned(u, q.param("number"));
            boolean frozen = q.flag("frozen");
            db.exec("UPDATE accounts SET frozen=?, version=version+1 WHERE account_number=?", frozen, a.str("account_number"));
            audit(u.str("email"), frozen ? "freeze" : "unfreeze", a.str("account_number"));
            return Json.map("account_number", a.str("account_number"), "frozen", frozen);
        });
        r.get("/api/accounts/{number}/statement", q -> {
            Row a = owned(user(q), q.param("number"));
            return db.query("SELECT o.reference,o.type,e.direction,e.amount_minor,e.currency,j.created_at "
                    + "FROM ledger_entries e JOIN journals j ON j.id=e.journal_id JOIN bank_operations o ON o.reference=j.reference "
                    + "JOIN accounts a ON a.id=e.account_id WHERE a.account_number=? ORDER BY e.id DESC LIMIT 100",
                    a.str("account_number"));
        });
        r.get("/api/admin/fault", q -> { admin(q); return fault(); });
        r.put("/api/admin/fault", q -> {
            Row u = admin(q);
            String mode = q.text("mode");
            if (!FAULTS.contains(mode)) throw ApiException.invalid("unknown fault mode");
            long delay = q.body().containsKey("delay_ms") ? q.integer("delay_ms") : 5000;
            if (delay < 0 || delay > 30_000) throw ApiException.invalid("delay_ms must be 0..30000");
            db.exec("UPDATE fault_profiles SET mode=?, delay_ms=? WHERE bank_id=?", mode, (int) delay, bankId);
            audit(u.str("email"), "fault", bankId + " " + mode);
            return fault();
        });
        return r;
    }

    private String businessMetrics() {
        StringBuilder b = new StringBuilder("# HELP bank_operations Bank operations by outcome.\n# TYPE bank_operations gauge\n");
        for (Row o : db.query("SELECT outcome, COUNT(*) AS n FROM bank_operations GROUP BY outcome ORDER BY outcome"))
            b.append("bank_operations{bank=\"").append(bankId).append("\",outcome=\"").append(Router.esc(o.str("outcome"))).append("\"} ").append(o.num("n")).append('\n');
        return b.toString();
    }

    private interface Operation { Row run(); }

    private Row faulty(Operation op) throws InterruptedException {
        Row f = fault();
        String mode = f.str("mode");
        // OUTAGE is rejected before any work, and says so explicitly: the caller may safely fail over.
        if (mode.equals("OUTAGE")) throw new ApiException(503, "not_processed", bankId + " bank is unavailable");
        if (mode.equals("LATENCY") || mode.equals("TIMEOUT_BEFORE_COMMIT")) Thread.sleep(f.num("delay_ms"));
        Row result = op.run();
        if (mode.equals("TIMEOUT_AFTER_COMMIT")) Thread.sleep(f.num("delay_ms"));
        if (mode.equals("ERROR_AFTER_COMMIT")) throw new ApiException(500, "injected_error", "Injected failure after commit");
        return result;
    }

    private Row fault() { return db.one("SELECT bank_id,mode,delay_ms FROM fault_profiles WHERE bank_id=?", bankId); }

    private static String platformRef(String ref) {
        if (!ref.matches("pg:[A-Za-z0-9_:-]{3,100}")) throw ApiException.invalid("invalid reference");
        return ref;
    }

    private String customerTarget(String number) {
        Row a = db.one("SELECT kind FROM accounts WHERE account_number=?", number);
        if (a == null || !a.str("kind").equals("CUSTOMER")) throw ApiException.invalid("unknown destination account");
        return number;
    }

    private void service(Req q) {
        if (!Crypto.same(serviceKey, q.header("x-service-key"))) throw ApiException.unauthorized();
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
        String token = Crypto.token("bt_");
        db.exec("INSERT INTO sessions(token_hash,user_id,expires_at) VALUES(?,?::uuid, now() + interval '8 hours')",
                Crypto.sha256(token), u.str("id"));
        return Json.map("token", token, "email", email, "role", u.str("role"), "bank", bankId);
    }

    private Row user(Req q) {
        if (q.bearer() == null) throw ApiException.unauthorized();
        Row u = db.one("SELECT u.id,u.email,u.role FROM sessions s JOIN users u ON u.id=s.user_id "
                + "WHERE s.token_hash=? AND s.expires_at > now()", Crypto.sha256(q.bearer()));
        if (u == null) throw ApiException.unauthorized();
        return u;
    }

    private Row admin(Req q) {
        Row u = user(q);
        if (!u.str("role").equals("ADMIN")) throw ApiException.forbidden();
        return u;
    }

    private Row owned(Row user, String number) {
        Row a = db.one("SELECT * FROM accounts WHERE account_number=? AND owner_id=?::uuid", number, user.str("id"));
        if (a == null) throw ApiException.notFound();
        return a;
    }

    private void audit(String actor, String action, String detail) {
        db.exec("INSERT INTO audit_logs(actor,action,detail) VALUES(?,?,?)", actor, action, detail);
    }
}
