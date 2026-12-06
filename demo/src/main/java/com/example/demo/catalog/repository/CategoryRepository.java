package com.example.demo.catalog.repository;

import com.example.demo.catalog.dto.response.CategoryListItem;
import com.example.demo.catalog.entity.Category;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CategoryRepository extends JpaRepository<Category, UUID> {
    @Query("""
            SELECT new com.example.demo.catalog.dto.response.CategoryListItem(c.id, c.name, parent.id)
            FROM Category c
            LEFT JOIN c.parentCategory parent
            ORDER BY c.name, c.id
            """)
    List<CategoryListItem> findStorefrontCategories();
}
