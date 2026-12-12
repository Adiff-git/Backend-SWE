package com.example.demo.inventory.repository;

import com.example.demo.inventory.entity.InventoryBalance;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface InventoryBalanceRepository extends Repository<InventoryBalance, Long>, InventoryMutationRepository {
    interface BalanceRow {
        Long getId();
        UUID getOriginalVariantId();
        long getStock();
        long getReserved();
    }

    /** A balance with the units held by active payment sessions, read in the same statement. */
    interface ReadRow extends BalanceRow {
        long getHeld();
    }

    @Query(value = "SELECT id,original_variant_id AS originalVariantId,stock,reserved,"
            + "(SELECT COALESCE(SUM(h.quantity),0) FROM checkout_holds h WHERE h.state='ACTIVE' AND h.product_variant_id=inventory_balances.product_variant_id) AS held "
            + "FROM inventory_balances WHERE product_variant_id IN (:ids) ORDER BY original_variant_id", nativeQuery = true)
    List<ReadRow> findBalances(Collection<UUID> ids);

    @Query(value = "SELECT id,original_variant_id AS originalVariantId,stock,reserved FROM inventory_balances WHERE product_variant_id IN (:ids) ORDER BY original_variant_id FOR UPDATE", nativeQuery = true)
    List<BalanceRow> lockLiveBalances(Collection<UUID> ids);

    interface HeldRow {
        UUID getOriginalVariantId();
        long getHeld();
    }

    /** Units held by active checkout payment sessions. Read after the balance rows are locked. */
    @Query(value = "SELECT b.original_variant_id AS originalVariantId, SUM(h.quantity) AS held FROM checkout_holds h "
            + "JOIN inventory_balances b ON b.product_variant_id = h.product_variant_id "
            + "WHERE h.state='ACTIVE' AND b.product_variant_id IN (:ids) GROUP BY b.original_variant_id", nativeQuery = true)
    List<HeldRow> findHeld(Collection<UUID> ids);

    @Query(value = "SELECT id,original_variant_id AS originalVariantId,stock,reserved FROM inventory_balances WHERE original_variant_id IN (:ids) ORDER BY original_variant_id FOR UPDATE", nativeQuery = true)
    List<BalanceRow> lockBalances(Collection<UUID> ids);
}
