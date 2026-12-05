package com.example.demo.sharing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.demo.catalog.exception.ProductNotFoundException;
import com.example.demo.catalog.repository.CatalogPublicViews;
import com.example.demo.catalog.repository.ProductImageRepository;
import com.example.demo.catalog.repository.ProductRepository;
import com.example.demo.catalog.storage.ProductImageStorage;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class ProductShareServiceTest {
    private static final String FIRST = "First001";
    private static final String SECOND = "Second01";

    private final UUID productId = UUID.randomUUID();
    private final ProductRepository products = mock(ProductRepository.class);
    private final ProductShareStore store = mock(ProductShareStore.class);
    private final ShortCodeGenerator codes = mock(ShortCodeGenerator.class);
    private final CatalogPublicViews.Product product = mock(CatalogPublicViews.Product.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final ProductShareService service = new ProductShareService(products,
            mock(ProductImageRepository.class), mock(ProductImageStorage.class), store, codes,
            new ProductSharingProperties("https://store.test", "https://share.test", "/products", null, 10, 10, 10),
            transactions);

    @Test
    void reusesExistingCodeAndCountsOneAcceptedRequest() {
        published();
        when(store.countExistingRequest(productId)).thenReturn(Optional.of(FIRST));

        assertThat(service.getOrCreate(productId)).isEqualTo(new ProductShareService.ShareLink(
                productId, "https://share.test/s/" + FIRST, "https://store.test/products/" + productId));
        verify(store).countExistingRequest(productId);
        verifyNoInteractions(codes);
    }

    @Test
    void createsOnlyAfterPublicationAndAnEmptyAssociationLookup() {
        published();
        when(codes.next()).thenReturn(FIRST);
        when(store.tryCreate(productId, FIRST)).thenReturn(true);

        assertThat(service.getOrCreate(productId).shortUrl()).endsWith("/" + FIRST);
        var ordered = org.mockito.Mockito.inOrder(products, store);
        ordered.verify(products).findPublishedForShare(productId);
        ordered.verify(store).countExistingRequest(productId);
        ordered.verify(store).tryCreate(productId, FIRST);
        ordered.verifyNoMoreInteractions();
    }

    @Test
    void rejectsAnInaccessibleProductBeforeAttemptingPersistence() {
        assertThatThrownBy(() -> service.getOrCreate(productId)).isInstanceOf(ProductNotFoundException.class);
        verifyNoInteractions(store, codes);
    }

    @Test
    void retriesCollisionWhenNoConcurrentAssociationWasCreated() {
        published();
        when(codes.next()).thenReturn(FIRST, SECOND);
        when(store.tryCreate(productId, SECOND)).thenReturn(true);

        assertThat(service.getOrCreate(productId).shortUrl()).endsWith("/" + SECOND);
        verify(store, times(2)).countExistingRequest(productId);
        verify(store).tryCreate(productId, FIRST);
        verify(store).tryCreate(productId, SECOND);
    }

    @Test
    void stopsAfterTheBoundedNumberOfCollisions() {
        published();
        when(codes.next()).thenReturn(FIRST);

        assertThatThrownBy(() -> service.getOrCreate(productId))
                .isInstanceOf(ProductShareService.CodeCapacityException.class);
        verify(store, times(ProductShareService.MAX_CODE_ATTEMPTS)).tryCreate(productId, FIRST);
    }

    @Test
    void countsOnlyGetForCurrentlyAvailableAssociation() {
        published();
        when(product.getName()).thenReturn("Máy tính");
        when(store.findProduct(FIRST)).thenReturn(Optional.of(productId));
        when(transactions.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());

        assertThat(service.resolve(FIRST, false)).hasValueSatisfying(html -> assertThat(html).contains("Máy tính"));
        assertThat(service.resolve(FIRST, true)).isPresent();
        verify(store).countVisit(FIRST);
    }

    @Test
    void omitsTheVisitIfPublicationIsRevoked() {
        when(store.findProduct(FIRST)).thenReturn(Optional.of(productId));
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        assertThat(service.resolve(FIRST, true)).isEmpty();
        verify(store).findProduct(FIRST);
        org.mockito.Mockito.verifyNoMoreInteractions(store);
    }

    private void published() {
        when(products.findPublishedForShare(productId)).thenReturn(Optional.of(product));
    }
}
