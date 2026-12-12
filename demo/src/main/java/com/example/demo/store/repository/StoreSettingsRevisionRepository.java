package com.example.demo.store.repository;

import com.example.demo.store.entity.StoreSettingsRevision;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StoreSettingsRevisionRepository extends JpaRepository<StoreSettingsRevision, Long> {
    Page<StoreSettingsRevision> findAllByOrderByVersionDesc(Pageable pageable);
}
