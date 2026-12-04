# Plan

Use the catalog service and its product publication locks, batch inventory service and shared sale SQL. Select at most one variant per requested product in the database. Return only public fields. Map JSONB using exact attribute IDs and conservative normalization. Query review aggregates through the review domain if no dependency cycle is introduced. Constitution checks cover validation, authorization, batching and immutable reads. Run focused catalog coverage and the unrestricted combined gate.
