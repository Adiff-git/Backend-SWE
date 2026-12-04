# Admin Voucher Management

V1–V12. Admins manage existing voucher definitions, list usage, toggle activation and issue one direct entitlement per customer and definition. An existing historical entitlement prevents duplicate direct issue. Grants do not affect redemption counts. Reuse fixed and percentage calculation, order-wide minimum and cap, one-voucher checkout, quotas and immutable order snapshots.

Before issuance/use all definition fields are editable. After issuance/use only title and description may be edited, plus enabled through the status operation. Disabling retains the definition and code. No hard-delete API. Acceptance covers admin authorization, history, availability, duplicate races, wallet visibility, existing checkout and migration behavior.
