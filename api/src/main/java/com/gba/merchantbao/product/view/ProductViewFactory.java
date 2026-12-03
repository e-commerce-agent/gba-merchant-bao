package com.gba.merchantbao.product.view;

public interface ProductViewFactory<S, T extends ProductVo> {
    T create(S source);
}
