package com.ecommerce.inventorymanagement;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "stock")
class StockEntity implements Persistable<UUID> {
    @Id
    @Column(name = "product_id")
    private UUID productId;
    @Column(nullable = false)
    private long available;

    @Transient
    private boolean newEntity = true;

    protected StockEntity() {}

    StockEntity(UUID productId, long available) {
        this.productId = productId;
        this.available = available;
    }

    long available() {
        return available;
    }

    void setAvailable(long available) {
        this.available = available;
    }

    void adjust(int delta) {
        available += delta;
    }

    @Override
    public UUID getId() {
        return productId;
    }

    @Override
    public boolean isNew() {
        return newEntity;
    }

    @PostLoad
    @PostPersist
    void markPersisted() {
        newEntity = false;
    }
}
