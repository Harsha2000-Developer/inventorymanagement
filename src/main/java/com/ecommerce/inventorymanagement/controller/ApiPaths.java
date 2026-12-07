package com.ecommerce.inventorymanagement.controller;

/** URL paths of the public API. The major version is part of the path. */
public final class ApiPaths {

    /** Version 1 prefix. */
    public static final String V1 = "/api/v1";
    /** Stock levels by product. */
    public static final String INVENTORY = V1 + "/inventory";

    private ApiPaths() {}
}
