package com.example.demo.sharing;

import java.util.regex.Pattern;
import org.springframework.web.util.HtmlUtils;

final class ProductSharePage {
    private static final String BRAND = "Chạm Tech";
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final String DEFAULT_DESCRIPTION = "Xem thông tin sản phẩm tại Chạm Tech.";
    private static final String HEADER = """
            <!doctype html>
            <html lang="vi" prefix="og: https://ogp.me/ns#">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            """;

    private ProductSharePage() {
    }

    static String available(String name, String description, String image, String shareUrl, String productUrl) {
        String title = summarize(name, BRAND, 120);
        String summary = summarize(description, DEFAULT_DESCRIPTION, 200);
        String escapedTitle = escape(title);
        return HEADER + """
                <title>%s</title>
                <link rel="canonical" href="%s">
                %s%s%s%s%s%s</head>
                <body><main>
                <p>%s</p>
                <h1>%s</h1>
                <p>%s</p>
                <p><a href="%s">Xem chi tiết sản phẩm</a></p>
                </main></body></html>
                """.formatted(escapedTitle, escape(shareUrl),
                meta("title", title), meta("description", summary), meta("url", shareUrl),
                meta("type", "website"), meta("site_name", BRAND),
                image == null ? "" : meta("image", image),
                BRAND, escapedTitle, escape(summary), escape(productUrl));
    }

    static String message(String title) {
        String escaped = escape(title);
        return HEADER + """
                <title>%s</title>
                </head><body><main><h1>%s</h1></main></body></html>
                """.formatted(escaped, escaped);
    }

    private static String meta(String property, String value) {
        return "<meta property=\"og:" + property + "\" content=\"" + escape(value) + "\">\n";
    }

    private static String summarize(String value, String fallback, int limit) {
        if (value == null) {
            return fallback;
        }
        String text = WHITESPACE.matcher(value).replaceAll(" ").strip();
        if (text.isEmpty()) {
            return fallback;
        }
        if (text.codePointCount(0, text.length()) <= limit) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, limit - 1)).stripTrailing() + "…";
    }

    private static String escape(String value) {
        return HtmlUtils.htmlEscape(value, "UTF-8");
    }
}
