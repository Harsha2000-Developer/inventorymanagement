package com.ecommerce.inventorymanagement.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ecommerce.inventorymanagement.domain.CatalogService;
import com.ecommerce.inventorymanagement.domain.ConflictException;
import com.ecommerce.inventorymanagement.domain.ReservationLine;
import com.ecommerce.inventorymanagement.domain.ReservationService;
import jakarta.validation.Validation;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class MessagingTest {

    private static final UUID ORDER = UUID.randomUUID();
    private static final UUID PRODUCT = UUID.randomUUID();

    private final EventParser parser = new EventParser(JsonMapper.builder().findAndAddModules().build(),
            Validation.buildDefaultValidatorFactory().getValidator());
    private final Inbox inbox = mock(Inbox.class);
    private final ReservationService reservations = mock(ReservationService.class);
    private final CatalogService catalog = mock(CatalogService.class);

    @Test
    void parserIgnoresUnknownFieldsInPayload() {
        IncomingEvent event = parser.envelope(envelope("com.ecommerce.products.ProductUpdated", """
                {"productId":"%s","name":"Lamp","price":9.99,"active":true,"revision":3,"newField":1}""".formatted(PRODUCT)));

        var snapshot = parser.data(event, InboundMessages.ProductSnapshot.class);

        assertThat(snapshot.productId()).isEqualTo(PRODUCT);
        assertThat(snapshot.revision()).isEqualTo(3);
    }

    @Test
    void parserRejectsMalformedEnvelopes() {
        assertThatThrownBy(() -> parser.envelope("not json")).isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> parser.envelope("{\"id\":\"x\",\"type\":\"t\",\"data\":{}}"))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> parser.envelope("{\"id\":\"" + UUID.randomUUID() + "\",\"type\":\"t\"}"))
                .isInstanceOf(NonRetryableEventException.class);
    }

    @Test
    void parserValidatesPayloads() {
        IncomingEvent empty = parser.envelope(envelope("com.ecommerce.inventory.ReserveStock",
                "{\"orderId\":\"" + ORDER + "\",\"items\":[]}"));
        assertThatThrownBy(() -> parser.data(empty, InboundMessages.ReserveStock.class))
                .isInstanceOf(NonRetryableEventException.class)
                .hasMessageContaining("items");

        IncomingEvent zero = parser.envelope(envelope("com.ecommerce.inventory.ReserveStock",
                "{\"orderId\":\"" + ORDER + "\",\"items\":[{\"productId\":\"" + PRODUCT + "\",\"quantity\":0}]}"));
        assertThatThrownBy(() -> parser.data(zero, InboundMessages.ReserveStock.class))
                .hasMessageContaining("quantity");

        IncomingEvent wrongType = parser.envelope(envelope("x", "{\"orderId\":42}"));
        assertThatThrownBy(() -> parser.data(wrongType, InboundMessages.OrderCommand.class))
                .isInstanceOf(NonRetryableEventException.class);
    }

    @Test
    void commandListenerDispatchesReserve() {
        when(inbox.firstDelivery(any())).thenReturn(true);

        commands().onMessage(record(envelope(InboundMessages.RESERVE_STOCK,
                "{\"orderId\":\"" + ORDER + "\",\"items\":[{\"productId\":\"" + PRODUCT + "\",\"quantity\":2}]}")));

        verify(reservations).reserve(ORDER, List.of(new ReservationLine(PRODUCT, 2)));
    }

    @Test
    void commandListenerDispatchesCommitAndRelease() {
        when(inbox.firstDelivery(any())).thenReturn(true);

        commands().onMessage(record(envelope(InboundMessages.COMMIT_RESERVATION, "{\"orderId\":\"" + ORDER + "\"}")));
        commands().onMessage(record(envelope(InboundMessages.RELEASE_RESERVATION, "{\"orderId\":\"" + ORDER + "\"}")));
        commands().onMessage(record(envelope("com.ecommerce.inventory.Unknown", "{}")));

        verify(reservations).commit(ORDER);
        verify(reservations).release(ORDER);
    }

    @Test
    void duplicatesAreSkipped() {
        when(inbox.firstDelivery(any())).thenReturn(false);

        commands().onMessage(record(envelope(InboundMessages.COMMIT_RESERVATION, "{\"orderId\":\"" + ORDER + "\"}")));
        products().onMessage(record(envelope(InboundMessages.PRODUCT_CREATED, "{}")));

        verifyNoInteractions(reservations, catalog);
    }

    @Test
    void impossibleStateChangesAreNotRetried() {
        when(inbox.firstDelivery(any())).thenReturn(true);
        when(reservations.commit(ORDER)).thenThrow(new ConflictException("RESERVATION_NOT_COMMITTABLE", "no"));

        assertThatThrownBy(() -> commands().onMessage(record(envelope(InboundMessages.COMMIT_RESERVATION,
                "{\"orderId\":\"" + ORDER + "\"}")))).isInstanceOf(NonRetryableEventException.class);
    }

    @Test
    void productListenerAppliesSnapshotsAndIgnoresOtherTypes() {
        when(inbox.firstDelivery(any())).thenReturn(true);

        products().onMessage(record(envelope(InboundMessages.PRODUCT_CREATED,
                "{\"productId\":\"" + PRODUCT + "\",\"active\":true,\"revision\":0}")));
        products().onMessage(record(envelope("com.ecommerce.products.Other", "{}")));

        verify(catalog).apply(PRODUCT, true, 0);
        verify(reservations, never()).reserve(eq(ORDER), anyList());
    }

    private InventoryCommandListener commands() {
        return new InventoryCommandListener(parser, inbox, reservations);
    }

    private ProductEventsListener products() {
        return new ProductEventsListener(parser, inbox, catalog);
    }

    private static ConsumerRecord<String, String> record(String value) {
        return new ConsumerRecord<>("topic", 0, 0, ORDER.toString(), value);
    }

    private static String envelope(String type, String data) {
        return """
                {"id":"%s","type":"%s","source":"/test","subject":"s","time":"2026-12-05T12:00:00Z",
                 "dataVersion":1,"data":%s}""".formatted(UUID.randomUUID(), type, data);
    }
}
