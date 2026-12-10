package com.ecommerce.inventorymanagement.event.outgoing;

import java.util.List;
import java.util.UUID;

/** Replies published on {@code inventory.v1}, keyed by order ID. */
public final class InventoryEvents {

    /** All requested items are held for the order. */
    public static final String STOCK_RESERVED = "com.ecommerce.inventory.StockReserved";
    /** The order cannot be reserved; nothing is held. */
    public static final String STOCK_REJECTED = "com.ecommerce.inventory.StockRejected";
    /** Held items were taken out of stock for good. */
    public static final String RESERVATION_COMMITTED = "com.ecommerce.inventory.ReservationCommitted";
    /** Held items, if any, went back into stock. */
    public static final String RESERVATION_RELEASED = "com.ecommerce.inventory.ReservationReleased";

    private InventoryEvents() {}

    /**
     * Stock is held for the order.
     *
     * @param orderId the order
     */
    public record StockReserved(UUID orderId) {}

    /**
     * The order could not be reserved.
     *
     * @param orderId the order
     * @param reason {@code OUT_OF_STOCK}, {@code PRODUCT_UNAVAILABLE} or {@code RESERVATION_RELEASED}
     * @param productIds the products that caused the rejection
     */
    public record StockRejected(UUID orderId, String reason, List<UUID> productIds) {}

    /**
     * The reservation became permanent.
     *
     * @param orderId the order
     */
    public record ReservationCommitted(UUID orderId) {}

    /**
     * The reservation was released.
     *
     * @param orderId the order
     */
    public record ReservationReleased(UUID orderId) {}
}
