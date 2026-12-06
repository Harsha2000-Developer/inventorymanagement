package com.ecommerce.inventorymanagement.domain;

import java.util.UUID;

/**
 * One requested product and quantity.
 *
 * @param productId product ID
 * @param quantity quantity, at least 1
 */
public record ReservationLine(UUID productId, int quantity) {}
