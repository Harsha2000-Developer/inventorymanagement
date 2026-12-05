package com.ecommerce.inventorymanagement;

import com.ecommerce.inventorymanagement.InventoryModels.Reservation;
import com.ecommerce.inventorymanagement.InventoryModels.ReservationInput;
import com.ecommerce.inventorymanagement.InventoryModels.Stock;
import com.ecommerce.inventorymanagement.InventoryModels.StockInput;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class InventoryController {
    private final InventoryService service;

    InventoryController(InventoryService service) {
        this.service = service;
    }

    @GetMapping("/inventory/{productId}")
    Stock available(@PathVariable UUID productId) {
        return service.available(productId);
    }

    @PutMapping("/inventory/{productId}")
    Stock setAvailable(@PathVariable UUID productId, @Valid @RequestBody StockInput input) {
        return service.setAvailable(productId, input);
    }

    @PutMapping("/reservations/{orderId}")
    Reservation reserve(@PathVariable UUID orderId, @Valid @RequestBody ReservationInput request) {
        return service.reserve(orderId, request);
    }

    @PutMapping("/reservations/{orderId}/commit")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void commit(@PathVariable UUID orderId) {
        service.commit(orderId);
    }

    @PutMapping("/reservations/{orderId}/release")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void release(@PathVariable UUID orderId) {
        service.release(orderId);
    }
}
