# 订单模块：策略模式（订单可见范围）

## 一、模式与落点

- 模式：策略（Strategy），行为型。
- 模块：`com.gba.merchantbao.order`。
- 解决的问题：同一条订单查询，顾客与商户员工的可见范围不同。原先角色判断在 `OrderQueryService` 的 `list`、`accessibleOrder`、`detailByOrderNo` 三个方法里各写了一遍，同一套 `if / else if` 出现三处，新增角色需要同时改动三处。

## 二、业务场景

同一句「查订单」，两类主体的可见范围不同：

| 主体 | 可见范围 | 数据约束 |
|---|---|---|
| 顾客 | 只能看到自己下的订单 | 查询条件必须同时带商户 ID 与本人账号 ID |
| 商户员工 | 能看到本店铺所有顾客的订单 | 查询条件只带商户 ID |

越界访问与订单不存在返回同一个 404，不区分「不存在」与「无权限」，避免泄露订单是否存在。

## 三、角色映射

| 设计模式角色 | 本系统中的类型 | 说明 |
|---|---|---|
| 抽象策略 Strategy | `OrderScope`（接口） | 声明可见范围的四类操作：分页查询、计数、按 ID 取单、按单号取单 |
| 具体策略 ConcreteStrategy | `ConsumerOrderScope` | 顾客：所有查询都附带本人账号 ID |
| 具体策略 ConcreteStrategy | `StaffOrderScope` | 商户员工：所有查询只按商户 ID 限定 |
| 环境 Context | `OrderQueryService` | 持有解析器，按当前主体取出策略后调用 |
| 策略解析 | `OrderScopeResolver` | 按认证主体的角色返回策略；未知角色抛 404 |

## 四、三处分支的收敛

| 位置 | 改造前 | 改造后 | 变化 |
|---|---|---|---|
| `list` | 两个角色分支各写一套计数与分页查询，末尾兜底抛 404 | 取策略后调用 `count` 与 `findPage` | 17 行 → 5 行 |
| `accessibleOrder` | 两个角色分支各调一个 Mapper 方法 | 取策略后调用 `findById` | 11 行 → 4 行 |
| `detailByOrderNo` | 两个角色分支 + 末尾赋 null | 取策略后调用 `findByOrderNo` | 9 行 → 2 行 |

`OrderQueryMapper` 的 8 条 SQL 一条未改，只是调用位置从服务层搬到了策略实现里。`locateForService` 属于服务端令牌查询、不涉及登录角色，保持直接调用 Mapper。

## 五、变化点与扩展方式

- 变化点：新增查询主体（例如平台运营需要查看全平台订单、客服需要按工单关联订单查询），或某类主体的可见范围规则调整。
- 扩展方式：新增一个实现 `OrderScope` 的类并返回对应角色枚举值即可。`OrderScopeResolver` 通过 Spring 收集所有实现构建角色映射，新增角色不需要修改解析器与服务层。
- 收益：三处重复的角色判断收敛为一处查表；可见范围规则与查询流程分离，修改顾客规则不会碰到员工规则，符合开闭原则与单一职责。

## 六、与图 2-3 的对应

图 2-3 第④分区为策略模式。类图组成为：`OrderScope`（抽象策略，顶部）、其下 `ConsumerOrderScope` 与 `StaffOrderScope` 两个具体策略、右侧或上方 `OrderScopeResolver` 作为策略选择器，`OrderQueryService` 指向抽象策略表示客户端只依赖接口。
