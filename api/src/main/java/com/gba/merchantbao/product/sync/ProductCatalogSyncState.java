package com.gba.merchantbao.product.sync;

import java.time.LocalDateTime;

public record ProductCatalogSyncState(long productId, long merchantId, long targetRevision, long syncedRevision,
                                      String state, LocalDateTime syncedAt) { }
