package com.example.demo.review.repository;

import com.example.demo.review.entity.ProductReview;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface ProductReviewRepository extends JpaRepository<ProductReview, Long>, ProductReviewQueryRepository {
    org.springframework.data.domain.Page<ProductReview> findByProductId(java.util.UUID productId, org.springframework.data.domain.Pageable pageable);
    long countByProductId(java.util.UUID productId);
    @Query(value = "SELECT COUNT(*) AS reviewCount, AVG(rating::NUMERIC) AS averageRating FROM product_reviews WHERE product_id=:product", nativeQuery = true)
    RatingAggregate aggregate(java.util.UUID product);
    @Query(value = """
        SELECT product_id AS "productId", COUNT(*) AS "reviewCount", AVG(rating::NUMERIC) AS "averageRating"
        FROM product_reviews WHERE product_id IN (:products) GROUP BY product_id
        """, nativeQuery = true)
    java.util.List<ProductRating> aggregateProducts(java.util.Collection<java.util.UUID> products);

    interface ProductRating extends RatingAggregate {
        java.util.UUID getProductId();
    }

    interface RatingAggregate {
        long getReviewCount();
        java.math.BigDecimal getAverageRating();
    }
    @Query(value="SELECT rating,COUNT(*) AS ratingCount FROM product_reviews WHERE product_id=:product GROUP BY rating ORDER BY rating",nativeQuery=true)
    java.util.List<RatingCount> countRatings(java.util.UUID product);
    interface RatingCount { int getRating(); long getRatingCount(); }
    boolean existsByOrderItemId(Long item);
    Optional<ProductReview> findByIdAndAuthorId(Long id, Long author);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM ProductReview r WHERE r.id=:id AND r.authorId=:author")
    Optional<ProductReview> findOwnedForUpdate(Long id, Long author);
}
