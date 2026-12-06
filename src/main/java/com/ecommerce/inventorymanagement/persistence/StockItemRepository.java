package com.ecommerce.inventorymanagement.persistence;

import com.ecommerce.inventorymanagement.domain.StockItem;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

/** Stock rows. Writes lock rows so concurrent reservations cannot oversell. */
public interface StockItemRepository extends JpaRepository<StockItem, UUID> {

    /**
     * Locks the stock rows of several products, always in product ID order so two reservations
     * for overlapping products cannot deadlock.
     *
     * @param productIds products to lock
     * @return the existing rows, ordered by product ID
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "3000"))
    @Query("select item from StockItem item where item.productId in :ids order by item.productId")
    List<StockItem> lockAll(@Param("ids") Collection<UUID> productIds);

    /**
     * Locks one stock row.
     *
     * @param productId product
     * @return the row, if any
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "3000"))
    @Query("select item from StockItem item where item.productId = :id")
    Optional<StockItem> lock(@Param("id") UUID productId);
}
