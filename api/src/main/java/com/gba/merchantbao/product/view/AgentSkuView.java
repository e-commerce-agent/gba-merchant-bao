package com.gba.merchantbao.product.view;

import com.gba.merchantbao.common.api.ApiId;

import java.util.Map;

public record AgentSkuView(ApiId skuId, String skuCode, String title, String price, String status,
                           Map<String, String> specAttributes, Map<String, String> compatibilityAttributes) {
}
