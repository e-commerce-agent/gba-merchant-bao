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

副本集成员的地址是**互相通告**的：`mongo1` 心跳 `mongo2` 用的地址，和 IDEA 里的后端连 `mongo2` 用的是同一个字符串。因此每个节点必须在自己被通告的那个端口上监听，宿主机端口映射也必须一致，否则后端按 `mongo2:27018` 连过去会打到别的节点。

### 为什么后端需要 hosts 条目

成员地址写成 `127.0.0.1` 会让三个容器互相连到「自己的回环」，副本集直接起不来；写成容器名又需要宿主机能解析。所以成员统一用容器名，宿主机补三条映射（见下一节）。这样后端（宿主机）和容器内部用的是同一套地址，不需要两套配置。

## 2. 前置：宿主机 hosts

**需要管理员权限的 PowerShell 执行一次**：

```powershell
Add-Content -Path "$env:SystemRoot\System32\drivers\etc\hosts" -Value "`n127.0.0.1 mongo1`n127.0.0.1 mongo2`n127.0.0.1 mongo3"
```

验证：

```powershell
ping mongo1
ping mongo2
ping mongo3
```

三条都应解析到 `127.0.0.1`。没配 hosts 时，后端启动不受影响，但 MongoDB 模式下的商品详情会返回 503，日志里是 `UnknownHostException: mongo1`。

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

从宿主机直连（验证 hosts 是否生效）：

```bash
mongosh "mongodb://mongo1:27017,mongo2:27018,mongo3:27019/?replicaSet=rs0" --quiet --eval "db.hello().primary"
```

本机没有 mongosh 时，用容器代替：

```bash
docker exec -it gba-mongo2 mongosh --quiet --port 27018 --eval "db.hello().primary"
```

## 5. 应用侧开关

配置前缀 `merchant.product.catalog`，定义在 `application.yml`，`ProductCatalogProperties` 绑定。

| 属性 | 环境变量 | 默认值 | 含义 |
|---|---|---|---|
| `mode` | `MERCHANT_PRODUCT_CATALOG_MODE` | `MYSQL` | `MYSQL` 保持现有 Redis→MySQL 目录读取；`MONGODB` 走文档副本（阶段 5 生效） |
| `sync-enabled` | `MERCHANT_PRODUCT_SYNC_ENABLED` | `true` | 是否执行文档同步；与读取模式独立，`MYSQL` 模式下仍记录并处理同步任务（阶段 3 生效） |
| `mongodb.uri` | `MERCHANT_PRODUCT_MONGODB_URI` | 三节点副本集串 | 复制集发现与故障转移由驱动完成 |
| `mongodb.database` | `MERCHANT_PRODUCT_MONGODB_DATABASE` | `gba_dev` | 与 MySQL 库同名，便于对照 |
| `mongodb.collection` | `MERCHANT_PRODUCT_MONGODB_COLLECTION` | `product_documents` | 商品文档集合（阶段 2 建索引） |
| `mongodb.server-selection-timeout` | `MERCHANT_PRODUCT_MONGODB_SERVER_SELECTION_TIMEOUT` | `2s` | 选主等待上限，保证 MongoDB 故障时请求有界失败 |
| `mongodb.connect-timeout` | `MERCHANT_PRODUCT_MONGODB_CONNECT_TIMEOUT` | `2s` | 建连上限 |

连接串（默认值）：

```
mongodb://mongo1:27017,mongo2:27018,mongo3:27019/?replicaSet=rs0&readPreference=primary&w=majority
```

`w=majority` 与 `readPreference=primary` 直接写在 URI 上，对应阶段 3 的版本保护写入与「读主」语义。启动日志会打印当前模式：

```
product catalog mode=MYSQL syncEnabled=true mongodb=gba_dev/product_documents
```

**MongoDB 不开机时**：`MongoClient` 是懒连接，应用照常启动；只有真正发起读写且超过 2s 才会抛 `MongoTimeoutException`。因此日常只开 MySQL/Redis 的开发方式不变。

## 6. 排错

| 现象 | 处理 |
|---|---|
| `mongo-init` 退出码非 0 | 先 `docker compose -f docker-compose.mongodb.yml ps` 看三个节点是否 healthy，再看 `logs mongo-init` |
| 后端 `UnknownHostException: mongo1` | hosts 三条未生效 |
| 端口 27017 被占用 | 本机已有独立 MongoDB 服务，先停掉；或改 compose 与 `mongodb.uri` |
| 改过成员地址后副本集起不来 | 旧配置留在数据卷里，`down -v` 后重新 `up -d`（会丢文档，仅开发环境可接受） |
| 只有两个 SECONDARY 没有 PRIMARY | 等 10s 左右选主；仍无主则看 `rs.status().members` 里的 `lastHeartbeatMessage` |

## 7. 阶段 1 截图清单

1. `docker compose -f docker-compose.mongodb.yml ps`：三个 mongo 容器 `healthy`。
2. `docker compose -f docker-compose.mongodb.yml logs mongo-init`：`replica set ready` 与三行成员状态。
3. `rs.status()` 一主两从：`PRIMARY` / `SECONDARY` / `SECONDARY`。
4. IDEA 启动日志：`product catalog mode=MYSQL syncEnabled=true mongodb=gba_dev/product_documents`。

选主演示（停原主、看新主、恢复）在阶段 6 统一做。
