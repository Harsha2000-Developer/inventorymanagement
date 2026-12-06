package com.ecommerce.inventorymanagement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ecommerce.inventorymanagement.persistence.KnownProductRepository;
import com.ecommerce.inventorymanagement.persistence.StockItemRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(MockitoExtension.class)
class StockAndCatalogServiceTest {

    private static final UUID PRODUCT = UUID.randomUUID();

    @Mock
    private StockItemRepository stock;
    @Mock
    private KnownProductRepository products;

    @Test
    void knownProductWithoutStockRowHasNone() {
        when(products.existsById(PRODUCT)).thenReturn(true);
        when(stock.findById(PRODUCT)).thenReturn(Optional.empty());

        StockItem item = new StockService(stock, products).get(PRODUCT);

        assertThat(item.getAvailable()).isZero();
    }

    @Test
    void unknownProductIs404() {
        StockService service = new StockService(stock, products);
        assertThatThrownBy(() -> service.get(PRODUCT)).isInstanceOf(NotFoundException.class)
                .extracting("code").isEqualTo("PRODUCT_NOT_FOUND");
        assertThatThrownBy(() -> service.setAvailable(PRODUCT, 3)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void setAvailableCreatesOrUpdatesRow() {
        when(products.existsById(PRODUCT)).thenReturn(true);
        when(stock.lock(PRODUCT)).thenReturn(Optional.empty());
        when(stock.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        assertThat(new StockService(stock, products).setAvailable(PRODUCT, 7).getAvailable()).isEqualTo(7);
    }

    @Test
    void firstRowRaceIsAConflict() {
        when(products.existsById(PRODUCT)).thenReturn(true);
        when(stock.lock(PRODUCT)).thenReturn(Optional.empty());
        when(stock.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("pk"));

        assertThatThrownBy(() -> new StockService(stock, products).setAvailable(PRODUCT, 7))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void stockRulesNeverGoNegative() {
        StockItem item = new StockItem(PRODUCT);
        assertThatThrownBy(() -> item.setAvailable(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> item.reserve(1)).isInstanceOf(IllegalStateException.class);
        item.release(5);
        item.commit(5);
        assertThat(item.getAvailable()).isZero();
        assertThat(item.getReserved()).isZero();
    }

    @Test
    void catalogKeepsOnlyNewerSnapshots() {
        CatalogService catalog = new CatalogService(products);
        KnownProduct known = new KnownProduct(PRODUCT, true, 5);
        when(products.findById(PRODUCT)).thenReturn(Optional.of(known));

        catalog.apply(PRODUCT, false, 4);
        assertThat(known.isActive()).isTrue();
        catalog.apply(PRODUCT, false, 6);
        assertThat(known.isActive()).isFalse();
        assertThat(known.getRevision()).isEqualTo(6);
        verify(products, never()).save(any());
    }

    @Test
    void catalogAddsNewProducts() {
        when(products.findById(PRODUCT)).thenReturn(Optional.empty());

        new CatalogService(products).apply(PRODUCT, true, 0);

        verify(products).save(any(KnownProduct.class));
    }
}
