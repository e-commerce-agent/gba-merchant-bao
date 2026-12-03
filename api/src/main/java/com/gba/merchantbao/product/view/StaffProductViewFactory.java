package com.gba.merchantbao.product.view;

import com.gba.merchantbao.product.entity.ProductRow;
import com.gba.merchantbao.product.vo.ProductViews.ProductView;
import org.springframework.stereotype.Component;

@Component
public class StaffProductViewFactory implements ProductViewFactory<ProductRow, ProductView> {

    @Override
    public ProductView create(ProductRow source) {
        return ProductView.from(source);
    }
}
