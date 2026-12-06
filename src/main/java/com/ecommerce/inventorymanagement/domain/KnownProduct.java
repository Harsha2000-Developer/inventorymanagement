package com.ecommerce.inventorymanagement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

/**
 * This service's copy of a catalog product, built from {@code products.v1}. Only what inventory
 * needs is kept: whether the product exists and is on sale.
 */
@Entity
@Table(name = "known_products")
public class KnownProduct {

    @Id
    @Column(name = "product_id")
    private UUID productId;

    @Column(nullable = false)
    private boolean active;

    @Column(nullable = false)
    private long revision;

    /** Required by JPA. */
    protected KnownProduct() {}

    /**
     * Creates the copy.
     *
     * @param productId product ID
     * @param active whether it is on sale
     * @param revision the snapshot's revision
     */
    public KnownProduct(UUID productId, boolean active, long revision) {
        this.productId = productId;
        this.active = active;
        this.revision = revision;
    }

    /**
     * Applies a snapshot if it is newer than the one already held.
     *
     * @param active whether it is on sale
     * @param revision the snapshot's revision
     * @return {@code true} if applied, {@code false} if the snapshot was stale
     */
    public boolean apply(boolean active, long revision) {
        if (revision <= this.revision) {
            return false;
        }
        this.active = active;
        this.revision = revision;
        return true;
    }

    /** @return the product ID */
    public UUID getProductId() {
        return productId;
    }

    /** @return whether it is on sale */
    public boolean isActive() {
        return active;
    }

    /** @return the latest applied revision */
    public long getRevision() {
        return revision;
    }
}
