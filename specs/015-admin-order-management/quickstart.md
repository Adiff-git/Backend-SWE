# Verification

From demo run `UV_NO_SYNC=true bash ./mvnw clean verify` with Java 25, Docker/Testcontainers and the existing recommendation test dependency available. On a disposable development instance use an active admin JWT for the three routes in contracts/api.md. Check that a customer JWT is forbidden and that repeating a successful mutation leaves the audit and inventory unchanged.

On a disposable development instance, supply its URL as `BACKEND_URL` and a
current admin access token as `ADMIN_TOKEN`. Find an order and inspect its
snapshots before selecting a terminal action.

```bash
curl -fsS -H "Authorization: Bearer $ADMIN_TOKEN" \
  "$BACKEND_URL/api/admin/orders?status=PENDING&page=0&size=20"
curl -fsS -H "Authorization: Bearer $ADMIN_TOKEN" \
  "$BACKEND_URL/api/admin/orders/$ORDER_ID"
curl -i -X PATCH -H "Authorization: Bearer $ADMIN_TOKEN" \
  -H 'Content-Type: application/json' \
  --data '{"status":"CANCELLED","reason":"Customer requested cancellation"}' \
  "$BACKEND_URL/api/admin/orders/$ORDER_ID/status"
```

The status request returns 204. Refresh detail to inspect the terminal status,
first reason and administrator audit. A customer token is valid only for the
existing customer API with its normal ownership rules.
