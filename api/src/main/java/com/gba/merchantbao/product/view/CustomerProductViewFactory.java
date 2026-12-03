package com.gba.merchantbao.product.view;

import com.gba.merchantbao.product.cache.ProductCatalog;
import com.gba.merchantbao.product.vo.ProductViews.PublicProductView;
import com.gba.merchantbao.product.vo.ProductViews.PublicSkuView;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
public class CustomerProductViewFactory
        implements ProductViewFactory<CustomerProductViewFactory.Source, PublicProductView> {

    public record Source(ProductCatalog.Product product, Map<Long, Boolean> stock) { }

    @Override
    public PublicProductView create(Source source) {
        ProductCatalog.Product product = source.product();
        List<PublicSkuView> skus = product.skus().stream()
                .map(sku -> sku.withAvailability(source.stock().getOrDefault(sku.skuId().value(), false)))
                .toList();
        return new PublicProductView(product.productId(), product.productCode(), product.name(), product.brand(),
                product.description(), product.attributes(), skus);
    }
}
