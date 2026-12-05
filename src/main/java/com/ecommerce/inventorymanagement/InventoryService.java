package com.ecommerce.inventorymanagement;

import com.ecommerce.inventorymanagement.InventoryModels.Line;
import com.ecommerce.inventorymanagement.InventoryModels.Reservation;
import com.ecommerce.inventorymanagement.InventoryModels.ReservationInput;
import com.ecommerce.inventorymanagement.InventoryModels.Stock;
import com.ecommerce.inventorymanagement.InventoryModels.StockInput;
import com.ecommerce.inventorymanagement.ReservationEntity.Status;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
class InventoryService {
    private final StockRepository stock;
    private final ReservationRepository reservations;
    private final TransactionTemplate transactions;
    private final ServiceClient products;

    InventoryService(StockRepository stock, ReservationRepository reservations, TransactionTemplate transactions,
                      @Value("${services.products}") String productsUrl) {
        this.stock = stock;
        this.reservations = reservations;
        this.transactions = transactions;
        products = new ServiceClient("products", productsUrl);
    }

    Stock available(UUID productId) {
        return new Stock(productId, stock.findById(productId).map(StockEntity::available).orElse(0L));
    }

    Stock setAvailable(UUID productId, StockInput input) {
        products.requireExists("/products/{id}", productId);
        try {
            transactions.executeWithoutResult(transaction -> {
                StockEntity item = stock.findLocked(productId).orElse(null);
                if (item == null) {
                    stock.saveAndFlush(new StockEntity(productId, input.available()));
                } else {
                    item.setAvailable(input.available());
                }
            });
        } catch (DataIntegrityViolationException exception) {
            // A concurrent writer may have inserted the initial stock row.
            transactions.executeWithoutResult(transaction -> stock.findLocked(productId)
                    .orElseThrow(() -> exception).setAvailable(input.available()));
        }
        return new Stock(productId, input.available());
    }

    Reservation reserve(UUID orderId, ReservationInput request) {
        Map<UUID, Integer> quantities = new TreeMap<>();
        for (Line line : request.items()) {
            if (quantities.putIfAbsent(line.productId(), line.quantity()) != null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product IDs must be unique");
            }
        }

        try {
            return transactions.execute(transaction -> createReservation(orderId, quantities));
        } catch (DataIntegrityViolationException exception) {
            return transactions.execute(transaction -> {
                ReservationEntity existing = reservations.findById(orderId).orElseThrow(() -> exception);
                if (!existing.items().equals(quantities)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Reservation already has different items", exception);
                }
                return new Reservation(orderId, existing.status());
            });
        }
    }

    void commit(UUID orderId) {
        transactions.executeWithoutResult(transaction -> {
            ReservationEntity reservation = requireLocked(orderId);
            if (reservation.status() != Status.RESERVED && reservation.status() != Status.COMMITTED) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Reservation cannot be committed");
            }
            reservation.setStatus(Status.COMMITTED);
        });
    }

    void release(UUID orderId) {
        transactions.executeWithoutResult(transaction -> {
            ReservationEntity reservation = requireLocked(orderId);
            if (reservation.status() == Status.RELEASED) {
                return;
            }
            if (reservation.status() != Status.RESERVED) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Reservation cannot be released");
            }
            new TreeMap<>(reservation.items()).forEach((productId, quantity) ->
                    stock.findLocked(productId).orElseThrow().adjust(quantity));
            reservation.setStatus(Status.RELEASED);
        });
    }

    private Reservation createReservation(UUID orderId, Map<UUID, Integer> quantities) {
        ReservationEntity reservation = reservations.saveAndFlush(new ReservationEntity(orderId, quantities));
        // Acquire stock locks in the same product order for reservation and release.
        Map<StockEntity, Integer> allocations = new LinkedHashMap<>();
        for (var entry : quantities.entrySet()) {
            StockEntity item = stock.findLocked(entry.getKey()).orElse(null);
            if (item == null || item.available() < entry.getValue()) {
                return new Reservation(orderId, reservation.status());
            }
            allocations.put(item, entry.getValue());
        }
        allocations.forEach((item, quantity) -> item.adjust(-quantity));
        reservation.setStatus(Status.RESERVED);
        return new Reservation(orderId, reservation.status());
    }

    private ReservationEntity requireLocked(UUID orderId) {
        return reservations.findLocked(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Reservation not found"));
    }
}
