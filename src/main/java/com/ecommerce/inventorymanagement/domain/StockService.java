package com.ecommerce.inventorymanagement.domain;

import com.ecommerce.inventorymanagement.persistence.KnownProductRepository;
import com.ecommerce.inventorymanagement.persistence.StockItemRepository;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Stock levels as seen and set through the API. */
@Service
public class StockService {

    private final StockItemRepository stock;
    private final KnownProductRepository products;

    /**
     * Creates the service.
     *
     * @param stock stock rows
     * @param products local product copies
     */
    public StockService(StockItemRepository stock, KnownProductRepository products) {
        this.stock = stock;
        this.products = products;
    }

    /**
     * Current stock of a product. A known product without a stock row has none.
     *
     * @param productId product ID
     * @return the stock
     * @throws NotFoundException if the catalog has no such product
     */
    @Transactional(readOnly = true)
    public StockItem get(UUID productId) {
        requireKnown(productId);
        return stock.findById(productId).orElseGet(() -> new StockItem(productId));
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
    public StockItem setAvailable(UUID productId, long available) {
        requireKnown(productId);
        StockItem item = stock.lock(productId).orElseGet(() -> new StockItem(productId));
        item.setAvailable(available);
        try {
            return stock.saveAndFlush(item);
        } catch (DataIntegrityViolationException exception) {
            // Another request created the first row for this product at the same moment.
            throw new ConflictException("CONCURRENT_UPDATE", "Stock was changed by another request. Retry.");
        }
    }

    private void requireKnown(UUID productId) {
        if (!products.existsById(productId)) {
            throw new NotFoundException("PRODUCT_NOT_FOUND", "Product not found");
        }
    }
}
