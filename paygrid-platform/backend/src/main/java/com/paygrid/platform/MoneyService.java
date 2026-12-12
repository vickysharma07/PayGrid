package com.paygrid.platform;

import com.paygrid.kit.*;
import com.paygrid.kit.Db.Row;
import com.paygrid.platform.BankClient.Outcome;
import com.paygrid.platform.BankClient.Result;
import java.util.*;

/** Refunds, settlements and reconciliation. */
final class MoneyService {
    private final Db db;
    private final BankClient bank;
    private final long recoveryDelayMillis;

    MoneyService(Db db, BankClient bank, long recoveryDelayMillis) {
        this.db = db;
        this.bank = bank;
        this.recoveryDelayMillis = recoveryDelayMillis;
    }

    Row refund(String merchantId, String idemKey, String paymentId, long amount) {
        if (idemKey == null || !idemKey.matches("[A-Za-z0-9_:.-]{1,100}")) throw ApiException.invalid("Idempotency-Key header is required");
        String id = "re_" + Crypto.token("").substring(0, 24);
        String[] owner = new String[1];
        boolean fresh = db.tx(tx -> {
            String found = PaymentService.claim(tx, merchantId, "refund", idemKey, Crypto.sha256(paymentId + "|" + amount), id);
            if (found != null) { owner[0] = found; return false; }
            // Merchant lock is shared with settlement, so both cannot spend the same payable funds.
            tx.one("SELECT id FROM merchants WHERE id=? FOR UPDATE", merchantId);
            Row p = tx.one("SELECT * FROM payments WHERE id=? AND merchant_id=? FOR UPDATE", paymentId, merchantId);
            if (p == null) throw ApiException.notFound();
            if (!p.str("status").equals("SUCCEEDED")) throw ApiException.invalid("only successful payments can be refunded");
            Row prior = tx.one("SELECT COALESCE(SUM(amount_minor),0) AS a, COALESCE(SUM(fee_minor),0) AS f FROM refunds "
                    + "WHERE payment_id=? AND status <> 'FAILED'", paymentId);
            long total = Math.addExact(prior.num("a"), amount);
            if (total > p.num("amount_minor")) throw ApiException.invalid("refund exceeds the captured amount");
            // Fee policy: the platform fee is returned in proportion to the amount refunded.
            long feeShare = Math.max(0, Math.multiplyExact(p.num("fee_minor"), total) / p.num("amount_minor") - prior.num("f"));
            if (Ledger.available(tx, merchantId) < amount - feeShare)
                throw ApiException.invalid("insufficient merchant balance (already settled)");
            tx.exec("INSERT INTO refunds(id,merchant_id,payment_id,amount_minor,fee_minor,currency,status,provider,reference) "
                    + "VALUES(?,?,?,?,?,?,'PENDING',?,?)", id, merchantId, paymentId, amount, feeShare, p.str("currency"),
                    p.str("provider"), "pg:" + id);
            PaymentService.event(tx, paymentId, "refund.requested", id);
            return true;
        });
        if (!fresh) return view(merchantId, owner[0]);
        Row r = db.one("SELECT r.*, p.provider_reference FROM refunds r JOIN payments p ON p.id=r.payment_id WHERE r.id=?", id);
        apply(r, bank.refund(r.str("provider"), r.str("reference"), r.str("provider_reference"), amount, r.str("currency")));
        return view(merchantId, id);
    }

    private void apply(Row refund, Result result) {
        String id = refund.str("id");
        switch (result.outcome()) {
            case SUCCEEDED -> db.tx(tx -> {
                Row p = PaymentService.lock(tx, refund.str("payment_id"));
                if (tx.exec("UPDATE refunds SET status='SUCCEEDED', updated_at=now() WHERE id=? AND status IN ('PENDING','UNKNOWN')", id) != 1)
                    return null;
                long amount = refund.num("amount_minor"), fee = refund.num("fee_minor");
                tx.exec("UPDATE payments SET refunded_minor = refunded_minor + ?, updated_at=now() WHERE id=?", amount, p.str("id"));
                Ledger.post(tx, refund.str("merchant_id"), "REFUND", id, refund.str("currency"),
                        new Ledger.Line("MERCHANT_PAYABLE", "D", amount - fee),
                        new Ledger.Line("FEE_REVENUE", "D", fee),
                        new Ledger.Line("PROCESSOR_CLEARING", "C", amount));
                PaymentService.event(tx, p.str("id"), "refund.succeeded", id);
                PaymentService.outbox(tx, refund.str("merchant_id"), "refund.succeeded", Json.map("refund_id", id,
                        "payment_id", p.str("id"), "order_id", p.str("order_id"), "amount_minor", amount, "currency", refund.str("currency")));
                return null;
            });
            case DECLINED, VOIDED, NOT_PROCESSED -> db.exec("UPDATE refunds SET status='FAILED', failure_code=?, updated_at=now() "
                    + "WHERE id=? AND status IN ('PENDING','UNKNOWN')", result.code(), id);
            default -> db.exec("UPDATE refunds SET status='UNKNOWN', updated_at=now() WHERE id=? AND status IN ('PENDING','UNKNOWN')", id);
        }
    }

    void recover() {
        for (Row r : db.query("SELECT r.*, p.provider_reference FROM refunds r JOIN payments p ON p.id=r.payment_id "
                + "WHERE (r.status='UNKNOWN' AND r.updated_at < now() - (? * interval '1 millisecond')) "
                + "OR (r.status='PENDING' AND r.updated_at < now() - interval '30 seconds') LIMIT 50", recoveryDelayMillis)) {
            Result res = bank.status(r.str("provider"), r.str("reference"));
            if (res.outcome() == Outcome.NOT_FOUND) res = bank.voidReference(r.str("provider"), r.str("reference"));
            apply(r, res);
        }
    }

    Row view(String merchantId, String id) {
        Row r = db.one("SELECT id AS refund_id,payment_id,amount_minor,currency,status,failure_code,created_at FROM refunds "
                + "WHERE id=? AND merchant_id=?", id, merchantId);
        if (r == null) throw ApiException.notFound();
        return r;
    }

    Map<String, Object> balance(String merchantId) {
        return db.tx(tx -> Json.map("currency", "INR", "payable_minor", Ledger.payable(tx, merchantId),
                "available_minor", Ledger.available(tx, merchantId)));
    }

    Map<String, Object> settle(String merchantId) {
        return db.tx(tx -> {
            tx.one("SELECT id FROM merchants WHERE id=? FOR UPDATE", merchantId);
            long amount = Ledger.available(tx, merchantId);
            if (amount <= 0) throw ApiException.invalid("nothing available to settle");
            String id = "stl_" + Crypto.token("").substring(0, 24);
            tx.exec("INSERT INTO settlements(id,merchant_id,amount_minor,currency) VALUES(?,?,?,'INR')", id, merchantId, amount);
            Ledger.post(tx, merchantId, "SETTLEMENT", id, "INR",
                    new Ledger.Line("MERCHANT_PAYABLE", "D", amount), new Ledger.Line("PROCESSOR_CLEARING", "C", amount));
            return Json.map("settlement_id", id, "amount_minor", amount, "currency", "INR", "simulated", true);
        });
    }

    /** Compares platform records with the bank. Only reports; financial history is never rewritten. */
    Map<String, Object> reconcile() {
        String run = "rec_" + Crypto.token("").substring(0, 20);
        List<Row> records = db.query("SELECT provider, provider_reference AS reference, amount_minor, currency, status FROM payments "
                + "WHERE status IN ('SUCCEEDED','FAILED') AND provider_reference IS NOT NULL "
                + "UNION ALL SELECT provider, reference, amount_minor, currency, status FROM refunds WHERE status IN ('SUCCEEDED','FAILED')");
        List<String[]> issues = new ArrayList<>();
        for (Row row : records) {
            Result r = bank.status(row.str("provider"), row.str("reference"));
            String expected = row.str("status") + " " + row.num("amount_minor") + " " + row.str("currency");
            String actual = r.outcome() + " " + r.amount() + " " + r.currency();
            boolean ok = row.str("status").equals("SUCCEEDED");
            String issue = null;
            if (r.outcome() == Outcome.UNKNOWN || r.outcome() == Outcome.NOT_PROCESSED) issue = "UNVERIFIABLE";
            else if (ok && r.outcome() != Outcome.SUCCEEDED) issue = "MISSING_AT_BANK";
            else if (!ok && r.outcome() == Outcome.SUCCEEDED) issue = "BANK_DEBITED_BUT_FAILED";
            else if (ok && r.amount() != row.num("amount_minor")) issue = "AMOUNT_MISMATCH";
            else if (ok && !row.str("currency").equals(r.currency())) issue = "CURRENCY_MISMATCH";
            if (issue != null) issues.add(new String[] {row.str("reference"), issue, expected, actual});
        }
        db.tx(tx -> {
            tx.exec("INSERT INTO reconciliation_runs(id,checked,mismatches) VALUES(?,?,?)", run, records.size(), issues.size());
            for (String[] i : issues)
                tx.exec("INSERT INTO reconciliation_items(run_id,reference,issue,expected,actual) VALUES(?,?,?,?,?)",
                        run, i[0], i[1], i[2], i[3]);
            return null;
        });
        return Json.map("run_id", run, "checked", records.size(), "mismatches", issues.size());
    }
}
