package com.ecommerce.inventorymanagement;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "reservations")
class ReservationEntity implements Persistable<UUID> {
    @Id
    @Column(name = "order_id")
    private UUID orderId;
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 12)
    private Status status = Status.REJECTED;
    @ElementCollection
    @CollectionTable(name = "reservation_items", joinColumns = @JoinColumn(name = "order_id"))
    @MapKeyColumn(name = "product_id")
    @Column(name = "quantity", nullable = false)
    private Map<UUID, Integer> items = new HashMap<>();

    @Transient
    private boolean newEntity = true;

    protected ReservationEntity() {}

    ReservationEntity(UUID orderId, Map<UUID, Integer> requestedItems) {
        this.orderId = orderId;
        items.putAll(requestedItems);
    }

    Status status() {
        return status;
    }

    void setStatus(Status status) {
        this.status = status;
    }

    Map<UUID, Integer> items() {
        return items;
    }

    enum Status { RESERVED, COMMITTED, RELEASED, REJECTED }

    @Override
    public UUID getId() {
        return orderId;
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
