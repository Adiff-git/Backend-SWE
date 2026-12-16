package com.example.demo.order.repository;

import com.example.demo.order.dto.response.OrderReadSeed;
import com.example.demo.order.entity.Order;
import com.example.demo.order.entity.OrderStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderRepository extends JpaRepository<Order,Long>, OrderPageRepository, OrderCreationRepository {
    String HEADER = "SELECT new com.example.demo.order.dto.response.OrderReadSeed$Header(o.id,o.orderNumber,o.placedAt,o.status,o.payableTotal,o.merchandiseTotal,o.recipientNameSnapshot,o.recipientPhoneSnapshot,o.deliveryAddressSnapshot,o.cancelledAt,o.completedAt,o.cancellationReason,o.voucherDiscount,o.voucherSnapshot,o.shippingFee,o.paymentMethodId,o.customerNote,o.pointsUsedVnd) FROM Order o ";
    String OWNED_LIST_FILTER = """
            WHERE o.customerId = :owner
              AND (:status IS NULL OR o.status = :status)
              AND (CAST(:placedFrom AS Instant) IS NULL OR o.placedAt >= :placedFrom)
              AND (CAST(:placedTo AS Instant) IS NULL OR o.placedAt < :placedTo)
            """;
    @Query("SELECT COALESCE(o.pointsUsedVnd,0) FROM Order o WHERE o.id=:id")
    Long pointsUsed(@Param("id") Long id);
    @Query("SELECT o.cashPayableVnd FROM Order o WHERE o.id=:id")
    java.math.BigDecimal cashPayable(@Param("id") Long id);
    /** The order's payment method code, or null for a legacy order. */
    @Query(value = "SELECT p.code FROM payment_methods p JOIN orders o ON o.payment_method_id=p.id WHERE o.id=:id", nativeQuery = true)
    String paymentCode(@Param("id") Long id);
    @Query(value = "SELECT EXISTS(SELECT 1 FROM order_cancellation_requests WHERE order_id=:id AND state='REQUESTED')", nativeQuery = true)
    boolean hasOpenCancellationRequest(@Param("id") Long id);
    @Query("SELECT COUNT(o) FROM Order o " + OWNED_LIST_FILTER)
    long countOwnedOrders(@Param("owner") Long owner, @Param("status") OrderStatus status,
            @Param("placedFrom") Instant from, @Param("placedTo") Instant to);

    @Query(HEADER + OWNED_LIST_FILTER)
    List<OrderReadSeed.Header> findOwnedHeaders(@Param("owner") Long owner, @Param("status") OrderStatus status,
            @Param("placedFrom") Instant from, @Param("placedTo") Instant to, Pageable pageable);

    @Query(HEADER + "WHERE o.customerId=:owner AND o.id=:id")
    Optional<OrderReadSeed.Header> findOwnedHeader(@Param("owner") Long owner, @Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.customerId=:owner AND o.id=:id")
    Optional<Order> findOwnedForUpdate(@Param("owner") Long owner, @Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id=:id")
    Optional<Order> findForAdminUpdate(@Param("id") Long id);

    @Query(value = "SELECT set_config('lock_timeout', :duration, TRUE)", nativeQuery = true)
    String setLockTimeout(@Param("duration") String duration);
}
