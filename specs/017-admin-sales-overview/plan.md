# Plan

Order-owned JdbcClient projections, a thin reporting service, existing Admin security chain, strict request reader and canonical OpenAPI. Use three bounded SQL result sets in a single read-only REPEATABLE READ transaction: event counts, daily completion aggregates, and paginated product aggregates. Daily money is aggregated at order grain independently of item quantities. Derive headline completed metrics from the same daily rows. Product ranking uses aggregates and a stable historical name, then enriches only the page with current catalog and inventory. Spring Clock supplies UTC defaults and as-of metadata.

Constitution gates: existing packages, no new dependency, no write domain changes, and verified real PostgreSQL. Query-plan tests observe existing indexes and actual aggregate plans. Unit tests cover input/empty/daily assembly/money. Integration covers the production security chain, historical scenarios, runtime query count and deterministic concurrent completion. Run the full unrestricted Maven verify before marking complete.

V36 adds two targeted partial terminal timestamp indexes based on the disposable plan comparison. Verify one-step V35→V36 upgrade and preservation of order values, items and previous Flyway history. Indexed day ranges mitigate history growth; broader windows may still select sequential plans where cheaper.
