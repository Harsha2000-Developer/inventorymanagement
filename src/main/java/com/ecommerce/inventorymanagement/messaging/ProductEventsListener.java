package com.ecommerce.inventorymanagement.messaging;

import com.ecommerce.inventorymanagement.domain.CatalogService;
import com.ecommerce.inventorymanagement.events.Topics;
import com.ecommerce.inventorymanagement.messaging.InboundMessages.ProductSnapshot;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Keeps the local product list current from {@code products.v1}. */
@Component
public class ProductEventsListener {

    private static final Logger log = LoggerFactory.getLogger(ProductEventsListener.class);

    private final EventParser parser;
    private final Inbox inbox;
    private final CatalogService catalog;

    /**
     * Creates the listener.
     *
     * @param parser reads envelopes and payloads
     * @param inbox drops duplicates
     * @param catalog applies snapshots
     */
    public ProductEventsListener(EventParser parser, Inbox inbox, CatalogService catalog) {
        this.parser = parser;
        this.inbox = inbox;
        this.catalog = catalog;
    }

    /**
     * Handles one product event.
     *
     * @param record the Kafka record
     */
    @KafkaListener(id = "inventory-products", topics = Topics.PRODUCTS)
    @Transactional
    public void onMessage(ConsumerRecord<String, String> record) {
        IncomingEvent event = parser.envelope(record.value());
        if (!inbox.firstDelivery(event)) {
            return;
        }
        switch (event.type()) {
            case InboundMessages.PRODUCT_CREATED, InboundMessages.PRODUCT_UPDATED -> {
                ProductSnapshot product = parser.data(event, ProductSnapshot.class);
                catalog.apply(product.productId(), product.active(), product.revision());
            }
            default -> log.debug("Ignoring event type {} on {}", event.type(), record.topic());
        }
    }
}
