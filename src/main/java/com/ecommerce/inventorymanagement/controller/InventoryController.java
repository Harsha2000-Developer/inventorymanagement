package com.ecommerce.inventorymanagement.controller;

import com.ecommerce.inventorymanagement.dto.ReservationResponse;
import com.ecommerce.inventorymanagement.dto.StockRequest;
import com.ecommerce.inventorymanagement.dto.StockResponse;
import com.ecommerce.inventorymanagement.service.ReservationService;
import com.ecommerce.inventorymanagement.service.StockService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Stock endpoints. Reservations are not created over HTTP: the checkout saga sends commands on
 * Kafka. Admins can look a reservation up for support.
 */
@RestController
@RequestMapping(ApiPaths.INVENTORY)
@Tag(name = "Inventory", description = "Stock levels and reservations")
@RequiredArgsConstructor
public class InventoryController {

    private final StockService stockService;
    private final ReservationService reservationService;

    /**
     * Returns a product's stock.
     *
     * @param productId product ID
     * @return available and reserved quantities
     */
    @GetMapping("/{productId}")
    @Operation(summary = "Get a product's stock")
    public StockResponse get(@PathVariable UUID productId) {
        return StockResponse.from(stockService.getStock(productId));
    }

    /**
     * Sets a product's sellable stock after a count. Admin only.
     *
     * @param productId product ID
     * @param request new available quantity
     * @return the stock after the change
     */
    @PutMapping("/{productId}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Set a product's available stock (admin)")
    public StockResponse set(@PathVariable UUID productId, @Valid @RequestBody StockRequest request) {
        return StockResponse.from(stockService.setAvailableStock(productId, request.available()));
    }

    /**
     * Returns an order's reservation. Admin only.
     *
     * @param orderId the order
     * @return the reservation
     */
    @GetMapping("/reservations/{orderId}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Get an order's reservation (admin)")
    public ReservationResponse reservation(@PathVariable UUID orderId) {
        return ReservationResponse.from(reservationService.getReservation(orderId));
    }
}
