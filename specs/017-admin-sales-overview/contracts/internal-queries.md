# Query contracts

Event summary uses independent placed and cancelled counts. Daily completion query aggregates order value and item quantities in distinct branches and joins their daily grains, avoiding multiplication. Product query groups only linked order-time IDs and chooses latest snapshot by completion/item ID. Separate unlinked totals come from daily item facts. Use one snapshot for counts, daily and product rows. Result sets are one row, ≤366 days, and ≤100 ranked product rows with metadata. A read-only clock and SQL projections carry no customer information.
