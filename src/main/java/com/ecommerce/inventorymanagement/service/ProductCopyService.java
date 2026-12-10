package com.ecommerce.inventorymanagement.service;

import com.ecommerce.inventorymanagement.model.ProductCopy;
import com.ecommerce.inventorymanagement.repository.ProductCopyRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Keeps the local product list in step with the catalog's {@code products.v1} snapshots. */
@Service
@RequiredArgsConstructor
@Slf4j
public class ProductCopyService {

    private final ProductCopyRepository productCopyRepository;

    /**
     * Applies a product snapshot; older revisions than the stored one are ignored.
     *
     * @param productId product ID
     * @param active whether it is on sale
     * @param revision the snapshot's revision
     */
    @Transactional
    public void saveProductCopy(UUID productId, boolean active, long revision) {
        productCopyRepository.findById(productId).ifPresentOrElse(
                known -> {
                    if (!known.apply(active, revision)) {
                        log.debug("Ignoring stale snapshot {} of product {}", revision, productId);
                    }
                },
                () -> {
                    productCopyRepository.save(new ProductCopy(productId, active, revision));
                    log.debug("Saved local copy of new product {}", productId);
                });
    }
}
