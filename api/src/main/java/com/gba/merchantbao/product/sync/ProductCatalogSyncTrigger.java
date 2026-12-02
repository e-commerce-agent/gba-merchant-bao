package com.gba.merchantbao.product.sync;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class ProductCatalogSyncTrigger {

    private static final ThreadLocal<Map<Long, Long>> PENDING = ThreadLocal.withInitial(LinkedHashMap::new);

    private final ProductCatalogSyncService sync;

    public ProductCatalogSyncTrigger(ProductCatalogSyncService sync) {
        this.sync = sync;
    }

    public void afterCommit(long merchantId, long productId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            sync.attempt(merchantId, productId);
            return;
        }
        Map<Long, Long> pending = PENDING.get();
        boolean first = pending.isEmpty();
        pending.put(productId, merchantId);
        if (!first) return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                Map<Long, Long> collected = PENDING.get();
                PENDING.remove();
                if (status != TransactionSynchronization.STATUS_COMMITTED) return;
                collected.forEach((id, merchant) -> sync.attempt(merchant, id));
            }
        });
    }
}
