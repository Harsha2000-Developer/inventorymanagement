package com.ecommerce.inventorymanagement.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.UpdateTimestamp;

/**
 * Stock of one product. {@code available} can be sold; {@code reserved} is held for orders that
 * are still being paid for. Both are never negative (also enforced by the database).
 */
@Entity
@Table(name = "stock_items")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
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
}
