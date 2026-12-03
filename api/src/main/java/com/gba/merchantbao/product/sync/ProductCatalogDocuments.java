package com.gba.merchantbao.product.sync;

import com.gba.merchantbao.common.api.ApiId;
import com.gba.merchantbao.product.cache.ProductCatalog;
import com.gba.merchantbao.product.document.ProductDocument;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ProductCatalogDocuments {

    private static final String ACTIVE = "ACTIVE";

    private ProductCatalogDocuments() { }

    public static ProductCatalog.Product product(ProductDocument document) {
        var attributes = new LinkedHashMap<String, String>();
        if (document.attributes() != null) {
            for (var attribute : document.attributes()) attributes.put(attribute.name(), attribute.value());
        }
        List<ProductCatalog.Sku> skus = document.skus() == null ? List.of()
                : document.skus().stream().filter(sku -> ACTIVE.equals(sku.status()))
                .map(ProductCatalogDocuments::sku).toList();
        return new ProductCatalog.Product(new ApiId(Long.parseLong(document.id())), document.productCode(),
                document.name(), document.brand(), document.description(), attributes, skus);
    }

    public static ProductCatalog.Sku sku(ProductDocument.Sku sku) {
        Map<String, String> attributes = sku.attributes() == null ? Map.of() : new LinkedHashMap<>(sku.attributes());
        return new ProductCatalog.Sku(new ApiId(Long.parseLong(sku.skuId())), sku.skuCode(), sku.title(),
                sku.price() == null ? null : sku.price().toPlainString(), attributes);
    }
}
