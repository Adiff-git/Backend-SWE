package com.example.demo.checkout.payment;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** VNPAY sandbox settings. Disabled by default, and credentials are only validated when enabled. */
@ConfigurationProperties("checkout.vnpay")
public record VnpayProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("2.1.0") String version,
        @DefaultValue("") String tmnCode,
        @DefaultValue("") String hashSecret,
        @DefaultValue("https://sandbox.vnpayment.vn/paymentv2/vpcpay.html") String paymentUrl,
        @DefaultValue("https://sandbox.vnpayment.vn/merchant_webapi/api/transaction") String apiUrl,
        @DefaultValue("") String returnUrl,
        @DefaultValue("") String ipnUrl,
        @DefaultValue("30s") Duration requestTimeout) {

    public VnpayProperties {
        if (enabled) validate(version, tmnCode, hashSecret, paymentUrl, apiUrl, returnUrl, ipnUrl, requestTimeout);
    }

    private static void validate(String version, String tmnCode, String hashSecret, String paymentUrl, String apiUrl,
            String returnUrl, String ipnUrl, Duration requestTimeout) {
        if (!"2.1.0".equals(version)) throw new IllegalArgumentException("checkout.vnpay.version must be 2.1.0");
        if (tmnCode.isBlank() || hashSecret.isBlank())
            throw new IllegalArgumentException("checkout.vnpay.tmn-code and hash-secret are required when enabled");
        requireHttps("payment-url", paymentUrl);
        requireHttps("api-url", apiUrl);
        requireHttps("ipn-url", ipnUrl);
        if (returnUrl.isBlank()) throw new IllegalArgumentException("checkout.vnpay.return-url is required when enabled");
        if (requestTimeout.isNegative() || requestTimeout.isZero() || requestTimeout.compareTo(Duration.ofMinutes(2)) > 0)
            throw new IllegalArgumentException("checkout.vnpay.request-timeout must be between 1ms and 2m");
    }

    private static void requireHttps(String name, String value) {
        URI uri = URI.create(value.isBlank() ? "x:" : value);
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null)
            throw new IllegalArgumentException("checkout.vnpay." + name + " must be an HTTPS URL when enabled");
    }

    @Override public String toString() { return "VnpayProperties[enabled=" + enabled + "]"; }
}
