package com.paygrid.platform;

import static org.junit.jupiter.api.Assertions.*;

import com.paygrid.kit.ApiException;
import com.paygrid.kit.Crypto;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Pure rules: no database or network. */
class PaymentRulesTest {
    @Test
    void finishedPaymentsCannotChange() {
        assertTrue(PaymentService.allowed("CREATED", "PROCESSING"));
        assertTrue(PaymentService.allowed("PENDING_VERIFICATION", "SUCCEEDED"));
        assertFalse(PaymentService.allowed("SUCCEEDED", "FAILED"));
        assertFalse(PaymentService.allowed("FAILED", "SUCCEEDED"));
        assertFalse(PaymentService.allowed("CREATED", "SUCCEEDED"));
    }

    @Test
    void feeRoundsDownAndNeverOverflowsSilently() {
        assertEquals(4998, PaymentService.fee(249900, 200));
        assertEquals(0, PaymentService.fee(49, 200));
        assertThrows(ArithmeticException.class, () -> PaymentService.fee(Long.MAX_VALUE, 200));
    }

    @Test
    void onlyRailAccountsCanUseSeveralBanks() {
        var all = ProviderRouter.PROVIDERS;
        assertEquals(List.of("NOVA"), ProviderRouter.eligible("NOVA-1001", all));
        assertEquals(all, ProviderRouter.eligible("RAIL-1001", all));
        assertEquals(List.of(), ProviderRouter.eligible("VRTX-1001", List.of("NOVA")));
    }

    @Test
    void circuitOpensAfterThreeFailures() {
        var router = new ProviderRouter(60_000);
        for (int i = 0; i < 3; i++) router.record("NOVA", false, 10);
        assertFalse(router.acquire("NOVA"));
        assertEquals(List.of("VERTEX"), router.rank(List.of("NOVA", "VERTEX"), 60, 25, 15));
    }

    @Test
    void webhookUrlsToPrivateAddressesAreRejected() {
        var hooks = new Webhooks(null, "store");
        hooks.validate("http://store:8090/webhooks/paygrid");
        for (String url : List.of("http://example.com/x", "https://127.0.0.1/x", "https://10.0.0.5/x",
                "https://169.254.169.254/x", "file:///etc/passwd"))
            assertThrows(ApiException.class, () -> hooks.validate(url), url);
    }

    @Test
    void passwordsAreSaltedAndVerified() {
        String a = Crypto.hashPassword("secret-123"), b = Crypto.hashPassword("secret-123");
        assertNotEquals(a, b);
        assertTrue(Crypto.checkPassword("secret-123", a));
        assertFalse(Crypto.checkPassword("secret-124", a));
    }
}
