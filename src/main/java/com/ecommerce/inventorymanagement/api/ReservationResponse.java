package com.ecommerce.inventorymanagement.api;

import com.ecommerce.inventorymanagement.domain.Reservation;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * An order's reservation, for support and operations.
 *
 * @param orderId the order
 * @param status {@code RESERVED}, {@code REJECTED}, {@code COMMITTED} or {@code RELEASED}
 * @param items quantity per product
 * @param rejectReason why it was rejected, if it was
 * @param rejectedProductIds products that caused a rejection
 * @param createdAt creation time
 * @param updatedAt last change time
 */
@Schema(name = "Reservation")
public record ReservationResponse(UUID orderId, String status, Map<UUID, Integer> items, String rejectReason,
        List<UUID> rejectedProductIds, Instant createdAt, Instant updatedAt) {

    /**
     * Maps an entity to its API form.
     *
     * @param reservation the reservation
     * @return the response body
     */
    public static ReservationResponse from(Reservation reservation) {
        return new ReservationResponse(reservation.getOrderId(), reservation.getStatus().name(),
                Map.copyOf(reservation.getItems()), reservation.getRejectReason(),
                reservation.getRejectedProductIds() == null ? List.of() : reservation.getRejectedProductIds(),
                reservation.getCreatedAt(), reservation.getUpdatedAt());
    }
}
