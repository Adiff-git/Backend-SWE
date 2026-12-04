package com.example.demo.sharing;

import com.example.demo.catalog.exception.ProductNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@EnableConfigurationProperties(ProductSharingProperties.class)
@RequiredArgsConstructor
public class ProductShareController {
    private static final Logger LOG = LoggerFactory.getLogger(ProductShareController.class);
    private static final Pattern PRODUCT_ID = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final MediaType HTML = new MediaType("text", "html", StandardCharsets.UTF_8);
    private static final String CSP = "default-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'";
    private static final String UNAVAILABLE = ProductSharePage.message("Sản phẩm không khả dụng");
    private static final String RETRY_LATER = ProductSharePage.message("Vui lòng thử lại sau");

    private final ProductShareService service;
    private final ProductShareRateLimiter limiter;

    @PostMapping(value = "/api/products/{productId}/share-link", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> share(@PathVariable String productId, HttpServletRequest request) throws IOException {
        long retry = limiter.shareRetryAfter(request.getRemoteAddr());
        if (retry > 0) {
            return problem(HttpStatus.TOO_MANY_REQUESTS, "Share request limit exceeded", retry);
        }
        if (!PRODUCT_ID.matcher(productId).matches()) {
            return problem(HttpStatus.BAD_REQUEST, "Invalid product identifier", 0);
        }
        if (request.getQueryString() != null || request.getInputStream().read() != -1) {
            return problem(HttpStatus.BAD_REQUEST, "Query parameters and request body are not accepted", 0);
        }
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(service.getOrCreate(UUID.fromString(productId)));
        } catch (ProductNotFoundException unavailable) {
            return problem(HttpStatus.NOT_FOUND, unavailable.getMessage(), 0);
        } catch (DataAccessException | TransactionException | ProductShareService.CodeCapacityException failure) {
            LOG.warn("Product share request failed ({})", failure.getClass().getSimpleName());
            return problem(HttpStatus.SERVICE_UNAVAILABLE, "Product sharing temporarily unavailable", 0);
        }
    }

    @GetMapping(value = "/s/{shortCode}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> resolve(@PathVariable String shortCode, HttpServletRequest request) {
        long retry = limiter.resolutionRetryAfter(request.getRemoteAddr());
        if (retry > 0) {
            return page(HttpStatus.TOO_MANY_REQUESTS, RETRY_LATER, retry);
        }
        if (!ShortCodeGenerator.valid(shortCode)) {
            return page(HttpStatus.NOT_FOUND, UNAVAILABLE, 0);
        }
        try {
            return service.resolve(shortCode, "GET".equals(request.getMethod()))
                    .map(html -> page(HttpStatus.OK, html, 0))
                    .orElseGet(() -> page(HttpStatus.NOT_FOUND, UNAVAILABLE, 0));
        } catch (DataAccessException | TransactionException failure) {
            LOG.warn("Product share resolution failed ({})", failure.getClass().getSimpleName());
            return page(HttpStatus.SERVICE_UNAVAILABLE, RETRY_LATER, 0);
        }
    }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String detail, long retry) {
        return response(status, retry).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(ProblemDetail.forStatusAndDetail(status, detail));
    }

    private static ResponseEntity<String> page(HttpStatus status, String body, long retry) {
        return response(status, retry).contentType(HTML)
                .header("Content-Security-Policy", CSP).header("Referrer-Policy", "no-referrer").body(body);
    }

    private static ResponseEntity.BodyBuilder response(HttpStatus status, long retry) {
        var response = ResponseEntity.status(status).cacheControl(CacheControl.noStore());
        if (retry > 0) {
            response.header(HttpHeaders.RETRY_AFTER, Long.toString(retry));
            response.header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, HttpHeaders.RETRY_AFTER);
        }
        return response;
    }
}
