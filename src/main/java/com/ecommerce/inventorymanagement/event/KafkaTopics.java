package com.ecommerce.inventorymanagement.event;

/** Kafka topic names used by this service. */
public final class KafkaTopics {

    /** Product catalog snapshots, consumed to know which products exist and are active. */
    public static final String PRODUCTS = "products.v1";
    /** Reservation commands from the checkout saga, keyed by order ID. Consumed. */
    public static final String INVENTORY_COMMANDS = "inventory.commands.v1";
    /** Replies to reservation commands, keyed by order ID. Published. */
    public static final String INVENTORY = "inventory.v1";

    private KafkaTopics() {}

    /**
     * Name of the dead-letter topic for a consumed topic.
     *
     * @param topic consumed topic
     * @param service this service's name
     * @return for example {@code products.v1.inventorymanagement.dlt}
     */
    public static String deadLetter(String topic, String service) {
        return topic + "." + service + ".dlt";
    }
}
