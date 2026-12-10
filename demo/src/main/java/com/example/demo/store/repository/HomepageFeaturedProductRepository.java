package com.example.demo.store.repository;

import com.example.demo.store.entity.HomepageFeaturedProduct;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface HomepageFeaturedProductRepository extends JpaRepository<HomepageFeaturedProduct, Integer> {
    List<HomepageFeaturedProduct> findAllByOrderByDisplayOrderAsc();
}
