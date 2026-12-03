package com.gba.merchantbao.product.sync;

import com.gba.merchantbao.product.cache.ProductCacheStore;
import com.gba.merchantbao.product.config.ProductCatalogProperties;
import com.gba.merchantbao.product.document.ProductDocument;
import com.gba.merchantbao.product.mapper.ProductCatalogSyncMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;

@Service
public class ProductCatalogMaintenanceService {

    private static final Logger log = LoggerFactory.getLogger(ProductCatalogMaintenanceService.class);

    private final ProductCatalogSyncMapper states;
    private final ProductCatalogSnapshotReader reader;
    private final ProductCatalogRevisionWriter revisions;
    private final ProductCatalogSyncService sync;
    private final ObjectProvider<ProductCacheStore> cache;
    private final MongoTemplate mongo;
    private final ProductCatalogProperties properties;
    private final TransactionTemplate transactions;

    public ProductCatalogMaintenanceService(ProductCatalogSyncMapper states, ProductCatalogSnapshotReader reader,
                                            ProductCatalogRevisionWriter revisions, ProductCatalogSyncService sync,
                                            ObjectProvider<ProductCacheStore> cache,
                                            MongoTemplate mongo, ProductCatalogProperties properties,
                                            PlatformTransactionManager transactions) {
        this.states = states;
        this.reader = reader;
        this.revisions = revisions;
        this.sync = sync;
        this.cache = cache;
        this.mongo = mongo;
        this.properties = properties;
        this.transactions = new TransactionTemplate(transactions);
    }

    public record Issue(long productId, String type, long targetRevision, long syncedRevision,
                        Long documentRevision, String detail) { }

    public record VerifyReport(long merchantId, int scanned, int consistent, int issues,
                               Map<String, Integer> byType, List<Issue> samples, Instant checkedAt) { }

    public record BackfillReport(long merchantId, boolean repairOnly, int scanned, int repaired, int skipped,
                                 int failed, List<String> failures, Instant finishedAt) { }

    public VerifyReport verify(long merchantId, int sampleLimit) {
        List<Long> productIds = states.productIds(merchantId);
        var byType = new TreeMap<String, Integer>();
        var samples = new ArrayList<Issue>();
        int consistent = 0;
        for (long productId : productIds) {
            Issue issue = inspect(merchantId, productId);
            if (issue == null) {
                consistent++;
                continue;
            }
            byType.merge(issue.type(), 1, Integer::sum);
            if (samples.size() < sampleLimit) samples.add(issue);
        }
        return new VerifyReport(merchantId, productIds.size(), consistent, productIds.size() - consistent,
                byType, samples, Instant.now());
    }

    public BackfillReport backfill(long merchantId, boolean repairOnly) {
        List<Long> productIds = states.productIds(merchantId);
        int repaired = 0, skipped = 0, failed = 0;
        var failures = new ArrayList<String>();
        for (long productId : productIds) {
            if (repairOnly && inspect(merchantId, productId) == null) {
                skipped++;
                continue;
            }
            try {
                transactions.executeWithoutResult(status -> revisions.advanceOnly(merchantId, productId));
                var attempt = sync.attempt(merchantId, productId);
                if (attempt.synced()) {
                    repaired++;
                } else {
                    failed++;
                    if (failures.size() < 20) failures.add(productId + " -> " + attempt.error());
                }
            } catch (RuntimeException e) {
                failed++;
                if (failures.size() < 20) failures.add(productId + " -> " + e);
                log.warn("product catalog backfill failed product={}: {}", productId, e.toString());
            }
        }
        return new BackfillReport(merchantId, repairOnly, productIds.size(), repaired, skipped, failed,
                failures, Instant.now());
    }

    public void evictCache(long merchantId) {
        var cacheStore = cache.getIfAvailable();
        if (cacheStore != null) cacheStore.bump(merchantId);
    }

    Issue inspect(long merchantId, long productId) {
        var expected = reader.build(merchantId, productId).orElse(null);
        if (expected == null) return new Issue(productId, "MISSING_PRODUCT", -1, -1, null, "product row not found");
        var state = states.findState(merchantId, productId);
        var actual = mongo.findOne(Query.query(Criteria.where("_id").is(Long.toString(productId))),
                ProductDocument.class, properties.getMongodb().getCollection());
        if (state == null) {
            return new Issue(productId, "NEVER_SYNCED", 0, 0,
                    actual == null ? null : actual.sourceRevision(), "no sync state row");
        }
        if (actual == null) {
            return new Issue(productId, "MISSING_DOCUMENT", state.targetRevision(), state.syncedRevision(),
                    null, "document absent");
        }
        if (state.targetRevision() != state.syncedRevision()) {
            return new Issue(productId, "VERSION_LAG", state.targetRevision(), state.syncedRevision(),
                    actual.sourceRevision(), "target revision not confirmed");
        }
        if (actual.sourceRevision() != state.targetRevision()) {
            return new Issue(productId, "VERSION_MISMATCH", state.targetRevision(), state.syncedRevision(),
                    actual.sourceRevision(), "document revision differs from target");
        }
        var differences = differences(expected, actual);
        if (!differences.isEmpty()) {
            return new Issue(productId, "CONTENT_MISMATCH", state.targetRevision(), state.syncedRevision(),
                    actual.sourceRevision(), String.join(",", differences));
        }
        return null;
    }

    static List<String> differences(ProductDocument expected, ProductDocument actual) {
        var differences = new ArrayList<String>();
        if (!Objects.equals(expected.productCode(), actual.productCode())) differences.add("productCode");
        if (!Objects.equals(expected.name(), actual.name())) differences.add("name");
        if (!Objects.equals(expected.brand(), actual.brand())) differences.add("brand");
        if (!Objects.equals(expected.description(), actual.description())) differences.add("description");
        if (!Objects.equals(expected.status(), actual.status())) differences.add("status");
        if (!Objects.equals(category(expected.category()), category(actual.category()))) differences.add("category");
        if (!attributes(expected.attributes()).equals(attributes(actual.attributes()))) differences.add("attributes");
        if (!skus(expected.skus()).equals(skus(actual.skus()))) differences.add("skus");
        return differences;
    }

    private static String category(ProductDocument.Category category) {
        if (category == null) return "-";
        return String.join("|", String.valueOf(category.categoryId()), String.valueOf(category.parentId()),
                String.valueOf(category.name()), String.valueOf(category.sortNo()), String.valueOf(category.status()));
    }

    private static List<String> attributes(List<ProductDocument.Attribute> rows) {
        if (rows == null) return List.of();
        return rows.stream().map(row -> row.attributeId() + "|" + row.name() + "|" + row.value() + "|" + row.searchable())
                .sorted().toList();
    }

    private static List<String> skus(List<ProductDocument.Sku> rows) {
        if (rows == null) return List.of();
        return rows.stream().map(row -> String.join("|", row.skuId(), row.skuCode(), row.title(),
                        row.price() == null ? "" : row.price().stripTrailingZeros().toPlainString(),
                        row.status(), spec(row.attributes()),
                        String.valueOf(row.createdAt()), String.valueOf(row.updatedAt())))
                .sorted().toList();
    }

    private static String spec(Map<String, String> attributes) {
        if (attributes == null || attributes.isEmpty()) return "";
        return new TreeMap<>(attributes).entrySet().stream().map(entry -> entry.getKey() + "=" + entry.getValue())
                .collect(Collectors.joining(","));
    }
}
