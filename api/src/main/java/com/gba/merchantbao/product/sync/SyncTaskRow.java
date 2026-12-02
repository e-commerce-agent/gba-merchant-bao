package com.gba.merchantbao.product.sync;

public record SyncTaskRow(long id, long merchantId, long productId, long targetRevision, String status, int attempts) { }
