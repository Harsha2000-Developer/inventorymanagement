package com.ecommerce.inventorymanagement;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Entry point of the inventory service.
 *
 * <p>The service owns stock levels. It keeps a local list of products from {@code products.v1},
 * handles reservation commands from the checkout saga on {@code inventory.commands.v1} and answers
 * on {@code inventory.v1}.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class InventorymanagementApplication {

    /**
     * Starts the application.
     *
     * @param args command line arguments passed to Spring Boot
     */
    public static void main(String[] args) {
        SpringApplication.run(InventorymanagementApplication.class, args);
    }
}
