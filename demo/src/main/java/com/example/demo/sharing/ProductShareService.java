package com.example.demo.sharing;

import com.example.demo.catalog.exception.CatalogStorageUnavailableException;
import com.example.demo.catalog.exception.ProductNotFoundException;
import com.example.demo.catalog.repository.ProductImageRepository;
import com.example.demo.catalog.repository.ProductRepository;
import com.example.demo.catalog.storage.ProductImageStorage;
import com.example.demo.catalog.storage.ProductImageStorage.PreparedReadSigner;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class ProductShareService {
    private static final Logger LOG = LoggerFactory.getLogger(ProductShareService.class);
    static final int MAX_CODE_ATTEMPTS = 8;

    private final ProductRepository products;
    private final ProductImageRepository images;
    private final ProductImageStorage imageStorage;
    private final ProductShareStore store;
    private final ShortCodeGenerator codes;
    private final ProductSharingProperties properties;
    private final TransactionTemplate transactions;

    ProductShareService(ProductRepository products, ProductImageRepository images,
            ProductImageStorage imageStorage, ProductShareStore store, ShortCodeGenerator codes,
            ProductSharingProperties properties, PlatformTransactionManager manager) {
        this.products = products;
        this.images = images;
        this.imageStorage = imageStorage;
        this.store = store;
        this.codes = codes;
        this.properties = properties;
        transactions = new TransactionTemplate(manager);
        transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    record ShareLink(UUID productId, String shortUrl, String originalUrl) {}

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ShareLink getOrCreate(UUID productId) {
        products.findPublishedForShare(productId).orElseThrow(ProductNotFoundException::new);
        Optional<String> existing = store.countExistingRequest(productId);
        for (int attempt = 0; existing.isEmpty() && attempt < MAX_CODE_ATTEMPTS; attempt++) {
            String candidate = codes.next();
            if (store.tryCreate(productId, candidate)) {
                existing = Optional.of(candidate);
            } else {
                // A committed concurrent insert for this Product is visible to the next statement.
                existing = store.countExistingRequest(productId);
            }
        }
        String code = existing.orElseThrow(CodeCapacityException::new);
        return new ShareLink(productId, properties.shortUrl(code), properties.productUrl(productId));
    }

    Optional<String> resolve(String code, boolean countVisit) {
        return store.findProduct(code).flatMap(productId -> {
            try (PreparedReadSigner signer = prepareSigner(productId)) {
                return transactions.execute(status -> products.findPublishedForShare(productId)
                        .filter(product -> store.findProduct(code).filter(productId::equals).isPresent())
                        .map(product -> {
                            String html = ProductSharePage.available(product.getName(), product.getDescription(),
                                    imageUrl(productId, signer), properties.shortUrl(code), properties.productUrl(productId));
                            if (countVisit) {
                                store.countVisit(code);
                            }
                            return html;
                        }));
            }
        });
    }

    private PreparedReadSigner prepareSigner(UUID productId) {
        // Resolve credentials before taking any Product lock. Recheck the current image under the lock.
        if (images.findCartPrimaryImages(List.of(productId)).isEmpty()) {
            return null;
        }
        try {
            return imageStorage.prepareReadSigner();
        } catch (CatalogStorageUnavailableException unavailable) {
            LOG.debug("Product share image signer unavailable");
            return null;
        }
    }

    private String imageUrl(UUID productId, PreparedReadSigner signer) {
        if (signer != null) {
            var primary = images.findCartPrimaryImages(List.of(productId));
            if (!primary.isEmpty()) {
                try {
                    String signed = signer.signReadUrl((String) primary.getFirst()[1]);
                    if (signed != null && ProductSharingProperties.isWebUrl(URI.create(signed))) {
                        return signed;
                    }
                } catch (CatalogStorageUnavailableException | IllegalArgumentException unavailable) {
                    LOG.debug("Product share image could not produce a public URL");
                }
            }
        }
        return properties.defaultImageUrl();
    }

    static final class CodeCapacityException extends RuntimeException {
        CodeCapacityException() {
            super("Unable to allocate a Product share code");
        }
    }
}
