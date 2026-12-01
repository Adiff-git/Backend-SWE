# Verification

Run `UV_NO_SYNC=true bash ./mvnw clean verify` from demo with Docker available.
Use an active Admin JWT and the documented routes against a disposable local instance. Verify the customer session can neither refresh nor access protected endpoints once suspended.

After external verification, PATCH the suspended customer's status with `{"status":"ACTIVE","identityVerified":true,"verificationCaseReference":"CASE-781"}`. Expect 204, then verify the original access and refresh credentials still fail and new login succeeds. Reusing the reference returns 409.
