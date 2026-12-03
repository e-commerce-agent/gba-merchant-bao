package com.gba.merchantbao.product.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@Getter
@Setter
@ConfigurationProperties("merchant.product.catalog")
public class ProductCatalogProperties {

    private Mode mode = Mode.MYSQL;
    private boolean syncEnabled = true;
    private long syncPollMillis = 5000;
    private int syncBatchSize = 20;
    private Mongo mongodb = new Mongo();

    public enum Mode { MYSQL, MONGODB }

    @Getter
    @Setter
    public static class Mongo {
        private String uri = "mongodb://mongo1:27017,mongo2:27018,mongo3:27019/?replicaSet=rs0&readPreference=primary&w=majority";
        private String database = "gba_dev";
        private String collection = "product_documents";
        private Duration serverSelectionTimeout = Duration.ofSeconds(2);
        private Duration connectTimeout = Duration.ofSeconds(2);
    }

    public boolean mongoReadEnabled() {
        return mode == Mode.MONGODB;
    }

    public void validate() {
        require(mongodb.getUri() != null && mongodb.getUri().startsWith("mongodb://"), "mongodb.uri");
        require(mongodb.getDatabase() != null && mongodb.getDatabase().matches("[A-Za-z0-9_-]{1,64}"), "mongodb.database");
        require(mongodb.getCollection() != null && mongodb.getCollection().matches("[A-Za-z0-9_.-]{1,120}"), "mongodb.collection");
        require(positive(mongodb.getServerSelectionTimeout()), "mongodb.server-selection-timeout");
        require(positive(mongodb.getConnectTimeout()), "mongodb.connect-timeout");
    }

    private static boolean positive(Duration value) {
        return value != null && !value.isNegative() && !value.isZero();
    }

    private static void require(boolean ok, String field) {
        if (!ok) throw new IllegalStateException("Invalid merchant.product.catalog " + field);
    }
}
