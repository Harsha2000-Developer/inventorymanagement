package com.ecommerce.inventorymanagement.event.incoming;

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

import com.ecommerce.inventorymanagement.exception.ConflictException;
import com.ecommerce.inventorymanagement.model.ReservationLine;
import com.ecommerce.inventorymanagement.service.ProductCopyService;
import com.ecommerce.inventorymanagement.service.ReservationService;
import jakarta.validation.Validation;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class MessagingTest {

    private static final UUID ORDER = UUID.randomUUID();
    private static final UUID PRODUCT = UUID.randomUUID();

    private final IncomingEventReader parser = new IncomingEventReader(JsonMapper.builder().findAndAddModules().build(),
            Validation.buildDefaultValidatorFactory().getValidator());
    private final DuplicateEventFilter inbox = mock(DuplicateEventFilter.class);
    private final ReservationService reservationService = mock(ReservationService.class);
    private final ProductCopyService productCopyService = mock(ProductCopyService.class);

    @Test
    void parserIgnoresUnknownFieldsInPayload() {
        IncomingEvent event = parser.envelope(envelope("com.ecommerce.products.ProductUpdated", """
                {"productId":"%s","name":"Lamp","price":9.99,"active":true,"revision":3,"newField":1}""".formatted(PRODUCT)));

        var snapshot = parser.data(event, IncomingEventPayloads.ProductSnapshot.class);

        assertThat(snapshot.productId()).isEqualTo(PRODUCT);
        assertThat(snapshot.revision()).isEqualTo(3);
    }

    @Test
    void parserRejectsMalformedEnvelopes() {
        assertThatThrownBy(() -> parser.envelope("not json")).isInstanceOf(BadEventException.class);
        assertThatThrownBy(() -> parser.envelope("{\"id\":\"x\",\"type\":\"t\",\"data\":{}}"))
                .isInstanceOf(BadEventException.class);
        assertThatThrownBy(() -> parser.envelope("{\"id\":\"" + UUID.randomUUID() + "\",\"type\":\"t\"}"))
                .isInstanceOf(BadEventException.class);
    }

    @Test
    void parserValidatesPayloads() {
        IncomingEvent empty = parser.envelope(envelope("com.ecommerce.inventory.ReserveStock",
                "{\"orderId\":\"" + ORDER + "\",\"items\":[]}"));
        assertThatThrownBy(() -> parser.data(empty, IncomingEventPayloads.ReserveStock.class))
                .isInstanceOf(BadEventException.class)
                .hasMessageContaining("items");

        IncomingEvent zero = parser.envelope(envelope("com.ecommerce.inventory.ReserveStock",
                "{\"orderId\":\"" + ORDER + "\",\"items\":[{\"productId\":\"" + PRODUCT + "\",\"quantity\":0}]}"));
        assertThatThrownBy(() -> parser.data(zero, IncomingEventPayloads.ReserveStock.class))
                .hasMessageContaining("quantity");

        IncomingEvent wrongType = parser.envelope(envelope("x", "{\"orderId\":42}"));
        assertThatThrownBy(() -> parser.data(wrongType, IncomingEventPayloads.OrderCommand.class))
                .isInstanceOf(BadEventException.class);
    }

    @Test
    void commandListenerDispatchesReserve() {
        when(inbox.firstDelivery(any())).thenReturn(true);

        commands().onMessage(record(envelope(IncomingEventPayloads.RESERVE_STOCK,
                "{\"orderId\":\"" + ORDER + "\",\"items\":[{\"productId\":\"" + PRODUCT + "\",\"quantity\":2}]}")));

        verify(reservationService).reserveStock(ORDER, List.of(new ReservationLine(PRODUCT, 2)));
    }

    @Test
    void commandListenerDispatchesCommitAndRelease() {
        when(inbox.firstDelivery(any())).thenReturn(true);

        commands().onMessage(record(envelope(IncomingEventPayloads.COMMIT_RESERVATION, "{\"orderId\":\"" + ORDER + "\"}")));
        commands().onMessage(record(envelope(IncomingEventPayloads.RELEASE_RESERVATION, "{\"orderId\":\"" + ORDER + "\"}")));
        commands().onMessage(record(envelope("com.ecommerce.inventory.Unknown", "{}")));

        verify(reservationService).commitReservation(ORDER);
        verify(reservationService).releaseReservation(ORDER);
    }

    @Test
    void duplicatesAreSkipped() {
        when(inbox.firstDelivery(any())).thenReturn(false);

        commands().onMessage(record(envelope(IncomingEventPayloads.COMMIT_RESERVATION, "{\"orderId\":\"" + ORDER + "\"}")));
        products().onMessage(record(envelope(IncomingEventPayloads.PRODUCT_CREATED, "{}")));

        verifyNoInteractions(reservationService, productCopyService);
    }

    @Test
    void impossibleStateChangesAreNotRetried() {
        when(inbox.firstDelivery(any())).thenReturn(true);
        when(reservationService.commitReservation(ORDER)).thenThrow(new ConflictException("RESERVATION_NOT_COMMITTABLE", "no"));

        assertThatThrownBy(() -> commands().onMessage(record(envelope(IncomingEventPayloads.COMMIT_RESERVATION,
                "{\"orderId\":\"" + ORDER + "\"}")))).isInstanceOf(BadEventException.class);
    }

    @Test
    void productListenerAppliesSnapshotsAndIgnoresOtherTypes() {
        when(inbox.firstDelivery(any())).thenReturn(true);

        products().onMessage(record(envelope(IncomingEventPayloads.PRODUCT_CREATED,
                "{\"productId\":\"" + PRODUCT + "\",\"active\":true,\"revision\":0}")));
        products().onMessage(record(envelope("com.ecommerce.products.Other", "{}")));

        verify(productCopyService).saveProductCopy(PRODUCT, true, 0);
        verify(reservationService, never()).reserveStock(eq(ORDER), anyList());
    }

    private InventoryCommandListener commands() {
        return new InventoryCommandListener(parser, inbox, reservationService);
    }

    private ProductEventsListener products() {
        return new ProductEventsListener(parser, inbox, productCopyService);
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
