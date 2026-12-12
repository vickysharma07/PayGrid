package com.paygrid.store;

import static org.junit.jupiter.api.Assertions.*;

import com.paygrid.kit.Crypto;
import com.paygrid.kit.Req;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

class WebhookSecurityTest {
    private static final String BODY = "{\"id\":\"evt_1\",\"type\":\"payment.succeeded\",\"data\":{}}";

    private static int send(StoreApp app, String signature) {
        return app.router().handle(new Req("POST", "/webhooks/paygrid", Map.of(),
                signature == null ? Map.of() : Map.of("paygrid-signature", signature), BODY, "test")).status();
    }

    private static String sign(long time, String secret) {
        return "t=" + time + ",v1=" + Crypto.hmac(secret, time + "." + BODY);
    }

    @Test
    void missingForgedAndReplayedSignaturesAreRejected() {
        StoreApp app = new StoreApp(null, k -> k.equals("SEED_WEBHOOK_SECRET") ? "s3cret" : null);
        long now = System.currentTimeMillis() / 1000;
        assertEquals(401, send(app, null));
        assertEquals(401, send(app, sign(now, "wrong")));
        assertEquals(401, send(app, sign(now - 3600, "s3cret")));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
    void validEventIsAcceptedOnce() throws Exception {
        StoreApp app = new StoreApp(TestDb.create(), k -> k.equals("SEED_WEBHOOK_SECRET") ? "s3cret" : null);
        String signature = sign(System.currentTimeMillis() / 1000, "s3cret");
        assertEquals(200, send(app, signature));
        assertEquals(200, send(app, signature));
    }
}
