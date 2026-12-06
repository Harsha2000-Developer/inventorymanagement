package com.ecommerce.inventorymanagement.messaging;

import com.ecommerce.inventorymanagement.domain.ConflictException;
import com.ecommerce.inventorymanagement.domain.NotFoundException;
import com.ecommerce.inventorymanagement.domain.ReservationLine;
import com.ecommerce.inventorymanagement.domain.ReservationService;
import com.ecommerce.inventorymanagement.events.Topics;
import com.ecommerce.inventorymanagement.messaging.InboundMessages.OrderCommand;
import com.ecommerce.inventorymanagement.messaging.InboundMessages.ReserveStock;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Handles the checkout saga's commands on {@code inventory.commands.v1}.
 *
 * <p>The inbox entry, the stock change and the reply in the outbox commit in one transaction. A
 * command that is not allowed in the reservation's current state can never succeed, so it goes
 * straight to the dead-letter topic for investigation.
 */
@Component
public class InventoryCommandListener {

    private static final Logger log = LoggerFactory.getLogger(InventoryCommandListener.class);

    private final EventParser parser;
    private final Inbox inbox;
    private final ReservationService reservations;

    /**
     * Creates the listener.
     *
     * @param parser reads envelopes and payloads
     * @param inbox drops duplicates
     * @param reservations reservation rules
     */
    public InventoryCommandListener(EventParser parser, Inbox inbox, ReservationService reservations) {
        this.parser = parser;
        this.inbox = inbox;
        this.reservations = reservations;
    }

    /**
     * Handles one command.
     *
     * @param record the Kafka record
     */
    @KafkaListener(id = "inventory-commands", topics = Topics.INVENTORY_COMMANDS)
    @Transactional
    public void onMessage(ConsumerRecord<String, String> record) {
        IncomingEvent event = parser.envelope(record.value());
        if (!inbox.firstDelivery(event)) {
            return;
        }
        try {
            switch (event.type()) {
                case InboundMessages.RESERVE_STOCK -> {
                    ReserveStock command = parser.data(event, ReserveStock.class);
                    reservations.reserve(command.orderId(), command.items().stream()
                            .map(item -> new ReservationLine(item.productId(), item.quantity())).toList());
                }
                case InboundMessages.COMMIT_RESERVATION ->
                        reservations.commit(parser.data(event, OrderCommand.class).orderId());
                case InboundMessages.RELEASE_RESERVATION ->
                        reservations.release(parser.data(event, OrderCommand.class).orderId());
                default -> log.warn("Ignoring unknown command type {}", event.type());
            }
        } catch (ConflictException | NotFoundException exception) {
            throw new NonRetryableEventException(exception.getMessage(), exception);
        }
    }
}
