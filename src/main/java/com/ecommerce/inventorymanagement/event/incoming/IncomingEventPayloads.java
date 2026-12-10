package com.ecommerce.inventorymanagement.event.incoming;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/** Payloads this service consumes, with the rules they must meet. */
public final class IncomingEventPayloads {

    /** Product created on {@code products.v1}. */
    public static final String PRODUCT_CREATED = "com.ecommerce.products.ProductCreated";
    /** Product changed on {@code products.v1}. */
    public static final String PRODUCT_UPDATED = "com.ecommerce.products.ProductUpdated";
    /** Command: hold stock for an order. */
    public static final String RESERVE_STOCK = "com.ecommerce.inventory.ReserveStock";
    /** Command: the order is paid; make the hold permanent. */
    public static final String COMMIT_RESERVATION = "com.ecommerce.inventory.CommitReservation";
    /** Command: cancel the hold. */
    public static final String RELEASE_RESERVATION = "com.ecommerce.inventory.ReleaseReservation";

    private IncomingEventPayloads() {}

    /**
     * The part of a product snapshot inventory uses. Other fields are ignored.
     *
     * @param productId product ID
     * @param active whether it is on sale
     * @param revision increases with every change
     */
    public record ProductSnapshot(@NotNull UUID productId, @NotNull Boolean active, @NotNull @PositiveOrZero Long revision) {}

    /**
     * Command to hold stock.
     *
     * @param orderId the order
     * @param items requested products, 1 to 100
     */
    public record ReserveStock(@NotNull UUID orderId, @NotEmpty @Size(max = 100) List<@Valid @NotNull Item> items) {}

    /**
     * One requested product.
     *
     * @param productId product ID
     * @param quantity quantity, 1 to 1000
     */
    public record Item(@NotNull UUID productId, @Min(1) @Max(1000) int quantity) {}

    /**
     * Command naming an order, used for commit and release.
     *
     * @param orderId the order
     */
    public record OrderCommand(@NotNull UUID orderId) {}
}
