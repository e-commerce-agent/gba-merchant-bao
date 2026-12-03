package com.gba.merchantbao.product.document;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public record ProductDocument(
        @Id String id,
        String merchantId,
        int schemaVersion,
        long sourceRevision,
        String productCode,
        String name,
        String brand,
        String description,
        String status,
        Category category,
        List<Attribute> attributes,
        List<Sku> skus,
        Instant createdAt,
        Instant updatedAt,
        Instant projectedAt) {

    public static final int SCHEMA_VERSION = 1;

    public record Category(String categoryId, String parentId, String name, Integer sortNo, String status) { }

    public record Attribute(String attributeId, String name, String value, boolean searchable) { }

    public record Sku(String skuId, String skuCode, String title,
                      @Field(targetType = FieldType.DECIMAL128) BigDecimal price,
                      Map<String, String> attributes, String status,
                      Instant createdAt, Instant updatedAt) { }
}
