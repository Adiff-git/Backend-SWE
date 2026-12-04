# Plan

Reuse V26 checks and records. Serialize mutation and issuance on the existing voucher definition lock shared by checkout. Lock customers before vouchers, following checkout order. Validate active customer role and quotas. Bind all SQL parameters and rely on voucher code uniqueness. Keep discount arithmetic and redemption timing in existing checkout. Constitution checks cover state/role enforcement, transaction ordering, allowlisted commands and bounded listings. Run focused wallet, checkout, order, migration and auth coverage, then the unrestricted combined gate.
