package com.gba.merchantbao.product.mapper;

import com.gba.merchantbao.product.sync.ProductCatalogSyncState;
import com.gba.merchantbao.product.sync.SyncTaskRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface ProductCatalogSyncMapper {

    int advanceRevision(@Param("merchantId") long merchantId, @Param("productId") long productId,
                        @Param("now") LocalDateTime now);

    Long findTargetRevision(@Param("merchantId") long merchantId, @Param("productId") long productId);

    int insertTask(@Param("id") long id, @Param("merchantId") long merchantId, @Param("productId") long productId,
                   @Param("targetRevision") long targetRevision, @Param("now") LocalDateTime now);

    List<Long> productIdsInCategory(@Param("merchantId") long merchantId, @Param("categoryId") long categoryId);

    List<Long> productIds(@Param("merchantId") long merchantId);

    ProductCatalogSyncState findState(@Param("merchantId") long merchantId, @Param("productId") long productId);

    int markSynced(@Param("merchantId") long merchantId, @Param("productId") long productId,
                   @Param("revision") long revision, @Param("now") LocalDateTime now);

    int completeTasks(@Param("merchantId") long merchantId, @Param("productId") long productId,
                      @Param("revision") long revision, @Param("now") LocalDateTime now);

    int requeueExpiredClaims(@Param("now") LocalDateTime now);

    List<SyncTaskRow> findDueTasks(@Param("now") LocalDateTime now, @Param("limit") int limit);

    int claim(@Param("id") long id, @Param("owner") String owner,
              @Param("leaseUntil") LocalDateTime leaseUntil, @Param("now") LocalDateTime now);

    int markFailed(@Param("id") long id, @Param("attempts") int attempts,
                   @Param("nextAttemptAt") LocalDateTime nextAttemptAt,
                   @Param("error") String error, @Param("now") LocalDateTime now);
}
