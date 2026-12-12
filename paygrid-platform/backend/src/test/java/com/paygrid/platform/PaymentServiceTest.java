package com.paygrid.platform;

import static org.junit.jupiter.api.Assertions.*;

import com.paygrid.kit.ApiException;
import com.paygrid.kit.Db;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** The payment service against a real database and a scripted fake bank. */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
class PaymentServiceTest {
    private Db db;
    private HttpServer fakeBank;
    private PaymentService payments;
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private volatile String transferReply = "SUCCEEDED";

    @BeforeEach
    void setUp() throws Exception {
        db = new Db(TestDb.create());
        db.exec("INSERT INTO merchants(id,name) VALUES('m1','Test')");
        fakeBank = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        fakeBank.createContext("/", x -> {
            String path = x.getRequestURI().getPath();
            calls.add(x.getRequestMethod() + " " + path);
            String outcome = path.endsWith("/void") ? "VOIDED" : path.equals("/internal/transfers") ? transferReply : "MISSING";
            int status = outcome.equals("ERROR") ? 500 : outcome.equals("MISSING") ? 404 : outcome.equals("OUTAGE") ? 503 : 200;
            String body = status == 503 ? "{\"error\":{\"code\":\"not_processed\"}}"
                    : "{\"outcome\":\"" + outcome + "\",\"amount_minor\":500,\"currency\":\"INR\"}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(status, bytes.length);
            x.getResponseBody().write(bytes);
            x.close();
        });
        fakeBank.start();
        String url = "http://127.0.0.1:" + fakeBank.getAddress().getPort();
        var client = new BankClient(Map.of("NOVA", url, "VERTEX", url, "ATLAS", url), "k", Duration.ofSeconds(2));
        payments = new PaymentService(db, client, new ProviderRouter(1000),
                new Risk(10_000_000, 50_000_000, 5_000_000, 20), "secret", 0, 0);
    }

    @AfterEach
    void tearDown() { fakeBank.stop(0); }

    private String create(String key) {
        return (String) payments.create("m1", key, 500, "INR", "o1", "mock_bank").get("payment_id");
    }

    private Object confirm(String id, String account) {
        return payments.confirm(id, account, "424242", "device", "IN").get("status");
    }

    private long count(String table) { return db.one("SELECT COUNT(*) AS n FROM " + table).num("n"); }

    @Test
    void idempotencyKeyReturnsTheSamePayment() {
        assertEquals(create("k1"), create("k1"));
        assertEquals(1, count("payments"));
        var e = assertThrows(ApiException.class, () -> payments.create("m1", "k1", 501, "INR", "o1", "mock_bank"));
        assertEquals(409, e.status);
    }

    @Test
    void successPostsOneBalancedJournal() {
        String id = create("k");
        assertEquals("SUCCEEDED", confirm(id, "NOVA-1001"));
        assertEquals("SUCCEEDED", confirm(id, "NOVA-1001"));
        assertEquals(1, count("journals"));
        assertEquals(1, calls.size());
    }

    @Test
    void unknownOutcomeIsFencedNotRetried() {
        transferReply = "ERROR";
        String id = create("k");
        assertEquals("PENDING_VERIFICATION", confirm(id, "RAIL-1001"));
        assertEquals(1, calls.size(), "an uncertain debit must not go to another bank");
        payments.recover();
        assertEquals("FAILED", payments.view("m1", id).get("status"));
        assertTrue(calls.get(calls.size() - 1).endsWith("/void"));
        assertEquals(0, count("journals"));
    }

    @Test
    void provenOutageFailsOverOnTheSharedRail() {
        transferReply = "OUTAGE";
        assertEquals("FAILED", confirm(create("k"), "RAIL-1001"));
        assertEquals(3, count("payment_attempts"));
    }

    @Test
    void anotherMerchantCannotReadThePayment() {
        String id = create("k");
        assertEquals(404, assertThrows(ApiException.class, () -> payments.view("m2", id)).status);
    }
}
