package com.ecommerce.inventorymanagement.domain;

import com.ecommerce.inventorymanagement.persistence.KnownProductRepository;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Keeps the local product list in step with the catalog's {@code products.v1} snapshots. */
@Service
public class CatalogService {

    private static final Logger log = LoggerFactory.getLogger(CatalogService.class);

    private final KnownProductRepository products;

    /**
     * Creates the service.
     *
     * @param products local product copies
     */
    public CatalogService(KnownProductRepository products) {
        this.products = products;
    }

    /**
     * Applies a product snapshot; older revisions than the stored one are ignored.
     *
     * @param productId product ID
     * @param active whether it is on sale
     * @param revision the snapshot's revision
     */
    @Transactional
    public void apply(UUID productId, boolean active, long revision) {
        products.findById(productId).ifPresentOrElse(
                known -> {
                    if (!known.apply(active, revision)) {
                        log.debug("Ignoring stale snapshot {} of product {}", revision, productId);
                    }
                },
                () -> products.save(new KnownProduct(productId, active, revision)));
    }
}
