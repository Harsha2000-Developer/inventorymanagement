package com.ecommerce.inventorymanagement.exception;

/** The request conflicts with the current state, such as a reservation in the wrong state. Mapped to HTTP 409. */
public final class ConflictException extends BusinessException {

    /**
     * Creates the exception.
     *
     * @param code stable error code
     * @param message description safe to show to clients
     */
    public ConflictException(String code, String message) {
        super(code, message);
    }
}
