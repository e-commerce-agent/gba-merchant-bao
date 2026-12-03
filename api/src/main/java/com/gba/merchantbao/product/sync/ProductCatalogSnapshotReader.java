package com.gba.merchantbao.product.sync;

import com.gba.merchantbao.product.document.ProductDocument;
import com.gba.merchantbao.product.entity.ProductAttributeRow;
import com.gba.merchantbao.product.entity.ProductCategoryRow;
import com.gba.merchantbao.product.entity.ProductSkuRow;
import com.gba.merchantbao.product.mapper.*;
import com.gba.merchantbao.product.service.ProductQueryService;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

@Component
public class ProductCatalogSnapshotReader {

    private final ProductCatalogSyncMapper syncStates;
    private final ProductMapper products;
    private final ProductSkuMapper skus;
    private final ProductAttributeMapper attributes;
    private final ProductCategoryMapper categories;
    private final Clock clock;

    public ProductCatalogSnapshotReader(ProductCatalogSyncMapper syncStates, ProductMapper products,
                                        ProductSkuMapper skus, ProductAttributeMapper attributes,
                                        ProductCategoryMapper categories, Clock clock) {
        this.syncStates = syncStates;
        this.products = products;
        this.skus = skus;
        this.attributes = attributes;
        this.categories = categories;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Optional<ProductDocument> build(long merchantId, long productId) {
        Long revision = syncStates.findTargetRevision(merchantId, productId);
        var product = products.find(merchantId, productId);
        if (product == null) return Optional.empty();
        var skuDocuments = skus.listForProduct(merchantId, productId, null).stream().map(this::sku).toList();
        var attributeDocuments = attributes.listForProduct(merchantId, productId).stream()
                .map(this::attribute).toList();
        return Optional.of(new ProductDocument(
                Long.toString(product.id()),
                Long.toString(merchantId),
                ProductDocument.SCHEMA_VERSION,
                revision == null ? 0 : revision,
                product.productCode(),
                product.name(),
                product.brand(),
                product.description(),
                product.status(),
                product.categoryId() == null ? null : category(merchantId, product.categoryId()),
                attributeDocuments,
                skuDocuments,
                instant(product.createdAt()),
                instant(product.updatedAt()),
                Instant.now(clock)));
    }

    private ProductDocument.Category category(long merchantId, long categoryId) {
        ProductCategoryRow row = categories.find(merchantId, categoryId);
        if (row == null) return null;
        return new ProductDocument.Category(
                Long.toString(row.id()),
                row.parentId() == null ? null : Long.toString(row.parentId()),
                row.name(),
                row.sortNo(),
                row.status());
    }

    private ProductDocument.Attribute attribute(ProductAttributeRow row) {
        return new ProductDocument.Attribute(Long.toString(row.id()), row.attrName(), row.attrValue(), row.searchable());
    }

    private ProductDocument.Sku sku(ProductSkuRow row) {
        return new ProductDocument.Sku(
                Long.toString(row.id()),
                row.skuCode(),
                row.title(),
                row.price(),
                ProductQueryService.parseSpecAttributes(row.attributesJson()),
                row.status(),
                instant(row.createdAt()),
                instant(row.updatedAt()));
    }

    private static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}
