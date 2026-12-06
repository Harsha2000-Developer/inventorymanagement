package com.ecommerce.inventorymanagement.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Body for setting a product's sellable stock after a count.
 *
 * @param available sellable quantity, 0 to 1,000,000
 */
@Schema(name = "StockRequest")
public record StockRequest(@Schema(example = "25") @NotNull @Min(0) @Max(1_000_000) Long available) {}
