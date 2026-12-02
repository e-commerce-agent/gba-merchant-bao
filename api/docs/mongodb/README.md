# 商品目录 MongoDB 副本集（开发环境）

本目录服务于《非关系型数据库技术》大作业的 MongoDB 接入。六个阶段均已落地：① 读取开关 + 三节点副本集 ② 商品文档模型、索引、同步状态与 outbox 任务表 ③ 写事务 + 聚合版本 + 同步与重试 ④ 补齐、核验与模式切换 ⑤ 公开详情读取（缓存版本校验 + 实时库存） ⑥ 选主演示。选主操作手册单独放在 [failover-demo.md](failover-demo.md)。

## 1. 部署拓扑

| 容器 | 副本集角色 | 容器内端口 | 宿主机端口 | 数据卷 |
|---|---|---|---|---|
| `gba-mongo1` | 主候选（priority 2） | 27017 | `127.0.0.1:27017` | `gba-mongodb_mongo1_data` |
| `gba-mongo2` | 从（priority 1） | 27018 | `127.0.0.1:27018` | `gba-mongodb_mongo2_data` |
| `gba-mongo3` | 从（priority 1） | 27019 | `127.0.0.1:27019` | `gba-mongodb_mongo3_data` |
| `gba-mongo-init` | 一次性初始化，`restart: no` | — | — | — |

- Compose 项目名固定为 `gba-mongodb`，与 `gba-dev`（MySQL/Redis）完全独立：独立文件、独立网络 `gba-mongodb_mongo-rs`、独立数据卷。两边可单独启停，互不影响。
- 三个都是数据节点，没有仲裁节点。单机三容器只用于演示复制与选主，不具备跨主机容灾能力。
- 端口全部绑定 `127.0.0.1`，不对局域网暴露。

### 为什么端口是 27017 / 27018 / 27019

副本集成员之间靠通告地址互相心跳：`mongo1` 连 `mongo2` 用的就是 `mongo2:27018`。所以每个容器必须在自己被通告的端口上监听，宿主机映射也用同一组端口——后端直连 `127.0.0.1:27017` 才能正好落到 `mongo1`。

成员地址是容器名（`mongo1/mongo2/mongo3`），只在 Compose 网络内部使用；后端不走副本集发现，所以宿主机不需要解析这些名字。

## 2. 后端连接方式

开发环境让 IDEA 里的后端直接连 Docker 里的节点，不做副本集发现。配置写在 `application-dev.yml`：

```yaml
merchant:
  product:
    catalog:
      mode: MYSQL
      sync-enabled: true
      mongodb:
        uri: "mongodb://127.0.0.1:27017/?directConnection=true"
```

`directConnection=true` 表示驱动只连这一个节点，不去读 `hello` 返回的成员地址，因此宿主机不需要 hosts 条目，也不需要额外 DNS。

代价是后端不参与选主：

| 场景 | 直连 `127.0.0.1:27017`（当前配置） | 副本集连接串 |
|---|---|---|
| 日常开发、商品详情读写 | 正常 | 正常 |
| 停掉当前主节点后自动切新主 | 不会，请求直接失败 | 会，驱动自己发现新主 |
| 宿主机需要 hosts / DNS | 不需要 | 需要能解析 `mongo1` 等成员名 |

阶段 6 的选主演示照做，分两层证明：副本集层用容器内 `mongosh` 看新主选出（不依赖后端）；应用层把 URI 端口改指新主后重启，验证读写恢复。想让后端自己跟随选主时，才需要换成副本集串 + hosts 三条，本机开发不采用。

> 注意：`mongo1` 是 priority 2，正常启动时它就是主。一旦发生过选主，`27017` 可能落在从节点上，直连会报 `NotWritablePrimary` / `not master`，这时按第 6 节改端口。

## 3. 起停

```bash
# 启动三节点并自动初始化副本集
docker compose -f docker-compose.mongodb.yml up -d

# 查看初始化结果（一次性容器，退出码 0 表示主节点已就绪）
docker compose -f docker-compose.mongodb.yml logs mongo-init

# 停止但保留数据卷
docker compose -f docker-compose.mongodb.yml down

# 连数据一起清掉（重建副本集时用）
docker compose -f docker-compose.mongodb.yml down -v
```

`mongo-init` 可重复执行：副本集已存在时只做就绪等待，不会重复 `rs.initiate`。

## 4. 验证

```bash
docker compose -f docker-compose.mongodb.yml ps

docker exec -it gba-mongo1 mongosh --quiet --port 27017 --eval "rs.status().members.forEach(m => print(m.name + '  ' + m.stateStr + '  health=' + m.health))"

docker exec -it gba-mongo1 mongosh --quiet --port 27017 --eval "db.hello().primary"
```

预期：三行成员，一个 `PRIMARY`、两个 `SECONDARY`，`health=1`。

从宿主机直连（与后端同一条连接串，验证端口映射）：

```bash
mongosh "mongodb://127.0.0.1:27017/?directConnection=true" --quiet --eval "db.hello().primary"
```

预期返回 `mongo1:27017`。本机没有 mongosh 时，用容器代替：

```bash
docker exec -it gba-mongo2 mongosh --quiet --port 27018 --eval "db.hello().primary"
```

## 5. 商品文档模型（阶段 2）

集合 `product_documents`（库 `gba_dev`），**一个商品一份文档**，SKU 与结构化属性内嵌，不跨集合关联。

| 字段 | BSON 类型 | 说明 |
|---|---|---|
| `_id` | String | 原 MySQL `product.id`，不另外生成 ObjectId |
| `merchantId` | String | 租户隔离条件，由服务端写入，不取请求参数 |
| `schemaVersion` | Int32 | 文档结构版本，当前 `1` |
| `sourceRevision` | Int64 | 商品聚合版本，商品/SKU/属性/分类摘要任一变化都要推进 |
| `productCode`、`name`、`brand`、`description`、`status` | String | 商品基本信息，`status` 存真实值 |
| `category` | Object / null | 分类摘要：`categoryId`、`parentId`、`name`、`sortNo`、`status` |
| `attributes` | Array | 结构化属性：`attributeId`、`name`、`value`、`searchable` |
| `skus` | Array | 全部 SKU：`skuId`、`skuCode`、`title`、`price`、`attributes`、`status`、`createdAt`、`updatedAt` |
| `createdAt`、`updatedAt` | Date | 取自 MySQL 行时间，UTC |
| `projectedAt` | Date | 本次写入 MongoDB 的时间 |

字段约定：

- 价格用 **Decimal128**，对应 `DECIMAL(12,2)`，不丢精度；对外响应仍是字符串。
- 时间统一 BSON Date（UTC）。MySQL 侧 `DATETIME(3)` 按 UTC 解释后再转换，不依赖 JVM 默认时区。
- **库存、预占量、`inStock` 不写入文档**，返回响应时实时查 MySQL 库存。
- 文档保留全部 SKU 与真实状态（含下架、停售），公开查询时才过滤 `PUBLISHED` 与 `ACTIVE`。
- 多键唯一索引拦不住**同一文档内部**重复的 `skuId`（索引只在跨文档生效），写入前必须校验。

文档示例（Extended JSON，字段与实现一致）：

```json
{
  "_id": "2500000000000901",
  "merchantId": "2500000000000001",
  "schemaVersion": 1,
  "sourceRevision": { "$numberLong": "12" },
  "productCode": "P-DEMO-CHG-30W",
  "name": "30W 迷你快充充电器",
  "brand": "Gba",
  "description": "商品描述",
  "status": "PUBLISHED",
  "category": {
    "categoryId": "2500000000000101",
    "parentId": null,
    "name": "充电器",
    "sortNo": 10,
    "status": "ACTIVE"
  },
  "attributes": [
    { "attributeId": "2500000000001101", "name": "充电协议", "value": "PD", "searchable": true }
  ],
  "skus": [
    {
      "skuId": "2500000000001001",
      "skuCode": "SKU-DEMO-CHG-30W-A",
      "title": "白色",
      "price": { "$numberDecimal": "59.90" },
      "attributes": { "颜色": "白色", "功率": "30W" },
      "status": "ACTIVE",
      "createdAt": { "$date": "2026-11-30T02:00:00Z" },
      "updatedAt": { "$date": "2026-11-30T02:10:00Z" }
    }
  ],
  "createdAt": { "$date": "2026-11-30T02:00:00Z" },
  "updatedAt": { "$date": "2026-11-30T02:10:00Z" },
  "projectedAt": { "$date": "2026-11-30T02:10:01Z" }
}
```

### 索引

首期只建三个，不加全文、属性搜索、分类列表索引，也不设 TTL（商品文档不能自动过期）。

| 索引 | 字段 | 唯一 | 用途 |
|---|---|---|---|
| 默认主键 | `_id` | 是 | 按商品 ID 读取 |
| 商户商品编码 | `merchantId + productCode` | 是 | 商户内编码唯一性及核验 |
| 商户 SKU 标识 | `merchantId + skus.skuId` | 是（多键，**部分索引**） | 通过 SKU ID 找到所属商品文档 |

**SKU 索引必须带部分过滤条件** `{"skus.0": {"$exists": true}}`：没有 SKU 的商品（如待上架的空壳商品）在唯一多键索引里会被写成同一个 `undefined` 条目，第二个空 SKU 文档插入时会直接报 E11000 重复键。加部分索引后，只有真正带 SKU 的文档参与唯一约束。

```javascript
db.product_documents.createIndex(
  { merchantId: 1, productCode: 1 },
  { unique: true, name: "uk_merchant_product_code" }
);
db.product_documents.createIndex(
  { merchantId: 1, "skus.skuId": 1 },
  { unique: true, name: "uk_merchant_sku_id",
    partialFilterExpression: { "skus.0": { $exists: true } } }
);
```

实现上由 `ProductDocumentIndexes.ensure()` 在启动时幂等创建（`ApplicationRunner`）：索引定义与库里不一致时会先 drop 再建（例如早期没加部分过滤条件的版本升级上来）。MongoDB 不可用时只打 warn，不阻断应用启动；集合不存在时建索引会顺带建集合。

验证（容器内执行，不依赖宿主机 hosts）：

```bash
docker exec -it gba-mongo1 mongosh --quiet --port 27017 --eval "db.getSiblingDB('gba_dev').product_documents.getIndexes().map(i => i.name)"
```

预期三条：`_id_`、`uk_merchant_product_code`、`uk_merchant_sku_id`。

证明类型真的是 Decimal128 / Int64 / Date（不是字符串）：

```bash
docker exec -it gba-mongo1 mongosh --quiet --port 27017 --eval "db.getSiblingDB('gba_dev').product_documents.aggregate([{$project:{price:{$type:{$arrayElemAt:['$skus.price',0]}},rev:{$type:'$sourceRevision'},created:{$type:'$createdAt'}}}]).toArray()"
```

预期 `price: 'decimal'`、`rev: 'long'`、`created: 'date'`。

## 6. 同步状态与 outbox 任务表（阶段 2）

新增两个 MySQL 表（`V12__product_catalog_mongodb_sync.sql`），**商品、SKU、属性、分类表一行不改**。

`product_catalog_sync`：每个商品一行，主键就是商品 ID。

| 字段 | 类型 | 说明 |
|---|---|---|
| `product_id` | BIGINT | 主键，等于 `product.id` |
| `merchant_id` | BIGINT | 租户；外键到 `merchant`，并与商品做复合外键 |
| `target_revision` | BIGINT | MySQL 已提交的聚合版本 |
| `synced_revision` | BIGINT | 已确认写入 MongoDB 的版本，`0` 表示从未同步 |
| `state` | VARCHAR(16) | `PENDING` / `SYNCED` |
| `synced_at` | DATETIME(3) | 最近一次成功写入时间，可与文档 `projectedAt` 对照 |
| `created_at`、`updated_at` | DATETIME(3) | UTC，由应用显式写入 |

`product_catalog_sync_task`：outbox 队列，一条任务对应一个待写入版本。

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | BIGINT | 主键，应用生成 |
| `merchant_id`、`product_id` | BIGINT | 复合外键到 `product` |
| `target_revision` | BIGINT | 该任务要写入的版本 |
| `status` | VARCHAR(16) | `PENDING` / `RUNNING` / `SUCCEEDED` / `FAILED` |
| `attempts` | INT | 重试次数 |
| `next_attempt_at` | DATETIME(3) | 下次可执行时间，支撑指数退避 |
| `claim_owner`、`claim_expires_at` | VARCHAR(64)、DATETIME(3) | 认领者与租约；进程崩溃后租约过期可被重新认领 |
| `last_error` | VARCHAR(512) | 最近一次失败原因，便于截图与排错 |
| `created_at`、`updated_at` | DATETIME(3) | UTC，由应用显式写入 |

设计要点：

- `UNIQUE (product_id, target_revision)`：同一版本只会有一条任务，重试复用同一行，不会因重试堆出重复任务。
- 任务**不存快照内容**：快照由 `product_id + target_revision` 从 MySQL 重建，任务表只保留"要同步到哪个版本"，既小又能防漂移。
- `CHECK (synced_revision <= target_revision)`：版本只进不退，防止把尚未提交的版本记成已同步。
- 索引：`idx_catalog_task_due(status, next_attempt_at, id)` 支撑取到期任务；`idx_catalog_task_product(merchant_id, product_id)` 支撑按商品排查积压。
- 不设计物理删除：商品只有状态变化，两张表随商品长期存在。

验证：

```bash
docker exec -i gba-dev-mysql-1 mysql -udev_admin -p123456 -Dgba_dev -e "SHOW TABLES LIKE 'product_catalog%';"
docker exec -i gba-dev-mysql-1 mysql -udev_admin -p123456 -Dgba_dev -e "SHOW CREATE TABLE product_catalog_sync\G"
```

## 7. 写入、版本与同步重试（阶段 3）

### 一次商品写入发生了什么

```
ProductCommandService 方法（@Transactional）
   ├─ 写商品 / SKU / 属性 / 分类（MySQL）
   ├─ product_catalog_sync：target_revision + 1（INSERT ... ON DUPLICATE KEY UPDATE）
   ├─ product_catalog_sync_task：插入一条 PENDING 任务（版本 = 新 target）
   └─ 登记 afterCompletion 回调
提交成功
   └─ afterCompletion(STATUS_COMMITTED)
        ├─ 读事务内取「当前 target + 商品/SKU/属性/分类行」→ 快照，sourceRevision = target
        ├─ MongoDB replaceOne（版本守卫 + w=majority + 2s wtimeout）
        └─ 回写 synced_revision、把该版本及以下任务置 SUCCEEDED、bump 商户缓存
```

- 事务回滚时 `afterCompletion(STATUS_ROLLED_BACK)` 直接返回，**不会**发出同步，任务随事务一起消失。
- 同一事务内多次修改同一商品只登记一次回调（线程内按产品去重），不会重复建快照。

### 版本语义

| 字段 | 含义 |
|---|---|
| `target_revision` | MySQL 已提交到第几版；每次写入 +1，只增不减 |
| `synced_revision` | MongoDB 已确认写到第几版 |
| `state` | `target_revision <= synced_revision` 时为 `SYNCED`，否则 `PENDING` |

`markSynced` 用 `GREATEST(synced_revision, :revision)`，并靠 MySQL 单表 UPDATE 从左到右赋值把 `state` 一次算对（已实测：写 1 后 target=2 时仍是 `PENDING`，写 2 后变 `SYNCED`）。

### MongoDB 写入的版本守卫

```java
filter = { _id: 商品ID, $or: [ { sourceRevision: { $lt: 新版本 } }, { sourceRevision: { $exists: false } } ] }
replaceOne(filter, 文档)      // 命中即覆盖
未命中 → insertOne(文档)      // 文档不存在时插入；若已存在更新版本则重复键，视为「别人已经写了更新的」，本地放弃
```

实测结果：先写 rev12 → 成功；再写 rev11 → 返回 false，库里仍是 rev12；再写 rev13 → 覆盖成 rev13。旧任务、乱序重试都不会让文档倒退。

### 重试与崩溃恢复

- 后台 `ProductCatalogSyncWorker` 每 5 秒（`sync-poll-millis`）取一批到期任务（`sync-batch-size`，默认 20）。
- 认领用租约：`status=RUNNING` + `claim_owner` + `claim_expires_at=now+30s`；进程崩溃后租约过期，下一轮 `requeueExpiredClaims` 把任务放回 `PENDING`。
- 失败：`attempts+1`、`next_attempt_at = now + 2s × 2^(attempts-1)`（上限 60 秒）、`last_error` 截断 512 字符。
- 重启后无需人工干预：未完成任务本来就躺在表里，第一轮轮询就会继续处理。
- 成功一轮会把 `target_revision <= synced_revision` 的任务全部置 `SUCCEEDED`，积压的旧版本不会残留。

### 覆盖范围

会推进版本并触发同步的写操作：

- 创建商品、修改商品基本信息（含换分类）、上架、下架、停售（连带停售 SKU）
- 新增 SKU、修改 SKU（标题/价格/规格/状态）
- 整体替换商品结构化属性
- 修改分类的名称/排序/状态 → 该分类下**所有商品**逐个推进版本

`createCategory` 不触发：新建分类时没有商品引用它。

### 验证

改一个已存在的商品（例如把 2500000000000202 改个名字），然后：

```bash
docker exec -i gba-dev-mysql-1 mysql -udev_admin -p123456 -Dgba_dev -e "
SELECT product_id,target_revision,synced_revision,state,synced_at FROM product_catalog_sync WHERE product_id=2500000000000202;
SELECT target_revision,status,attempts,last_error FROM product_catalog_sync_task WHERE product_id=2500000000000202 ORDER BY target_revision;"

docker exec gba-mongo1 mongosh --quiet --port 27017 --eval "printjson(db.getSiblingDB('gba_dev').product_documents.findOne({_id:'2500000000000202'},{sourceRevision:1,name:1,skus:1,projectedAt:1}))"
```

预期：`target_revision == synced_revision`、`state=SYNCED`、任务是 `SUCCEEDED`；文档里 `sourceRevision` 与表里一致，`skus` 为嵌入数组。

## 8. 补齐、核验与模式切换（阶段 4）

### 命令

`com.gba.merchantbao.maintenance.ProductCatalogMaintenanceCli`，三个动作，必须指定商户：

| 动作 | 作用 |
|---|---|
| `verify` | 只读比对，不改任何数据 |
| `backfill` | 重建文档；带 `--repair-only` 只修核验发现的问题，不带则全量重写 |
| `evict-cache` | 让该商户的商品缓存整体失效（bump 商户版本，旧键不再可达） |

IDEA 跑法：Run/Debug Configurations 新建一个 Application，Main class 选上面这个类，Program arguments 填 `verify --merchant=1000000000000001`。命令行等价形式：

```bash
java -cp "api/target/classes;<依赖>" com.gba.merchantbao.maintenance.ProductCatalogMaintenanceCli verify --merchant=1000000000000001
```

CLI 复用应用上下文（同一套 Flyway、数据源、MongoDB 配置），只额外做两件事：`server.port=0` 避开正在运行的后端，`sync-enabled=false` 让后台 worker 不在维护期间抢任务。

### 核验判定

逐商品比对「MySQL 当前快照」与「MongoDB 文档」，按顺序给出唯一结论：

| 结论 | 含义 |
|---|---|
| `MISSING_PRODUCT` | MySQL 里查不到该商品 |
| `NEVER_SYNCED` | 有商品但 `product_catalog_sync` 没有对应行（历史数据、从未写过） |
| `MISSING_DOCUMENT` | 状态行有版本，但集合里没有文档（被手工删除或写入失败） |
| `VERSION_LAG` | `target_revision != synced_revision`，任务还没跑完 |
| `VERSION_MISMATCH` | 文档 `sourceRevision` 与 `target_revision` 不一致 |
| `CONTENT_MISMATCH` | 版本一致但内容不同（直接改库、没走同步） |

内容比对字段：`productCode`、`name`、`brand`、`description`、`status`、`category`（id/parentId/name/sortNo/status）、`attributes`（id/name/value/searchable）、`skus`（skuId、skuCode、title、price、status、规格属性、createdAt、updatedAt）。**只比文档数量、或只看任务队列是否为空，都不算核验**。

### 补齐

- `backfill --repair-only`：先核验，只对不一致的商品推进一版并立即同步，一致的跳过。可反复执行，第二次起 `repaired=0`。
- `backfill`（不带参数）：全部商品各推进一版并重写文档，用于结构升级或首次接入。
- **为什么必须推进版本**：MongoDB 写入带版本守卫（只有 `sourceRevision < 新版本` 才覆盖），同版本重写会被守卫挡掉。推进一版才能覆盖"内容变了但版本号没变"的文档。
- 每个商品的「推进版本 + 写任务」在一个短事务里（`TransactionTemplate`），同步在事务外执行；单个商品失败不影响其余商品。

### 切换到 MongoDB 模式的顺序

1. 确认副本集可用：`rs.status()` 一个 PRIMARY、两个 SECONDARY。
2. `backfill --repair-only` 补齐历史商品，等积压任务跑完。
3. `verify` 必须 `issues=0`。
4. 处理窗口内的并发变更：维护期间如果有商家改商品，再跑一次 `verify`，直到连续一次为 0。
5. `evict-cache` 让旧缓存不可达。
6. 把 `merchant.product.catalog.mode` 改成 `MONGODB` 并重启，读取改走文档。

切回 `MYSQL` 只是改配置重启，**不依赖 MongoDB 是否可用**；切回后同样要 `evict-cache`，避免把文档来源的旧缓存当成 MySQL 结果。

### 本阶段实测

- 25 个商品中 24 个 `NEVER_SYNCED`，`backfill --repair-only` 一次修完，`verify` 变成 25/25 一致。
- 直接 `UPDATE product SET brand='DriftBrand'`（绕过接口）后 `verify` 报 `CONTENT_MISMATCH ... detail=brand`，此时版本号都是 4；`backfill --repair-only` 修 1 个，`verify` 恢复 0。
- 发现并修复：**没有 SKU 的商品写不进 MongoDB**（唯一多键索引把空数组都当成同一个 `undefined`），改成部分索引后解决，见第 5 节索引小节。

## 9. 公开详情读取路径（阶段 5）

只替换**公开商品详情**与**公开 SKU 详情**的目录来源；商品列表、员工查询、认证仍走原路径。

### 请求时序（MongoDB 模式）

```
公开详情请求
  └─ 解析 storeSlug → merchantId（Redis 映射 / merchant 表，属店铺定位，不算目录回源）
      └─ 读 MySQL product_catalog_sync
          ├─ 无行 或 target != synced ───────────────► 503（无法确认已同步）
          └─ 已追平
              └─ 读 Redis 缓存（kind=product:doc / sku:doc）
                  ├─ 命中且 source=MONGODB 且 sourceRevision == target
                  │     └─ 补实时库存 → 200（不再访问 MongoDB）
                  └─ 未命中 / 来源不符 / 版本不符
                      └─ 读 MongoDB 文档
                          ├─ 连接失败 ────────────────► 503
                          ├─ 文档缺失 / 版本不符 ──────► 503
                          ├─ merchantId 不符 ──────────► 404
                          ├─ status != PUBLISHED ──────► 404
                          └─ 通过校验 → 回填缓存（带 sourceRevision）→ 补库存 → 200
```

**缓存命中也先查同步状态**：`product_catalog_sync` 是每次请求都要读的 MySQL 元数据，不能只靠 Redis 的商户版本号判断"已同步"。

### 状态码

| 情况 | 结果 |
|---|---|
| 已同步、可见、文档版本一致 | 200（`inStock` 来自 MySQL 实时库存） |
| 商品未上架 / SKU 停售 / 跨商户 | 404 |
| 无同步状态行、`target != synced`、文档缺失、文档版本不符、MongoDB 连接失败且无有效缓存 | 503 / `10601 product catalog unavailable` |
| 不存在的商品 ID / SKU ID | 503（同步情况无法确认，不误判为 404） |

### 缓存格式

MongoDB 模式用**新的缓存 kind**，与 MySQL 模式的旧键完全隔离：

| 键片段 | 内容 |
|---|---|
| `...:product:doc:<productId>` | `{source:"MONGODB", sourceRevision:<target>, payload:{...}}` |
| `...:sku:doc:<skuId>` | `{source, sourceRevision, productId, payload}` |

- 旧格式（`kind=product` / `kind=sku`）在 MongoDB 模式下永远读不到，等价于未命中。
- 缓存值里带 `sourceRevision`；与 MySQL 当前 `target_revision` 不同就当作未命中，因此"写成功但缓存失效失败"也不会返回旧内容。
- 缓存不保存 `inStock`，每次响应现场查库存。
- Redis 故障时读入口全部退化为未命中，直接读 MongoDB；不会回源 MySQL 商品目录。

### 故障矩阵（已实测）

| 场景 | 结果 |
|---|---|
| 冷缓存 + MongoDB 正常 | 200，写入 `product:doc` 缓存 |
| MongoDB 停 + 缓存有效 | 200（缓存通过同步与版本校验后可用） |
| MongoDB 停 + 缓存已清 | 503 / 10601 |
| MongoDB 恢复 | 200，自动回填缓存 |
| 未上架商品 | 404 |
| 不存在的商品 | 503 |

## 10. 应用侧开关

配置前缀 `merchant.product.catalog`，定义在 `application.yml`，`ProductCatalogProperties` 绑定。

| 属性 | 环境变量 | 默认值 | 含义 |
|---|---|---|---|
| `mode` | `MERCHANT_PRODUCT_CATALOG_MODE` | `MYSQL` | `MYSQL` 保持现有 Redis→MySQL 目录读取；`MONGODB` 走文档副本（阶段 5 生效） |
| `sync-enabled` | `MERCHANT_PRODUCT_SYNC_ENABLED` | `true` | 是否执行文档同步；与读取模式独立，`MYSQL` 模式下仍记录并处理同步任务（阶段 3 生效） |
| `mongodb.uri` | `MERCHANT_PRODUCT_MONGODB_URI` | 副本集串（`application-dev.yml` 覆盖为直连串） | 连哪个节点；直连不跟随选主，见第 2 节 |
| `mongodb.database` | `MERCHANT_PRODUCT_MONGODB_DATABASE` | `gba_dev` | 与 MySQL 库同名，便于对照 |
| `mongodb.collection` | `MERCHANT_PRODUCT_MONGODB_COLLECTION` | `product_documents` | 商品文档集合（阶段 2 建索引） |
| `mongodb.server-selection-timeout` | `MERCHANT_PRODUCT_MONGODB_SERVER_SELECTION_TIMEOUT` | `2s` | 选主等待上限，保证 MongoDB 故障时请求有界失败 |
| `mongodb.connect-timeout` | `MERCHANT_PRODUCT_MONGODB_CONNECT_TIMEOUT` | `2s` | 建连上限 |

`spring.data.mongodb.uri` 与 `spring.data.mongodb.database` 都引用上面两项，改配置只改这里一处；否则 `MongoTemplate` 会落到默认库 `test`。

两处连接串：

```
application.yml（默认，副本集发现）
mongodb://mongo1:27017,mongo2:27018,mongo3:27019/?replicaSet=rs0&readPreference=primary&w=majority

application-dev.yml（本机开发，直连单节点）
mongodb://127.0.0.1:27017/?directConnection=true
```

直连串省略了 `w=majority`、`readPreference=primary`。三节点都在时可以补回来，行为与默认一致；只起单个节点时不要加 `w=majority`，凑不够多数派会导致写入等待超时。

启动日志会打印当前模式：

```
product catalog mode=MYSQL syncEnabled=true mongodb=gba_dev/product_documents
```

**MongoDB 不开机时**：`MongoClient` 是懒连接，应用照常启动；只有真正发起读写且超过 2s 才会抛 `MongoTimeoutException`。因此日常只开 MySQL/Redis 的开发方式不变。

## 11. 排错

| 现象 | 处理 |
|---|---|
| `mongo-init` 退出码非 0 | 先 `docker compose -f docker-compose.mongodb.yml ps` 看三个节点是否 healthy，再看 `logs mongo-init` |
| 后端 `Connection refused`（`127.0.0.1:27017`） | 容器没起或端口没映射：`docker compose -f docker-compose.mongodb.yml ps`，确认 `mongo1` 的 `27017->27017` |
| 后端报 `NotWritablePrimary` / `not master` | 直连的节点已不是主：`docker exec -it gba-mongo1 mongosh --quiet --port 27017 --eval "db.hello().primary"` 查当前主，把 URI 端口改成那个节点再重启 |
| 后端连上但读不到数据 | 连的是从节点，`readPreference` 默认读主：同样按上面的办法改到主节点 |
| 端口 27017 被占用 | 本机已有独立 MongoDB 服务，先停掉；或改 compose 与 `mongodb.uri` |
| 改过成员地址后副本集起不来 | 旧配置留在数据卷里，`down -v` 后重新 `up -d`（会丢文档，仅开发环境可接受） |
| 只有两个 SECONDARY 没有 PRIMARY | 等 10s 左右选主；仍无主则看 `rs.status().members` 里的 `lastHeartbeatMessage` |

## 12. 截图清单

阶段 1：

1. `docker compose -f docker-compose.mongodb.yml ps`：三个 mongo 容器 `healthy`。
2. `docker compose -f docker-compose.mongodb.yml logs mongo-init`：`replica set ready` 与三行成员状态。
3. `rs.status()` 一主两从：`PRIMARY` / `SECONDARY` / `SECONDARY`。
4. 宿主机直连：`db.hello().primary` 返回 `mongo1:27017`，证明 `127.0.0.1:27017` 映射到了主节点。
5. IDEA 启动日志：`product catalog mode=MYSQL syncEnabled=true mongodb=gba_dev/product_documents`。

阶段 2：

6. IDEA 启动日志：`product document indexes ready on gba_dev/product_documents`。
7. `db.product_documents.getIndexes()`：`_id_`、`uk_merchant_product_code`、`uk_merchant_sku_id`。
8. `SHOW TABLES LIKE 'product_catalog%'` 与 `SHOW CREATE TABLE product_catalog_sync\G`：两张表与约束。

阶段 3：

9. 改一个商品后查 `product_catalog_sync`：`target_revision = synced_revision`、`state=SYNCED`。
10. 查 `product_catalog_sync_task`：该版本任务为 `SUCCEEDED`。
11. `db.product_documents.findOne({_id:'2500000000000202'})`：文档内容与 `sourceRevision`。
12. （故障演示，可选）停掉 `gba-mongo1/2/3` 后改商品：任务变 `FAILED`、`last_error` 有内容；启动 MongoDB 后等待 5~10 秒，任务自动转 `SUCCEEDED`。

阶段 4：

13. `verify` 输出：`products: 25`、`consistent: 25`、`issues: 0`、`RESULT: consistent`。
14. 直接改库制造漂移：`UPDATE product SET brand='DriftBrand' WHERE id=2500000000000202;` 后跑 `verify` → `CONTENT_MISMATCH`、`detail=brand`。
15. `backfill --repair-only` 输出：`repaired: 1`、`skipped: 24`、`failed: 0`。
16. 再跑 `verify` → 回到 `issues: 0`；同时 `db.product_documents.getIndexes()` 里 `uk_merchant_sku_id` 带 `partialFilterExpression`。

阶段 5：

17. 启动日志：`product catalog mode=MONGODB`（把 `application-dev.yml` 的 `mode` 改成 `MONGODB` 后重启）。
18. `GET /api/v1/stores/M_3C_DEMO/products/2500000000000202` → 200，响应里带 `inStock`；`redis-cli --scan --pattern '*product:doc*'` 能看到缓存键。
19. 停三个 mongo 容器后再请求同一路径 → 仍 200（缓存通过同步与版本校验）。
20. 清掉该商户缓存后再请求 → 503，响应体 `{"code":10601,"message":"product catalog unavailable"}`。
21. 启动 mongo 后请求 → 200 自动恢复；请求未上架商品 `2500000000000201` → 404。

阶段 6（完整命令与预期输出见 [failover-demo.md](failover-demo.md)）：

22. `rs.status()`：`mongo1` PRIMARY、另两个 SECONDARY，三个 `health=1`。
23. `docker stop gba-mongo1` 后，从节点视角 `db.hello().primary` = `mongo2:27018`。
24. 12 秒后再看：原主 `(not reachable/healthy) health=0`；新主写入探测 `inserted=1`。
25. 停原主 + 清缓存后请求 → 503 / 10601；恢复原主后 → 200。
26. `docker start gba-mongo1` 等 15 秒：主节点回到 `mongo1:27017`，三成员 `health=1`。
27. 应用请求同一路径恢复 200，`docker compose ps` 三个 healthy。

选主演示（停原主、看新主、恢复）在阶段 6 统一做；应用层要证明读写恢复，需按第 2 节把 URI 端口改到新主。
