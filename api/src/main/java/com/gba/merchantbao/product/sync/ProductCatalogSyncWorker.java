package com.gba.merchantbao.product.sync;

import com.gba.merchantbao.product.config.ProductCatalogProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class ProductCatalogSyncWorker {

    private static final Logger log = LoggerFactory.getLogger(ProductCatalogSyncWorker.class);

    private final ProductCatalogSyncService sync;
    private final ProductCatalogProperties properties;

    public ProductCatalogSyncWorker(ProductCatalogSyncService sync, ProductCatalogProperties properties) {
        this.sync = sync;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${merchant.product.catalog.sync-poll-millis:5000}")
    void poll() {
        if (!properties.isSyncEnabled()) return;
        try {
            int processed = sync.processDue(properties.getSyncBatchSize());
            if (processed > 0) log.info("product catalog sync worker processed {} tasks", processed);
        } catch (RuntimeException e) {
            log.warn("product catalog sync worker failed: {}", e.toString());
        }
    }
}
