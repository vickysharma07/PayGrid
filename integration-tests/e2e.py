#!/usr/bin/env python3
"""End-to-end acceptance checks against a running stack. Standard library only.

Run it on a freshly started sandbox (docker compose up). It moves fictional money,
toggles bank fault injection and puts every bank back to NONE when it finishes.
"""
import hashlib
import hmac
import json
import os
import sys
import time
import urllib.error
import urllib.request
import uuid
from concurrent.futures import ThreadPoolExecutor

PLATFORM = os.getenv("PLATFORM_URL", "http://127.0.0.1:8080")
STORE = os.getenv("STORE_URL", "http://127.0.0.1:8090")
BANKS = {
    "NOVA": os.getenv("NOVA_URL", "http://127.0.0.1:8101"),
    "VERTEX": os.getenv("VERTEX_URL", "http://127.0.0.1:8102"),
    "ATLAS": os.getenv("ATLAS_URL", "http://127.0.0.1:8103"),
}
SK = os.getenv("SEED_SECRET_KEY", "pg_test_sk_novastore_sandbox_only")
WHSEC = os.getenv("SEED_WEBHOOK_SECRET", "whsec_sandbox_only_change_me")
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))
results = []


def call(method, url, body=None, token=None, headers=None, raw=None):
    data = raw if raw is not None else (None if body is None else json.dumps(body).encode())
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    for k, v in (headers or {}).items():
        req.add_header(k, v)
    try:
        with OPENER.open(req, timeout=60) as r:
            return r.status, json.loads(r.read() or b"{}")
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read() or b"{}")


def ok(method, url, body=None, token=None, headers=None):
    status, data = call(method, url, body, token, headers)
    assert status == 200, f"{method} {url} -> {status} {data}"
    return data


def check(name, fn):
    try:
        fn()
        results.append(True)
        print("PASS", name)
    except Exception as e:  # report every failure, keep going
        results.append(False)
        print("FAIL", name, "->", type(e).__name__, e)
    finally:
        for bank in BANKS:
            fault(bank, "NONE")


def fetch(url, headers=None):
    """Plain-text GET: returns (status, body, response headers)."""
    req = urllib.request.Request(url, headers=headers or {})
    try:
        with OPENER.open(req, timeout=30) as r:
            return r.status, r.read().decode(), r.headers
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode(), e.headers


def wait(fn, seconds=45):
    end = time.time() + seconds
    while True:
        value = fn()
        if value:
            return value
        assert time.time() < end, "timed out"
        time.sleep(0.5)


bank_admin = ok("POST", BANKS["NOVA"] + "/api/login", {"email": "admin@bank.test", "password": "admin12345"})["token"]
customer = ok("POST", BANKS["NOVA"] + "/api/login", {"email": "customer@bank.test", "password": "customer12345"})["token"]
merchant = ok("POST", PLATFORM + "/v1/auth/login", {"email": "merchant@novastore.test", "password": "merchant12345"})["token"]
admin = ok("POST", PLATFORM + "/v1/auth/login", {"email": "admin@paygrid.test", "password": "admin12345"})["token"]
shopper = ok("POST", STORE + "/auth/login", {"email": "shopper@novastore.test", "password": "shopper12345"})["token"]


def fault(bank, mode, delay=0):
    ok("PUT", BANKS[bank] + "/api/admin/fault", {"mode": mode, "delay_ms": delay}, bank_admin)


def balance(number):
    rows = ok("GET", BANKS["NOVA"] + "/api/accounts", token=customer)
    return next(a["balance_minor"] for a in rows if a["account_number"] == number)


def create(amount=1000, key=None, order=None):
    return ok("POST", PLATFORM + "/v1/payments", {
        "amount_minor": amount, "currency": "INR", "order_id": order or "t_" + uuid.uuid4().hex[:10],
        "payment_method": "mock_bank"}, SK, {"Idempotency-Key": key or uuid.uuid4().hex})


def confirm(p, account="NOVA-1001", code="424242"):
    return ok("POST", f"{PLATFORM}/v1/payments/{p['payment_id']}/confirm",
              {"account_number": account, "approval_code": code, "device_id": "e2e-device", "country": "IN"},
              headers={"X-Checkout-Token": p["session_id"]})


def get(payment_id):
    return ok("GET", f"{PLATFORM}/v1/payments/{payment_id}", token=SK)


def detail(payment_id):
    return ok("GET", f"{PLATFORM}/v1/transactions/{payment_id}", token=merchant)


def settled(payment_id):
    return wait(lambda: (lambda p: p if p["status"] in ("SUCCEEDED", "FAILED") else None)(get(payment_id)))


def refund(payment_id, amount, key=None):
    return call("POST", PLATFORM + "/v1/refunds", {"payment_id": payment_id, "amount_minor": amount}, SK,
                {"Idempotency-Key": key or uuid.uuid4().hex})


def balanced():
    assert ok("GET", PLATFORM + "/admin/ledger-check", token=admin)["unbalanced_journals"] == 0


def store_flow():
    before = balance("NOVA-1001")
    ok("PUT", STORE + "/cart/p_headphones", {"quantity": 1}, shopper)
    order = ok("POST", STORE + "/orders", {}, shopper)
    assert order["total_minor"] == 249900
    session = ok("POST", f"{STORE}/orders/{order['id']}/checkout", {}, shopper)["payment_session_id"]
    view = ok("GET", f"{PLATFORM}/v1/checkout/sessions/{session}")
    paid = confirm(view)
    assert paid["status"] == "SUCCEEDED", paid
    assert balance("NOVA-1001") == before - 249900
    # Only the signed webhook (not an order read, which also syncs) should flip the order here.
    wait(lambda: next(o for o in ok("GET", STORE + "/orders", token=shopper) if o["id"] == order["id"])["status"] == "PAID")
    balanced()
    ok("POST", f"{STORE}/orders/{order['id']}/refund", {}, shopper)
    wait(lambda: ok("GET", f"{STORE}/orders/{order['id']}", token=shopper)["status"] == "REFUNDED")
    assert balance("NOVA-1001") == before
    balanced()


def idempotency():
    key, order = uuid.uuid4().hex, "idem_" + uuid.uuid4().hex[:8]
    with ThreadPoolExecutor(20) as pool:
        ids = set(pool.map(lambda _: create(5000, key, order)["payment_id"], range(40)))
    assert len(ids) == 1, ids
    status, _ = call("POST", PLATFORM + "/v1/payments", {"amount_minor": 5001, "currency": "INR", "order_id": order,
                     "payment_method": "mock_bank"}, SK, {"Idempotency-Key": key})
    assert status == 409, status


def concurrent_confirm():
    before, p = balance("NOVA-1001"), create(7000)
    with ThreadPoolExecutor(20) as pool:
        list(pool.map(lambda _: confirm(p), range(20)))
    assert settled(p["payment_id"])["status"] == "SUCCEEDED"
    assert balance("NOVA-1001") == before - 7000


def no_overdraft():
    account = ok("POST", BANKS["NOVA"] + "/api/accounts", {}, customer)
    number = account["account_number"]
    ok("POST", f"{BANKS['NOVA']}/api/accounts/{number}/fund", {"amount_minor": 10000, "operation_id": "f1"}, customer)
    payments = [create(3000) for _ in range(10)]
    with ThreadPoolExecutor(10) as pool:
        out = list(pool.map(lambda p: confirm(p, number, account["approval_code"]), payments))
    assert sum(p["status"] == "SUCCEEDED" for p in out) == 3, [p["status"] for p in out]
    assert balance(number) == 1000
    assert all(p["failure_code"] == "INSUFFICIENT_FUNDS" for p in out if p["status"] == "FAILED")


def declines():
    assert confirm(create(), code="000000")["failure_code"] == "NOT_AUTHORIZED"
    ok("POST", BANKS["NOVA"] + "/api/accounts/ATLS-1001/freeze", {"frozen": True}, customer)
    try:
        assert confirm(create(), "ATLS-1001")["failure_code"] == "ACCOUNT_FROZEN"
    finally:
        ok("POST", BANKS["NOVA"] + "/api/accounts/ATLS-1001/freeze", {"frozen": False}, customer)


def failover():
    time.sleep(1)
    fault("VERTEX", "OUTAGE")
    before, p = balance("RAIL-1001"), create(1100)
    out = confirm(p, "RAIL-1001")
    assert out["status"] == "SUCCEEDED", out
    attempts = detail(p["payment_id"])["attempts"]
    assert [a["status"] for a in attempts] == ["NOT_PROCESSED", "SUCCEEDED"], attempts
    assert balance("RAIL-1001") == before - 1100


def no_failover_for_bank_account():
    fault("NOVA", "OUTAGE")
    before = balance("NOVA-1001")
    out = confirm(create(1200))
    assert out["status"] == "FAILED" and out["failure_code"] in ("PROVIDER_UNAVAILABLE", "NO_ELIGIBLE_PROVIDER"), out
    assert balance("NOVA-1001") == before


def unknown_after_commit(mode):
    def run():
        time.sleep(16)  # let an open circuit move to half-open
        fault("NOVA", mode, 8000)
        before, p = balance("NOVA-1001"), create(1300)
        assert confirm(p)["status"] == "PENDING_VERIFICATION"
        assert settled(p["payment_id"])["status"] == "SUCCEEDED"
        assert len(detail(p["payment_id"])["attempts"]) == 1
        assert balance("NOVA-1001") == before - 1300
        balanced()
    return run


def unknown_before_commit():
    time.sleep(16)
    fault("NOVA", "TIMEOUT_BEFORE_COMMIT", 15000)
    before, p = balance("NOVA-1001"), create(1400)
    assert confirm(p)["status"] == "PENDING_VERIFICATION"
    out = settled(p["payment_id"])
    assert out["status"] == "FAILED" and out["failure_code"] == "NOT_DEBITED", out
    time.sleep(14)  # the delayed bank request now runs and must be rejected by the fence
    assert balance("NOVA-1001") == before


def refunds():
    time.sleep(16)
    p = create(10000)
    assert confirm(p)["status"] == "SUCCEEDED"
    before = balance("NOVA-1001")
    key = uuid.uuid4().hex
    first, again = refund(p["payment_id"], 4000, key), refund(p["payment_id"], 4000, key)
    assert first[1]["refund_id"] == again[1]["refund_id"]
    assert refund(p["payment_id"], 6001)[0] == 422
    with ThreadPoolExecutor(8) as pool:
        codes = list(pool.map(lambda _: refund(p["payment_id"], 3000)[0], range(8)))
    assert codes.count(200) == 2, codes
    assert balance("NOVA-1001") == before + 10000
    assert get(p["payment_id"])["refund_status"] == "FULL"
    balanced()


def security():
    status, _ = call("POST", STORE + "/webhooks/paygrid", {"id": "evt_x", "type": "payment.succeeded"},
                     headers={"PayGrid-Signature": f"t={int(time.time())},v1=" + "0" * 64})
    assert status == 401, "forged webhook"
    body = b'{"id":"evt_old","type":"payment.succeeded","data":{}}'
    old = int(time.time()) - 3600
    sig = hmac.new(WHSEC.encode(), f"{old}.".encode() + body, hashlib.sha256).hexdigest()
    status, _ = call("POST", STORE + "/webhooks/paygrid", raw=body, headers={"PayGrid-Signature": f"t={old},v1={sig}"})
    assert status == 401, "replayed webhook"
    other = ok("POST", PLATFORM + "/v1/auth/register", {"email": f"{uuid.uuid4().hex}@m.test", "password": "password123",
               "business_name": "Other"})["token"]
    p = create()
    assert call("GET", f"{PLATFORM}/v1/payments/{p['payment_id']}", token=other)[0] == 404, "cross tenant"
    key = ok("POST", PLATFORM + "/v1/api-keys", {"type": "SECRET"}, other)["key"]
    assert call("GET", PLATFORM + "/v1/balance", token=key)[0] == 200
    key_id = ok("GET", PLATFORM + "/v1/api-keys", token=other)[0]["id"]
    ok("DELETE", f"{PLATFORM}/v1/api-keys/{key_id}", token=other)
    assert call("GET", PLATFORM + "/v1/balance", token=key)[0] == 401, "revoked key"
    for url in ("http://169.254.169.254/latest", "https://127.0.0.2/x", "http://example.com/hook"):
        assert call("POST", PLATFORM + "/v1/webhooks", {"url": url}, other)[0] == 422, url
    q = create()
    assert call("POST", f"{PLATFORM}/v1/payments/{q['payment_id']}/confirm",
                {"account_number": "NOVA-1001", "approval_code": "424242"},
                headers={"X-Checkout-Token": p["session_id"]})[0] == 403, "wrong checkout token"
    assert call("GET", BANKS["NOVA"] + "/internal/health")[0] == 401, "bank service auth"
    assert call("GET", PLATFORM + "/admin/audit", token=merchant)[0] == 403, "admin RBAC"
    assert call("PUT", BANKS["NOVA"] + "/api/admin/fault", {"mode": "OUTAGE"}, customer)[0] == 403, "fault RBAC"
    assert call("POST", PLATFORM + "/v1/payments", {"amount_minor": 10.5, "currency": "INR", "order_id": "x",
                "payment_method": "mock_bank"}, SK, {"Idempotency-Key": uuid.uuid4().hex})[0] == 422, "float money"


def risk():
    blocked = confirm(create(60_000_000))
    assert blocked["status"] == "BLOCKED", blocked
    p = create(11_000_000)
    assert confirm(p)["status"] == "REVIEW_REQUIRED"
    ok("POST", f"{PLATFORM}/admin/reviews/{p['payment_id']}", {"approve": True}, admin)
    assert confirm(p)["failure_code"] == "INSUFFICIENT_FUNDS"  # approved, then the bank decides


def reconciliation():
    clean = ok("POST", PLATFORM + "/admin/reconciliation", {}, admin)
    assert clean["mismatches"] == 0, clean
    for bank in BANKS:
        fault(bank, "MISREPORT_AMOUNT")
    dirty = ok("POST", PLATFORM + "/admin/reconciliation", {}, admin)
    assert dirty["mismatches"] > 0, dirty
    items = ok("GET", PLATFORM + "/admin/reconciliation", token=admin)["items"]
    assert any(i["issue"] == "AMOUNT_MISMATCH" for i in items)


def settlement():
    p = create(20000)
    assert confirm(p)["status"] == "SUCCEEDED"
    ok("POST", PLATFORM + "/v1/settlements", {}, merchant)
    assert ok("GET", PLATFORM + "/v1/balance", token=merchant)["available_minor"] == 0
    status, body = refund(p["payment_id"], 20000)
    assert status == 422, (status, body)
    balanced()


def webhooks_delivered():
    wait(lambda: all(d["status"] == "DELIVERED"
                     for d in ok("GET", PLATFORM + "/v1/webhook-deliveries", token=merchant)))


def register(name="Tools Co"):
    email = f"{uuid.uuid4().hex[:12]}@tools.test"
    token = ok("POST", PLATFORM + "/v1/auth/register", {"email": email, "password": "password123", "business_name": name})["token"]
    return email, token


def operations():
    for url in [PLATFORM, STORE, *BANKS.values()]:
        status, body, headers = fetch(url + "/ready")
        assert status == 200 and "READY" in body, url
        assert headers.get("X-Content-Type-Options") == "nosniff", url
        assert "frame-ancestors 'none'" in headers.get("Content-Security-Policy", ""), url
        status, text, _ = fetch(url + "/metrics")
        assert status == 200 and "http_requests_total" in text, url
    _, text, _ = fetch(PLATFORM + "/metrics")
    assert 'paygrid_payments{status="SUCCEEDED"}' in text and "paygrid_provider_circuit_open" in text
    _, text, _ = fetch(BANKS["NOVA"] + "/metrics")
    assert 'bank_operations{bank="NOVA",outcome="SUCCEEDED"}' in text
    status, text, _ = fetch(PLATFORM + "/openapi.json")
    assert status == 200 and "/v1/payments" in json.loads(text)["paths"]


def lockout():
    email, _ = register()
    for _ in range(5):
        assert call("POST", PLATFORM + "/v1/auth/login", {"email": email, "password": "wrong-password"})[0] == 401
    assert call("POST", PLATFORM + "/v1/auth/login", {"email": email, "password": "wrong-password"})[0] == 429
    assert call("POST", PLATFORM + "/v1/auth/login", {"email": email, "password": "password123"})[0] == 429, "locked even for the right password"
    other, _ = register()  # another account from the same address is unaffected
    assert call("POST", PLATFORM + "/v1/auth/login", {"email": other, "password": "password123"})[0] == 200
    for _ in range(5):
        call("POST", BANKS["NOVA"] + "/api/login", {"email": "nobody@bank.test", "password": "x"})
    assert call("POST", BANKS["NOVA"] + "/api/login", {"email": "nobody@bank.test", "password": "x"})[0] == 429


def settings_and_password():
    email, token = register("Tools Co")
    assert ok("GET", PLATFORM + "/v1/settings", token=token)["name"] == "Tools Co"
    ok("PUT", PLATFORM + "/v1/settings", {"business_name": "Renamed Co"}, token)
    assert ok("GET", PLATFORM + "/v1/settings", token=token)["name"] == "Renamed Co"
    second = ok("POST", PLATFORM + "/v1/auth/login", {"email": email, "password": "password123"})["token"]
    assert call("POST", PLATFORM + "/v1/auth/password", {"current_password": "nope-nope", "new_password": "newpassword1"}, token)[0] == 422
    assert call("POST", PLATFORM + "/v1/auth/password", {"current_password": "password123", "new_password": "short"}, token)[0] == 422
    ok("POST", PLATFORM + "/v1/auth/password", {"current_password": "password123", "new_password": "newpassword1"}, token)
    assert call("GET", PLATFORM + "/v1/settings", token=token)[0] == 200, "this session stays signed in"
    assert call("GET", PLATFORM + "/v1/settings", token=second)[0] == 401, "other sessions are signed out"
    assert call("POST", PLATFORM + "/v1/auth/login", {"email": email, "password": "password123"})[0] == 401
    assert call("POST", PLATFORM + "/v1/auth/login", {"email": email, "password": "newpassword1"})[0] == 200
    assert call("GET", PLATFORM + "/v1/settings", token=SK)[0] == 401, "API keys cannot open dashboard settings"


def reports():
    evil = "=cmd|' /C calc'!A0"
    create(1234, order=evil)
    customers = ok("GET", PLATFORM + "/v1/customers", token=merchant)
    assert customers and all(len(c["account_ending"]) == 4 for c in customers)
    providers = {r["provider"]: r for r in ok("GET", PLATFORM + "/v1/reports/providers", token=merchant)}
    assert providers["NOVA"]["attempts"] >= providers["NOVA"]["succeeded"] > 0
    assert ok("GET", PLATFORM + "/v1/reports/failures", token=merchant)
    status, text, headers = fetch(PLATFORM + "/v1/transactions.csv", {"Authorization": "Bearer " + SK})
    assert status == 200 and headers.get("Content-Type", "").startswith("text/csv")
    assert text.splitlines()[0].startswith("payment_id,order_id,amount_minor")
    assert "'=cmd" in text and ",=cmd" not in text, "formula injection must be neutralised"
    assert fetch(PLATFORM + "/v1/transactions.csv")[0] == 401


for name, fn in [
    ("store purchase, signed webhook and refund", store_flow),
    ("idempotent create (40 concurrent) and 409 on mismatch", idempotency),
    ("20 concurrent confirms debit once", concurrent_confirm),
    ("competing debits never overdraw", no_overdraft),
    ("wrong approval code and frozen account declined", declines),
    ("outage before debit fails over on the shared rail", failover),
    ("bank-specific account never fails over", no_failover_for_bank_account),
    ("timeout after debit is verified, no second charge", unknown_after_commit("TIMEOUT_AFTER_COMMIT")),
    ("error after debit is verified, no second charge", unknown_after_commit("ERROR_AFTER_COMMIT")),
    ("timeout before debit is fenced and fails safely", unknown_before_commit),
    ("partial, repeated, excessive and concurrent refunds", refunds),
    ("security rejections", security),
    ("risk block and manual review", risk),
    ("reconciliation detects an injected mismatch", reconciliation),
    ("settled funds cannot also be refunded", settlement),
    ("webhooks delivered", webhooks_delivered),
    ("readiness, metrics, security headers and OpenAPI", operations),
    ("sign-in lockout after repeated failures", lockout),
    ("settings and password change", settings_and_password),
    ("customers, reports and safe CSV export", reports),
]:
    check(name, fn)

print(f"\n{sum(results)}/{len(results)} checks passed")
sys.exit(0 if all(results) else 1)
