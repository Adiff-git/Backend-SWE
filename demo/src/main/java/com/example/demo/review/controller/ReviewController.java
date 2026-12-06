package com.example.demo.review.controller;

import com.example.demo.common.identity.CurrentUserIdProvider;
import com.example.demo.review.dto.request.PatchReviewRequest;
import com.example.demo.review.dto.request.ReviewListRequest;
import com.example.demo.review.dto.response.OwnedReviewPage;
import com.example.demo.review.dto.response.ReviewResponse;
import com.example.demo.review.service.ReviewReadService;
import com.example.demo.review.service.ReviewService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController @RequiredArgsConstructor
public class ReviewController {
    private final ReviewService reviews;
    private final ReviewReadService readService;
    private final CurrentUserIdProvider identity;

    @GetMapping("/api/me/reviews")
    public ResponseEntity<OwnedReviewPage> list(@RequestParam MultiValueMap<String, String> parameters) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(readService.getOwnedReviews(identity.getCurrentUserId(), ReviewListRequest.parse(parameters)));
    }

    @DeleteMapping("/api/me/reviews/{reviewId}")
    public ResponseEntity<Void> delete(@PathVariable String reviewId) {
        reviews.delete(identity.getCurrentUserId(), ReviewRequestReader.positiveId(reviewId));
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PatchMapping("/api/me/reviews/{reviewId}")
    public ResponseEntity<ReviewResponse> update(@PathVariable String reviewId, @Valid @RequestBody PatchReviewRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reviews.update(identity.getCurrentUserId(), ReviewRequestReader.positiveId(reviewId), request));
    }
}
