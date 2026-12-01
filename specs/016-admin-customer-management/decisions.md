# Owner decision — T006

Option A is approved. An active administrator with a current session performs identity verification outside the application and submits an explicit attestation with a nonblank verification case reference. Only SUSPENDED → ACTIVE is authorized. Persist the actor, customer, previous and next state, case reference and event time. Do not accept evidence documents or implement an email challenge.

Implementation decisions: case references are stripped, case-sensitive, 1–128 Unicode code points and control-free. A used reference for the same customer returns 409, including after a later suspension, so a delayed retry cannot reopen the account. The customer obtains a new session by logging in. Older revoked sessions remain revoked. The existing revocation operation also closes any unrevoked legacy sessions before activation.
