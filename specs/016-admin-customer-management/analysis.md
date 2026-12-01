# Analyze and re-analysis

HIGH resolved for approved work. An ACTIVE check at the JWT filter alone leaves an admitted Checkout request able to create a new order after suspension. Recheck inside the existing owner lock on new checkout. Session issuance and refresh already use this lock.

HIGH resolved for approved work. ROLE_USER alone also matches some administrators. Require explicit USER membership and exclude effective ROLE_ADMIN including a permission grant. Apply before exposing details or mutating a target.

HIGH initially isolated, now resolved by the recorded owner decision. See T006 remediation below.

MEDIUM resolved. Status, revocation and audit share one transaction. Preserve the first audit on repeat, and distinguish missing/ineligible accounts from invalid status. Auth User lock precedes session locks. No actionable HIGH/CRITICAL design finding remains for read/suspend scope. Re-analysis maps FR1/FR2 to T001/T004, FR3–FR5 to T002–T005.

Final review verified direct USER membership, exclusion of both administrator roles and effective permissions, explicit method authorization, bounded parsing, and no address/order/credential projection. PostgreSQL tests proved simultaneous suspension, login, refresh and checkout serialize at the account lock, and deferred audit failure rolls back revoked sessions and account status. Verified V33 upgrades retain user/session rows and prior Flyway history. Canonical OpenAPI local references resolve.

## T006 owner-approved remediation

The previous reactivation approval gate is resolved by the recorded option A. Three implementation risks were addressed before code changes: a one-row suspension key would reject the next legitimate suspension, a delayed replay could reopen a later suspension, and legacy unrevoked sessions could regain eligibility when the account becomes ACTIVE. V35 retains existing suspension rows with per-event identity, a unique customer/reference constraint fences replay under the account lock, and ordered session revocation precedes activation. FR6–FR7 map to T006 and the canonical PATCH contract. No unresolved HIGH/CRITICAL design findings.

Final re-analysis compared FR6–FR7 and BR-01–BR-10 to the runtime PATCH contract, transactional User lock, existing authentication authorization, both audit relations, and rejection/resume tests. PostgreSQL verified rejection of stale case references, immutable audit rows, preservation of revoked credentials, distinct session issuance on new login, and rollback of legacy-session fencing on audit failure. No unresolved critical or high findings. T006 acceptance and the unrestricted full verification passed.
