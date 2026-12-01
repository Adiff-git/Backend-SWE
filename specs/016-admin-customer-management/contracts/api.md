# HTTP contracts

GET /api/admin/customers supports id, username, email, displayName, phone, status, from, to, page, size and sort newest/oldest. Usernames and emails match case-insensitively, the others exactly. Dates are ISO instants at microsecond precision. Page starts at 0, size defaults to 20 and is capped at 100.

GET /api/admin/customers/{customerId} returns ID, username, display name, email, phone, joinedAt, emailVerifiedAt and status. Listing omits phone and verification time. Both return private no-store.

PATCH /api/admin/customers/{customerId}/status accepts exactly status=SUSPENDED, reason and internalNote. Text is trimmed, required and limited to 500 code points per field. Supports only ACTIVE to SUSPENDED and no-change SUSPENDED repeats. Returns 204, 400 invalid input, 401 invalid session, 403 role, 404 missing or ineligible customer, 409 status or lock conflict, 415 media type.

The same PATCH also accepts exactly `{"status":"ACTIVE","identityVerified":true,"verificationCaseReference":"CASE-781"}`. This attests to completed external verification. Case references are trimmed, case-sensitive, 1–128 Unicode code points and may not contain control characters. The first valid reactivation returns 204. A reused reference or source state other than SUSPENDED returns 409. A retry cannot reactivate a later suspension with an earlier case reference. Existing suspension retry behavior is unchanged.
