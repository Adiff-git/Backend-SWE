# Product Sharing development checklist

| Requirement | Implementation plan | Verification target | Status |
|---|---|---|---|
| FR-01–03, API-01 | Public catalog POST, UUID and configured destinations, no body | Guest and JWT Customer, invalid/hidden UUID, no arbitrary destination | IN PROGRESS |
| FR-04–06 | V37, product uniqueness, lazy allocation, no expiry | Repeat, parallel first requests, collisions and no backfill | NOT STARTED |
| FR-07–09, API-02 | Product read lock, current metadata, tombstones, generic HTML | Updates, stock, hide/restore, deletion, GET/HEAD | NOT STARTED |
| Short code and database | SecureRandom Base62, checked PostgreSQL schema | Format, case, constraints, rollback, fresh and upgrade | NOT STARTED |
| Social preview | Escaped HTML, catalog image signing and configured fallback | Unicode, escaping, canonical, cache policy and anchor | NOT STARTED |
| Analytics | Atomic share and visit counters | Rejections, HEAD, retries and parallel increments | NOT STARTED |
| Behavior Tracking | Preserve strict V20/AI contract, aggregate intent only | Contract audit and existing real Backend-to-AI test | NOT STARTED |
| Configuration and security | Fixed trusted destinations, bounded rate limits, scoped access | Invalid config, forwarded headers, 429 and protected route regression | NOT STARTED |
| Frontend and deployment | Integration guide and API contract | Official documentation and public validation procedures | NOT STARTED |
| Regression and review | Maven clean verify, independent review and local commits | Surefire/Failsafe reports, git diff and clean status | NOT STARTED |
