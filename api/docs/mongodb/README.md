# 商品目录 MongoDB 副本集（开发环境）

本目录服务于《非关系型数据库技术》大作业的 MongoDB 接入。当前落地范围是阶段 1：商品目录读取开关 + 独立三节点副本集部署。文档模型、同步任务、补齐核验、MongoDB 详情读取分别在后续阶段补充。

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

## 5. 应用侧开关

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

## 6. 排错

| 现象 | 处理 |
|---|---|
| `mongo-init` 退出码非 0 | 先 `docker compose -f docker-compose.mongodb.yml ps` 看三个节点是否 healthy，再看 `logs mongo-init` |
| 后端 `Connection refused`（`127.0.0.1:27017`） | 容器没起或端口没映射：`docker compose -f docker-compose.mongodb.yml ps`，确认 `mongo1` 的 `27017->27017` |
| 后端报 `NotWritablePrimary` / `not master` | 直连的节点已不是主：`docker exec -it gba-mongo1 mongosh --quiet --port 27017 --eval "db.hello().primary"` 查当前主，把 URI 端口改成那个节点再重启 |
| 后端连上但读不到数据 | 连的是从节点，`readPreference` 默认读主：同样按上面的办法改到主节点 |
| 端口 27017 被占用 | 本机已有独立 MongoDB 服务，先停掉；或改 compose 与 `mongodb.uri` |
| 改过成员地址后副本集起不来 | 旧配置留在数据卷里，`down -v` 后重新 `up -d`（会丢文档，仅开发环境可接受） |
| 只有两个 SECONDARY 没有 PRIMARY | 等 10s 左右选主；仍无主则看 `rs.status().members` 里的 `lastHeartbeatMessage` |

## 7. 阶段 1 截图清单

1. `docker compose -f docker-compose.mongodb.yml ps`：三个 mongo 容器 `healthy`。
2. `docker compose -f docker-compose.mongodb.yml logs mongo-init`：`replica set ready` 与三行成员状态。
3. `rs.status()` 一主两从：`PRIMARY` / `SECONDARY` / `SECONDARY`。
4. 宿主机直连：`db.hello().primary` 返回 `mongo1:27017`，证明 `127.0.0.1:27017` 映射到了主节点。
5. IDEA 启动日志：`product catalog mode=MYSQL syncEnabled=true mongodb=gba_dev/product_documents`。

选主演示（停原主、看新主、恢复）在阶段 6 统一做；应用层要证明读写恢复，需按第 2 节把 URI 端口改到新主。
