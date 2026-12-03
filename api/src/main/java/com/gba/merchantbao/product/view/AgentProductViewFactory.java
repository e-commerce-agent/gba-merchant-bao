package com.gba.merchantbao.product.view;

import com.gba.merchantbao.common.api.ApiId;
import com.gba.merchantbao.product.entity.ProductRow;
import com.gba.merchantbao.product.entity.ProductSkuRow;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
public class AgentProductViewFactory
        implements ProductViewFactory<AgentProductViewFactory.Source, AgentProductView> {

    public record Source(ProductRow row, Map<String, String> attributes, List<ProductSkuRow> skus,
                         Map<Long, Map<String, String>> specAttributes) { }

    @Override
    public AgentProductView create(Source source) {
        List<AgentSkuView> skus = source.skus().stream()
                .map(sku -> new AgentSkuView(new ApiId(sku.id()), sku.skuCode(), sku.title(),
                        sku.price().toPlainString(), sku.status(),
                        source.specAttributes().getOrDefault(sku.id(), Map.of()), source.attributes()))
                .toList();
        return new AgentProductView(new ApiId(source.row().id()), source.row().productCode(),
                source.row().name(), source.row().brand(), source.row().status(),
                source.attributes(), skus);
    }
}
