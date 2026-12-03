package com.gba.merchantbao.order.scope;

import com.gba.merchantbao.auth.enums.AccountRole;
import com.gba.merchantbao.auth.security.AuthPrincipal;
import com.gba.merchantbao.order.entity.OrderRow;
import com.gba.merchantbao.order.mapper.OrderQueryMapper;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class StaffOrderScope implements OrderScope {

    private final OrderQueryMapper orders;

    public StaffOrderScope(OrderQueryMapper orders) {
        this.orders = orders;
    }

    @Override
    public AccountRole role() {
        return AccountRole.MERCHANT_STAFF;
    }

    @Override
    public List<OrderRow> findPage(AuthPrincipal principal, int limit, int offset) {
        return orders.findByMerchant(principal.merchantId(), limit, offset);
    }

    @Override
    public long count(AuthPrincipal principal) {
        return orders.countByMerchant(principal.merchantId());
    }

    @Override
    public OrderRow findById(AuthPrincipal principal, long orderId) {
        return orders.findById(principal.merchantId(), orderId);
    }

    @Override
    public OrderRow findByOrderNo(AuthPrincipal principal, String orderNo) {
        return orders.findByOrderNo(principal.merchantId(), orderNo);
    }
}
