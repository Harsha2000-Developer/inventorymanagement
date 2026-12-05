package com.ecommerce.inventorymanagement;

import com.ecommerce.inventorymanagement.ReservationEntity.Status;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

final class InventoryModels {
    private InventoryModels() {}

    record Stock(UUID productId, long available) {}
    record StockInput(@NotNull @PositiveOrZero @Max(1_000_000_000) Long available) {}
    record Line(@NotNull UUID productId, @Positive @Max(10_000) int quantity) {}
    record ReservationInput(@NotNull @Size(min = 1, max = 100) List<@NotNull @Valid Line> items) {}
    record Reservation(UUID orderId, Status status) {}
}
