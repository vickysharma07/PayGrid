package com.paygrid.platform;

import static org.junit.jupiter.api.Assertions.*;

import com.paygrid.kit.ApiException;
import com.paygrid.kit.Crypto;
import com.paygrid.kit.Json;
import com.paygrid.kit.LoginGuard;
import com.paygrid.kit.Req;
import com.paygrid.kit.Router;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Shared kit: login lockout, encryption at rest, response headers, metrics. No database needed. */
class KitTest {
    @Test
    void fiveFailuresLockOnlyThatKey() {
        var guard = new LoginGuard(5, 60_000, 60_000);
        for (int i = 0; i < 4; i++) { guard.check("a|1"); guard.failure("a|1"); }
        guard.check("a|1");
        guard.failure("a|1");
        assertEquals(429, assertThrows(ApiException.class, () -> guard.check("a|1")).status);
        guard.check("a|2");
        guard.check("b|1");
    }

    @Test
    void successClearsTheFailureCountAndLocksExpire() throws Exception {
        var guard = new LoginGuard(2, 60_000, 50);
        guard.failure("k");
        guard.success("k");
        guard.failure("k");
        guard.check("k");
        guard.failure("k");
        assertThrows(ApiException.class, () -> guard.check("k"));
        Thread.sleep(80);
        guard.check("k");
    }

    @Test
    void secretsRoundTripAndTamperingIsDetected() {
        String stored = Crypto.encrypt("key-1", "whsec_abc");
        assertTrue(stored.startsWith("enc:v1:"));
        assertNotEquals(stored, Crypto.encrypt("key-1", "whsec_abc"));
        assertEquals("whsec_abc", Crypto.decrypt("key-1", stored));
        assertThrows(IllegalStateException.class, () -> Crypto.decrypt("key-2", stored));
        String[] p = stored.split(":");
        String flipped = "enc:v1:" + p[2] + ":" + (p[3].charAt(0) == 'A' ? "B" : "A") + p[3].substring(1);
        assertThrows(IllegalStateException.class, () -> Crypto.decrypt("key-1", flipped));
        assertEquals("plain-legacy-value", Crypto.decrypt("key-1", "plain-legacy-value"));
    }

    @Test
    void unknownAccountsFailTheSameWayAsWrongPasswords() {
        String hash = Crypto.hashPassword("right-password");
        assertTrue(Crypto.verify("right-password", hash));
        assertFalse(Crypto.verify("wrong-password", hash));
        assertFalse(Crypto.verify("anything", null));
    }

    private static Req get(String path, String... headers) {
        Map<String, String> h = new java.util.HashMap<>();
        for (int i = 0; i < headers.length; i += 2) h.put(headers[i], headers[i + 1]);
        return new Req("GET", path, Map.of(), h, "", "127.0.0.1");
    }

    @Test
    void responsesCarrySecurityHeadersAndAnErrorEnvelope() {
        var router = new Router("http://localhost:5173", 1000);
        var res = router.handle(get("/nope"));
        assertEquals(404, res.status());
        assertEquals("nosniff", res.headers().get("X-Content-Type-Options"));
        assertTrue(res.headers().get("Content-Security-Policy").contains("frame-ancestors 'none'"));
        var error = (Map<?, ?>) Json.read(res.body()).get("error");
        assertEquals("not_found", error.get("code"));
        assertNotNull(error.get("correlation_id"));
    }

    @Test
    void corsOnlyAllowsListedOrigins() {
        var router = new Router("http://localhost:5173", 1000);
        assertEquals("http://localhost:5173", router.handle(get("/x", "origin", "http://localhost:5173")).headers().get("Access-Control-Allow-Origin"));
        assertNull(router.handle(get("/x", "origin", "https://evil.example")).headers().get("Access-Control-Allow-Origin"));
    }

    @Test
    void metricsNeedTheTokenAndCountRequests() {
        var router = new Router("http://localhost:5173", 1000).metrics("test", "tok", () -> "extra_metric 1\n");
        router.get("/hello/{n}", q -> Json.map("n", q.param("n")));
        router.handle(get("/hello/7"));
        assertEquals(401, router.handle(get("/metrics")).status());
        var ok = router.handle(get("/metrics", "authorization", "Bearer tok"));
        assertEquals(200, ok.status());
        assertTrue(ok.headers().get("Content-Type").startsWith("text/plain"));
        assertTrue(ok.body().contains("http_requests_total{service=\"test\",method=\"GET\",route=\"/hello/{n}\",status=\"200\"} 1"), ok.body());
        assertTrue(ok.body().contains("extra_metric 1"));
        assertTrue(router.routes().containsAll(java.util.List.of("GET /hello/{n}", "GET /metrics", "GET /health")));
    }

    @Test
    void rawBodiesKeepTheirContentType() {
        var router = new Router("http://localhost:5173", 1000);
        router.get("/csv", q -> new Router.Raw("text/csv", "a,b"));
        var res = router.handle(get("/csv"));
        assertEquals("text/csv", res.headers().get("Content-Type"));
        assertEquals("a,b", res.body());
    }

    @Test
    void rateLimitReturns429ButHealthStaysUp() {
        var router = new Router("http://localhost:5173", 3);
        router.get("/x", q -> Json.map("ok", true));
        int limited = 0;
        for (int i = 0; i < 10; i++) if (router.handle(get("/x")).status() == 429) limited++;
        assertTrue(limited > 0);
        assertEquals(200, router.handle(get("/health")).status());
    }
}
