package com.example.demo.store.repository;

import com.example.demo.store.entity.StoreSettings;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StoreSettingsRepository extends JpaRepository<StoreSettings, Short> {
    /** Serialises writers on the single configuration row. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM StoreSettings s WHERE s.id = :id")
    Optional<StoreSettings> findForUpdate(@Param("id") short id);

    /** Restores the version-0 default row if it is missing; a no-op otherwise. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT INTO store_settings(id, store_name, version) VALUES (1, 'Chạm Tech', 0)
            ON CONFLICT (id) DO NOTHING
            """, nativeQuery = true)
    int insertDefaultIfMissing();
}
