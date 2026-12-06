package com.ecommerce.inventorymanagement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ecommerce.inventorymanagement.domain.Reservation.Status;
import com.ecommerce.inventorymanagement.events.InventoryEvents;
import com.ecommerce.inventorymanagement.events.OutboxWriter;
import com.ecommerce.inventorymanagement.events.Topics;
import com.ecommerce.inventorymanagement.persistence.KnownProductRepository;
import com.ecommerce.inventorymanagement.persistence.ReservationRepository;
import com.ecommerce.inventorymanagement.persistence.StockItemRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReservationServiceTest {

    private static final UUID ORDER = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID LAMP = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID CHAIR = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @Mock
    private ReservationRepository reservations;
    @Mock
    private StockItemRepository stock;
    @Mock
    private KnownProductRepository products;
    @Mock
    private OutboxWriter outbox;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private ReservationService service;

    @BeforeEach
    void setUp() {
        service = new ReservationService(reservations, stock, products, outbox, meters);
        when(reservations.save(any())).thenAnswer(call -> call.getArgument(0));
        when(reservations.lock(ORDER)).thenReturn(Optional.empty());
        when(products.findById(LAMP)).thenReturn(Optional.of(new KnownProduct(LAMP, true, 0)));
        when(products.findById(CHAIR)).thenReturn(Optional.of(new KnownProduct(CHAIR, true, 0)));
    }

    @Test
    void reservesAllItemsAddingUpRepeatedProducts() {
        StockItem lamp = stock(LAMP, 5);
        StockItem chair = stock(CHAIR, 1);
        when(stock.lockAll(any())).thenReturn(List.of(lamp, chair));

        Reservation reservation = service.reserve(ORDER, List.of(
                new ReservationLine(LAMP, 2), new ReservationLine(CHAIR, 1), new ReservationLine(LAMP, 1)));

        assertThat(reservation.getStatus()).isEqualTo(Status.RESERVED);
        assertThat(reservation.getItems()).containsExactly(Map.entry(LAMP, 3), Map.entry(CHAIR, 1));
        assertThat(lamp.getAvailable()).isEqualTo(2);
        assertThat(lamp.getReserved()).isEqualTo(3);
        assertThat(chair.getAvailable()).isZero();
        verify(outbox).append(Topics.INVENTORY, ORDER.toString(), InventoryEvents.STOCK_RESERVED,
                new InventoryEvents.StockReserved(ORDER));
        assertThat(meters.counter("inventory.reservations", "outcome", "reserved").count()).isEqualTo(1);
    }

    @Test
    void rejectsWholeOrderWhenAnyProductIsShortWithoutTouchingStock() {
        StockItem lamp = stock(LAMP, 5);
        when(stock.lockAll(any())).thenReturn(List.of(lamp));

        Reservation reservation = service.reserve(ORDER, List.of(
                new ReservationLine(LAMP, 2), new ReservationLine(CHAIR, 1)));

        assertThat(reservation.getStatus()).isEqualTo(Status.REJECTED);
        assertThat(lamp.getAvailable()).isEqualTo(5);
        verify(outbox).append(Topics.INVENTORY, ORDER.toString(), InventoryEvents.STOCK_REJECTED,
                new InventoryEvents.StockRejected(ORDER, ReservationService.OUT_OF_STOCK, List.of(CHAIR)));
    }

    @Test
    void rejectsUnknownOrInactiveProducts() {
        UUID unknown = UUID.randomUUID();
        when(products.findById(CHAIR)).thenReturn(Optional.of(new KnownProduct(CHAIR, false, 3)));
        when(products.findById(unknown)).thenReturn(Optional.empty());

        Reservation reservation = service.reserve(ORDER, List.of(
                new ReservationLine(LAMP, 1), new ReservationLine(CHAIR, 1), new ReservationLine(unknown, 1)));

        assertThat(reservation.getStatus()).isEqualTo(Status.REJECTED);
        assertThat(reservation.getRejectReason()).isEqualTo(ReservationService.PRODUCT_UNAVAILABLE);
        assertThat(reservation.getRejectedProductIds()).containsExactlyInAnyOrder(CHAIR, unknown);
        verify(stock, never()).lockAll(any());
    }

    @Test
    void repeatedReserveAnswersAgainWithoutChangingStock() {
        when(reservations.lock(ORDER)).thenReturn(Optional.of(Reservation.reserved(ORDER, Map.of(LAMP, 1))));

        service.reserve(ORDER, List.of(new ReservationLine(LAMP, 1)));

        verify(stock, never()).lockAll(any());
        verify(outbox).append(Topics.INVENTORY, ORDER.toString(), InventoryEvents.STOCK_RESERVED,
                new InventoryEvents.StockReserved(ORDER));
    }

    @Test
    void reserveAfterReleaseIsRejected() {
        when(reservations.lock(ORDER)).thenReturn(Optional.of(Reservation.releasedBeforeReserve(ORDER)));

        service.reserve(ORDER, List.of(new ReservationLine(LAMP, 1)));

        verify(outbox).append(Topics.INVENTORY, ORDER.toString(), InventoryEvents.STOCK_REJECTED,
                new InventoryEvents.StockRejected(ORDER, ReservationService.RESERVATION_RELEASED, List.of()));
    }

    @Test
    void commitRemovesReservedStockAndIsRepeatable() {
        Reservation reservation = Reservation.reserved(ORDER, Map.of(LAMP, 2));
        StockItem lamp = stock(LAMP, 5);
        lamp.reserve(2);
        when(reservations.lock(ORDER)).thenReturn(Optional.of(reservation));
        when(stock.lockAll(any())).thenReturn(List.of(lamp));

        service.commit(ORDER);
        service.commit(ORDER);

        assertThat(reservation.getStatus()).isEqualTo(Status.COMMITTED);
        assertThat(lamp.getReserved()).isZero();
        assertThat(lamp.getAvailable()).isEqualTo(3);
        verify(outbox, org.mockito.Mockito.times(2)).append(Topics.INVENTORY, ORDER.toString(),
                InventoryEvents.RESERVATION_COMMITTED, new InventoryEvents.ReservationCommitted(ORDER));
    }

    @Test
    void commitOfMissingOrRejectedReservationFails() {
        assertThatThrownBy(() -> service.commit(ORDER)).isInstanceOf(NotFoundException.class);

        when(reservations.lock(ORDER)).thenReturn(Optional.of(
                Reservation.rejected(ORDER, Map.of(LAMP, 1), ReservationService.OUT_OF_STOCK, List.of(LAMP))));
        assertThatThrownBy(() -> service.commit(ORDER))
                .isInstanceOf(ConflictException.class)
                .extracting("code").isEqualTo("RESERVATION_NOT_COMMITTABLE");
        verify(outbox, never()).append(anyString(), anyString(), anyString(), any());
    }

    @Test
    void releaseReturnsHeldStock() {
        Reservation reservation = Reservation.reserved(ORDER, Map.of(LAMP, 2));
        StockItem lamp = stock(LAMP, 5);
        lamp.reserve(2);
        when(reservations.lock(ORDER)).thenReturn(Optional.of(reservation));
        when(stock.lockAll(any())).thenReturn(List.of(lamp));

        service.release(ORDER);

        assertThat(reservation.getStatus()).isEqualTo(Status.RELEASED);
        assertThat(lamp.getAvailable()).isEqualTo(5);
        assertThat(lamp.getReserved()).isZero();
        verify(outbox).append(Topics.INVENTORY, ORDER.toString(), InventoryEvents.RESERVATION_RELEASED,
                new InventoryEvents.ReservationReleased(ORDER));
    }

    @Test
    void releaseBeforeReserveLeavesATombstone() {
        Reservation released = service.release(ORDER);

        assertThat(released.getStatus()).isEqualTo(Status.RELEASED);
        assertThat(released.getItems()).isEmpty();
        verify(reservations).save(released);
    }

    @Test
    void releaseOfRejectedIsHarmlessButCommittedCannotBeReleased() {
        Reservation rejected = Reservation.rejected(ORDER, Map.of(LAMP, 1), ReservationService.OUT_OF_STOCK, List.of());
        when(reservations.lock(ORDER)).thenReturn(Optional.of(rejected));
        service.release(ORDER);
        assertThat(rejected.getStatus()).isEqualTo(Status.RELEASED);
        service.release(ORDER);

        Reservation committed = Reservation.reserved(ORDER, Map.of(LAMP, 1));
        committed.markCommitted();
        when(reservations.lock(ORDER)).thenReturn(Optional.of(committed));
        assertThatThrownBy(() -> service.release(ORDER))
                .isInstanceOf(ConflictException.class)
                .extracting("code").isEqualTo("RESERVATION_ALREADY_COMMITTED");
    }

    @Test
    void getReportsMissingReservation() {
        when(reservations.findById(ORDER)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(ORDER)).isInstanceOf(NotFoundException.class);
    }

    private static StockItem stock(UUID productId, long available) {
        StockItem item = new StockItem(productId);
        item.setAvailable(available);
        return item;
    }
}
