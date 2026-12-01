# UC-048 — Admin Customer Management

Administrator searches and inspects customer accounts, temporarily suspends access, and preserves their profiles and transaction history. PA4 UC-048 v1.2 requires a suspension reason, internal note, history, and identity verification before reactivation.

## Acceptance scenarios

- FR1 **List** returns a bounded, deterministically sorted page across accounts with USER and without ADMIN authority, including status and registration time. Combine exact ID/username/email/display name/phone, status and half-open registration-window filters. Past-end pages preserve a consistent total. Invalid filters, duplicate fields, and overflowing offsets fail.
- FR2 **Detail** returns account identity, name, email, phone, status, registration time and verification timestamp to authorized admins. Exclude addresses, DOB, order contents and secret data. Missing or ineligible targets both return 404.
- FR3 **Suspend** accepts ACTIVE → SUSPENDED only with reason and internal note. A valid repeat returns success while preserving the first audit. Other source states conflict. Roles, profile data, cart, orders, reservations, reviews, wishlist, behavior and voucher history remain intact.
- FR4 **Access** requires an active admin and a current JWT session. Suspension blocks new logins, refresh, customer protected requests and new checkout after the suspension wins the account lock. Existing session revocation, status and audit are atomic.
- FR5 **History** records admin identity, customer identity, old/new status, reason, internal note and event time. Internal audit text stays out of customer responses.

- FR6 **Reactivate** permits SUSPENDED → ACTIVE only for an eligible customer after the administrator verifies identity through the approved external process, explicitly attests to completion, and supplies a verification case reference. Persist actor, target, previous/new states and reference in the same transaction. Persist no evidence documents. Revoked credentials remain revoked and the customer must log in again.
- FR7 **Concurrency and retry** serializes both status actions through the target User lock. A reactivation with a used case reference or a non-SUSPENDED source returns 409 and writes nothing. A case reference is single-use per customer. Suspension replay while SUSPENDED is unchanged.

## Assumptions and decisions

Exact matching and page defaults are bounded technical defaults. USER with no ADMIN authority identifies customers. ACTIVE is the only eligible authentication state and SUSPENDED represents a temporary lock. INACTIVE and BANNED remain readable customer states. The owner approved external administrator verification with attestation and case reference. Email challenges and evidence storage are outside scope. Ban, deletion, role editing, exports, address and order disclosure are outside this implementation.
