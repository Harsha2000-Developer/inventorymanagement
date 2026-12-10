package com.ecommerce.inventorymanagement.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ecommerce.inventorymanagement.event.KafkaTopics;
import com.ecommerce.inventorymanagement.event.outgoing.EventPublisher;
import com.ecommerce.inventorymanagement.event.outgoing.InventoryEvents;
import com.ecommerce.inventorymanagement.exception.ConflictException;
import com.ecommerce.inventorymanagement.exception.NotFoundException;
import com.ecommerce.inventorymanagement.model.ProductCopy;
import com.ecommerce.inventorymanagement.model.Reservation.Status;
import com.ecommerce.inventorymanagement.model.Reservation;
import com.ecommerce.inventorymanagement.model.ReservationLine;
import com.ecommerce.inventorymanagement.model.StockItem;
import com.ecommerce.inventorymanagement.repository.ProductCopyRepository;
import com.ecommerce.inventorymanagement.repository.ReservationRepository;
import com.ecommerce.inventorymanagement.repository.StockItemRepository;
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
    private ReservationRepository reservationRepository;
    @Mock
    private StockItemRepository stockItemRepository;
    @Mock
    private ProductCopyRepository productCopyRepository;
    @Mock
    private EventPublisher eventPublisher;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private ReservationService reservationService;

    @BeforeEach
    void setUp() {
        reservationService = new ReservationService(reservationRepository, stockItemRepository, productCopyRepository, eventPublisher, meters);
        when(reservationRepository.save(any())).thenAnswer(call -> call.getArgument(0));
        when(reservationRepository.lock(ORDER)).thenReturn(Optional.empty());
        when(productCopyRepository.findById(LAMP)).thenReturn(Optional.of(new ProductCopy(LAMP, true, 0)));
        when(productCopyRepository.findById(CHAIR)).thenReturn(Optional.of(new ProductCopy(CHAIR, true, 0)));
    }

    @Test
    void reservesAllItemsAddingUpRepeatedProducts() {
        StockItem lamp = stockItemRepository(LAMP, 5);
        StockItem chair = stockItemRepository(CHAIR, 1);
        when(stockItemRepository.lockAll(any())).thenReturn(List.of(lamp, chair));

        Reservation reservation = reservationService.reserveStock(ORDER, List.of(
                new ReservationLine(LAMP, 2), new ReservationLine(CHAIR, 1), new ReservationLine(LAMP, 1)));

        assertThat(reservation.getStatus()).isEqualTo(Status.RESERVED);
        assertThat(reservation.getItems()).containsExactly(Map.entry(LAMP, 3), Map.entry(CHAIR, 1));
        assertThat(lamp.getAvailable()).isEqualTo(2);
        assertThat(lamp.getReserved()).isEqualTo(3);
        assertThat(chair.getAvailable()).isZero();
        verify(eventPublisher).publish(KafkaTopics.INVENTORY, ORDER.toString(), InventoryEvents.STOCK_RESERVED,
                new InventoryEvents.StockReserved(ORDER));
        assertThat(meters.counter("inventory.reservations", "outcome", "reserved").count()).isEqualTo(1);
    }

    @Test
    void rejectsWholeOrderWhenAnyProductIsShortWithoutTouchingStock() {
        StockItem lamp = stockItemRepository(LAMP, 5);
        when(stockItemRepository.lockAll(any())).thenReturn(List.of(lamp));

        Reservation reservation = reservationService.reserveStock(ORDER, List.of(
                new ReservationLine(LAMP, 2), new ReservationLine(CHAIR, 1)));

        assertThat(reservation.getStatus()).isEqualTo(Status.REJECTED);
        assertThat(lamp.getAvailable()).isEqualTo(5);
        verify(eventPublisher).publish(KafkaTopics.INVENTORY, ORDER.toString(), InventoryEvents.STOCK_REJECTED,
                new InventoryEvents.StockRejected(ORDER, ReservationService.OUT_OF_STOCK, List.of(CHAIR)));
    }

    @Test
    void rejectsUnknownOrInactiveProducts() {
        UUID unknown = UUID.randomUUID();
        when(productCopyRepository.findById(CHAIR)).thenReturn(Optional.of(new ProductCopy(CHAIR, false, 3)));
        when(productCopyRepository.findById(unknown)).thenReturn(Optional.empty());

        Reservation reservation = reservationService.reserveStock(ORDER, List.of(
                new ReservationLine(LAMP, 1), new ReservationLine(CHAIR, 1), new ReservationLine(unknown, 1)));

        assertThat(reservation.getStatus()).isEqualTo(Status.REJECTED);
        assertThat(reservation.getRejectReason()).isEqualTo(ReservationService.PRODUCT_UNAVAILABLE);
        assertThat(reservation.getRejectedProductIds()).containsExactlyInAnyOrder(CHAIR, unknown);
        verify(stockItemRepository, never()).lockAll(any());
    }

    @Test
    void repeatedReserveAnswersAgainWithoutChangingStock() {
        when(reservationRepository.lock(ORDER)).thenReturn(Optional.of(Reservation.reserved(ORDER, Map.of(LAMP, 1))));

        reservationService.reserveStock(ORDER, List.of(new ReservationLine(LAMP, 1)));

        verify(stockItemRepository, never()).lockAll(any());
        verify(eventPublisher).publish(KafkaTopics.INVENTORY, ORDER.toString(), InventoryEvents.STOCK_RESERVED,
                new InventoryEvents.StockReserved(ORDER));
    }

    @Test
    void reserveAfterReleaseIsRejected() {
        when(reservationRepository.lock(ORDER)).thenReturn(Optional.of(Reservation.releasedBeforeReserve(ORDER)));

        reservationService.reserveStock(ORDER, List.of(new ReservationLine(LAMP, 1)));

        verify(eventPublisher).publish(KafkaTopics.INVENTORY, ORDER.toString(), InventoryEvents.STOCK_REJECTED,
                new InventoryEvents.StockRejected(ORDER, ReservationService.RESERVATION_RELEASED, List.of()));
    }

    @Test
    void commitRemovesReservedStockAndIsRepeatable() {
        Reservation reservation = Reservation.reserved(ORDER, Map.of(LAMP, 2));
        StockItem lamp = stockItemRepository(LAMP, 5);
        lamp.reserve(2);
        when(reservationRepository.lock(ORDER)).thenReturn(Optional.of(reservation));
        when(stockItemRepository.lockAll(any())).thenReturn(List.of(lamp));

        reservationService.commitReservation(ORDER);
        reservationService.commitReservation(ORDER);

        assertThat(reservation.getStatus()).isEqualTo(Status.COMMITTED);
        assertThat(lamp.getReserved()).isZero();
        assertThat(lamp.getAvailable()).isEqualTo(3);
        verify(eventPublisher, org.mockito.Mockito.times(2)).publish(KafkaTopics.INVENTORY, ORDER.toString(),
                InventoryEvents.RESERVATION_COMMITTED, new InventoryEvents.ReservationCommitted(ORDER));
    }

    @Test
    void commitOfMissingOrRejectedReservationFails() {
        assertThatThrownBy(() -> reservationService.commitReservation(ORDER)).isInstanceOf(NotFoundException.class);

        when(reservationRepository.lock(ORDER)).thenReturn(Optional.of(
                Reservation.rejected(ORDER, Map.of(LAMP, 1), ReservationService.OUT_OF_STOCK, List.of(LAMP))));
        assertThatThrownBy(() -> reservationService.commitReservation(ORDER))
                .isInstanceOf(ConflictException.class)
                .extracting("code").isEqualTo("RESERVATION_NOT_COMMITTABLE");
        verify(eventPublisher, never()).publish(anyString(), anyString(), anyString(), any());
    }

    @Test
    void releaseReturnsHeldStock() {
        Reservation reservation = Reservation.reserved(ORDER, Map.of(LAMP, 2));
        StockItem lamp = stockItemRepository(LAMP, 5);
        lamp.reserve(2);
        when(reservationRepository.lock(ORDER)).thenReturn(Optional.of(reservation));
        when(stockItemRepository.lockAll(any())).thenReturn(List.of(lamp));

        reservationService.releaseReservation(ORDER);

        assertThat(reservation.getStatus()).isEqualTo(Status.RELEASED);
        assertThat(lamp.getAvailable()).isEqualTo(5);
        assertThat(lamp.getReserved()).isZero();
        verify(eventPublisher).publish(KafkaTopics.INVENTORY, ORDER.toString(), InventoryEvents.RESERVATION_RELEASED,
                new InventoryEvents.ReservationReleased(ORDER));
    }

    @Test
    void releaseBeforeReserveLeavesATombstone() {
        Reservation released = reservationService.releaseReservation(ORDER);

        assertThat(released.getStatus()).isEqualTo(Status.RELEASED);
        assertThat(released.getItems()).isEmpty();
        verify(reservationRepository).save(released);
    }

    @Test
    void releaseOfRejectedIsHarmlessButCommittedCannotBeReleased() {
        Reservation rejected = Reservation.rejected(ORDER, Map.of(LAMP, 1), ReservationService.OUT_OF_STOCK, List.of());
        when(reservationRepository.lock(ORDER)).thenReturn(Optional.of(rejected));
        reservationService.releaseReservation(ORDER);
        assertThat(rejected.getStatus()).isEqualTo(Status.RELEASED);
        reservationService.releaseReservation(ORDER);

        Reservation committed = Reservation.reserved(ORDER, Map.of(LAMP, 1));
        committed.markCommitted();
        when(reservationRepository.lock(ORDER)).thenReturn(Optional.of(committed));
        assertThatThrownBy(() -> reservationService.releaseReservation(ORDER))
                .isInstanceOf(ConflictException.class)
                .extracting("code").isEqualTo("RESERVATION_ALREADY_COMMITTED");
    }

    @Test
    void getReportsMissingReservation() {
        when(reservationRepository.findById(ORDER)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> reservationService.getReservation(ORDER)).isInstanceOf(NotFoundException.class);
    }

    private static StockItem stockItemRepository(UUID productId, long available) {
        StockItem item = new StockItem(productId);
        item.setAvailable(available);
        return item;
    }
}
