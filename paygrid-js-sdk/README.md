# PayGrid checkout SDK (test mode)

The PayGrid dashboard serves this file at `http://localhost:5173/paygrid.js`.

```html
<script src="http://localhost:5173/paygrid.js"></script>
<script>
  // paymentSessionId is returned by POST /v1/payments, called from YOUR SERVER with the secret key.
  new PayGrid({ key: 'pg_test_pk_novastore_sandbox_only', paymentSessionId: 'cs_pay_...',
                onClose: () => location.reload() }).open();
</script>
```

Never treat `onResult` as proof of payment. Confirm with the signed webhook and `GET /v1/payments/{id}`.
