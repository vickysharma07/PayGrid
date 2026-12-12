package com.paygrid.bank;

import com.paygrid.kit.*;
import com.paygrid.kit.Db.Row;
import com.paygrid.kit.Db.Tx;
import java.sql.SQLException;
import java.util.*;

/**
 * Money movement. The primary key on bank_operations.reference is the single guard against
 * repeat debits: transfer, refund and void all claim the reference first, in the same transaction.
 */
public final class BankService {
    private final Db db;
    private final String bankId;
    public BankService(Db db, String bankId) { this.db = db; this.bankId = bankId; }

    public record Transfer(String reference, String type, String from, String to, long amount, String currency,
                           String approvalCode, boolean requireApproval) {}

    public Row transfer(Transfer t) {
        if (t.amount() <= 0) throw ApiException.invalid("amount must be positive");
        String hash = Crypto.sha256(String.join("|", t.type(), t.from(), t.to(), Long.toString(t.amount()), t.currency()));
        return db.tx(tx -> {
            if (!claim(tx, t.reference(), t.type(), hash, t.amount(), t.currency())) return replay(tx, t.reference(), hash);
            Row from = account(tx, t.from()), to = account(tx, t.to());
            if (from == null || to == null) return decline(tx, t.reference(), "ACCOUNT_NOT_FOUND");
            // Lock in id order so two opposite transfers cannot deadlock.
            List<Row> locked = tx.query("SELECT * FROM accounts WHERE id IN (?::uuid, ?::uuid) ORDER BY id FOR UPDATE",
                    from.str("id"), to.str("id"));
            from = pick(locked, from.str("id"));
            to = pick(locked, to.str("id"));
            tx.exec("UPDATE bank_operations SET from_account=?::uuid, to_account=?::uuid WHERE reference=?",
                    from.str("id"), to.str("id"), t.reference());
            if (from.str("id").equals(to.str("id"))) return decline(tx, t.reference(), "SAME_ACCOUNT");
            // A bank-specific account is only usable at its own bank. RAIL- accounts sit on the shared test rail.
            if (t.type().equals("PAYMENT") && !from.str("account_number").startsWith("RAIL-")
                    && !from.str("bank_id").equals(bankId)) return decline(tx, t.reference(), "INSTRUMENT_NOT_SUPPORTED");
            if (t.requireApproval() && !Crypto.same(from.str("approval_hash"),
                    Crypto.sha256(from.str("id") + ":" + t.approvalCode()))) return decline(tx, t.reference(), "NOT_AUTHORIZED");
            if (from.bool("frozen") || to.bool("frozen")) return decline(tx, t.reference(), "ACCOUNT_FROZEN");
            if (!from.str("currency").equals(t.currency()) || !to.str("currency").equals(t.currency()))
                return decline(tx, t.reference(), "CURRENCY_MISMATCH");
            if (!from.str("kind").equals("TREASURY") && from.num("balance_minor") < t.amount())
                return decline(tx, t.reference(), "INSUFFICIENT_FUNDS");
            return post(tx, t.reference(), from.str("id"), to.str("id"), t.amount(), t.currency());
        });
    }

    public Row refund(String reference, String originalReference, long amount, String currency) {
        if (amount <= 0) throw ApiException.invalid("amount must be positive");
        String hash = Crypto.sha256(String.join("|", "REFUND", originalReference, Long.toString(amount), currency));
        return db.tx(tx -> {
            // Lock the original so concurrent refunds are totalled one at a time.
            Row original = tx.one("SELECT * FROM bank_operations WHERE reference=? FOR UPDATE", originalReference);
            if (original == null || !original.str("type").equals("PAYMENT") || !original.str("outcome").equals("SUCCEEDED"))
                throw ApiException.invalid("original payment not found");
            if (!claim(tx, reference, "REFUND", hash, amount, currency)) return replay(tx, reference, hash);
            List<Row> locked = tx.query("SELECT * FROM accounts WHERE id IN (?::uuid, ?::uuid) ORDER BY id FOR UPDATE",
                    original.str("to_account"), original.str("from_account"));
            tx.exec("UPDATE bank_operations SET original_reference=?, from_account=?::uuid, to_account=?::uuid WHERE reference=?",
                    originalReference, original.str("to_account"), original.str("from_account"), reference);
            long already = tx.one("SELECT COALESCE(SUM(amount_minor),0) AS s FROM bank_operations "
                    + "WHERE original_reference=? AND type='REFUND' AND outcome='SUCCEEDED'", originalReference).num("s");
            if (!original.str("currency").equals(currency)) return decline(tx, reference, "CURRENCY_MISMATCH");
            if (amount > original.num("amount_minor") - already) return decline(tx, reference, "REFUND_EXCEEDS_PAYMENT");
            if (pick(locked, original.str("to_account")).num("balance_minor") < amount)
                return decline(tx, reference, "INSUFFICIENT_FUNDS");
            if (pick(locked, original.str("from_account")).bool("frozen")) return decline(tx, reference, "ACCOUNT_FROZEN");
            return post(tx, reference, original.str("to_account"), original.str("from_account"), amount, currency);
        });
    }

    /**
     * Fences a reference. If nothing happened under it yet, it is permanently marked VOIDED, so a late
     * transfer with the same reference can never debit. Otherwise the existing outcome is returned.
     */
    public Row voidReference(String reference) {
        return db.tx(tx -> {
            tx.exec("INSERT INTO bank_operations(reference,type,bank_id,outcome) VALUES(?,'VOID',?,'VOIDED') "
                    + "ON CONFLICT (reference) DO NOTHING", reference, bankId);
            return view(tx, reference);
        });
    }

    public Row operation(String reference) {
        Row r = db.tx(tx -> view(tx, reference));
        if (r == null) throw ApiException.notFound();
        return r;
    }

    private boolean claim(Tx tx, String reference, String type, String hash, long amount, String currency) throws SQLException {
        return tx.exec("INSERT INTO bank_operations(reference,type,bank_id,outcome,request_hash,amount_minor,currency) "
                + "VALUES(?,?,?,'IN_PROGRESS',?,?,?) ON CONFLICT (reference) DO NOTHING",
                reference, type, bankId, hash, amount, currency) == 1;
    }

    private Row replay(Tx tx, String reference, String hash) throws SQLException {
        Row op = tx.one("SELECT request_hash, outcome FROM bank_operations WHERE reference=?", reference);
        if (!op.str("outcome").equals("VOIDED") && !hash.equals(op.str("request_hash")))
            throw ApiException.conflict("reference already used with different details");
        return view(tx, reference);
    }

    private Row view(Tx tx, String reference) throws SQLException {
        return tx.one("SELECT reference,type,bank_id,outcome,decline_code,amount_minor,currency,original_reference,created_at "
                + "FROM bank_operations WHERE reference=?", reference);
    }

    private Row decline(Tx tx, String reference, String code) throws SQLException {
        tx.exec("UPDATE bank_operations SET outcome='DECLINED', decline_code=? WHERE reference=?", code, reference);
        return view(tx, reference);
    }

    private Row post(Tx tx, String reference, String from, String to, long amount, String currency) throws SQLException {
        tx.exec("UPDATE accounts SET balance_minor = balance_minor - ?, version = version + 1 WHERE id=?::uuid", amount, from);
        tx.exec("UPDATE accounts SET balance_minor = balance_minor + ?, version = version + 1 WHERE id=?::uuid", amount, to);
        String journal = UUID.randomUUID().toString();
        tx.exec("INSERT INTO journals(id,reference) VALUES(?::uuid,?)", journal, reference);
        tx.exec("INSERT INTO ledger_entries(journal_id,account_id,direction,amount_minor,currency) "
                + "VALUES(?::uuid,?::uuid,'D',?,?),(?::uuid,?::uuid,'C',?,?)",
                journal, from, amount, currency, journal, to, amount, currency);
        tx.exec("UPDATE bank_operations SET outcome='SUCCEEDED' WHERE reference=?", reference);
        return view(tx, reference);
    }

    private static Row account(Tx tx, String number) throws SQLException {
        return tx.one("SELECT id FROM accounts WHERE account_number=?", number);
    }

    private static Row pick(List<Row> rows, String id) {
        return rows.stream().filter(r -> r.str("id").equals(id)).findFirst().orElseThrow();
    }
}
