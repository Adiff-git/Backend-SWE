package com.example.demo.review.controller;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.demo.auth.config.AuthSecurityConfiguration;
import com.example.demo.auth.config.JwtProperties;
import com.example.demo.auth.security.ApiAccessDeniedHandler;
import com.example.demo.auth.security.ApiAuthenticationEntryPoint;
import com.example.demo.auth.security.DomainUserDetailsService;
import com.example.demo.auth.service.AuthSessionService;
import com.example.demo.common.exception.ApiErrorFactory;
import com.example.demo.common.identity.CurrentUserIdProvider;
import com.example.demo.review.dto.request.ReviewListRequest;
import com.example.demo.review.dto.response.OwnedReviewPage;
import com.example.demo.review.service.ReviewReadService;
import com.example.demo.review.service.ReviewService;
import com.example.demo.user.service.UserService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(ReviewController.class)
@Import({AuthSecurityConfiguration.class, JwtProperties.class, DomainUserDetailsService.class,
        ApiAuthenticationEntryPoint.class, ApiAccessDeniedHandler.class, ApiErrorFactory.class})
@TestPropertySource(properties = {"security.jwt.secret=controlled-test-key-with-at-least-32-bytes", "security.jwt.issuer=urn:test"})
class ReviewControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean ReviewService reviews;
    @MockitoBean ReviewReadService readService;
    @MockitoBean UserService users;
    @MockitoBean AuthSessionService sessions;
    @MockitoBean CurrentUserIdProvider identity;
    @BeforeEach void actor() { org.mockito.Mockito.when(identity.getCurrentUserId()).thenReturn(1L); }

    @Test void listAndDeleteRequireOrderPermission() throws Exception {
        mvc.perform(get("/api/me/reviews")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/me/reviews/42")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me/reviews").with(jwt())).andExpect(status().isForbidden());
        mvc.perform(delete("/api/me/reviews/42").with(jwt())).andExpect(status().isForbidden());
        org.mockito.Mockito.verifyNoInteractions(reviews, readService);
    }

    @Test void listUsesCurrentActorAndParsesQuery() throws Exception {
        var request = new ReviewListRequest(1, 5, "rating,desc", 5, true, null);
        org.mockito.Mockito.when(readService.getOwnedReviews(1L, request))
                .thenReturn(new OwnedReviewPage(List.of(), 1, 5, 0, 0));
        mvc.perform(get("/api/me/reviews").param("page", "1").param("size", "5")
                .param("sort", "rating,desc").param("rating", "5").param("hasImages", "true")
                .with(jwt().authorities(new SimpleGrantedAuthority("MANAGE_ORDER"))))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.page").value(1));
        mvc.perform(get("/api/me/reviews").param("authorId", "2")
                .with(jwt().authorities(new SimpleGrantedAuthority("MANAGE_ORDER"))))
                .andExpect(status().isBadRequest());
    }

    @Test void deleteUsesCurrentActorAndValidatesId() throws Exception {
        mvc.perform(delete("/api/me/reviews/42").with(jwt().authorities(new SimpleGrantedAuthority("MANAGE_ORDER"))))
                .andExpect(status().isNoContent()).andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(delete("/api/me/reviews/0").with(jwt().authorities(new SimpleGrantedAuthority("MANAGE_ORDER"))))
                .andExpect(status().isBadRequest());
        org.mockito.Mockito.verify(reviews).delete(1L, 42L);
        org.mockito.Mockito.verifyNoMoreInteractions(reviews);
    }

    @ParameterizedTest @ValueSource(strings = {"{}", "{\"rating\":null}", "{\"imageIds\":null}", "{\"rating\":6}", "{\"rating\":\"5\"}", "{\"orderItemId\":1}"})
    void update_shouldRejectEmptyInvalidOrImmutableInput(String body) throws Exception {
        mvc.perform(patch("/api/me/reviews/1").with(jwt().authorities(new SimpleGrantedAuthority("MANAGE_ORDER")))
                .contentType("application/json").content(body)).andExpect(status().isBadRequest());
    }
}
