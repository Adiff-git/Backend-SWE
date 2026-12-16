package com.example.demo.store.controller;

import com.example.demo.common.identity.CurrentUserIdProvider;
import com.example.demo.store.dto.response.StoreSettingsResponse;
import com.example.demo.store.exception.StoreSettingsMediaTypeException;
import com.example.demo.store.service.StoreSettingsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** UC-047: administrators read and replace the store configuration. */
@RestController
@RequestMapping("/api/admin/store-settings")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class AdminStoreSettingsController {
    private static final String CACHE_POLICY = "private, no-store";
    private final StoreSettingsService service;
    private final StoreSettingsRequestReader reader;
    private final CurrentUserIdProvider identity;

    @Operation(summary = "Read store settings and homepage content",
            description = "Includes inactive branches and banners, the current version, the last editor, the shipping fee and payment methods.")
    @GetMapping
    public ResponseEntity<StoreSettingsResponse.Admin> get() {
        return ResponseEntity.ok().header("Cache-Control", CACHE_POLICY).body(service.getAdminSettings());
    }

    @Operation(summary = "Replace store settings and homepage content",
            description = "Replaces the profile, branches, banners and featured products. Omit shippingFee or paymentMethods"
                    + " to retain their current values. expectedVersion must equal the current version, otherwise 409. Featured products"
                    + " must be published; new banner images must be completed uploads owned by the caller.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = com.example.demo.store.dto.request.StoreSettingsRequest.class),
                            examples = @ExampleObject(value = """
                                    {"expectedVersion":0,
                                     "store":{"name":"Chạm Tech","hotline":"1900 1234","email":"support@chamtech.vn"},
                                     "branches":[{"name":"Quận 1","address":"12 Lê Lợi, Quận 1, TP.HCM","phone":"028 1234 5678",
                                       "openingHours":"08:00-21:00","active":true}],
                                     "banners":[],"featuredProductIds":[],"shippingFee":30000,
                                     "paymentMethods":[{"code":"COD","enabled":true}]}
                                    """))))
    @ApiResponse(responseCode = "200", description = "Saved configuration")
    @ApiResponse(responseCode = "400", description = "Malformed body or invalid field (fieldErrors)")
    @ApiResponse(responseCode = "409", description = "Stale expectedVersion")
    @ApiResponse(responseCode = "415", description = "Content-Type is not application/json")
    @ApiResponse(responseCode = "422", description = "Unpublished product, unusable banner image or unknown payment method (fieldErrors)")
    @PutMapping
    public ResponseEntity<StoreSettingsResponse.Admin> replace(@RequestBody(required = false) byte[] body,
            HttpServletRequest request) {
        requireJson(request.getContentType());
        StoreSettingsResponse.Admin saved = service.replaceSettings(identity.getCurrentUserId(), reader.read(body));
        return ResponseEntity.ok().header("Cache-Control", CACHE_POLICY).body(saved);
    }

    @Operation(summary = "List saved store settings revisions, newest first")
    @ApiResponse(responseCode = "400", description = "page below 0 or size outside 1..100")
    @GetMapping("/revisions")
    public ResponseEntity<StoreSettingsResponse.RevisionPage> revisions(@RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok().header("Cache-Control", CACHE_POLICY).body(service.listRevisions(page, size));
    }

    private static void requireJson(String contentType) {
        try {
            if (contentType != null && MediaType.APPLICATION_JSON.isCompatibleWith(MediaType.parseMediaType(contentType))
                    && !MediaType.parseMediaType(contentType).isWildcardType()) return;
        } catch (InvalidMediaTypeException ignored) {
            // Reported below.
        }
        throw new StoreSettingsMediaTypeException();
    }
}
