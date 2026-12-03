package com.gba.merchantbao.order.scope;

import com.gba.merchantbao.auth.enums.AccountRole;
import com.gba.merchantbao.auth.security.AuthPrincipal;
import com.gba.merchantbao.order.entity.OrderRow;

import java.util.List;

public interface OrderScope {

    AccountRole role();

    List<OrderRow> findPage(AuthPrincipal principal, int limit, int offset);

    long count(AuthPrincipal principal);

    OrderRow findById(AuthPrincipal principal, long orderId);

    OrderRow findByOrderNo(AuthPrincipal principal, String orderNo);
}
