-- Product catalog MongoDB projection bookkeeping: per-product sync state plus the outbox queue.
-- Revisions are aggregate versions advanced in the same transaction as the product write.
-- Times are UTC DATETIME(3) supplied explicitly by the application, matching the V6 product tables.

CREATE TABLE product_catalog_sync (
  product_id BIGINT NOT NULL,
  merchant_id BIGINT NOT NULL,
  target_revision BIGINT NOT NULL DEFAULT 0,
  synced_revision BIGINT NOT NULL DEFAULT 0,
  state VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PENDING',
  synced_at DATETIME(3) NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (product_id),
  UNIQUE KEY uk_catalog_sync_merchant_product (merchant_id,product_id),
  KEY idx_catalog_sync_state (state,updated_at),
  CONSTRAINT fk_catalog_sync_merchant FOREIGN KEY (merchant_id) REFERENCES merchant (id),
  CONSTRAINT fk_catalog_sync_product FOREIGN KEY (merchant_id,product_id) REFERENCES product (merchant_id,id),
  CONSTRAINT ck_catalog_sync_revision CHECK (target_revision >= 0 AND synced_revision >= 0 AND synced_revision <= target_revision),
  CONSTRAINT ck_catalog_sync_state CHECK (state IN ('PENDING','SYNCED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE product_catalog_sync_task (
  id BIGINT NOT NULL,
  merchant_id BIGINT NOT NULL,
  product_id BIGINT NOT NULL,
  target_revision BIGINT NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PENDING',
  attempts INT NOT NULL DEFAULT 0,
  next_attempt_at DATETIME(3) NOT NULL,
  claim_owner VARCHAR(64) NULL,
  claim_expires_at DATETIME(3) NULL,
  last_error VARCHAR(512) NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_catalog_task_product_revision (product_id,target_revision),
  KEY idx_catalog_task_due (status,next_attempt_at,id),
  KEY idx_catalog_task_product (merchant_id,product_id),
  CONSTRAINT fk_catalog_task_merchant FOREIGN KEY (merchant_id) REFERENCES merchant (id),
  CONSTRAINT fk_catalog_task_product FOREIGN KEY (merchant_id,product_id) REFERENCES product (merchant_id,id),
  CONSTRAINT ck_catalog_task_status CHECK (status IN ('PENDING','RUNNING','SUCCEEDED','FAILED')),
  CONSTRAINT ck_catalog_task_revision CHECK (target_revision > 0),
  CONSTRAINT ck_catalog_task_attempts CHECK (attempts >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
