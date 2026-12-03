package com.gba.merchantbao.order.scope;

import com.gba.merchantbao.auth.enums.AccountRole;
import com.gba.merchantbao.auth.security.AuthPrincipal;
import com.gba.merchantbao.order.entity.OrderRow;
import com.gba.merchantbao.order.mapper.OrderQueryMapper;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class ConsumerOrderScope implements OrderScope {

    private final OrderQueryMapper orders;

    public ConsumerOrderScope(OrderQueryMapper orders) {
        this.orders = orders;
    }

    @Override
    public AccountRole role() {
        return AccountRole.CONSUMER;
    }

    @Override
    public List<OrderRow> findPage(AuthPrincipal principal, int limit, int offset) {
        return orders.findByCustomer(principal.merchantId(), principal.accountId(), limit, offset);
    }

    @Override
    public long count(AuthPrincipal principal) {
        return orders.countByCustomer(principal.merchantId(), principal.accountId());
    }

    @Override
    public OrderRow findById(AuthPrincipal principal, long orderId) {
        return orders.findOwnedById(principal.merchantId(), orderId, principal.accountId());
    }

    @Override
    public OrderRow findByOrderNo(AuthPrincipal principal, String orderNo) {
        return orders.findOwnedByOrderNo(principal.merchantId(), orderNo, principal.accountId());
    }
}
