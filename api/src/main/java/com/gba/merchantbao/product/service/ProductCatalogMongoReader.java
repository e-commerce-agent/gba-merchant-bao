package com.gba.merchantbao.product.service;

import com.gba.merchantbao.common.error.CommonErrorCode;
import com.gba.merchantbao.inventory.service.InventoryAvailabilityQueryService;
import com.gba.merchantbao.product.cache.ProductCacheStore;
import com.gba.merchantbao.product.cache.ProductCatalog;
import com.gba.merchantbao.product.config.ProductCatalogProperties;
import com.gba.merchantbao.product.document.ProductDocument;
import com.gba.merchantbao.product.exception.ProductError;
import com.gba.merchantbao.product.mapper.ProductCatalogSyncMapper;
import com.gba.merchantbao.product.sync.ProductCatalogDocuments;
import com.gba.merchantbao.product.vo.ProductViews.PublicProductView;
import com.gba.merchantbao.product.vo.ProductViews.PublicSkuView;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class ProductCatalogMongoReader {

    private static final String SOURCE = "MONGODB";
    private static final String PUBLISHED = "PUBLISHED";
    private static final String ACTIVE = "ACTIVE";

    private final MongoTemplate mongo;
    private final ProductCatalogProperties properties;
    private final ProductCatalogSyncMapper states;
    private final InventoryAvailabilityQueryService availability;
    private final ObjectProvider<ProductCacheStore> cache;

    public ProductCatalogMongoReader(MongoTemplate mongo, ProductCatalogProperties properties,
                                     ProductCatalogSyncMapper states, InventoryAvailabilityQueryService availability,
                                     ObjectProvider<ProductCacheStore> cache) {
        this.mongo = mongo;
        this.properties = properties;
        this.states = states;
        this.availability = availability;
        this.cache = cache;
    }

    public PublicProductView product(long merchantId, long productId) {
        var state = states.findState(merchantId, productId);
        if (state == null || state.targetRevision() != state.syncedRevision()) throw unavailable();
        var store = cache.getIfAvailable();
        if (store != null) {
            var entry = store.readDocumentProduct(merchantId, productId);
            if (entry != null && SOURCE.equals(entry.source()) && entry.sourceRevision() == state.targetRevision()) {
                return withStock(merchantId, entry.payload());
            }
        }
        var document = readDocument(productId);
        if (document == null) throw unavailable();
        if (!Long.toString(merchantId).equals(document.merchantId())) throw ProductError.missing();
        if (document.sourceRevision() != state.targetRevision()) throw unavailable();
        if (!PUBLISHED.equals(document.status())) throw ProductError.missing();
        var view = ProductCatalogDocuments.product(document);
        if (store != null) {
            store.putDocumentProduct(merchantId, productId,
                    new ProductCacheStore.CatalogEntry<>(SOURCE, state.targetRevision(), view));
        }
        return withStock(merchantId, view);
    }

    public PublicSkuView sku(long merchantId, long skuId) {
        var store = cache.getIfAvailable();
        if (store != null) {
            var entry = store.readDocumentSku(merchantId, skuId);
            if (entry != null && SOURCE.equals(entry.source())) {
                var cachedState = states.findState(merchantId, entry.productId());
                if (cachedState != null && cachedState.targetRevision() == cachedState.syncedRevision()
                        && entry.sourceRevision() == cachedState.targetRevision()) {
                    return entry.payload().withAvailability(inStock(merchantId, skuId));
                }
            }
        }
        var document = readDocumentBySku(merchantId, skuId);
        if (document == null) throw unavailable();
        long productId = Long.parseLong(document.id());
        var state = states.findState(merchantId, productId);
        if (state == null || state.targetRevision() != state.syncedRevision()) throw unavailable();
        if (document.sourceRevision() != state.targetRevision()) throw unavailable();
        if (!PUBLISHED.equals(document.status())) throw ProductError.missing();
        var sku = document.skus() == null ? null : document.skus().stream()
                .filter(candidate -> candidate.skuId().equals(Long.toString(skuId)) && ACTIVE.equals(candidate.status()))
                .findFirst().orElse(null);
        if (sku == null) throw ProductError.missing();
        var view = ProductCatalogDocuments.sku(sku);
        if (store != null) {
            store.putDocumentSku(merchantId, skuId,
                    new ProductCacheStore.SkuCatalogEntry(SOURCE, state.targetRevision(), productId, view));
        }
        return view.withAvailability(inStock(merchantId, skuId));
    }

    private ProductDocument readDocument(long productId) {
        try {
            return mongo.findOne(Query.query(Criteria.where("_id").is(Long.toString(productId))),
                    ProductDocument.class, collection());
        } catch (RuntimeException e) {
            throw unavailable();
        }
    }

    private ProductDocument readDocumentBySku(long merchantId, long skuId) {
        try {
            return mongo.findOne(Query.query(Criteria.where("merchantId").is(Long.toString(merchantId))
                            .and("skus").elemMatch(Criteria.where("skuId").is(Long.toString(skuId)))),
                    ProductDocument.class, collection());
        } catch (RuntimeException e) {
            throw unavailable();
        }
    }

    private String collection() {
        return properties.getMongodb().getCollection();
    }

    private PublicProductView withStock(long merchantId, ProductCatalog.Product product) {
        var ids = product.skus().stream().map(sku -> sku.skuId().value()).toList();
        return product.withAvailability(availability.inStock(merchantId, ids));
    }

    private boolean inStock(long merchantId, long skuId) {
        return availability.inStock(merchantId, List.of(skuId)).getOrDefault(skuId, false);
    }

    private static ProductError unavailable() {
        return new ProductError(503, CommonErrorCode.PRODUCT_CATALOG_UNAVAILABLE);
    }
}
