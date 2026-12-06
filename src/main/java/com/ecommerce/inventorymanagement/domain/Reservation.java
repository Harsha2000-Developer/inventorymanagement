package com.ecommerce.inventorymanagement.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

/**
 * Stock held for one order. Its ID is the order ID, so each order has at most one reservation and
 * repeated commands find the existing one.
 *
 * <pre>
 *   RESERVED ──commit──▶ COMMITTED
 *      │
 *      └──release──▶ RELEASED ◀──release── REJECTED
 * </pre>
 */
@Entity
@Table(name = "reservations")
public class Reservation {

    /** Lifecycle of a reservation. */
    public enum Status {
        /** Stock is held. */
        RESERVED,
        /** The request could not be met; nothing is held. */
        REJECTED,
        /** The order was paid; the stock is gone for good. */
        COMMITTED,
        /** The hold was cancelled and the stock returned. */
        RELEASED
    }

    @Id
    @Column(name = "order_id")
    private UUID orderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "reservation_items", joinColumns = @JoinColumn(name = "order_id"))
    @MapKeyColumn(name = "product_id")
    @Column(name = "quantity", nullable = false)
    private Map<UUID, Integer> items = new TreeMap<>();

    @Column(name = "reject_reason", length = 40)
    private String rejectReason;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "rejected_product_ids", columnDefinition = "jsonb")
    private List<UUID> rejectedProductIds;

    @Version
    private Long version;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Required by JPA. */
    protected Reservation() {}

    private Reservation(UUID orderId, Status status, Map<UUID, Integer> items) {
        this.orderId = orderId;
        this.status = status;
        this.items = new TreeMap<>(items);
    }

    /**
     * A reservation that holds stock.
     *
     * @param orderId the order
     * @param items quantity per product
     * @return the reservation
     */
    public static Reservation reserved(UUID orderId, Map<UUID, Integer> items) {
        return new Reservation(orderId, Status.RESERVED, items);
    }

    /**
     * A reservation that could not be met.
     *
     * @param orderId the order
     * @param items requested quantity per product
     * @param reason why
     * @param productIds the products at fault
     * @return the reservation
     */
    public static Reservation rejected(UUID orderId, Map<UUID, Integer> items, String reason, List<UUID> productIds) {
        Reservation reservation = new Reservation(orderId, Status.REJECTED, items);
        reservation.rejectReason = reason;
        reservation.rejectedProductIds = List.copyOf(productIds);
        return reservation;
    }

    /**
     * A release that arrived before the reservation; blocks a late reserve command for the order.
     *
     * @param orderId the order
     * @return the reservation
     */
    public static Reservation releasedBeforeReserve(UUID orderId) {
        return new Reservation(orderId, Status.RELEASED, Map.of());
    }

    /**
     * Marks the held stock as sold.
     */
    public void markCommitted() {
        this.status = Status.COMMITTED;
    }

    /**
     * Marks the hold as cancelled.
     */
    public void markReleased() {
        this.status = Status.RELEASED;
    }

    /** @return the order ID */
    public UUID getOrderId() {
        return orderId;
    }

    /** @return the status */
    public Status getStatus() {
        return status;
    }

    /** @return quantity per product, ordered by product ID */
    public Map<UUID, Integer> getItems() {
        return items;
    }

    /** @return why it was rejected, or {@code null} */
    public String getRejectReason() {
        return rejectReason;
    }

    /** @return the products that caused a rejection, or {@code null} */
    public List<UUID> getRejectedProductIds() {
        return rejectedProductIds;
    }

    /** @return when it was created */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /** @return when it last changed */
    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
