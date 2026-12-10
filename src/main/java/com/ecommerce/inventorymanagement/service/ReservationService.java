package com.ecommerce.inventorymanagement.service;

import com.ecommerce.inventorymanagement.event.KafkaTopics;
import com.ecommerce.inventorymanagement.event.outgoing.EventPublisher;
import com.ecommerce.inventorymanagement.event.outgoing.InventoryEvents;
import com.ecommerce.inventorymanagement.exception.ConflictException;
import com.ecommerce.inventorymanagement.exception.NotFoundException;
import com.ecommerce.inventorymanagement.model.Reservation.Status;
import com.ecommerce.inventorymanagement.model.Reservation;
import com.ecommerce.inventorymanagement.model.ReservationLine;
import com.ecommerce.inventorymanagement.model.StockItem;
import com.ecommerce.inventorymanagement.repository.ProductCopyRepository;
import com.ecommerce.inventorymanagement.repository.ReservationRepository;
import com.ecommerce.inventorymanagement.repository.StockItemRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The inventory side of the checkout saga: reserve, commit and release stock for an order.
 *
 * <p>Every command is answered on {@code inventory.v1} through the outbox, in the same transaction
 * as the stock change. Commands are idempotent per order: repeating one republishes the answer
 * without changing stock again, so the orchestrator can safely retry.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReservationService {

    /** Reject reason: at least one product does not have enough stock. */
    public static final String OUT_OF_STOCK = "OUT_OF_STOCK";
    /** Reject reason: at least one product is unknown or deactivated. */
    public static final String PRODUCT_UNAVAILABLE = "PRODUCT_UNAVAILABLE";
    /** Reject reason: the order was released (timed out) before the reserve command arrived. */
    public static final String RESERVATION_RELEASED = "RESERVATION_RELEASED";

    private final ReservationRepository reservationRepository;
    private final StockItemRepository stockItemRepository;
    private final ProductCopyRepository productCopyRepository;
    private final EventPublisher eventPublisher;
    private final MeterRegistry meters;

    /**
     * Holds stock for an order, all or nothing.
     *
     * @param orderId the order
     * @param lines requested products; repeated products are added up
     * @return the reservation, reserved or rejected
     */
    @Transactional
    public Reservation reserveStock(UUID orderId, List<ReservationLine> lines) {
        var existing = reservationRepository.lock(orderId);
        if (existing.isPresent()) {
            log.info("Stock for order {} was already handled ({}), sending the same answer again", orderId,
                    existing.get().getStatus());
            sendReservationResult(existing.get());
            return existing.get();
        }
        Map<UUID, Integer> items = lines.stream().collect(Collectors.toMap(
                ReservationLine::productId, ReservationLine::quantity, Integer::sum, TreeMap::new));

        List<UUID> unavailable = items.keySet().stream()
                .filter(id -> productCopyRepository.findById(id).map(product -> !product.isActive()).orElse(true))
                .toList();
        if (!unavailable.isEmpty()) {
            log.info("Cannot reserve stock for order {}: products {} are not on sale", orderId, unavailable);
            return rejectReservation(orderId, items, PRODUCT_UNAVAILABLE, unavailable);
        }

        Map<UUID, StockItem> locked = stockItemRepository.lockAll(items.keySet()).stream()
                .collect(Collectors.toMap(StockItem::getProductId, Function.identity()));
        List<UUID> insufficient = new ArrayList<>();
        items.forEach((productId, quantity) -> {
            StockItem item = locked.get(productId);
            if (item == null || !item.canReserve(quantity)) {
                insufficient.add(productId);
            }
        });
        if (!insufficient.isEmpty()) {
            log.info("Cannot reserve stock for order {}: not enough stock of {}", orderId, insufficient);
            return rejectReservation(orderId, items, OUT_OF_STOCK, insufficient);
        }

        items.forEach((productId, quantity) -> locked.get(productId).reserve(quantity));
        Reservation reservation = reservationRepository.save(Reservation.reserved(orderId, items));
        countOutcome("reserved");
        log.info("Reserved stock for order {}: {}", orderId, items);
        sendReservationResult(reservation);
        return reservation;
    }

    /**
     * Makes a reservation permanent after the order was paid.
     *
     * @param orderId the order
     * @return the reservation
     * @throws NotFoundException if the order has no reservation
     * @throws ConflictException if the reservation is not held
     */
    @Transactional
    public Reservation commitReservation(UUID orderId) {
        Reservation reservation = reservationRepository.lock(orderId)
                .orElseThrow(() -> {
                    log.warn("Asked to commit stock for order {} but there is no reservation", orderId);
                    return new NotFoundException("RESERVATION_NOT_FOUND", "Reservation not found");
                });
        switch (reservation.getStatus()) {
            case RESERVED -> {
                lockStockFor(reservation).forEach((item, quantity) -> item.commit(quantity));
                reservation.markCommitted();
                countOutcome("committed");
                log.info("Stock for order {} is now sold (reservation committed)", orderId);
            }
            case COMMITTED -> { /* Repeated command: answer again. */ }
            case REJECTED, RELEASED -> throw new ConflictException("RESERVATION_NOT_COMMITTABLE",
                    "Reservation " + orderId + " is " + reservation.getStatus());
        }
        eventPublisher.publish(KafkaTopics.INVENTORY, orderId.toString(), InventoryEvents.RESERVATION_COMMITTED,
                new InventoryEvents.ReservationCommitted(orderId));
        return reservation;
    }

    /**
     * Cancels a reservation and returns held stock. Releasing an order that was never reserved
     * records the release, so a reserve command that arrives later is rejected.
     *
     * @param orderId the order
     * @return the reservation
     * @throws ConflictException if the reservation was already committed
     */
    @Transactional
    public Reservation releaseReservation(UUID orderId) {
        Reservation reservation = reservationRepository.lock(orderId).orElse(null);
        if (reservation == null) {
            log.info("Release for order {} arrived before any reservation; remembering it so a late reserve is refused",
                    orderId);
            reservation = reservationRepository.save(Reservation.releasedBeforeReserve(orderId));
            countOutcome("released");
        } else {
            switch (reservation.getStatus()) {
                case RESERVED -> {
                    lockStockFor(reservation).forEach((item, quantity) -> item.release(quantity));
                    reservation.markReleased();
                    countOutcome("released");
                    log.info("Released the stock held for order {}", orderId);
                }
                case REJECTED -> reservation.markReleased();
                case RELEASED -> { /* Repeated command: answer again. */ }
                case COMMITTED -> throw new ConflictException("RESERVATION_ALREADY_COMMITTED",
                        "Reservation " + orderId + " is already committed");
            }
        }
        eventPublisher.publish(KafkaTopics.INVENTORY, orderId.toString(), InventoryEvents.RESERVATION_RELEASED,
                new InventoryEvents.ReservationReleased(orderId));
        return reservation;
    }

    /**
     * Finds the reservation of an order.
     *
     * @param orderId the order
     * @return the reservation
     * @throws NotFoundException if there is none
     */
    @Transactional(readOnly = true)
    public Reservation getReservation(UUID orderId) {
        return reservationRepository.findById(orderId)
                .orElseThrow(() -> new NotFoundException("RESERVATION_NOT_FOUND", "Reservation not found"));
    }

    private Reservation rejectReservation(UUID orderId, Map<UUID, Integer> items, String reason, List<UUID> productIds) {
        Reservation reservation = reservationRepository.save(Reservation.rejected(orderId, items, reason, productIds));
        countOutcome("rejected");
        sendReservationResult(reservation);
        return reservation;
    }

    /** Tells the order service whether its stock is held, as an event. */
    private void sendReservationResult(Reservation reservation) {
        UUID orderId = reservation.getOrderId();
        String key = orderId.toString();
        if (reservation.getStatus() == Status.RESERVED || reservation.getStatus() == Status.COMMITTED) {
            eventPublisher.publish(KafkaTopics.INVENTORY, key, InventoryEvents.STOCK_RESERVED,
                    new InventoryEvents.StockReserved(orderId));
        } else {
            String reason = reservation.getStatus() == Status.RELEASED
                    ? RESERVATION_RELEASED : reservation.getRejectReason();
            List<UUID> productIds = reservation.getRejectedProductIds() == null
                    ? List.of() : reservation.getRejectedProductIds();
            eventPublisher.publish(KafkaTopics.INVENTORY, key, InventoryEvents.STOCK_REJECTED,
                    new InventoryEvents.StockRejected(orderId, reason, productIds));
        }
    }

    private Map<StockItem, Integer> lockStockFor(Reservation reservation) {
        Map<UUID, StockItem> locked = stockItemRepository.lockAll(reservation.getItems().keySet()).stream()
                .collect(Collectors.toMap(StockItem::getProductId, Function.identity()));
        Map<StockItem, Integer> result = new LinkedHashMap<>();
        reservation.getItems().forEach((productId, quantity) -> {
            StockItem item = locked.get(productId);
            if (item != null) {
                result.put(item, quantity);
            }
        });
        return result;
    }

    private void countOutcome(String outcome) {
        meters.counter("inventory.reservations", "outcome", outcome).increment();
    }
}
