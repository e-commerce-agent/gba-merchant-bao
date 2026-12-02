package com.gba.merchantbao.product.document;

import com.gba.merchantbao.product.config.ProductCatalogProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.PartialIndexFilter;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Component;

@Component
public class ProductDocumentIndexes implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ProductDocumentIndexes.class);

    private final MongoTemplate mongo;
    private final ProductCatalogProperties properties;

    public ProductDocumentIndexes(MongoTemplate mongo, ProductCatalogProperties properties) {
        this.mongo = mongo;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            ensure();
            log.info("product document indexes ready on {}.{}",
                    properties.getMongodb().getDatabase(), properties.getMongodb().getCollection());
        } catch (RuntimeException e) {
            log.warn("product document indexes not created: {}", e.getMessage());
        }
    }

    public void ensure() {
        IndexOperations indexes = mongo.indexOps(properties.getMongodb().getCollection());
        ensureIndex(indexes, "uk_merchant_product_code", new Index()
                .on("merchantId", Sort.Direction.ASC)
                .on("productCode", Sort.Direction.ASC)
                .unique()
                .named("uk_merchant_product_code"));
        ensureIndex(indexes, "uk_merchant_sku_id", new Index()
                .on("merchantId", Sort.Direction.ASC)
                .on("skus.skuId", Sort.Direction.ASC)
                .unique()
                .named("uk_merchant_sku_id")
                .partial(PartialIndexFilter.of(Criteria.where("skus.0").exists(true))));
    }

    private void ensureIndex(IndexOperations indexes, String name, Index index) {
        try {
            indexes.createIndex(index);
        } catch (RuntimeException conflict) {
            if (!conflicting(conflict)) throw conflict;
            log.warn("product document index {} differs from definition, recreating", name);
            indexes.dropIndex(name);
            indexes.createIndex(index);
        }
    }

    private static boolean conflicting(RuntimeException failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            String message = String.valueOf(cause.getMessage());
            if (message.contains("IndexOptionsConflict") || message.contains("IndexKeySpecsConflict")
                    || message.contains("already exists with a different name")) return true;
        }
        return false;
    }
}
