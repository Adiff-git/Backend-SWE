package com.example.demo.catalog.repository;

/**
 * Authoritative V27 named-family resolver shared by search and the future JDBC audit.
 * Missing/ambiguous global roots produce no binding. Inheritance stops at another
 * canonical family; UNION also bounds recursion on corrupt cyclic input.
 * These are trusted read-only SQL fragments, with no caller-supplied SQL or schema changes.
 */
public final class CatalogApplicabilitySql {
    private CatalogApplicabilitySql() { }

    private static final String REGISTRY_CTES = """
            registry_labels(label,family) AS (
                VALUES ('Laptop','laptop'),('Máy tính xách tay','laptop'),
                       ('Tablet','tablet'),('Máy tính bảng','tablet'),
                       ('Smartphone','smartphone'),('Điện thoại thông minh','smartphone'),
                       ('Computer Accessories','computer accessories'),('Phụ kiện máy tính','computer accessories'),
                       ('Headphone & Earbuds','headphone & earbuds'),('Tai nghe','headphone & earbuds'),
                       ('Charger & Power Bank','charger & power bank'),('Bộ sạc và pin dự phòng','charger & power bank'),
                       ('Speaker','speaker'),('Loa','speaker'),
                       ('Phone Accessories','phone accessories'),('Phụ kiện điện thoại','phone accessories'),
                       ('Smartwatch','smartwatch'),('Đồng hồ thông minh','smartwatch')
            ), registry_named_categories AS (
                SELECT c.id,c.parent_category_id,l.family
                FROM categories c LEFT JOIN registry_labels l
                  ON catalog_search_safe_normalize_v2(c.name)=catalog_search_safe_normalize_v2(l.label)
            ), registry_roots AS (
                SELECT family,min(id::text)::uuid AS id FROM registry_named_categories
                WHERE family IN ('laptop','tablet','smartphone')
                GROUP BY family HAVING count(*)=1
            ), registry_categories(family,id) AS (
                SELECT family,id FROM registry_roots UNION
                SELECT r.family,c.id FROM registry_categories r JOIN registry_named_categories c ON c.parent_category_id=r.id
                WHERE c.family=r.family OR c.family IS NULL
            )
            """.stripTrailing();

    /** CTE definitions without WITH RECURSIVE or a trailing comma, for query composition. */
    public static String registryCtes() {
        return REGISTRY_CTES;
    }

    /** All applicable (canonical family, category ID) pairs, usable with plain V27 JDBC. */
    public static String projection() {
        return "WITH RECURSIVE " + REGISTRY_CTES
                + " SELECT family, id AS category_id FROM registry_categories ORDER BY family, id";
    }
}
