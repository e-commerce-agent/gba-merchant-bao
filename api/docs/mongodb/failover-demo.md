# 副本集选主演示（阶段 6）

本文是一份可照着做的操作手册：每一步都给出命令、预期输出和对应截图。所有命令在仓库根目录（`A:/work/project/ElectricBusiness`）执行；`mongosh` 一律在容器内跑，不依赖宿主机是否安装客户端。

> 命令刻意写成 **cmd.exe / PowerShell / Git Bash 都能直接粘贴** 的形式：不使用 `$(...)`、`>/dev/null` 和单引号包裹的整段脚本。如果你在 cmd 里看到"系统找不到指定的路径"，通常是把 bash 写法贴进去了。

演示前请确认：

```bash
docker compose -f docker-compose.mongodb.yml ps
```

三个节点都是 `healthy`，且应用以 `merchant.product.catalog.mode=MONGODB` 启动。

---

## 1. 记录初始状态

```bash
docker exec gba-mongo1 mongosh --quiet --port 27017 --eval "print('primary=' + db.hello().primary); rs.status().members.forEach(m => print(m.name + '  ' + m.stateStr + '  health=' + m.health))"
```

预期（本机实测）：

```
primary=mongo1:27017
mongo1:27017  PRIMARY  health=1
mongo2:27018  SECONDARY  health=1
mongo3:27019  SECONDARY  health=1
```

> 📸 **截图 1**：这条命令的输出，证明"一主两从"。

---

## 2. 停掉原主，观察选主

```bash
docker stop gba-mongo1
```

选主几乎瞬间完成（实测 **1 秒**）。用从节点视角确认：

```bash
docker exec gba-mongo2 mongosh --quiet --port 27018 --eval "print('primary=' + db.hello().primary); rs.status().members.forEach(m => print(m.name + '  ' + m.stateStr + '  health=' + m.health))"
```

预期：

```
primary=mongo2:27018
mongo1:27017  SECONDARY  health=1      ← 状态还没刷新，属正常
mongo2:27018  PRIMARY    health=1
mongo3:27019  SECONDARY  health=1
```

> 📸 **截图 2**：`mongo2:27018 PRIMARY`，证明自动选主成功。

等 12 秒左右再看，原主会被标记为不可达（心跳超时）：

```bash
sleep 12
docker exec gba-mongo2 mongosh --quiet --port 27018 --eval "rs.status().members.forEach(m => print(m.name + '  ' + m.stateStr + '  health=' + m.health))"
```

预期：

```
mongo1:27017  (not reachable/healthy)  health=0
mongo2:27018  PRIMARY  health=1
mongo3:27019  SECONDARY  health=1
```

> 📸 **截图 3**：原主 `health=0`，新主仍在提供服务。

新主可以正常写入（用一次性探测集合，不碰业务数据）：

```bash
docker exec gba-mongo2 mongosh --quiet --port 27018 --eval "const c=db.getSiblingDB('gba_dev').zz_failover_probe; c.insertOne({_id:'probe', at:new Date()}); print('inserted=' + c.countDocuments({})); c.drop(); print('probe dropped')"
```

> 📸 **截图 4**：`inserted=1`，证明新主可写。

---

## 3. 应用侧表现（directConnection 的代价）

后端连的是 `mongodb://127.0.0.1:27017/?directConnection=true`，即**只认 mongo1**，不参与副本集发现。所以：

| 场景 | 预期 | 说明 |
|---|---|---|
| 停原主，缓存有效 | `200` | 缓存已通过同步状态与版本校验，可以直接服务 |
| 停原主，清掉缓存 | `503`（`10601 product catalog unavailable`） | 27017 不通，且没有可用缓存 |
| 原主恢复 | 重新 `200` | 驱动重连后自动恢复 |

让该商户的商品目录缓存失效（与 `evict-cache` 等价，任何 shell 都能直接跑）：

```
docker exec gba-dev-redis-1 redis-cli INCR "gba:product:catalog:v2:ver:1000000000000001"
```

想**物理删除**而不是等 15 分钟 TTL，用一条 Lua（同样不依赖 bash 的 `$(...)` 和 `>/dev/null`）：

```
docker exec gba-dev-redis-1 redis-cli EVAL "local ks=redis.call('keys',ARGV[1]); for i=1,#ks do redis.call('del',ks[i]) end; return #ks" 0 "gba:product:catalog:v2:*"
```

然后请求商品详情：

```
curl -s -w "\nHTTP=%{http_code}\n" "http://127.0.0.1:8080/api/v1/stores/M_3C_DEMO/products/2500000000000202"
```

> 📸 **截图 5**：`HTTP=503` 且响应体 `{"code":10601,...}`。
> 说明：这是**有意的**设计——MongoDB 不可用时返回"暂不可用"，而不是偷偷回源 MySQL 商品目录。

如果要证明"应用跟着新主走"，把 `application-dev.yml` 的 URI 端口改成 `27018`（新主）后重启后端，再请求同一路径应恢复 200；演示完记得改回 `27017`。

---

## 4. 恢复原主

```bash
docker start gba-mongo1
```

`mongo1` 的 `priority` 是 2，重新加入后会**抢回主节点**。本机实测约 **13 秒**：

```bash
sleep 15
docker exec gba-mongo1 mongosh --quiet --port 27017 --eval "print('primary=' + db.hello().primary); rs.status().members.forEach(m => print(m.name + '  ' + m.stateStr + '  health=' + m.health))"
```

预期：

```
primary=mongo1:27017
mongo1:27017  PRIMARY  health=1
mongo2:27018  SECONDARY  health=1
mongo3:27019  SECONDARY  health=1
```

> 📸 **截图 6**：三成员全部 `health=1`，主节点回到 `mongo1`。

最后确认应用恢复：

```bash
curl -s -w "\nHTTP=%{http_code}\n" "http://127.0.0.1:8080/api/v1/stores/M_3C_DEMO/products/2500000000000202"
```

> 📸 **截图 7**：`HTTP=200`。

---

## 5. 演示后的检查

```bash
docker compose -f docker-compose.mongodb.yml ps          # 三个 healthy
docker exec gba-mongo1 mongosh --quiet --port 27017 --eval "rs.status().ok"   # 1
```

如果 `mongo-init` 显示 `Exited (0)`，是正常的（一次性初始化容器）。

---

## 6. 注意事项（讲给别人听的时候用）

- **不要停两个节点**：三节点副本集多数派是 2，停两个就选不出主，写入会一直等到超时（`w=majority` 无法满足）。
- **不要 `down -v`**：会删数据卷，副本集配置和文档一起没了，演示就变成重新初始化。
- 单机三容器只演示**复制与选主**，不具备跨主机容灾能力；真实生产要把节点放到不同宿主机。
- 应用使用的是单节点直连，选主后要人工把 URI 指到新主（或改成副本集连接串 + 宿主机 hosts）；这是本方案为了"不配 hosts 也能跑"付出的代价，报告里应当作**方案取舍**写清楚。
- 演示过程中如果清了缓存，缓存是可再生的派生数据，下次读取会自动回填，不影响 MySQL 账本。
