package com.ecommerce.inventorymanagement;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface StockRepository extends JpaRepository<StockEntity, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select entity from StockEntity entity where entity.productId = :id")
    Optional<StockEntity> findLocked(@Param("id") UUID id);
}
