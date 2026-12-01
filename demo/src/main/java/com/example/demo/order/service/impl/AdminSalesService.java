package com.example.demo.order.service.impl;

import com.example.demo.catalog.dto.response.SellingPrice;
import com.example.demo.order.dto.request.AdminSalesRequest;
import com.example.demo.order.dto.response.AdminSalesOverview;
import com.example.demo.order.dto.response.AdminSalesOverview.Day;
import com.example.demo.order.dto.response.AdminSalesOverview.Period;
import com.example.demo.order.dto.response.AdminSalesOverview.UnlinkedProducts;
import com.example.demo.order.repository.AdminSalesQueries;
import com.example.demo.order.repository.AdminSalesQueries.CompletionDay;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AdminSalesService {
    private final AdminSalesQueries queries;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdminSalesOverview overview(AdminSalesRequest request, Instant asOf) {
        var events = queries.events(request);
        List<CompletionDay> completed = queries.completions(request);
        Map<LocalDate, CompletionDay> byDate = completed.stream()
                .collect(Collectors.toMap(CompletionDay::date, Function.identity()));

        LocalDate first = request.from().atOffset(ZoneOffset.UTC).toLocalDate();
        LocalDate last = request.to().minusNanos(1).atOffset(ZoneOffset.UTC).toLocalDate();
        List<Day> trend = first.datesUntil(last.plusDays(1)).map(date -> {
            CompletionDay row = byDate.get(date);
            return row == null ? new Day(date, 0, money(BigInteger.ZERO), BigInteger.ZERO)
                    : new Day(date, row.orders(), money(row.value()), row.units());
        }).toList();

        long completedOrders = 0;
        BigInteger value = BigInteger.ZERO;
        BigInteger units = BigInteger.ZERO;
        BigInteger unlinkedUnits = BigInteger.ZERO;
        BigInteger unlinkedValue = BigInteger.ZERO;
        for (CompletionDay day : completed) {
            completedOrders = Math.addExact(completedOrders, day.orders());
            value = value.add(day.value());
            units = units.add(day.units());
            unlinkedUnits = unlinkedUnits.add(day.unlinkedUnits());
            unlinkedValue = unlinkedValue.add(day.unlinkedValue());
        }

        return new AdminSalesOverview(new Period(request.from(), request.to(), "UTC"), asOf,
                events.placed(), completedOrders, events.cancelled(), money(value), units,
                new UnlinkedProducts(unlinkedUnits, money(unlinkedValue)), trend, queries.products(request));
    }

    private static SellingPrice money(BigInteger amount) {
        return new SellingPrice(amount, "VND");
    }
}
