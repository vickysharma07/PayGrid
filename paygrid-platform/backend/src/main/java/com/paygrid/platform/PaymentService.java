package com.paygrid.platform;

import com.paygrid.kit.*;
import com.paygrid.kit.Db.Row;
import com.paygrid.kit.Db.Tx;
import com.paygrid.platform.BankClient.Outcome;
import com.paygrid.platform.BankClient.Result;
import java.sql.SQLException;
import java.util.*;

/**
 * Payment state machine. Rules that keep money safe:
 * the attempt is committed before the bank is called; no network call runs inside a transaction;
 * failover happens only after proof that no debit occurred; every transition checks the current status.
 */
final class PaymentService {
    private static final Map<String, Set<String>> TRANSITIONS = Map.of(
            "CREATED", Set.of("PROCESSING", "BLOCKED", "REVIEW_REQUIRED", "CANCELLED"),
            "PROCESSING", Set.of("SUCCEEDED", "FAILED", "PENDING_VERIFICATION"),
            "PENDING_VERIFICATION", Set.of("SUCCEEDED", "FAILED"),
            "REVIEW_REQUIRED", Set.of("CREATED", "BLOCKED"));

    private final Db db;
    private final BankClient bank;
    private final ProviderRouter router;
    private final Risk risk;
    private final String sessionSecret;
    private final long recoveryDelayMillis, staleMillis;

    PaymentService(Db db, BankClient bank, ProviderRouter router, Risk risk, String sessionSecret,
                   long recoveryDelayMillis, long staleMillis) {
        this.db = db;
        this.bank = bank;
        this.router = router;
        this.risk = risk;
        this.sessionSecret = sessionSecret;
        this.recoveryDelayMillis = recoveryDelayMillis;
        this.staleMillis = staleMillis;
    }

    static boolean allowed(String from, String to) { return TRANSITIONS.getOrDefault(from, Set.of()).contains(to); }

    static long fee(long amount, long bps) { return Math.multiplyExact(amount, bps) / 10_000; }

    /** Unguessable, per-payment checkout token. Derived, so an idempotent replay returns the same one. */
    String sessionId(String paymentId) { return "cs_" + paymentId + "_" + Crypto.hmac(sessionSecret, paymentId).substring(0, 40); }

    String paymentForSession(String session) {
        if (session != null && session.startsWith("cs_pay_") && session.lastIndexOf('_') > 3) {
            String id = session.substring(3, session.lastIndexOf('_'));
            if (Crypto.same(sessionId(id), session)) return id;
        }
        throw ApiException.unauthorized();
    }

    Map<String, Object> create(String merchantId, String idemKey, long amount, String currency, String orderId, String method) {
        if (idemKey == null || !idemKey.matches("[A-Za-z0-9_:.-]{1,100}")) throw ApiException.invalid("Idempotency-Key header is required");
        if (!currency.equals("INR")) throw ApiException.invalid("only INR is supported");
        if (!method.equals("mock_bank")) throw ApiException.invalid("only mock_bank is supported");
        String hash = Crypto.sha256(amount + "|" + currency + "|" + orderId + "|" + method);
        String id = "pay_" + Crypto.token("").substring(0, 24);
        String existing = db.tx(tx -> {
            String found = claim(tx, merchantId, "create_payment", idemKey, hash, id);
            if (found != null) return found;
            tx.exec("INSERT INTO payments(id,merchant_id,order_id,amount_minor,currency,payment_method,status,expires_at) "
                    + "VALUES(?,?,?,?,?,?,'CREATED', now() + interval '30 minutes')", id, merchantId, orderId, amount, currency, method);
            event(tx, id, "payment.created", null);
            return id;
        });
        return view(merchantId, existing);
    }

    /** Returns null if this request now owns the key, else the resource it created earlier. */
    static String claim(Tx tx, String merchantId, String operation, String key, String hash, String resourceId) throws SQLException {
        // A concurrent insert of the same key blocks here until the first transaction commits.
        if (tx.exec("INSERT INTO idempotency_records(merchant_id,operation,idem_key,request_hash,resource_id) "
                + "VALUES(?,?,?,?,?) ON CONFLICT DO NOTHING", merchantId, operation, key, hash, resourceId) == 1) return null;
        Row r = tx.one("SELECT request_hash,resource_id FROM idempotency_records WHERE merchant_id=? AND operation=? AND idem_key=?",
                merchantId, operation, key);
        if (!r.str("request_hash").equals(hash)) throw ApiException.conflict("Idempotency-Key reused with a different request");
        return r.str("resource_id");
    }

    Map<String, Object> view(String merchantId, String id) {
        Row p = db.one("SELECT * FROM payments WHERE id=? AND merchant_id=?", id, merchantId);
        if (p == null) throw ApiException.notFound();
        return present(p);
    }

    Map<String, Object> present(Row p) {
        long refunded = p.num("refunded_minor");
        return Json.map("payment_id", p.str("id"), "session_id", sessionId(p.str("id")), "order_id", p.str("order_id"),
                "status", p.str("status"), "amount_minor", p.num("amount_minor"), "currency", p.str("currency"),
                "provider", p.str("provider"), "failure_code", p.str("failure_code"), "refunded_minor", refunded,
                "refund_status", refunded == 0 ? "NONE" : refunded == p.num("amount_minor") ? "FULL" : "PARTIAL",
                "instrument_last4", p.str("instrument_last4"), "created_at", p.str("created_at"));
    }

    Map<String, Object> confirm(String paymentId, String account, String approvalCode, String device, String country) {
        if (!account.matches("(NOVA|VRTX|ATLS|RAIL)-[A-Z0-9]{4,20}")) throw ApiException.invalid("unknown account number format");
        String instrument = Crypto.sha256(account);
        List<String> candidates = new ArrayList<>();
        boolean proceed = db.tx(tx -> {
            Row p = lock(tx, paymentId);
            if (!p.str("status").equals("CREATED")) return false; // already handled: just report the state
            if (p.time("expires_at").isBefore(java.time.Instant.now())) {
                transition(tx, p, "CANCELLED", "SESSION_EXPIRED");
                return false;
            }
            Risk.Decision d = risk.assess(tx, p.str("merchant_id"), p.num("amount_minor"), instrument, device, country);
            if (p.bool("risk_override")) d = new Risk.Decision("ALLOW", "MANUAL_APPROVAL");
            tx.exec("INSERT INTO risk_decisions(payment_id,merchant_id,decision,reasons,instrument_hash,device_id) VALUES(?,?,?,?,?,?)",
                    paymentId, p.str("merchant_id"), d.decision(), d.reasons(), instrument, device);
            tx.exec("UPDATE payments SET instrument_hash=?, instrument_last4=? WHERE id=?",
                    instrument, account.substring(account.length() - 4), paymentId);
            if (!d.decision().equals("ALLOW")) {
                transition(tx, p, d.decision().equals("BLOCK") ? "BLOCKED" : "REVIEW_REQUIRED", d.reasons());
                return false;
            }
            Row m = tx.one("SELECT * FROM merchants WHERE id=?", p.str("merchant_id"));
            candidates.addAll(router.rank(ProviderRouter.eligible(account, Arrays.asList(m.str("providers").split(","))),
                    m.num("w_success"), m.num("w_fee"), m.num("w_latency")));
            transition(tx, p, "PROCESSING", null);
            return true;
        });
        if (proceed) execute(paymentId, account, approvalCode, candidates);
        Row p = db.one("SELECT * FROM payments WHERE id=?", paymentId);
        return present(p);
    }

    private void execute(String paymentId, String account, String approvalCode, List<String> candidates) {
        int attempt = 0;
        String lastError = "NO_ELIGIBLE_PROVIDER";
        for (String provider : candidates) {
            if (!router.acquire(provider)) continue;
            String reference = "pg:" + paymentId + ":a" + (++attempt);
            Row payment = db.tx(tx -> {
                Row p = lock(tx, paymentId);
                if (!p.str("status").equals("PROCESSING")) return null; // recovery already resolved it
                tx.exec("INSERT INTO payment_attempts(reference,payment_id,provider,status) VALUES(?,?,?,'STARTED')",
                        reference, paymentId, provider);
                tx.exec("UPDATE payments SET provider=?, provider_reference=?, updated_at=now() WHERE id=?",
                        provider, reference, paymentId);
                event(tx, paymentId, "attempt.started", provider);
                return p;
            });
            if (payment == null) { router.record(provider, true, 0); return; }
            long start = System.currentTimeMillis();
            Result result = bank.transfer(provider, reference, account, approvalCode,
                    payment.num("amount_minor"), payment.str("currency"));
            long took = System.currentTimeMillis() - start;
            boolean healthy = result.outcome() != Outcome.UNKNOWN && result.outcome() != Outcome.NOT_PROCESSED;
            router.record(provider, healthy, took);
            db.exec("UPDATE payment_attempts SET status=?, error=?, latency_ms=? WHERE reference=? AND status='STARTED'",
                    result.outcome().name(), result.code(), took, reference);
            switch (result.outcome()) {
                case SUCCEEDED -> { succeed(paymentId); return; }
                case DECLINED -> { fail(paymentId, result.code()); return; } // a business decline is never retried elsewhere
                case VOIDED -> { fail(paymentId, "NOT_DEBITED"); return; }
                case NOT_PROCESSED -> lastError = "PROVIDER_UNAVAILABLE"; // proven no debit: try the next provider
                default -> {
                    db.tx(tx -> {
                        Row p = lock(tx, paymentId);
                        if (p.str("status").equals("PROCESSING")) transition(tx, p, "PENDING_VERIFICATION", result.code());
                        return null;
                    });
                    return;
                }
            }
        }
        fail(paymentId, lastError);
    }

    /** Resolves payments whose outcome is unknown, including ones abandoned by a crash. */
    void recover() {
        List<Row> stuck = db.query("SELECT id,provider,provider_reference,status FROM payments WHERE "
                + "(status='PENDING_VERIFICATION' AND updated_at < now() - (? * interval '1 millisecond')) OR "
                + "(status='PROCESSING' AND updated_at < now() - (? * interval '1 millisecond')) ORDER BY updated_at LIMIT 50",
                recoveryDelayMillis, staleMillis);
        for (Row p : stuck) {
            String id = p.str("id"), reference = p.str("provider_reference");
            if (reference == null) { fail(id, "NOT_DEBITED"); continue; } // no attempt was ever sent
            Result r = bank.status(p.str("provider"), reference);
            if (r.outcome() == Outcome.NOT_FOUND) r = bank.voidReference(p.str("provider"), reference);
            switch (r.outcome()) {
                case SUCCEEDED -> { attemptStatus(reference, "SUCCEEDED"); succeed(id); }
                case DECLINED -> { attemptStatus(reference, "DECLINED"); fail(id, r.code()); }
                case VOIDED -> { attemptStatus(reference, "VOIDED"); fail(id, "NOT_DEBITED"); }
                default -> db.exec("UPDATE payments SET updated_at=now() WHERE id=?", id); // bank unreachable: stay pending
            }
        }
    }

    private void attemptStatus(String reference, String status) {
        db.exec("UPDATE payment_attempts SET status=? WHERE reference=?", status, reference);
    }

    /** State, journal and outbox event commit together, or not at all. */
    private void succeed(String paymentId) {
        db.tx(tx -> {
            Row p = lock(tx, paymentId);
            if (!allowed(p.str("status"), "SUCCEEDED")) return null;
            long amount = p.num("amount_minor");
            long fee = fee(amount, tx.one("SELECT fee_bps FROM merchants WHERE id=?", p.str("merchant_id")).num("fee_bps"));
            tx.exec("UPDATE payments SET fee_minor=? WHERE id=?", fee, paymentId);
            transition(tx, p, "SUCCEEDED", null);
            Ledger.post(tx, p.str("merchant_id"), "PAYMENT", paymentId, p.str("currency"),
                    new Ledger.Line("PROCESSOR_CLEARING", "D", amount),
                    new Ledger.Line("MERCHANT_PAYABLE", "C", amount - fee),
                    new Ledger.Line("FEE_REVENUE", "C", fee));
            outbox(tx, p.str("merchant_id"), "payment.succeeded", Json.map("payment_id", paymentId,
                    "order_id", p.str("order_id"), "amount_minor", amount, "currency", p.str("currency"), "status", "SUCCEEDED"));
            return null;
        });
    }

    private void fail(String paymentId, String code) {
        db.tx(tx -> {
            Row p = lock(tx, paymentId);
            if (!allowed(p.str("status"), "FAILED")) return null;
            transition(tx, p, "FAILED", code);
            outbox(tx, p.str("merchant_id"), "payment.failed", Json.map("payment_id", paymentId, "order_id", p.str("order_id"),
                    "amount_minor", p.num("amount_minor"), "currency", p.str("currency"), "status", "FAILED"));
            return null;
        });
    }

    static Row lock(Tx tx, String paymentId) throws SQLException {
        Row p = tx.one("SELECT * FROM payments WHERE id=? FOR UPDATE", paymentId);
        if (p == null) throw ApiException.notFound();
        return p;
    }

    static void transition(Tx tx, Row p, String to, String reason) throws SQLException {
        String from = p.str("status");
        if (!allowed(from, to)) throw ApiException.conflict("cannot move payment from " + from + " to " + to);
        String failure = to.equals("SUCCEEDED") || to.equals("PROCESSING") || to.equals("CREATED") ? null : reason;
        if (tx.exec("UPDATE payments SET status=?, failure_code=?, version=version+1, updated_at=now() WHERE id=? AND version=?",
                to, failure, p.str("id"), p.num("version")) != 1) throw ApiException.conflict("payment changed concurrently");
        event(tx, p.str("id"), "payment." + to.toLowerCase(), reason);
        p.put("status", to);
        p.put("version", p.num("version") + 1);
    }

    static void event(Tx tx, String paymentId, String type, String detail) throws SQLException {
        tx.exec("INSERT INTO payment_events(payment_id,type,detail) VALUES(?,?,?)", paymentId, type, detail);
    }

    static void outbox(Tx tx, String merchantId, String type, Map<String, Object> data) throws SQLException {
        String id = "evt_" + Crypto.token("").substring(0, 24);
        tx.exec("INSERT INTO outbox_events(id,merchant_id,type,payload) VALUES(?,?,?,?)", id, merchantId, type,
                Json.write(Json.map("id", id, "type", type, "data", data)));
    }
}
