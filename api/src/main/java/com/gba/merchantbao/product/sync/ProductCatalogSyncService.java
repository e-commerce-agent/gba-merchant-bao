package com.gba.merchantbao.product.sync;

import com.gba.merchantbao.product.cache.ProductCacheStore;
import com.gba.merchantbao.product.mapper.ProductCatalogSyncMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

@Service
public class ProductCatalogSyncService {

    private static final Logger log = LoggerFactory.getLogger(ProductCatalogSyncService.class);

    private static final Duration BASE_BACKOFF = Duration.ofSeconds(2);
    private static final Duration MAX_BACKOFF = Duration.ofSeconds(60);
    private static final Duration CLAIM_LEASE = Duration.ofSeconds(30);
    private static final int BACKOFF_STEPS = 6;

    private final ProductCatalogSnapshotReader reader;
    private final ProductDocumentStore store;
    private final ProductCatalogSyncRecorder recorder;
    private final ProductCatalogSyncMapper tasks;
    private final ObjectProvider<ProductCacheStore> cache;
    private final Clock clock;
    private final String claimOwner = "sync-" + UUID.randomUUID();
    private volatile boolean mongodbReachable = true;

    public ProductCatalogSyncService(ProductCatalogSnapshotReader reader, ProductDocumentStore store,
                                     ProductCatalogSyncRecorder recorder, ProductCatalogSyncMapper tasks,
                                     ObjectProvider<ProductCacheStore> cache, Clock clock) {
        this.reader = reader;
        this.store = store;
        this.recorder = recorder;
        this.tasks = tasks;
        this.cache = cache;
        this.clock = clock;
    }

    public record Attempt(boolean synced, String error) { }

    public Attempt attempt(long merchantId, long productId) {
        if (!mongodbReachable) return new Attempt(false, "mongodb not reachable");
        try {
            var document = reader.build(merchantId, productId).orElse(null);
            if (document == null) {
                log.warn("product catalog sync skipped, product {} not found", productId);
                return new Attempt(false, "product " + productId + " not found");
            }
            boolean written = store.save(document);
            recorder.synced(merchantId, productId, document.sourceRevision());
            if (written) invalidate(merchantId);
            log.info("product document synced product={} revision={} written={}",
                    productId, document.sourceRevision(), written);
            return new Attempt(true, null);
        } catch (RuntimeException e) {
            log.warn("product document sync failed product={}: {}", productId, e.toString());
            return new Attempt(false, e.toString());
        }
    }

    public int processDue(int limit) {
        var now = LocalDateTime.now(clock);
        int requeued = tasks.requeueExpiredClaims(now);
        if (requeued > 0) log.info("requeued {} expired product catalog sync tasks", requeued);
        if (!reachable()) return 0;
        int processed = 0;
        for (var task : tasks.findDueTasks(now, limit)) {
            if (tasks.claim(task.id(), claimOwner, now.plus(CLAIM_LEASE), now) != 1) continue;
            processed++;
            var result = attempt(task.merchantId(), task.productId());
            if (!result.synced()) {
                int attempts = task.attempts() + 1;
                recorder.failed(task.id(), attempts, backoff(attempts), result.error());
            }
        }
        return processed;
    }

    private boolean reachable() {
        boolean available = store.ping();
        if (!available && mongodbReachable) log.warn("product catalog sync paused, mongodb is not reachable");
        mongodbReachable = available;
        return available;
    }

    private void invalidate(long merchantId) {
        var cacheStore = cache.getIfAvailable();
        if (cacheStore != null) cacheStore.bump(merchantId);
    }

    private static Duration backoff(int attempts) {
        int steps = Math.min(Math.max(attempts, 1), BACKOFF_STEPS) - 1;
        long millis = Math.min(BASE_BACKOFF.toMillis() << steps, MAX_BACKOFF.toMillis());
        return Duration.ofMillis(millis);
    }
}
