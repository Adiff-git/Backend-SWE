package com.example.demo.order.repository;

import com.example.demo.fixture.order.OrderFixtures;
import com.example.demo.order.entity.OrderStatus;
import com.example.demo.order.dto.response.OrderReadSeed;
import com.example.demo.testdata.order.OrderTestData;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest @ImportAutoConfiguration(FlywayAutoConfiguration.class)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE) @ActiveProfiles("test")
class OrderRepositoryIT {
    @Autowired EntityManager entities;
    @Autowired OrderRepository orders;

    @Test void findOwnedHeaders_shouldFilterBeforePagingAndKeepStableOrder() {
        Long owner = OrderFixtures.customer(entities).getId();
        Long foreign = OrderFixtures.customer(entities).getId();
        OrderFixtures.corpus(entities,owner,18);
        OrderFixtures.corpus(entities,foreign,6);
        entities.flush(); entities.clear();
        assertThat(orders.countOwnedOrders(owner,null,null,null)).isEqualTo(18);
        for (OrderStatus status : OrderStatus.values()) {
            assertThat(orders.countOwnedOrders(owner,status,null,null)).isEqualTo(3);
            assertThat(orders.findOwnedHeaders(owner,status,null,null,PageRequest.of(1,2,Sort.by("id")))).hasSize(1);
        }
        for (String sort : List.of("placedAt,asc","placedAt,desc","payableTotal,asc","payableTotal,desc")) {
            assertThat(orders.findOwnedHeadersLong(owner,null,null,null,0,2,sort)).extracting(h -> h.getId())
                    .containsExactlyElementsOf(orders.findOwnedHeaders(owner,null,null,null,PageRequest.of(0,2,Sort.by("id"))).stream().map(h -> h.getId()).toList());
            for (long offset : new long[]{2147483646L,2147483647L,2147483648L,214748364700L}) {
                assertThat(orders.findOwnedHeadersLong(owner,null,null,null,offset,2,sort)).isEmpty();
            }
        }
    }

    @Test void findOwnedHeaders_shouldApplyTheSamePlacementBoundsToCountAndBothPageQueries() {
        Long owner = OrderFixtures.customer(entities).getId();
        Long foreign = OrderFixtures.customer(entities).getId();
        Instant from = OrderTestData.PLACED.plusNanos(123_456_000);
        Instant to = from.plusSeconds(60);
        OrderStatus pending = OrderStatus.PENDING;
        persistAt(owner, pending, from.minusNanos(1_000));
        long first = persistAt(owner, pending, from);
        long second = persistAt(owner, pending, to.minusNanos(1_000));
        persistAt(owner, pending, to);
        persistAt(owner, OrderStatus.CONFIRMED, from);
        persistAt(foreign, pending, from);
        entities.flush();
        entities.clear();

        assertThat(orders.countOwnedOrders(owner, pending, from, to)).isEqualTo(2);
        var sort = Sort.by("placedAt", "id");
        assertThat(orders.findOwnedHeaders(owner, pending, from, to, PageRequest.of(0, 1, sort)))
                .extracting(OrderReadSeed.Header::getId).containsExactly(first);
        assertThat(orders.findOwnedHeaders(owner, pending, from, to, PageRequest.of(1, 1, sort)))
                .extracting(OrderReadSeed.Header::getId).containsExactly(second);
        assertThat(orders.findOwnedHeadersLong(owner, pending, from, to, 0, 10, "placedAt,asc"))
                .extracting(OrderReadSeed.Header::getId).containsExactly(first, second);
        assertThat(orders.countOwnedOrders(owner, pending, from, null)).isEqualTo(3);
        assertThat(orders.countOwnedOrders(owner, pending, null, to)).isEqualTo(3);
    }

    private long persistAt(Long owner, OrderStatus status, Instant placedAt) {
        var order = OrderTestData.order(owner, status).placedAt(placedAt).build();
        entities.persist(order);
        entities.persist(OrderTestData.item(order).build());
        return order.getId();
    }

    @Test void findOwnedHeader_shouldHideForeignAndUnknownOrders() {
        Long owner = OrderFixtures.customer(entities).getId();
        Long foreign = OrderFixtures.customer(entities).getId();
        Long id = OrderFixtures.persist(entities,owner,OrderStatus.COMPLETED,5).getId();
        assertThat(orders.findOwnedHeader(owner,id)).isPresent();
        assertThat(orders.findOwnedHeader(owner,id).orElseThrow().getVoucherDiscount()).isZero();
        assertThat(orders.findOwnedHeader(owner,id).orElseThrow().getVoucherSnapshot()).isNull();
        assertThat(orders.findOwnedHeader(foreign,id)).isEmpty();
        assertThat(orders.findOwnedHeader(owner,Long.MAX_VALUE)).isEmpty();
    }
}
