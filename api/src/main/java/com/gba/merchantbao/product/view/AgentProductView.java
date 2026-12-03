package com.gba.merchantbao.product.view;

import com.gba.merchantbao.common.api.ApiId;

import java.util.List;
import java.util.Map;

public record AgentProductView(ApiId productId, String productCode, String name, String brand, String status,
                               Map<String, String> attributes, List<AgentSkuView> skus) implements ProductVo {
}
