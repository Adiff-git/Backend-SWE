package com.example.demo.catalog.controller;

import com.example.demo.catalog.dto.response.CategoryListItem;
import com.example.demo.catalog.repository.CategoryRepository;
import io.swagger.v3.oas.annotations.Operation;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/categories")
public class CategoryCatalogController {
    private final CategoryRepository categories;

    @GetMapping
    @Operation(summary = "List storefront categories",
            description = "Returns all categories sorted by name and ID. Use id as categoryId in GET /api/products.")
    public List<CategoryListItem> listCategories() {
        return categories.findStorefrontCategories();
    }
}
