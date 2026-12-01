package com.gba.merchantbao.product.document;

import com.gba.merchantbao.product.config.ProductCatalogProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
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
        var indexes = mongo.indexOps(properties.getMongodb().getCollection());
        indexes.createIndex(new Index()
                .on("merchantId", Sort.Direction.ASC)
                .on("productCode", Sort.Direction.ASC)
                .unique()
                .named("uk_merchant_product_code"));
        indexes.createIndex(new Index()
                .on("merchantId", Sort.Direction.ASC)
                .on("skus.skuId", Sort.Direction.ASC)
                .unique()
                .named("uk_merchant_sku_id"));
    }
}
