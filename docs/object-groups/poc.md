# REQ-004 个人分组存储实验

2026-12-21 · [设计提案](design.md) · [需求与验收](requirements.md) · [独立程序](RoutineGroups.java)

仅验证关系存储。用合成的例程签名和会话，在系统临时目录创建独立 H2 文件，关闭连接后重开，退出时清理。无需业务连接。不要把该程序接入运行中的工作区。

## 复现

在仓库根目录用 JDK 21 或更高版本运行。实测 OpenJDK 21 与仓库自带 H2 2.1.214，未运行产品构建。

```sh
java -cp server/drivers/h2_v2/lib/h2-legacy-2.jar docs/object-groups/RoutineGroups.java
```

输出版本和 13 行 PASS。任一断言失败进程以非零状态结束。最终版本连续运行三轮，每轮全部通过。

| 观察 | 检查数 | 边界 |
|---|---:|---|
| 只移动指定重载，按例程种类和参数区分 | 2 | 输入类型已规范化，未从 JDBC 提取 |
| 关闭所有连接后重新打开文件 | 1 | 未测试服务重启与管理库迁移 |
| 逐项更换用户、项目、连接、库、Schema 后看不到原分组 | 5 | 使用合成会话 |
| 撤权隐藏、批量写入失败回滚、版本恢复与成员去重 | 3 | 可见集合由实验提供，未验证产品鉴权 |
| 拒绝第二会话旧版本、双连接并发竞争只有一个成功 | 2 | H2 单实例，两个写入者 |

## 接入判断

[菜单实现](../../webapp/packages/plugin-navigation-tree-filters/src/NavigationTreeFiltersBootstrap.ts)通过 MenuService 注册动作并打开对话框。[公共导出](../../webapp/packages/core-navigation-tree/src/index.ts)包含 getNodesFromContext。[对象节点提供者](../../webapp/packages/core-navigation-tree/src/NodesManager/extensions/IObjectNavNodeProvider.ts)返回活动节点上下文，现有证据不足以确认可向任意 Schema 注入子节点。建议先试右键打开独立管理器，保留原树。尚未运行浏览器验证。

正式实现应以服务端身份、项目及实时元数据权限解析成员，走现有管理库事务和迁移机制。实验仅用分组名代替目标组，未验证树结构、跨组约束、同签名重建、导出和编译。下一步在真实 DWS 和 PostgreSQL 分别核对重载、类型所属 Schema、INOUT 参数与完整定义，再决定对象键格式。ADR-0003 仍为提案。

## PoC-02　真实元数据兼容性观察

来源：2026-12-21 用户在本地运行的 CloudBeaver 中执行只读 SQL 并提供查询结果截图。记录仅保留脱敏结论；未直接连接测试数据库或访问服务端日志。

| 验证项 | 观察结果 | 边界 |
|---|---|---|
| 数据库内核 | openGauss 6.0.3，ARM64；通过 GaussDB 驱动访问 | 不代表 DWS 原生集群 |
| 例程发现 | 在一个授权测试 Schema 中发现 11 个函数，分类查询未返回存储过程 | 一个 Schema，未覆盖全库 |
| 元数据字段 | OID、名称、种类、输入类型向量、包标识、身份参数均返回 | 未验证真实重载、包内例程和完整定义 |
| 参数模式 | 首次读取原生数组时出现 DBCException，底层 SQLSTATE 57P01；重连后 CAST AS text 的查询成功返回 11 条 | 连接为何被终止尚无服务端证据，不能认定为 JDBC 缺陷 |
| 前缀规则模拟 | 两条规则分别命中 5、5 个函数，1 个未命中，总数守恒 | 使用只读 CASE 查询模拟，未执行实际分组写入 |
| 候选标识重复检查 | 非包例程按名称、种类、输入类型向量聚合，重复查询返回 0 行 | 仅当前 Schema 和当前数据样本；向量中的 OID 不作为跨环境稳定类型标识 |

### 结论与下一步

openGauss 单 Schema 的普通函数元数据读取及前缀规则模拟成功。PoC-01 的隔离 H2 写入测试与本轮只读查询是独立实验，不代表产品已完成端到端分组功能。

### PoC-02 补测（2026-12-21 · 只读清单 1～7 节）

使用 [poc02-validation.sql](poc02-validation.sql) 在同一 **openGauss 6.0.3 (ARM64)** 测试环境复测单个授权 Schema（以下结论已脱敏，不含库名、账号、Schema 名、真实函数名与 OID）：

| 章节 | 观察结果 | 设计影响 / 边界 |
|---|---|---|
| 第 1 节（版本/路径） | openGauss 6.0.3（ARM64），非原生 PostgreSQL、非华为 DWS | 原生 PG 与真实华为 DWS 仍待测 |
| 第 3 节（`gs_package` / 参数模式） | `LEFT JOIN pg_catalog.gs_package` 正常无报错；11 个 `plpgsql` 函数，`propackageid = 0`；10 个 `proargmodes::text = '{i,i,i,o,o}'`，1 个纯 `IN` 函数 `proallargtypes` 与 `proargmodes` 均为 `NULL`；显式 `::text` 全程未复现 `57P01` | 解析器必须把 `NULL` 视作全 `IN`；本样本无 `INOUT(b)` / `VARIADIC(v)` / `TABLE(t)`、存储过程(`p`)和包内例程 |
| 第 3 节（`identity_args`） | `pg_get_function_identity_arguments(p.oid)` 返回了**参数名与 `OUT` 参数**（形如 `OUT <arg> character varying`）；经 PG 17.12 实测，**两库行为一致** | **不得**直接将其作为跨环境 `object_key`（改参数名或 `OUT` 参数名会断绑）；改用 `proargtypes` 仅输入类型向量按序经 `pg_type` + `pg_namespace` 规范化 |
| 第 4 节（候选键唯一性） | 返回 **0 行** | 仅当前单 Schema 样本，未覆盖真实重载 |
| 第 5 节（非 `pg_catalog` 类型） | 返回 **0 行** | 当前样本均为内置类型，自定义类型与跨 Schema 同名类型待测 |
| 第 6 节（`pg_get_functiondef`） | 原 `length(pg_get_functiondef(p.oid))` 报 SQLSTATE `42883`（`function length(record) does not exist`）。改用 `::text`（6b）后成功，头部为 `(4,"CREATE OR REPLACE FUNCTION ...`，尾部为 `...$function$;\n")` | 实锤 `GaussDBProcedure.java:121` 隐患：`substring(4, len - 2)` 保留 `;\n` 后第 78 行又追加 `;\n` 造成双分号；遇 `headerlines >= 10` 或 `"` 转义（`""`）会错位/污染源码。V1.1 导出须改为结构化取列 |
| 第 7 节（分段分布） | 按 `_` 取前两段分布为 **5 + 5 + 1 = 11**（仅函数 `f`） | 命名呈 `<domain>_<subdomain>_f_<name>`，V1.1 规则需同时支持显式多段前缀和分段提取 |

### PoC-02 原生 PostgreSQL 17.12 实测对比（2026-12-21）

使用 [poc02-validation.sql](poc02-validation.sql) 在 **PostgreSQL 17.12 (ARM64)** 单个授权 Schema 执行 1、2、4、5、6a、7 节（已脱敏，不含库名、账号、Schema 名、函数名与 OID）：

| 对比维度 | 原生 PostgreSQL 17.12 | openGauss 6.0.3（GaussDB 驱动） | 对设计的影响 |
|---|---|---|---|
| 样本规模 | 6 个 `plpgsql` 函数（0 个存储过程、0 个重载） | 11 个 `plpgsql` 函数（0 个存储过程、0 个重载、0 个包内例程） | 均未覆盖存储过程、真实重载、`INOUT`/`VARIADIC` 与自定义类型 |
| `proargmodes` / `proallargtypes` | 5 个 `{i,i,i,o,o}`（返回 `record`）；1 个纯 `IN` 均为 `NULL`（返回 `void`） | 10 个 `{i,i,i,o,o}`；1 个纯 `IN` 均为 `NULL` | 两库均需把 `NULL` 视作全 `IN` |
| `pg_get_function_identity_arguments` | **包含**参数名与 `OUT` 参数 | **包含**参数名与 `OUT` 参数 | 修正此前“口径不同”的误判；因改参数名/OUT 名会断绑，统一改用 `proargtypes` |
| 第 4 节重复检查 | **0 行** | **0 行** | 当前单 Schema 无重复 |
| 第 5 节非 `pg_catalog` 类型 | **0 行** | **0 行** | 自定义类型 Schema 限定仍待测 |
| `pg_get_functiondef` 返回格式 | 直接返回 **`text`**；首部 `CREATE OR REPLACE FUNCTION ...`，尾部 `$function$\n`（**无尾部分号**） | 返回 **`record`**（直接 `length()` 报 `42883`）；首部 `(4,"CREATE OR REPLACE FUNCTION ...`，尾部 `$function$;\n")`（**有尾部分号**） | V1.1 导出须按方言分别读取并归一化尾部分号，不得直接截取 `record::text` |
| 命名分布 | 第 2 节实测为 **3 + 2 + 1 = 6**（`<domain>_<subdomain>_f_<name>`）；第 7 节查询返回空（疑为未替换默认 Schema 占位符，未作 0 行采信） | **5 + 5 + 1 = 11**（`<domain>_<subdomain>_f_<name>`） | 两库均证实 V1.1 需支持显式多段前缀和分段提取 |

后续仅剩 **真实华为 DWS**（含包内例程）、以及两库的 **存储过程、真实重载、`INOUT`/`VARIADIC`、自定义类型 Schema、结构化读取 `pg_get_functiondef`** 待补测。

## PoC-03

2026-12-21 · [整体路线](roadmap.md) · 实验分支 `poc/req-004-routine-groups`（实现提交 [`15ebb63a5`](https://github.com/Setup-carlos/cloudbeaver/commit/15ebb63a592659a4147f8b0033a53c85ae0916ff)），未加入默认 CE 产品组合。

### 交互范围

[隔离插件](../../webapp/packages/plugin-object-groups/src/module.ts)使用工作区已有 React、Vite 和 Vitest。只模拟 public 下的函数和存储过程目录，不导入 CE 产品模块，不请求 GraphQL 或连接数据库。临时采用动态层级、混合计数、单一归属和内存状态，关闭管理器保留已确认变更，刷新清空。前缀按大小写逐字匹配，切换筛选清空选择。样本行号仅用于本次合成数据区分重载。未实现正式规则，演示页未接入持久化接口，ADR-0003 仍待评审。

从 `webapp/` 使用前端 CI 指定的 Node 和项目锁定的 pnpm，运行下列命令。右键“函数”选择“筛选并分组”，输入 `fn_customer_`，勾选本页并在第二页加选两项，选择目标后预览。

```sh
pnpm --filter @cloudbeaver/plugin-object-groups demo
```

### 首轮独立页面实测结果

| 项目 | 结果 |
|---|---|
| 浏览器右键与取消 | 100 项中命中 18 项，跨页选择 10 + 2 项。预览移到订单管理后取消，订单组仍为 12，未分组仍为 68，保留选择 12 项 |
| 确认与重复预览 | 改选客户管理 / 基础信息并确认，子组 0 → 12，父组 20 → 32，未分组 68 → 56，订单管理 12，总数 100。全选 18 项再次预览，待移动 6，已在目标组 12 |
| 筛选和退出 | 取消后改前缀为 `fn_customer_get`，命中 2，已选 0。关闭后模拟目录仍列出 80 个函数、20 个存储过程 |

### CE 服务接入与复验

[演示入口](../../webapp/packages/plugin-object-groups/src/main.tsx)在隔离页面构造 CE 的 DataContext、MenuService 和 CommonDialogService，直接调用 [ObjectGroupsBootstrap.register](../../webapp/packages/plugin-object-groups/src/ObjectGroupsBootstrap.ts)。仅为两个合成目录 URI 提供菜单，拒绝多选上下文。弹出菜单和对话框容器由演示页面渲染。插件另有 module.ts 注册声明，尚未在 CE 产品的 DI 生命周期中加载。点击页头开关可隐藏实验入口并关闭管理器，已确认归属保留到页面刷新。生产应用无须部署或迁移。

| 检查 | 实测结果 |
|---|---|
| 右键与跨页 | 浏览器右键函数目录，按前缀命中 18 项，选中 10 + 2 项，确认移入基础信息。总数 100，客户管理含子组 32，基础信息 12，订单管理 12，未分组 56 |
| 重载和取消 | 只选 integer 重载，取消后基础信息仍为 0。再次预览并确认，integer 移入基础信息，varchar 仍未分组。见[预览截图](../evidence/PoC-03/preview.png)，首次捕获超时，重试成功 |
| 关闭和重新启用 | 关闭管理器恢复 80 个函数。禁用原型后分组入口消失，切到存储过程显示 20 项。重新启用后已选 0，分组计数保留 |
| 包级检查 | 冻结锁文件安装、TypeScript 编译、Oxlint、Oxfmt、7 项 Vitest、独立 Vite 构建均通过。浏览器运行编译后的入口，直接打包 TS 源码时装饰器未转译 |
| 依赖校验 | 包级校验报两项额外开发依赖。校验器只扫描 src，[vite.demo.ts](../../webapp/packages/plugin-object-groups/vite.demo.ts) 使用 vite 和 @wroud/vite-plugin-asset-resolver 解析跨包 CSS，保留两项。全仓校验也发现其他包问题，已撤销工具对无关清单的自动修改 |

从 webapp/ 复验。demo 命令先编译再在本机 5194 端口预览，已有服务时可直接访问。

```sh
pnpm --filter @cloudbeaver/plugin-object-groups demo:build
pnpm --filter @cloudbeaver/plugin-object-groups lint
pnpm --filter @cloudbeaver/plugin-object-groups test
pnpm --filter @cloudbeaver/plugin-object-groups exec oxfmt --check src index.html package.json tsconfig.json vite.demo.ts
pnpm --filter @cloudbeaver/plugin-object-groups validate-dependencies
```

### 动态分组复验

2026-12-21 · [分组树](../../webapp/packages/plugin-object-groups/src/GroupTree.tsx) · [层级逻辑](../../webapp/packages/plugin-object-groups/src/groups.ts) · [单元测试](../../webapp/packages/plugin-object-groups/src/groups.test.ts)

- 在管理器点“新建分组”，选中具体组后可新建子组、重命名或解散。新建时若已有勾选则保留选择并切换目标，仍需单独预览并确认移动。组名去首尾空白后按同级精确比较，拒绝空名、斜杠和系统组名。重命名按稳定 ID 更新，目标和列表展示完整路径。
- 浏览器建立“交易 / 清算 / 日终”，把顶层改为“交易中心”，后代路径随之更新。取消首次解散后给清算加入一个重载函数，再次打开显示 1 个直属对象和 1 个直接子组。确认后该函数归属交易中心，子组变成“交易中心 / 日终”。总数 100，未分组 67。
- 另建同名顶层“日终”后，解散交易中心时显示冲突组名并禁用确认。取消并重新打开管理器，层级和成员保留。解散默认目标“基础信息”再重开，目标恢复为未分组。解散预览截图两次超时，本轮证据为浏览器读取的控件状态和页面文本。
- 本轮覆盖 AC-03 的建组、改名和解散部分。未开放手动移动整组、拖拽或规则，不能据此认定完整 AC-03 已通过。

### CE 扩展点静态核对

[现有注册](../../webapp/packages/plugin-navigation-tree-filters/src/NavigationTreeFiltersBootstrap.ts)用 MenuService.addCreator 读取 DATA_CONTEXT_NAV_NODE，[getNodesFromContext](../../webapp/packages/core-navigation-tree/src/NodesManager/getNodesFromContext.ts)合并多选与右键对象，[CommonDialogService.open](../../webapp/packages/core-dialogs/src/CommonDialog/CommonDialogService.ts)接收组件、载荷和可选配置。后续接入时需单独验证目录识别和权限。

[NavTreeResource](../../webapp/packages/core-navigation-tree/src/NodesManager/NavTreeResource.ts)以服务端 URI 和分页结果维护子节点。[IObjectNavNodeProvider](../../webapp/packages/core-navigation-tree/src/NodesManager/extensions/IObjectNavNodeProvider.ts)提供活动节点上下文。此次未发现可安全向任意 Schema 添加虚拟子节点的公共接口，保留管理器内分组树。未改 CE 导航、产品组合或运行环境，未执行 CE 整体构建与真实实例回归。停止本地 Vite 即可退出实验。

## PoC-04

2026-12-21 · 隔离后端实验通过（提交 [`5ce4c1336`](https://github.com/Setup-carlos/cloudbeaver/commit/5ce4c13367d1c90e66c9146efbe845e958ac40d2)），产品接入待验证。与 PoC-03 的浏览器演示独立运行。

### 复现与边界

在仓库根目录使用 PowerShell 7、JDK 25 和已构建的本地 CE 分发目录运行 [verify.ps1](poc04/verify.ps1)。脚本读取仓库 H2 2.1.214、CE 自带 GraphQL Java 24.5 及注解依赖。每轮在系统临时目录创建独立样本并清理，不从外部接收数据库 URL、凭据或工作区位置。

```powershell
& ./docs/object-groups/poc04/verify.ps1
```

[验证程序](poc04/Verify.java)使用 GraphQL Java 直接执行[实验契约](poc04/groups.graphqls)，不监听 HTTP。[存储实现](poc04/GroupStore.java)从进程内合成会话取得用户、项目、连接、数据库、Schema 和可见对象集合，查询实验库活跃用户及对应范围。GraphQL 参数不能指定身份。实验库预置两个用户及各自作用域。真实 WebSession、实时元数据授权和跨环境对象标识尚未验证。

### 连续三轮结果

每轮启动三个独立 JVM，以下三个阶段均通过。原 PoC-01 也单独复跑通过。

| 阶段 | 实测操作与结果 |
|---|---|
| seed | 以 T_ 为表前缀，在新库执行[管理库基础脚本](../../server/bundles/io.cloudbeaver.service.security/db/cb_schema_create.sql)和[增量脚本](poc04/groups.sql)。另在含两名合成用户的文件库关闭连接后备份，执行增量脚本。拒绝无会话查询，通过 GraphQL 建组并分配两项重载和一个过程，重命名父组 |
| reopen | 第二个 JVM 重跑增量脚本，原用户、4 个组、3 项归属、父子 ID 与版本 5 保留。用户隔离、撤权隐藏、非法父组、同级重名、根组保护、部分无权的新建并移入、提升重名和旧版本均按预期拒绝，操作前后数据与版本一致。解散中间组和顶层组后成员按层级提升。两个写入者同时提交版本 8，只有一个成功，最终版本 9。重复 ID 仅一条归属 |
| rollback | 第三个 JVM 将迁移前备份复制到另一个文件并打开，两个用户均保留且无新增分组表。该方式会丢弃备份之后的变更，未执行生产恢复或产品版本降级 |

同名父子组的提升曾触发 H2 23505。待解散的父组尚占用同级名称，现于同一事务中临时改成用户不可创建的斜杠前缀名称，再提升成员和子组，最后移除父组。新增回归验证同名子组可提升，真实同级冲突仍触发整笔回滚。实验以隐藏根组表示顶层，归入根组的成员在列表中按未分组处理。

### 未覆盖

- SQL 脚本只验证独立 H2 的新增表和重复执行，未注册到 CBDatabase 的版本迁移链，也未覆盖部分 DDL 失败恢复、管理库其他方言或生产数据规模。
- 实验直接调用内存中的 GraphQL 引擎，错误只用于断言，不对外发布。未接 CE OSGi、HTTP、真实登录、项目权限或浏览器 SDK。正式接口还需处理错误脱敏、确认令牌、对象重建与名称规则一致性。
- 实验文件只用于该次验证。关闭浏览器管理器保留内存状态，刷新页面仍会重置。

## CE OSGi 集成与联调验证（2026-12-21）

在独立临时工作区（新端口 `18978`，未接入现有运行实例）启动 `server/product/web-server/target/products/io.cloudbeaver.product` 并挂载 `webapp/packages/product-default/lib`，验证 V1.0 骨架提交 `12bf55849`、`5995fa16a`、`0d2b91466`：

| 验证项 | 实测结果 | 边界 |
|---|---|---|
| OSGi 与 GraphQL 契约 | `WebServiceBindingObjectGroups` 正常加载；生产模式禁用 introspection；6 个 `objectGroups*` 操作均被识别，配置模式及禁用匿名后均被拒绝 | 未连接真实 PG / GaussDB / DWS |
| 真实 `WebSession` 鉴权 | `configureServer` 后通过 MD5 大写摘要完成 `e2e_admin` 与 `e2e_user2` 登录；缺失/未授权连接均被干净拒绝 | 仅覆盖本地 `local` 鉴权 |
| 真实 `CBDatabase` 迁移 | 通过关闭状态的 PG 连接触发 `ObjectGroupsSchemaVersionManager.ensureMigrated`，建出 3 张表并在 `CB_SCHEMA_INFO` 写入 `CB_OBJGRP = 1`，`CB_CE` 保持 `34` 未改 | 未测存量旧版 `CB_OBJGRP` 升级（当前版本为 1） |
| 前端产物与包级检查 | 托管的 `assets/core-jSHWZcT-.js` 含 `objectGroupsList`；`plugin-object-groups`：`tsc -b`、Vitest 12/12、`oxlint`（0 error / 23 `statement-spacing` warnings）、`oxfmt --check` 通过 | `validate-dependencies` 仍因 `vite.demo.ts` 提示 `vite` 与 `@wroud/vite-plugin-asset-resolver` 为额外 devDep |
| 后端单测（`javac` + `java`） | 修复后编译 `io.cloudbeaver.service.objectgroups`、`RoutineKeyResolverTest`（4 项）与 `ObjectGroupsStoreTest`（5 项），针对产品插件 JAR 与 H2 2.1.214 全部 **9/9 通过** | 未经完整 Tycho `tycho-surefire-plugin` 运行（离线遇 `io.cloudbeaver.slf4j` 与 `surefire:3.5.0` 阻塞，联网构建超时已取消） |

### 本轮发现并修复的缺陷

1. **`cb_objgrp_create.sql` 缺少 `ON DELETE CASCADE`**：初版删除 `CB_GROUP_SCOPE`（或管理员删除 `CB_USER`）时，H2 2.1.214 触发 `23503` 外键冲突。已为 `CB_OBJECT_GROUP(SCOPE_ID, PARENT_ID)` 和 `CB_OBJECT_GROUP_MEMBER(SCOPE_ID, GROUP_ID)` 补齐 `ON DELETE CASCADE`，并实测 `DELETE FROM CB_USER` 级联清空嵌套子组与成员。
2. **`WebServiceObjectGroups.listRoutines` 缺少 `requireOwnerId`**：补齐与其余 5 个接口一致的认证校验，避免匿名访问开启时仅放行例程清单。
3. **`ObjectGroupsSchemaVersionManager` 使用 JVM 全局 `migrated` 布尔值**：改用 `Collections.newSetFromMap(new WeakHashMap<>())` 按 `CBDatabase` 实例追踪迁移状态。

### 仍待后续处理项

- 连接真实 PostgreSQL / GaussDB / DWS 实例完成浏览器内右键打开、例程列表与增删改查回归。
- CI / 联网环境执行完整 Tycho 打包（重建包含上述修复的 `io.cloudbeaver.service.objectgroups` JAR 与 CE 产品包）及 `CEServerTestSuite`。
- 待评审/优化：`ObjectGroupsStore.dissolve` 按 PoC-04 语义（`Verify.java:141`）保留对直属成员的可见性校验，阻止解散含不可见成员的分组；`zh.ts` 尚未迁移到 `LocaleService`（Lingui）。

## V1.0 体验收尾与 V1.1 核心引擎验证（2026-12-21）

- **V1.0 体验收尾**：提交 `fbab354ee` 后，前端 `ObjectGroupsBootstrap` 接入 `ConnectionInfoResource` 与 `isSupportedObjectGroupDriver`（仅 `dws` / `gaussdb` / `postgresql` 展示菜单）；`RemoteManager.load` 改为仅首次加载切换 `loading`，刷新走 `busy` 保持树和表格挂载。`plugin-object-groups` `tsc -b`、Vitest **13/13**、`oxlint`（0 error）、`oxfmt --check` 及 `product-default` bundle（19.54s）全部通过。
- **V1.1 管理库升级与核心引擎**：`ObjectGroupsSchemaVersionManager.CURRENT_VERSION` 升至 `2`，新增 `db/cb_objgrp_update_2.sql`（为 `CB_OBJECT_GROUP_MEMBER` 增加 `ASSIGN_TYPE` / `RULE_ID` 并建 `CB_OBJECT_GROUP_RULE`），`ObjectGroupsStore.assignMembers` 写入 `MANUAL`/`EXCLUDED`，`dissolve` 停用指向已解散组的规则。新增纯 Java 模块 `RoutineRulesEngine` 与 `RoutineExportBuilder`。
- **实测结果**：针对产品插件 JAR 与 H2 2.1.214 编译并执行 4 套测试（`RoutineKeyResolverTest` 4 项、`ObjectGroupsStoreTest` 6 项含 v1→v2 幂等升级、`RoutineRulesEngineTest` 2 项、`RoutineExportBuilderTest` 2 项），**14/14 全部通过**。
- **V1.1 端到端接线验证（2026-12-21）**：提交 `2629753de` 后，接通 6 个新 GraphQL 操作（`objectGroupsRules`、`objectGroupsSaveRule`、`objectGroupsDeleteRule`、`objectGroupsPreviewRules`、`objectGroupsApplyRules`、`objectGroupsExport`）、`ObjectGroupsStore` 规则 CRUD/预览/原子应用、`RoutineKeyResolver.readRoutineDefinitions`（单对象失败隔离 + 方言归一化）以及 `core-sdk` 生成与 `RemoteManager` 规则/导出面板。实测：GraphQL Java 24.5 schema 解析通过（`types=17`），后端 4 套单测 **15/15 通过**（含 `ruleCrudPreviewApplyDissolveDisableAndDeleteWorkEndToEnd`），前端 `plugin-object-groups` `tsc -b`、Vitest **14/14**、`oxlint`（0 error）、`oxfmt --check` 及 `product-default` bundle（18.82s）通过。
- **V1.2 静态语法检查与报告（2026-12-21）**：提交 `39629fca6` 后，新增 `RoutineStaticValidator`（`checkLevel = STATIC_LEXICAL_STRUCTURAL`，仅做 `sql`/`plpgsql` 词法与结构检查，动态 SQL `EXECUTE` 与不支持语言诚实返回 `UNVERIFIABLE`，绝不伪造编译通过）、`RoutineKeyResolver.readRoutineDefinitions` 补充读取 `pg_language.lanname`、GraphQL `objectGroupsValidate`、`core-sdk` `objectGroupsValidate.gql` 及 `RemoteManager` 检查报告面板。实测：GraphQL Java 24.5 解析通过（`types=20`），后端 5 套单测 **18/18 通过**，前端 Vitest **14/14**、`oxlint`（0 error）、`oxfmt --check` 及 `product-default` bundle（22.42s）通过。
- **边界**：当前会话未配置 `PG*`/`POSTGRES*`/`GAUSS*`/`DWS*` 测试库环境变量，真实库浏览器端到端回归仍待环境；完整 Tycho 重打包仍需在联网或完整 p2 缓存的 CI 环境执行；V1.3 隔离编译须在服务端确认的独立验证库上实现。
