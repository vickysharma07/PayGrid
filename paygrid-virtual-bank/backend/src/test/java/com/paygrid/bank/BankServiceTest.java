package com.paygrid.bank;

import static org.junit.jupiter.api.Assertions.*;

import com.paygrid.kit.ApiException;
import com.paygrid.kit.Db;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
class BankServiceTest {
    private Db db;
    private BankService bank;

    @BeforeEach
    void setUp() throws Exception {
        db = new Db(TestDb.create());
        bank = new BankService(db, "NOVA");
        account("TREASURY", "TREASURY", "SYSTEM");
        account("PG-CLEARING", "CLEARING", "SYSTEM");
        account("NOVA-A", "CUSTOMER", "NOVA");
        account("ATLS-B", "CUSTOMER", "ATLAS");
        move("fund", "FUNDING", "TREASURY", "NOVA-A", 1000);
    }

    private void account(String number, String kind, String bankId) {
        db.exec("INSERT INTO accounts(id,account_number,bank_id,kind,currency) VALUES(?::uuid,?,?,?,'INR')",
                UUID.randomUUID().toString(), number, bankId, kind);
    }

    private Db.Row move(String ref, String type, String from, String to, long amount) {
        return bank.transfer(new BankService.Transfer(ref, type, from, to, amount, "INR", null, false));
    }

    private Db.Row pay(String ref, long amount) { return move(ref, "PAYMENT", "NOVA-A", "PG-CLEARING", amount); }

    private long balance(String number) {
        return db.one("SELECT balance_minor FROM accounts WHERE account_number=?", number).num("balance_minor");
    }

    @Test
    void sameReferenceDebitsOnce() {
        assertEquals("SUCCEEDED", pay("pg:1", 300).str("outcome"));
        assertEquals("SUCCEEDED", pay("pg:1", 300).str("outcome"));
        assertEquals(700, balance("NOVA-A"));
    }

    @Test
    void reusedReferenceWithOtherAmountIsRejected() {
        pay("pg:1", 300);
        assertEquals(409, assertThrows(ApiException.class, () -> pay("pg:1", 301)).status);
    }

    @Test
    void concurrentDebitsNeverOverdraw() throws Exception {
        var pool = Executors.newFixedThreadPool(10);
        try {
            var jobs = IntStream.range(0, 10).<java.util.concurrent.Callable<String>>mapToObj(
                    i -> () -> pay("pg:c" + i, 300).str("outcome")).toList();
            long ok = 0;
            for (var f : pool.invokeAll(jobs)) if (f.get().equals("SUCCEEDED")) ok++;
            assertEquals(3, ok);
            assertEquals(100, balance("NOVA-A"));
        } finally {
            pool.shutdown();
        }
    }

    @Test
    void voidedReferenceCanNeverDebit() {
        assertEquals("VOIDED", bank.voidReference("pg:late").str("outcome"));
        assertEquals("VOIDED", pay("pg:late", 300).str("outcome"));
        assertEquals(1000, balance("NOVA-A"));
    }

    @Test
    void refundsCannotExceedThePayment() {
        pay("pg:1", 300);
        assertEquals("SUCCEEDED", bank.refund("pg:r1", "pg:1", 200, "INR").str("outcome"));
        assertEquals("REFUND_EXCEEDS_PAYMENT", bank.refund("pg:r2", "pg:1", 101, "INR").str("decline_code"));
        assertEquals(900, balance("NOVA-A"));
    }

    @Test
    void frozenAccountIsDeclined() {
        db.exec("UPDATE accounts SET frozen=true WHERE account_number='NOVA-A'");
        assertEquals("ACCOUNT_FROZEN", pay("pg:1", 300).str("decline_code"));
    }

    @Test
    void anotherBanksAccountCannotBeCharged() {
        move("fund2", "FUNDING", "TREASURY", "ATLS-B", 500);
        assertEquals("INSTRUMENT_NOT_SUPPORTED", move("pg:x", "PAYMENT", "ATLS-B", "PG-CLEARING", 100).str("decline_code"));
    }

    @Test
    void postedEntriesAreImmutable() {
        for (String sql : List.of("UPDATE ledger_entries SET amount_minor=1", "DELETE FROM journals"))
            assertThrows(IllegalStateException.class, () -> db.exec(sql));
    }
}
