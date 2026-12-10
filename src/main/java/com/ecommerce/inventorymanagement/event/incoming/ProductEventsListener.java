package com.ecommerce.inventorymanagement.event.incoming;

import com.ecommerce.inventorymanagement.event.KafkaTopics;
import com.ecommerce.inventorymanagement.event.incoming.IncomingEventPayloads.ProductSnapshot;
import com.ecommerce.inventorymanagement.service.ProductCopyService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Keeps the local product list current from {@code products.v1}. */
@Component
@RequiredArgsConstructor
@Slf4j
public class ProductEventsListener {

    private final IncomingEventReader parser;
    private final DuplicateEventFilter inbox;
    private final ProductCopyService productCopyService;

    /**
     * Handles one product event.
     *
     * @param record the Kafka record
     */
    @KafkaListener(id = "inventory-products", topics = KafkaTopics.PRODUCTS)
    @Transactional
    public void onMessage(ConsumerRecord<String, String> record) {
        IncomingEvent event = parser.envelope(record.value());
        if (!inbox.firstDelivery(event)) {
            return;
        }
        switch (event.type()) {
            case IncomingEventPayloads.PRODUCT_CREATED, IncomingEventPayloads.PRODUCT_UPDATED -> {
                ProductSnapshot product = parser.data(event, ProductSnapshot.class);
                productCopyService.saveProductCopy(product.productId(), product.active(), product.revision());
            }
            default -> log.debug("Ignoring event type {} on {}", event.type(), record.topic());
        }
    }
}
