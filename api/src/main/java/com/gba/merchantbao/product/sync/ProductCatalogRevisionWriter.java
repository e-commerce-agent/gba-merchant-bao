package com.gba.merchantbao.product.sync;

import com.gba.merchantbao.common.id.IdGenerator;
import com.gba.merchantbao.product.mapper.ProductCatalogSyncMapper;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

@Component
public class ProductCatalogRevisionWriter {

    private final ProductCatalogSyncMapper syncStates;
    private final IdGenerator ids;
    private final Clock clock;
    private final ProductCatalogSyncTrigger trigger;

    public ProductCatalogRevisionWriter(ProductCatalogSyncMapper syncStates, IdGenerator ids, Clock clock,
                                        ProductCatalogSyncTrigger trigger) {
        this.syncStates = syncStates;
        this.ids = ids;
        this.clock = clock;
        this.trigger = trigger;
    }

    public void advance(long merchantId, long productId) {
        advanceOnly(merchantId, productId);
        trigger.afterCommit(merchantId, productId);
    }

    public long advanceOnly(long merchantId, long productId) {
        var now = LocalDateTime.now(clock);
        syncStates.advanceRevision(merchantId, productId, now);
        Long target = syncStates.findTargetRevision(merchantId, productId);
        if (target == null) return 0;
        syncStates.insertTask(ids.nextId(), merchantId, productId, target, now);
        return target;
    }

    public int advanceAllInCategory(long merchantId, long categoryId) {
        List<Long> productIds = syncStates.productIdsInCategory(merchantId, categoryId);
        productIds.forEach(productId -> advance(merchantId, productId));
        return productIds.size();
    }
}
