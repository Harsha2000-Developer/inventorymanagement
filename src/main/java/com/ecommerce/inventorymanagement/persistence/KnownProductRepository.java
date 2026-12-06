package com.ecommerce.inventorymanagement.persistence;

import com.ecommerce.inventorymanagement.domain.KnownProduct;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Local copy of catalog products. */
public interface KnownProductRepository extends JpaRepository<KnownProduct, UUID> {}
