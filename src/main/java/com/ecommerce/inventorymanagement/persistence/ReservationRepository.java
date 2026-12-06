package com.ecommerce.inventorymanagement.persistence;

import com.ecommerce.inventorymanagement.domain.Reservation;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

/** Order reservations. */
public interface ReservationRepository extends JpaRepository<Reservation, UUID> {

    /**
     * Locks a reservation so commands for the same order run one at a time.
     *
     * @param orderId the order
     * @return the reservation, if any
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "3000"))
    @Query("select reservation from Reservation reservation where reservation.orderId = :id")
    Optional<Reservation> lock(@Param("id") UUID orderId);
}
