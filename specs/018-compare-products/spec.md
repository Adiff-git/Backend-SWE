# Compare Products

C1–C9. Guests and customers can compare two through four distinct published products in request order. The product's assigned category UUID is its canonical comparison subcategory, even when it has no parent. Sibling IDs are incompatible. Explicit variants must be enabled and owned by the product. An omitted or null variant selects the lowest positive effective price with a stable UUID tie-break, irrespective of stock. Comparison selection is owned by the frontend and stored in LocalStorage.

Acceptance covers two and four columns, selected/default variants, variant price and availability, missing facts, raw ambiguity, validation, visibility and guest/customer access.
