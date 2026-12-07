package com.ecommerce.inventorymanagement.repository;

import com.ecommerce.inventorymanagement.model.ProductCopy;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Local copy of catalog products. */
public interface ProductCopyRepository extends JpaRepository<ProductCopy, UUID> {}
