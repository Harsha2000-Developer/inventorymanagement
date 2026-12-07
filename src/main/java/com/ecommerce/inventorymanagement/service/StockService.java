package com.ecommerce.inventorymanagement.service;

import com.ecommerce.inventorymanagement.exception.ConflictException;
import com.ecommerce.inventorymanagement.exception.NotFoundException;
import com.ecommerce.inventorymanagement.model.StockItem;
import com.ecommerce.inventorymanagement.repository.ProductCopyRepository;
import com.ecommerce.inventorymanagement.repository.StockItemRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Stock levels as seen and set through the API. */
@Slf4j
@Service
@RequiredArgsConstructor
public class StockService {

    private final StockItemRepository stockItemRepository;
    private final ProductCopyRepository productCopyRepository;

    /**
     * Current stock of a product. A known product without a stock row has none.
     *
     * @param productId product ID
     * @return the stock
     * @throws NotFoundException if the catalog has no such product
     */
    @Transactional(readOnly = true)
    public StockItem getStock(UUID productId) {
        requireKnownProduct(productId);
        return stockItemRepository.findById(productId).orElseGet(() -> new StockItem(productId));
    }

    /**
     * Sets the sellable quantity after a stock count. Quantities held for orders stay held.
     *
     * @param productId product ID
     * @param available new sellable quantity
     * @return the stock after the change
     * @throws NotFoundException if the catalog has no such product
     */
    @Transactional
    public StockItem setAvailableStock(UUID productId, long available) {
        requireKnownProduct(productId);
        StockItem item = stockItemRepository.lock(productId).orElseGet(() -> new StockItem(productId));
        item.setAvailable(available);
        try {
            StockItem saved = stockItemRepository.saveAndFlush(item);
            log.info("Stock of product {} set to {} available", productId, available);
            return saved;
        } catch (DataIntegrityViolationException exception) {
            // Another request created the first row for this product at the same moment.
            log.warn("Two requests set the stock of product {} at the same time; asking the client to retry", productId);
            throw new ConflictException("CONCURRENT_UPDATE", "Stock was changed by another request. Retry.");
        }
    }

    private void requireKnownProduct(UUID productId) {
        if (!productCopyRepository.existsById(productId)) {
            log.debug("Product {} is not known to the inventory service", productId);
            throw new NotFoundException("PRODUCT_NOT_FOUND", "Product not found");
        }
    }
}
