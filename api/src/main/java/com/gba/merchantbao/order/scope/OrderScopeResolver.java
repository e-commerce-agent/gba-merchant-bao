package com.gba.merchantbao.order.scope;

import com.gba.merchantbao.auth.enums.AccountRole;
import com.gba.merchantbao.auth.security.AuthPrincipal;
import com.gba.merchantbao.order.exception.OrderError;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class OrderScopeResolver {

    private final Map<AccountRole, OrderScope> scopes;

    public OrderScopeResolver(List<OrderScope> scopes) {
        this.scopes = scopes.stream()
                .collect(Collectors.toUnmodifiableMap(OrderScope::role, Function.identity()));
    }

    public OrderScope of(AuthPrincipal principal) {
        OrderScope scope = principal == null ? null : scopes.get(principal.role());
        if (scope == null) {
            throw OrderError.notFound();
        }
        return scope;
    }
}
