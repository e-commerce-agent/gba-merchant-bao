package com.gba.merchantbao.product.sync;

import com.gba.merchantbao.product.mapper.ProductCatalogSyncMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;

@Service
public class ProductCatalogSyncRecorder {

    private static final int ERROR_LIMIT = 512;

    private final ProductCatalogSyncMapper tasks;
    private final Clock clock;

    public ProductCatalogSyncRecorder(ProductCatalogSyncMapper tasks, Clock clock) {
        this.tasks = tasks;
        this.clock = clock;
    }

    @Transactional
    public void synced(long merchantId, long productId, long revision) {
        var now = LocalDateTime.now(clock);
        tasks.markSynced(merchantId, productId, revision, now);
        tasks.completeTasks(merchantId, productId, revision, now);
    }

    @Transactional
    public void failed(long taskId, int attempts, Duration delay, String error) {
        var now = LocalDateTime.now(clock);
        tasks.markFailed(taskId, attempts, now.plus(delay), truncate(error), now);
    }

    private static String truncate(String error) {
        if (error == null) return null;
        return error.length() <= ERROR_LIMIT ? error : error.substring(0, ERROR_LIMIT);
    }
}
