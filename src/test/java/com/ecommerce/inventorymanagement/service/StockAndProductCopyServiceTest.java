package com.ecommerce.inventorymanagement.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ecommerce.inventorymanagement.exception.ConflictException;
import com.ecommerce.inventorymanagement.exception.NotFoundException;
import com.ecommerce.inventorymanagement.model.ProductCopy;
import com.ecommerce.inventorymanagement.model.StockItem;
import com.ecommerce.inventorymanagement.repository.ProductCopyRepository;
import com.ecommerce.inventorymanagement.repository.StockItemRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(MockitoExtension.class)
class StockAndProductCopyServiceTest {

    private static final UUID PRODUCT = UUID.randomUUID();

    @Mock
    private StockItemRepository stockItemRepository;
    @Mock
    private ProductCopyRepository productCopyRepository;

    @Test
    void knownProductWithoutStockRowHasNone() {
        when(productCopyRepository.existsById(PRODUCT)).thenReturn(true);
        when(stockItemRepository.findById(PRODUCT)).thenReturn(Optional.empty());

        StockItem item = new StockService(stockItemRepository, productCopyRepository).getStock(PRODUCT);

        assertThat(item.getAvailable()).isZero();
    }

    @Test
    void unknownProductIs404() {
        StockService stockService = new StockService(stockItemRepository, productCopyRepository);
        assertThatThrownBy(() -> stockService.getStock(PRODUCT)).isInstanceOf(NotFoundException.class)
                .extracting("code").isEqualTo("PRODUCT_NOT_FOUND");
        assertThatThrownBy(() -> stockService.setAvailableStock(PRODUCT, 3)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void setAvailableCreatesOrUpdatesRow() {
        when(productCopyRepository.existsById(PRODUCT)).thenReturn(true);
        when(stockItemRepository.lock(PRODUCT)).thenReturn(Optional.empty());
        when(stockItemRepository.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        assertThat(new StockService(stockItemRepository, productCopyRepository).setAvailableStock(PRODUCT, 7).getAvailable()).isEqualTo(7);
    }

    @Test
    void firstRowRaceIsAConflict() {
        when(productCopyRepository.existsById(PRODUCT)).thenReturn(true);
        when(stockItemRepository.lock(PRODUCT)).thenReturn(Optional.empty());
        when(stockItemRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("pk"));

        assertThatThrownBy(() -> new StockService(stockItemRepository, productCopyRepository).setAvailableStock(PRODUCT, 7))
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
        ProductCopyService productCopyService = new ProductCopyService(productCopyRepository);
        ProductCopy known = new ProductCopy(PRODUCT, true, 5);
        when(productCopyRepository.findById(PRODUCT)).thenReturn(Optional.of(known));

        productCopyService.saveProductCopy(PRODUCT, false, 4);
        assertThat(known.isActive()).isTrue();
        productCopyService.saveProductCopy(PRODUCT, false, 6);
        assertThat(known.isActive()).isFalse();
        assertThat(known.getRevision()).isEqualTo(6);
        verify(productCopyRepository, never()).save(any());
    }

    @Test
    void catalogAddsNewProducts() {
        when(productCopyRepository.findById(PRODUCT)).thenReturn(Optional.empty());

        new ProductCopyService(productCopyRepository).saveProductCopy(PRODUCT, true, 0);

        verify(productCopyRepository).save(any(ProductCopy.class));
    }
}
