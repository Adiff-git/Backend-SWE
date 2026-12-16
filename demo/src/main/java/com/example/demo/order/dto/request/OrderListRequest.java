package com.example.demo.order.dto.request;

import com.example.demo.order.entity.OrderStatus;
import com.example.demo.order.exception.InvalidOrderRequestException;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import lombok.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

@Value
public class OrderListRequest {
    public static final Set<String> SORTS = Set.of("placedAt,asc","placedAt,desc","payableTotal,asc","payableTotal,desc");
    private static final Instant MIN_DATE = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant MAX_DATE_EXCLUSIVE = Instant.parse("+10000-01-01T00:00:00Z");
    @Min(0) int page;
    @Min(1) @Max(100) int size;
    OrderStatus status;
    String sort;
    Instant from;
    Instant to;

    public OrderListRequest(int page, int size, OrderStatus status, String sort) {
        this(page, size, status, sort, null, null);
    }

    public OrderListRequest(int page, int size, OrderStatus status, String sort, Instant from, Instant to) {
        if (page < 0 || size < 1 || size > 100 || !SORTS.contains(sort)
                || invalidDate(from) || invalidDate(to)
                || (from != null && to != null && !from.isBefore(to))) {
            throw new InvalidOrderRequestException();
        }
        this.page = page;
        this.size = size;
        this.status = status;
        this.sort = sort;
        this.from = from;
        this.to = to;
    }

    private static boolean invalidDate(Instant date) {
        return date != null && (date.isBefore(MIN_DATE) || !date.isBefore(MAX_DATE_EXCLUSIVE)
                || !date.equals(date.truncatedTo(ChronoUnit.MICROS)));
    }

    public Pageable toPageable() {
        String[] parts = sort.split(",");
        return PageRequest.of(page, size, Sort.by(Sort.Direction.fromString(parts[1]),parts[0]).and(Sort.by("id")));
    }
}
