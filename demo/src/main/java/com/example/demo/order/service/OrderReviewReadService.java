package com.example.demo.order.service;

import com.example.demo.order.dto.response.ReviewPurchaseSeed;

public interface OrderReviewReadService {
    record ItemSnapshot(Long orderId, String productName, java.util.Map<String, String> options) {}

    java.util.Map<Long, ItemSnapshot> getOwnedReviewItemSnapshots(Long actor, java.util.Collection<Long> itemIds);
    java.util.Map<Long,java.util.Map<String,String>> getReviewOptionSnapshots(java.util.Collection<Long> itemIds);
    ReviewPurchaseSeed getReviewPurchase(Long actor, Long order, Long item, boolean creating);
    Long getReviewOrderId(Long actor, Long item);
}
