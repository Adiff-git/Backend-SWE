package com.example.demo.documentation;

import com.example.demo.catalog.search.ProductSearchSort;
import com.example.demo.order.dto.request.OrderListRequest;
import com.example.demo.order.entity.OrderStatus;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.BooleanSchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfiguration {
    @Bean
    public OpenAPI applicationOpenApi() {
        return new OpenAPI().info(new Info()
                .title("Backend SWE API")
                .version("v1")
                .description("Private university course project. Log in using /api/auth/login, copy the JWT "
                        + "from the Authorization response header, and enter it in Authorize without the Bearer prefix."))
                .components(new Components().addSecuritySchemes("bearerAuth", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")));
    }

    @Bean
    public OpenApiCustomizer applicationDocumentation() {
        return openApi -> {
            openApi.getPaths().forEach((path, item) -> {
                boolean authenticatedPath = path.equals("/api/me") || path.startsWith("/api/me/")
                        || path.startsWith("/api/users/") || path.startsWith("/api/admin/")
                        || path.equals("/api/auth/password") || path.equals("/api/auth/account/deactivate")
                        || path.startsWith("/api/image-uploads");
                item.readOperationsMap().forEach((method, operation) -> {
                    boolean optionalBearer = path.equals("/api/products/{productId}/share-link")
                            || path.equals("/s/{shortCode}") || path.equals("/api/chat");
                    boolean catalogWrite = path.startsWith("/api/products/") && !path.equals("/api/products/compare")
                            && method != PathItem.HttpMethod.GET;
                    if (optionalBearer) {
                        operation.setSecurity(List.of(new SecurityRequirement(), new SecurityRequirement().addList("bearerAuth")));
                    } else if ((authenticatedPath || catalogWrite) && operation.getSecurity() == null) {
                        operation.addSecurityItem(new SecurityRequirement().addList("bearerAuth"));
                    }
                });
            });
            documentQueries(openApi);
            PathItem login = openApi.getPaths().get("/api/auth/login");
            if (login != null && login.getPost() != null && login.getPost().getResponses().get("200") != null) {
                login.getPost().getResponses().get("200").addHeaderObject("Authorization", new Header()
                        .description("Bearer JWT. Copy the token into Authorize without the Bearer prefix.")
                        .schema(new StringSchema()));
            }
        };
    }

    private void documentQueries(OpenAPI openApi) {
        PathItem catalog = openApi.getPaths().get("/api/products");
        if (catalog != null && catalog.getGet() != null) {
            catalog.getGet().setParameters(List.of(page(), size(),
                    query("q", new StringSchema(), "Search text; required for relevance sorting."),
                    query("categoryId", new StringSchema().format("uuid"), "Category identifier."),
                    query("brandId", new ArraySchema().items(new StringSchema().format("uuid")).maxItems(20),
                            "Brand identifiers, sent as repeated brandId query parameters.")
                            .style(Parameter.StyleEnum.FORM).explode(true),
                    query("minPrice", new StringSchema().pattern("^(0|[1-9][0-9]{0,29})$"), "Minimum whole VND price."),
                    query("maxPrice", new StringSchema().pattern("^(0|[1-9][0-9]{0,29})$"), "Maximum whole VND price."),
                    query("sort", new StringSchema()._enum(Arrays.stream(ProductSearchSort.values())
                            .map(ProductSearchSort::getParameterValue).toList()), "Supported catalog sort."),
                    query("specFilters", new StringSchema(), "JSON specification filter groups. Requires categoryId."),
                    inStockOnly(), onSale(), popularityWindow()));
        }
        PathItem popular = openApi.getPaths().get("/api/products/popular");
        if (popular != null && popular.getGet() != null) {
            popular.getGet().setParameters(List.of(page(), boundedSize(50, 12),
                    query("categoryId", new StringSchema().format("uuid"), "Limit results to the category and its descendants."),
                    inStockOnly(), onSale(), popularityWindow()));
        }
        PathItem recentlyViewed = openApi.getPaths().get("/api/me/recently-viewed");
        if (recentlyViewed != null && recentlyViewed.getGet() != null) {
            recentlyViewed.getGet().setParameters(List.of(
                    query("page", new IntegerSchema().minimum(BigDecimal.ZERO).maximum(BigDecimal.valueOf(100_000))._default(0),
                            "Zero-based page number."),
                    boundedSize(50, 12)));
        }
        documentSalesQueries(openApi);
        PathItem orders = openApi.getPaths().get("/api/me/orders");
        if (orders != null && orders.getGet() != null) {
            orders.getGet().setParameters(List.of(page(), size(),
                    query("status", new StringSchema()._enum(Arrays.stream(OrderStatus.values()).map(Enum::name).toList()),
                            "Optional order status."),
                    query("from", new StringSchema().format("date-time").example("2026-12-01T00:00:00+07:00"),
                            "Inclusive lower bound on placedAt, with up to microsecond precision."),
                    query("to", new StringSchema().format("date-time").example("2027-01-01T00:00:00+07:00"),
                            "Exclusive upper bound on placedAt, with up to microsecond precision. Must be later than from when both are supplied."),
                    query("sort", new StringSchema()._enum(OrderListRequest.SORTS.stream().sorted().toList())
                            ._default("placedAt,desc"), "Order sort, followed by ID for stable pagination.")));
        }
        PathItem reviews = openApi.getPaths().get("/api/products/{productId}/reviews");
        if (reviews != null && reviews.getGet() != null) {
            List<Parameter> parameters = pathParameters(reviews.getGet());
            parameters.addAll(List.of(page(), size(),
                    query("sort", new StringSchema()._enum(List.of("createdAt,asc", "createdAt,desc", "rating,asc", "rating,desc"))
                            ._default("createdAt,desc"), "Review sort."),
                    query("rating", new IntegerSchema().minimum(BigDecimal.ONE).maximum(BigDecimal.valueOf(5)), "Exact star rating."),
                    query("hasImages", new BooleanSchema(), "Filter by attached review images."),
                    query("hasComment", new BooleanSchema(), "Filter by a nonempty comment.")));
            reviews.getGet().setParameters(parameters);
        }
        PathItem wishlist = openApi.getPaths().get("/api/me/wishlist");
        if (wishlist != null && wishlist.getGet() != null) {
            wishlist.getGet().setParameters(List.of(page(), size()));
        }
        PathItem wishlistItem = openApi.getPaths().get("/api/me/wishlist/{productId}");
        if (wishlistItem != null) {
            wishlistItem.readOperations().forEach(operation -> {
                operation.setParameters(pathParameters(operation));
                operation.setRequestBody(null);
            });
        }
    }

    private void documentSalesQueries(OpenAPI openApi) {
        for (String path : List.of("/api/admin/sales/overview", "/api/admin/sales/statistics",
                "/api/admin/sales/statistics/export")) {
            PathItem sales = openApi.getPaths().get(path);
            if (sales == null || sales.getGet() == null) {
                continue;
            }
            List<Parameter> parameters = new ArrayList<>(List.of(
                    query("from", new StringSchema().format("date-time"),
                            "Inclusive start with explicit offset. Supply both bounds or neither. Defaults to UTC midnight 29 days ago."),
                    query("to", new StringSchema().format("date-time"),
                            "Exclusive end. Defaults to the request time. The interval may cover at most 366 UTC dates."),
                    query("sort", new StringSchema()._enum(List.of("units", "value"))._default("units"), "Top-products sort."),
                    query("categoryId", new StringSchema().format("uuid"), "Current category filter for top products."),
                    query("q", new StringSchema().minLength(1).maxLength(100),
                            "Case-insensitive product name filter for top products."),
                    query("page", new IntegerSchema().minimum(BigDecimal.ZERO)._default(0),
                            "Zero-based product page. page × size must be at most 10,000."),
                    size()));
            if (!path.endsWith("/overview")) {
                parameters.add(query("timezone", new StringSchema()._default("Z").example("Asia/Ho_Chi_Minh"),
                        "Java ZoneId for daily buckets. The default Z is UTC."));
                parameters.add(query("compare", new BooleanSchema()._default(true),
                        "Compare with the preceding interval of equal duration."));
            }
            sales.getGet().setParameters(parameters);
        }
        PathItem csv = openApi.getPaths().get("/api/admin/sales/statistics/export");
        if (csv != null && csv.getGet() != null && csv.getGet().getResponses().get("200") != null) {
            csv.getGet().getResponses().get("200")
                    .description("UTF-8 CSV attachment with a byte-order mark.")
                    .content(new Content().addMediaType("text/csv; charset=UTF-8", new MediaType().schema(new StringSchema())))
                    .addHeaderObject("Content-Disposition", new Header().description("Attachment filename.").schema(new StringSchema()));
        }
    }

    private Parameter inStockOnly() {
        return query("inStockOnly", new BooleanSchema()._default(false),
                "Require an eligible variant with positive sellable stock.");
    }

    private Parameter onSale() {
        return query("onSale", new BooleanSchema()._default(false), "Require an active direct product discount.");
    }

    private Parameter popularityWindow() {
        return query("windowDays", new IntegerSchema().minimum(BigDecimal.ONE).maximum(BigDecimal.valueOf(365))._default(90),
                "Lookback in days for popularity ranking. Applies only when ranking by popularity.");
    }

    private List<Parameter> pathParameters(Operation operation) {
        List<Parameter> parameters = new ArrayList<>();
        if (operation.getParameters() != null) {
            operation.getParameters().stream().filter(parameter -> "path".equals(parameter.getIn()))
                    .forEach(parameters::add);
        }
        return parameters;
    }

    private Parameter page() {
        return query("page", new IntegerSchema().minimum(BigDecimal.ZERO)._default(0), "Zero-based page number.");
    }

    private Parameter size() {
        return boundedSize(100, 20);
    }

    private Parameter boundedSize(int maximum, int defaultSize) {
        return query("size", new IntegerSchema().minimum(BigDecimal.ONE).maximum(BigDecimal.valueOf(maximum))._default(defaultSize),
                "Page size.");
    }

    private Parameter query(String name, Schema<?> schema, String description) {
        return new Parameter().name(name).in("query").required(false).schema(schema).description(description);
    }
}
