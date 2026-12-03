package com.gba.merchantbao.product.view;

import com.gba.merchantbao.common.api.ApiId;
import com.gba.merchantbao.product.entity.ProductSkuRow;

import java.util.Map;

public record AgentSkuView(ApiId skuId, String skuCode, String title, String price, String status,
                           Map<String, String> specAttributes, Map<String, String> compatibilityAttributes) {

    public static AgentSkuView from(ProductSkuRow row, Map<String, String> specAttributes,
                                    Map<String, String> compatibilityAttributes) {
        return new AgentSkuView(new ApiId(row.id()), row.skuCode(), row.title(), row.price().toPlainString(),
                row.status(), specAttributes, compatibilityAttributes);
    }
}
