package com.example.demo.cart.repository;

import com.example.demo.cart.entity.CartItem;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CartItemRepository extends JpaRepository<CartItem, Long>, CartCheckoutRepository {
    List<CartItem> findByCartIdAndSelectedTrueOrderByIdAsc(Long cartId);
    /** Cart lines owned by an active VNPAY checkout session. */
    @Query(value = "SELECT COUNT(*) FROM checkout_holds WHERE state='ACTIVE' AND cart_item_id IN (:ids)", nativeQuery = true)
    long countActiveHolds(@Param("ids") java.util.Collection<Long> ids);
    /** Removes a purchased line only while it still has the quantity that was bought. */
    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "DELETE FROM cart_items WHERE id=:id AND quantity=:quantity AND cart_id IN (SELECT id FROM carts WHERE user_id=:owner)", nativeQuery = true)
    int deleteBought(@Param("owner") Long owner, @Param("id") Long id, @Param("quantity") int quantity);
    List<CartItem> findByCartIdOrderByAddedAtDescIdAsc(Long cartId);
    Optional<CartItem> findByIdAndCartId(Long id, Long cartId);
    @Query("SELECT i.productVariantId FROM CartItem i, Cart c WHERE i.cartId = c.id AND c.userId = :owner")
    List<UUID> findVariantIdsForOwner(@Param("owner") Long owner);
    @Query("SELECT i.productVariantId FROM CartItem i, Cart c WHERE i.cartId = c.id AND c.userId = :owner AND i.id = :item")
    Optional<UUID> findOwnedVariantId(@Param("owner") Long owner, @Param("item") Long item);
}
