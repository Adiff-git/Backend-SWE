package com.example.demo.review.controller;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.demo.config.ReviewIntegrationSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

@AutoConfigureMockMvc
class ReviewControllerIT extends ReviewIntegrationSupport {
    @Autowired MockMvc mvc;

    @Test void listsAndDeletesOnlyOwnedReviews() throws Exception {
        var owner = jwt().jwt(j -> j.subject(purchase.owner().toString())).authorities(new SimpleGrantedAuthority("MANAGE_ORDER"));
        var foreign = jwt().jwt(j -> j.subject(purchase.foreign().toString())).authorities(new SimpleGrantedAuthority("MANAGE_ORDER"));
        var image = completedImage();
        var createPath = "/api/me/orders/" + purchase.order() + "/items/" + purchase.item() + "/reviews";
        String result = mvc.perform(post(createPath).with(owner).contentType("application/json")
                .content("{\"rating\":5,\"comment\":\"My review\",\"imageIds\":[\"" + image + "\"]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long review = JsonMapper.builder().build().readTree(result).get("id").asLong();

        mvc.perform(get("/api/me/reviews").with(foreign))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/me/reviews").with(owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].productId").value(purchase.product().toString()))
                .andExpect(jsonPath("$.items[0].purchasedProductName").value(jdbc.queryForObject(
                        "SELECT product_name_snapshot FROM order_items WHERE id = ?", String.class, purchase.item())))
                .andExpect(jsonPath("$.items[0].orderId").value(purchase.order().intValue()))
                .andExpect(jsonPath("$.items[0].images[0].id").value(image.toString()));
        var deletePath = "/api/me/reviews/" + review;
        mvc.perform(delete(deletePath).with(foreign)).andExpect(status().isNotFound());
        mvc.perform(delete(deletePath).with(owner)).andExpect(status().isNoContent());
        mvc.perform(delete(deletePath).with(owner)).andExpect(status().isNotFound());
        mvc.perform(get("/api/me/reviews").with(owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/products/" + purchase.product() + "/rating-summary"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.reviewCount").value(0));
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM image_uploads WHERE id = ?", Long.class, image)).isEqualTo(1L);
        mvc.perform(post(createPath).with(owner).contentType("application/json").content("{\"rating\":4}"))
                .andExpect(status().isCreated());
    }

    @Test void update_shouldApplyOnlyOwnedExplicitFieldsAndKeepOneCommittedReview() throws Exception {
        String result = mvc.perform(post("/api/me/orders/" + purchase.order() + "/items/" + purchase.item() + "/reviews")
                .with(jwt().jwt(j -> j.subject(purchase.owner().toString())).authorities(new SimpleGrantedAuthority("MANAGE_ORDER")))
                .contentType("application/json").content("{\"rating\":1,\"comment\":\"original\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long review = JsonMapper.builder().build().readTree(result).get("id").asLong();
        mvc.perform(patch("/api/me/reviews/" + review)
                .with(jwt().jwt(j -> j.subject(purchase.foreign().toString())).authorities(new SimpleGrantedAuthority("MANAGE_ORDER")))
                .contentType("application/json").content("{\"rating\":5}")).andExpect(status().isNotFound());
        mvc.perform(patch("/api/me/reviews/" + review)
                .with(jwt().jwt(j -> j.subject(purchase.owner().toString())).authorities(new SimpleGrantedAuthority("MANAGE_ORDER")))
                .contentType("application/json").content("{\"rating\":5}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rating").value(5)).andExpect(jsonPath("$.comment").value("original"));
    }
}
