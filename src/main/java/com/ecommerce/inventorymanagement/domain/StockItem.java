package com.ecommerce.inventorymanagement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UpdateTimestamp;

/**
 * Stock of one product. {@code available} can be sold; {@code reserved} is held for orders that
 * are still being paid for. Both are never negative (also enforced by the database).
 */
@Entity
@Table(name = "stock_items")
public class StockItem {

    @Id
    @Column(name = "product_id")
    private UUID productId;

    @Column(nullable = false)
    private long available;

    @Column(nullable = false)
    private long reserved;

    @Version
    private Long version;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Required by JPA. */
    protected StockItem() {}

    /**
     * Creates an empty stock row.
     *
     * @param productId product ID
     */
    public StockItem(UUID productId) {
        this.productId = productId;
    }

    /**
     * Sets the sellable quantity after a stock count. Reserved items are not affected.
     *
     * @param available new sellable quantity, not negative
     */
    public void setAvailable(long available) {
        if (available < 0) {
            throw new IllegalArgumentException("available must not be negative");
        }
        this.available = available;
    }

    /**
     * Whether a quantity can be reserved.
     *
     * @param quantity requested quantity
     * @return {@code true} if enough is available
     */
    public boolean canReserve(int quantity) {
        return available >= quantity;
    }

    /**
     * Moves a quantity from available to reserved.
     *
     * @param quantity quantity, at most {@link #getAvailable()}
     */
    public void reserve(int quantity) {
        if (!canReserve(quantity)) {
            throw new IllegalStateException("Not enough stock for " + productId);
        }
        available -= quantity;
        reserved += quantity;
    }

    /**
     * Removes reserved items for good (the order was paid).
     *
     * @param quantity previously reserved quantity
     */
    public void commit(int quantity) {
        reserved -= Math.min(quantity, reserved);
    }

    /**
     * Returns reserved items to available stock.
     *
     * @param quantity previously reserved quantity
     */
    public void release(int quantity) {
        int returned = (int) Math.min(quantity, reserved);
        reserved -= returned;
        available += returned;
    }

    /** @return the product ID */
    public UUID getProductId() {
        return productId;
    }

    /** @return the sellable quantity */
    public long getAvailable() {
        return available;
    }

    /** @return the quantity held for unpaid orders */
    public long getReserved() {
        return reserved;
    }

    /** @return the optimistic-lock version */
    public Long getVersion() {
        return version;
    }

    /** @return when the row last changed */
    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
