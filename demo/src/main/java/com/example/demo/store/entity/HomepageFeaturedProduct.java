package com.example.demo.store.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "homepage_featured_products")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class HomepageFeaturedProduct {
    @Id @Column(name = "display_order") private Integer displayOrder;
    @Column(name = "product_id") private UUID productId;

    public HomepageFeaturedProduct(int displayOrder, UUID productId) {
        this.displayOrder = displayOrder;
        this.productId = productId;
    }
}
