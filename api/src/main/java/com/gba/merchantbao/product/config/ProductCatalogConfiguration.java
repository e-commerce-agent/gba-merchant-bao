package com.gba.merchantbao.product.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.mongo.MongoClientSettingsBuilderCustomizer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.TimeUnit;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ProductCatalogProperties.class)
public class ProductCatalogConfiguration {

    private static final Logger log = LoggerFactory.getLogger(ProductCatalogConfiguration.class);

    @Bean
    MongoClientSettingsBuilderCustomizer productCatalogMongoTimeouts(ProductCatalogProperties properties) {
        properties.validate();
        var mongodb = properties.getMongodb();
        long selectionTimeout = mongodb.getServerSelectionTimeout().toMillis();
        long connectTimeout = mongodb.getConnectTimeout().toMillis();
        return builder -> builder
                .applyToClusterSettings(cluster -> cluster.serverSelectionTimeout(selectionTimeout, TimeUnit.MILLISECONDS))
                .applyToSocketSettings(socket -> socket.connectTimeout(connectTimeout, TimeUnit.MILLISECONDS))
                .applyToConnectionPoolSettings(pool -> pool.maxWaitTime(selectionTimeout, TimeUnit.MILLISECONDS));
    }

    @Bean
    ApplicationRunner productCatalogModeReporter(ProductCatalogProperties properties) {
        return args -> log.info("product catalog mode={} syncEnabled={} mongodb={}/{}",
                properties.getMode(), properties.isSyncEnabled(),
                properties.getMongodb().getDatabase(), properties.getMongodb().getCollection());
    }
}
