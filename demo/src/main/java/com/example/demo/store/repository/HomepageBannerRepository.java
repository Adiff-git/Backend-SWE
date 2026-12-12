package com.example.demo.store.repository;

import com.example.demo.store.entity.HomepageBanner;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface HomepageBannerRepository extends JpaRepository<HomepageBanner, Long> {
    List<HomepageBanner> findAllByOrderByDisplayOrderAsc();
}
