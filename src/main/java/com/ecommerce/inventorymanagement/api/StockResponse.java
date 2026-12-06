package com.ecommerce.inventorymanagement.api;

import com.ecommerce.inventorymanagement.domain.StockItem;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * Stock of one product.
 *
 * @param productId product ID
 * @param available quantity that can be ordered now
 * @param reserved quantity held for orders being paid for
 */
@Schema(name = "Stock")
public record StockResponse(UUID productId, long available, long reserved) {

    /**
     * Maps an entity to its API form.
     *
     * @param item the stock row
     * @return the response body
     */
    public static StockResponse from(StockItem item) {
        return new StockResponse(item.getProductId(), item.getAvailable(), item.getReserved());
    }
}
