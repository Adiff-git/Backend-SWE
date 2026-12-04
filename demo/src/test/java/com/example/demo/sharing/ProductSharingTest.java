package com.example.demo.sharing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ProductSharingTest {
    @Test
    void generatesEightBase62CharactersAndAcceptsBothCases() {
        var generator = new ShortCodeGenerator();
        for (int sample = 0; sample < 200; sample++) {
            assertThat(generator.next()).matches("[0-9A-Za-z]{8}");
        }
        assertThat(ShortCodeGenerator.valid("aB3xK9pL")).isTrue();
        assertThat(ShortCodeGenerator.valid("AB3xK9pL")).isTrue();
        assertThat(ShortCodeGenerator.valid(null)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "aB3xK9p", "aB3xK9pLL", "aB3xK9_L", "aB3xK9éL", "aB3xK9pL\n", "1234%678"})
    void rejectsInvalidCodes(String code) {
        assertThat(ShortCodeGenerator.valid(code)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"//evil.example", "https://trusted.test@evil.test", "http://localhost:70000",
            "https://trusted.test//evil", "https://trusted.test/app?query=x", "https://trusted.test/#fragment",
            "https://trusted.test/a/../b", "https://trusted.test/%2f%2fevil", "https://trusted.test/\r\n",
            "javascript:alert(1)", "http:opaque"})
    void rejectsUnsafeBaseUrls(String url) {
        assertThatIllegalArgumentException().isThrownBy(() -> properties(url, "/products", null));
    }

    @Test
    void constructsUrlsWithContextPrefixesAndRejectsUnsafeRouteOrImage() {
        var config = properties("https://store.test/shop/", "/products/", "https://media.test/default.png");
        var id = UUID.randomUUID();
        assertThat(config.productUrl(id)).isEqualTo("https://store.test/shop/products/" + id);
        assertThat(config.shortUrl("aB3xK9pL")).isEqualTo("https://share.test/gateway/s/aB3xK9pL");
        assertThatIllegalArgumentException().isThrownBy(() -> properties("https://store.test", "//evil", null));
        assertThatIllegalArgumentException().isThrownBy(() -> properties("https://store.test", "/products", "/missing"));
        assertThatIllegalArgumentException().isThrownBy(() -> new ProductSharingProperties(
                "https://store.test", "https://share.test", "/products", null, 0, 1, 1));
    }

    @Test
    void escapesMetadataAndCapsUnicodeByCodePoint() {
        String html = ProductSharePage.available("Máy \"<script>\uD83D\uDCBB", "\uD83D\uDCBB".repeat(250),
                "https://images.test/p?q=a&x=b", "https://share.test/s/12345678", "https://shop.test/products/id");
        assertThat(html).contains("Máy &quot;&lt;script&gt;\uD83D\uDCBB", "\uD83D\uDCBB".repeat(199) + "…", "q=a&amp;x=b",
                "href=\"https://shop.test/products/id\"").doesNotContain("<script>", "og:price");
        assertThat(ProductSharePage.available("  ", null, null, "https://share.test", "https://shop.test"))
                .contains("<title>Chạm Tech</title>", "Xem thông tin sản phẩm tại Chạm Tech.")
                .doesNotContain("og:image");
    }

    @Test
    void boundsAddressAllocationAndResetsSeparateScopes() {
        var nanos = new AtomicLong();
        var limiter = new ProductShareRateLimiter(properties("https://store.test", "/products", null), nanos::get);
        assertThat(limiter.shareRetryAfter("a")).isZero();
        assertThat(limiter.shareRetryAfter("a")).isEqualTo(60);
        assertThat(limiter.shareRetryAfter("b")).isZero();
        assertThat(limiter.shareRetryAfter("c")).isEqualTo(60);
        assertThat(limiter.resolutionRetryAfter("a")).isZero();
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(59));
        assertThat(limiter.shareRetryAfter("a")).isEqualTo(1);
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(1));
        assertThat(limiter.shareRetryAfter("c")).isZero();
        assertThat(limiter.shareRetryAfter("a")).isZero(); // Overflow has also reset.
    }

    private static ProductSharingProperties properties(String frontend, String path, String image) {
        return new ProductSharingProperties(frontend, "https://share.test/gateway/", path, image, 1, 1, 1);
    }
}
