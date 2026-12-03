# 商品模块：工厂方法模式（商品视图）

## 一、模式与落点

- 模式：工厂方法（Factory Method），创建型。
- 模块：`com.gba.merchantbao.product`。
- 解决的问题：同一个商品在三种角色下要装配成三种不同的视图对象，装配规则各不相同；装配逻辑原先分散在 `ProductViews` 的静态构造方法里，属于简单工厂，新增角色视图需要改动服务层。

## 二、业务场景

同一件商品（例如耳机），三类使用者的视图内容不同：

| 角色 | 视图内容 | 装配规则 |
|---|---|---|
| 商户员工 | 商品全量字段 + 内部状态 + 审计时间 | 行对象直出，不过滤状态 |
| 顾客 | 商品公开字段 + 属性 + SKU 列表 + 实时可售 | 只返回已上架商品；只保留生效 SKU；每个 SKU 合并实时库存布尔值 |
| Agent | 商品事实 + 规格属性 + 可售 SKU | 只返回已上架商品；只保留生效 SKU；输出结构化事实供工具调用使用 |

## 三、角色映射

| 设计模式角色 | 本系统中的类型 | 说明 |
|---|---|---|
| 抽象产品 Product | `ProductVo`（接口） | 声明三种视图的公共契约：`productId`、`productCode`、`name`、`brand` |
| 具体产品 ConcreteProduct | `ProductViews.ProductView` | 商户员工视图 |
| 具体产品 ConcreteProduct | `ProductViews.PublicProductView` | 顾客视图 |
| 具体产品 ConcreteProduct | `AgentProductView` | Agent 视图 |
| 抽象工厂 Factory | `ProductViewFactory<S, T>`（接口） | 声明创建方法 `create(S source)`，由子类决定实例化哪种产品 |
| 具体工厂 ConcreteFactory | `StaffProductViewFactory` | 创建商户员工视图 |
| 具体工厂 ConcreteFactory | `CustomerProductViewFactory` | 创建顾客视图 |
| 具体工厂 ConcreteFactory | `AgentProductViewFactory` | 创建 Agent 视图 |
| 客户端 Client | `ProductQueryService` | 按调用入口选择具体工厂，只依赖抽象产品与工厂接口 |

## 四、三个具体工厂的差异

| 具体工厂 | 数据来源（Source） | 装配职责 |
|---|---|---|
| `StaffProductViewFactory` | `ProductRow` | 行对象直接转员工视图，附带内部状态与审计时间 |
| `CustomerProductViewFactory.Source` | 缓存商品投影 + 实时库存映射 | 逐 SKU 合并可售状态，输出不含内部状态的公开视图 |
| `AgentProductViewFactory.Source` | 行对象 + 商品属性 + SKU 行 + 规格属性映射 | 把 SKU 行转成结构化事实，并把商品级属性作为兼容属性附上 |

工厂的职责厚度与角色装配规则的复杂度一致：员工视图规则最简单，顾客视图需要合并实时库存，Agent 视图需要重构 SKU 结构。

## 五、变化点与扩展方式

- 变化点：新增一种角色视图（例如运营端、导购端、小程序端），或某角色的字段裁剪规则调整。
- 扩展方式：新增一个实现 `ProductViewFactory` 的具体工厂类即可，`ProductQueryService` 的查询、缓存、租户隔离、分页逻辑不需要修改。
- 收益：装配规则与查询流程分离；新增角色不触碰已有角色的装配代码，符合开闭原则。

## 六、与图 2-3 的对应

图 2-3 第③分区为四种设计模式的并列展示。商品模块工厂方法的类图组成为：`ProductVo`（顶部抽象产品）、其下三个具体产品、右侧 `ProductViewFactory` 抽象工厂与三个具体工厂，`ProductQueryService` 指向抽象工厂表示客户端只依赖工厂接口。

## 七、客户端如何选择工厂

`ProductQueryService` 只依赖 `ProductViewFactory` 抽象，三条读取路径各自调用对应的具体工厂：

| 调用入口 | 具体工厂 | 产出的产品 |
|---|---|---|
| 商品公开列表与详情（顾客） | `CustomerProductViewFactory` | `PublicProductView` |
| 商家后台商品列表与详情（员工） | `StaffProductViewFactory` | `ProductView` |
| Agent 商品事实查询 | `AgentProductViewFactory` | `AgentProductView` |

查询、分页、游标、租户隔离、Redis 缓存与 Mongo 读源切换逻辑均保持不变。切换前后接口返回结构逐字段一致，属于行为等价重构。
