package com.gba.merchantbao.product.view;

import com.gba.merchantbao.common.api.ApiId;

public interface ProductVo {
    ApiId productId();
    String productCode();
    String name();
    String brand();
}
