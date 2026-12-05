package com.example.demo.sharing;

import java.net.URI;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("catalog.sharing")
public record ProductSharingProperties(
        String frontendBaseUrl, String publicBaseUrl, String productPath, String defaultImageUrl,
        int shareRequestsPerMinute, int resolutionsPerMinute, int addressCapacity) {
    private static final Pattern PATH = Pattern.compile("(?:/[A-Za-z0-9_-]+)*/?");

    public ProductSharingProperties {
        frontendBaseUrl = baseUrl(frontendBaseUrl, "frontend-base-url");
        publicBaseUrl = baseUrl(publicBaseUrl, "public-base-url");
        if (productPath == null || productPath.length() < 2 || !PATH.matcher(productPath).matches()) {
            throw new IllegalArgumentException("Invalid catalog.sharing.product-path");
        }
        productPath = withoutTrailingSlash(productPath);
        if (defaultImageUrl == null || defaultImageUrl.isBlank()) {
            defaultImageUrl = null;
        } else if (!isWebUrl(URI.create(defaultImageUrl))) {
            throw new IllegalArgumentException("Invalid catalog.sharing.default-image-url");
        }
        if (shareRequestsPerMinute < 1 || resolutionsPerMinute < 1
                || addressCapacity < 1 || addressCapacity > 100_000) {
            throw new IllegalArgumentException("Invalid catalog.sharing rate limits or address capacity");
        }
    }

    String shortUrl(String code) {
        return publicBaseUrl + "/s/" + code;
    }

    String productUrl(UUID id) {
        return frontendBaseUrl + productPath + "/" + id;
    }

    static boolean isWebUrl(URI uri) {
        return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                && uri.getHost() != null && uri.getRawUserInfo() == null && uri.getRawFragment() == null
                && (uri.getPort() == -1 || (uri.getPort() > 0 && uri.getPort() <= 65535));
    }

    private static String baseUrl(String value, String property) {
        URI uri = URI.create(value);
        if (!isWebUrl(uri) || uri.getRawQuery() != null || !PATH.matcher(uri.getRawPath()).matches()) {
            throw new IllegalArgumentException("Invalid catalog.sharing." + property);
        }
        return withoutTrailingSlash(value);
    }

    private static String withoutTrailingSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
