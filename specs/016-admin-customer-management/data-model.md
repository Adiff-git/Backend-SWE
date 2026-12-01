# Data model

User remains the account authority. V34 adds admin_customer_suspensions keyed by customer ID for this suspension-only scope, active actor ID, event time, reason and internal note. Both IDs reference existing users. The old/new statuses are invariant ACTIVE/SUSPENDED for this relation. V34 allows ACCOUNT_SUSPENDED as an authentication session revocation reason and adds a joined_at/id pagination index. No backfill or user deletion.

V35 replaces V34's customer primary key with a generated event ID and keeps customer indexed, preserving all suspension fields and existing data. A separate append-only reactivation relation records actor, target, SUSPENDED/ACTIVE, case reference and timestamp. Unique customer/case pairs prevent replay across suspension cycles. Audit rows reject UPDATE and DELETE.
