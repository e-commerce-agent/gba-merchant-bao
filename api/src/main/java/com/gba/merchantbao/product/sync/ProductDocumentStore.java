package com.gba.merchantbao.product.sync;

import com.gba.merchantbao.product.config.ProductCatalogProperties;
import com.gba.merchantbao.product.document.ProductDocument;
import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.WriteConcern;
import com.mongodb.client.model.Filters;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Component
public class ProductDocumentStore {

    private static final long WRITE_TIMEOUT_MILLIS = 2000L;

    private final MongoTemplate mongo;
    private final ProductCatalogProperties properties;

    public ProductDocumentStore(MongoTemplate mongo, ProductCatalogProperties properties) {
        this.mongo = mongo;
        this.properties = properties;
    }

    public boolean ping() {
        try {
            mongo.getDb().runCommand(new Document("ping", 1));
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    public boolean save(ProductDocument document) {
        var collection = mongo.getCollection(properties.getMongodb().getCollection())
                .withWriteConcern(WriteConcern.MAJORITY.withWTimeout(WRITE_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS));
        var bson = new Document();
        mongo.getConverter().write(document, bson);
        bson.remove("_class");
        var newerOrMissing = Filters.and(
                Filters.eq("_id", document.id()),
                Filters.or(Filters.lt("sourceRevision", document.sourceRevision()),
                        Filters.exists("sourceRevision", false)));
        if (collection.replaceOne(newerOrMissing, bson).getMatchedCount() == 1) return true;
        try {
            collection.insertOne(bson);
            return true;
        } catch (MongoWriteException e) {
            if (e.getError().getCategory() == ErrorCategory.DUPLICATE_KEY) return false;
            throw e;
        }
    }
}
