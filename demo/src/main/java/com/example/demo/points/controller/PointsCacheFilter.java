package com.example.demo.points.controller;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Points, checkout and payment data is private. Mark it no-store before authentication, parsing or business failures. */
@Component @Order(Ordered.HIGHEST_PRECEDENCE)
public class PointsCacheFilter extends OncePerRequestFilter {
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (path.equals("/api/me/points") || path.startsWith("/api/me/points/")
                || path.startsWith("/api/admin/users/") || path.equals("/api/me/cart/checkout")
                || path.startsWith("/api/me/checkout/") || path.startsWith("/api/payments/vnpay/")) {
            response.setHeader("Cache-Control", "private, no-store");
        }
        chain.doFilter(request, response);
    }
}
