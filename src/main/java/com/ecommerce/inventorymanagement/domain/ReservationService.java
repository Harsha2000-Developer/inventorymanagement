package com.ecommerce.inventorymanagement.domain;

import com.ecommerce.inventorymanagement.domain.Reservation.Status;
import com.ecommerce.inventorymanagement.events.InventoryEvents;
import com.ecommerce.inventorymanagement.events.OutboxWriter;
import com.ecommerce.inventorymanagement.events.Topics;
import com.ecommerce.inventorymanagement.persistence.KnownProductRepository;
import com.ecommerce.inventorymanagement.persistence.ReservationRepository;
import com.ecommerce.inventorymanagement.persistence.StockItemRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The inventory side of the checkout saga: reserve, commit and release stock for an order.
 *
 * <p>Every command is answered on {@code inventory.v1} through the outbox, in the same transaction
 * as the stock change. Commands are idempotent per order: repeating one republishes the answer
 * without changing stock again, so the orchestrator can safely retry.
 */
@Service
public class ReservationService {

    /** Reject reason: at least one product does not have enough stock. */
    public static final String OUT_OF_STOCK = "OUT_OF_STOCK";
    /** Reject reason: at least one product is unknown or deactivated. */
    public static final String PRODUCT_UNAVAILABLE = "PRODUCT_UNAVAILABLE";
    /** Reject reason: the order was released (timed out) before the reserve command arrived. */
    public static final String RESERVATION_RELEASED = "RESERVATION_RELEASED";

    private final ReservationRepository reservations;
    private final StockItemRepository stock;
    private final KnownProductRepository products;
    private final OutboxWriter outbox;
    private final MeterRegistry meters;

    /**
     * Creates the service.
     *
     * @param reservations reservation storage
     * @param stock stock rows
     * @param products local product copies
     * @param outbox writes replies in the caller's transaction
     * @param meters records reservation outcomes
     */
    public ReservationService(ReservationRepository reservations, StockItemRepository stock,
            KnownProductRepository products, OutboxWriter outbox, MeterRegistry meters) {
        this.reservations = reservations;
        this.stock = stock;
        this.products = products;
        this.outbox = outbox;
        this.meters = meters;
    }

    /**
     * Holds stock for an order, all or nothing.
     *
     * @param orderId the order
     * @param lines requested products; repeated products are added up
     * @return the reservation, reserved or rejected
     */
    @Transactional
    public Reservation reserve(UUID orderId, List<ReservationLine> lines) {
        var existing = reservations.lock(orderId);
        if (existing.isPresent()) {
            reply(existing.get());
            return existing.get();
        }
        Map<UUID, Integer> items = lines.stream().collect(Collectors.toMap(
                ReservationLine::productId, ReservationLine::quantity, Integer::sum, TreeMap::new));

        List<UUID> unavailable = items.keySet().stream()
                .filter(id -> products.findById(id).map(product -> !product.isActive()).orElse(true))
                .toList();
        if (!unavailable.isEmpty()) {
            return reject(orderId, items, PRODUCT_UNAVAILABLE, unavailable);
        }

        Map<UUID, StockItem> locked = stock.lockAll(items.keySet()).stream()
                .collect(Collectors.toMap(StockItem::getProductId, Function.identity()));
        List<UUID> insufficient = new ArrayList<>();
        items.forEach((productId, quantity) -> {
            StockItem item = locked.get(productId);
            if (item == null || !item.canReserve(quantity)) {
                insufficient.add(productId);
            }
        });
        if (!insufficient.isEmpty()) {
            return reject(orderId, items, OUT_OF_STOCK, insufficient);
        }

        items.forEach((productId, quantity) -> locked.get(productId).reserve(quantity));
        Reservation reservation = reservations.save(Reservation.reserved(orderId, items));
        count("reserved");
        reply(reservation);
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
    public Reservation commit(UUID orderId) {
        Reservation reservation = reservations.lock(orderId)
                .orElseThrow(() -> new NotFoundException("RESERVATION_NOT_FOUND", "Reservation not found"));
        switch (reservation.getStatus()) {
            case RESERVED -> {
                lockedStock(reservation).forEach((item, quantity) -> item.commit(quantity));
                reservation.markCommitted();
                count("committed");
            }
            case COMMITTED -> { /* Repeated command: answer again. */ }
            case REJECTED, RELEASED -> throw new ConflictException("RESERVATION_NOT_COMMITTABLE",
                    "Reservation " + orderId + " is " + reservation.getStatus());
        }
        outbox.append(Topics.INVENTORY, orderId.toString(), InventoryEvents.RESERVATION_COMMITTED,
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
    public Reservation release(UUID orderId) {
        Reservation reservation = reservations.lock(orderId).orElse(null);
        if (reservation == null) {
            reservation = reservations.save(Reservation.releasedBeforeReserve(orderId));
            count("released");
        } else {
            switch (reservation.getStatus()) {
                case RESERVED -> {
                    lockedStock(reservation).forEach((item, quantity) -> item.release(quantity));
                    reservation.markReleased();
                    count("released");
                }
                case REJECTED -> reservation.markReleased();
                case RELEASED -> { /* Repeated command: answer again. */ }
                case COMMITTED -> throw new ConflictException("RESERVATION_ALREADY_COMMITTED",
                        "Reservation " + orderId + " is already committed");
            }
        }
        outbox.append(Topics.INVENTORY, orderId.toString(), InventoryEvents.RESERVATION_RELEASED,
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
    public Reservation get(UUID orderId) {
        return reservations.findById(orderId)
                .orElseThrow(() -> new NotFoundException("RESERVATION_NOT_FOUND", "Reservation not found"));
    }

    private Reservation reject(UUID orderId, Map<UUID, Integer> items, String reason, List<UUID> productIds) {
        Reservation reservation = reservations.save(Reservation.rejected(orderId, items, reason, productIds));
        count("rejected");
        reply(reservation);
        return reservation;
    }

    private void reply(Reservation reservation) {
        UUID orderId = reservation.getOrderId();
        String key = orderId.toString();
        if (reservation.getStatus() == Status.RESERVED || reservation.getStatus() == Status.COMMITTED) {
            outbox.append(Topics.INVENTORY, key, InventoryEvents.STOCK_RESERVED,
                    new InventoryEvents.StockReserved(orderId));
        } else {
            String reason = reservation.getStatus() == Status.RELEASED
                    ? RESERVATION_RELEASED : reservation.getRejectReason();
            List<UUID> productIds = reservation.getRejectedProductIds() == null
                    ? List.of() : reservation.getRejectedProductIds();
            outbox.append(Topics.INVENTORY, key, InventoryEvents.STOCK_REJECTED,
                    new InventoryEvents.StockRejected(orderId, reason, productIds));
        }
    }

    private Map<StockItem, Integer> lockedStock(Reservation reservation) {
        Map<UUID, StockItem> locked = stock.lockAll(reservation.getItems().keySet()).stream()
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

    private void count(String outcome) {
        meters.counter("inventory.reservations", "outcome", outcome).increment();
    }
}
