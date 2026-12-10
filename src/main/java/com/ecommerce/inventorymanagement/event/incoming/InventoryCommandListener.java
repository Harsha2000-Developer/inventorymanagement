package com.ecommerce.inventorymanagement.event.incoming;

import com.ecommerce.inventorymanagement.event.KafkaTopics;
import com.ecommerce.inventorymanagement.event.incoming.IncomingEventPayloads.OrderCommand;
import com.ecommerce.inventorymanagement.event.incoming.IncomingEventPayloads.ReserveStock;
import com.ecommerce.inventorymanagement.exception.ConflictException;
import com.ecommerce.inventorymanagement.exception.NotFoundException;
import com.ecommerce.inventorymanagement.model.ReservationLine;
import com.ecommerce.inventorymanagement.service.ReservationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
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
@RequiredArgsConstructor
@Slf4j
public class InventoryCommandListener {

    private final IncomingEventReader parser;
    private final DuplicateEventFilter inbox;
    private final ReservationService reservationService;

    /**
     * Handles one command.
     *
     * @param record the Kafka record
     */
    @KafkaListener(id = "inventory-commands", topics = KafkaTopics.INVENTORY_COMMANDS)
    @Transactional
    public void onMessage(ConsumerRecord<String, String> record) {
        IncomingEvent event = parser.envelope(record.value());
        if (!inbox.firstDelivery(event)) {
            return;
        }
        try {
            switch (event.type()) {
                case IncomingEventPayloads.RESERVE_STOCK -> {
                    ReserveStock command = parser.data(event, ReserveStock.class);
                    reservationService.reserveStock(command.orderId(), command.items().stream()
                            .map(item -> new ReservationLine(item.productId(), item.quantity())).toList());
                }
                case IncomingEventPayloads.COMMIT_RESERVATION ->
                        reservationService.commitReservation(parser.data(event, OrderCommand.class).orderId());
                case IncomingEventPayloads.RELEASE_RESERVATION ->
                        reservationService.releaseReservation(parser.data(event, OrderCommand.class).orderId());
                default -> log.warn("Ignoring unknown command type {}", event.type());
            }
        } catch (ConflictException | NotFoundException exception) {
            throw new BadEventException(exception.getMessage(), exception);
        }
    }
}
