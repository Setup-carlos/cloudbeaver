# REQ-004 · 整体开发路线

更新于 2026-12-21 · [需求规格与验收](requirements.md) · [技术设计](design.md) · [ADR-0003（已采纳）](../decisions/0003-object-groups.md) · [文档首页](../README.md)

## 当前进度

当前已完成 V1.0 核心骨架并注册到默认 CE 产品组合（提交 `12bf55849`、`5995fa16a`、`0d2b91466`）。PoC-01 已完成隔离实验；PoC-02 已完成 **openGauss 6.0.3 与原生 PostgreSQL 17.12** 单 Schema 样本对比（真实华为 DWS、重载、过程、包及自定义类型待测）。PoC-03 隔离原型已通过交互测试；独立 CE OSGi 服务已完成真实 `WebSession` 鉴权、GraphQL 契约挂载与 `CB_OBJGRP = 1` 迁移实测（`CB_CE = 34` 未被改动），尚待连接真实 PostgreSQL / GaussDB / DWS 数据库做完整端到端例程读取与写入回归。[ADR-0003](../decisions/0003-object-groups.md) 已采纳。

| 阶段 | 状态 | 交付目标 | 验收条件 |
|---|---|---|---|
| PoC-01 | 已完成（隔离实验） | H2 持久化、候选标识、事务及版本冲突 | 13 项检查连续三轮通过，详见实验记录 |
| PoC-02 | 部分验证通过 | 真实例程元数据、重载及前缀分类 | 两种目标库分别通过；openGauss 样本单列 |
| PoC-03 | 隔离插件已验证 | 右键入口、分组管理器、前缀预览、多选移动原型 | 使用合成数据验证交互，关闭原型不影响原生导航；另行验证虚拟节点扩展点 |
| PoC-04 | [隔离验证通过](poc.md#poc-04) · 进行中 | GraphQL、服务端身份和权限、内部管理库存储与迁移 | 真实会话鉴权、持久化、冲突、回退及端到端测试 |
| V1.0 | 骨架与隔离联调通过 | 基础分组、层级、筛选、移动、重命名、解散 | AC-01、02 的分组部分、03、05、08、09（待真实库端到端回归） |
| V1.1 | 端到端接线完成（待真实库回归） | 自动规则、规则应用及批量导出 | AC-02 的导出部分、04、06 |
| V1.2 | 静态检查与报告已接线（待真实库回归） | 静态语法检查及结果报告 | AC-07 中静态检查部分 |
| V1.3 | 待开发 | 依赖检查与受控隔离库编译 | AC-07 中依赖与隔离编译部分 |

各版本功能边界和详细验收标准以[需求规格](requirements.md)为准，路线不承诺发布日期。PoC 中的前缀预览用于验证交互，正式自动规则归属 V1.1。

## 已有证据

| 证据 | 可确认 | 不可据此确认 |
|---|---|---|
| [PoC-01 实验提交 2408e397](https://github.com/Setup-carlos/cloudbeaver/commit/2408e39729e09ed93dc0f06cae622fdbf829ac3e) | 仓库 H2 2.1.214，13 项检查、三轮通过 | 产品真实鉴权、管理库迁移 |
| [PoC-02 脱敏验收记录](poc.md#poc-02-原生-postgresql-1712-实测对比2026-12-21) · [只读验证 SQL](poc02-validation.sql) | openGauss 6.0.3（11 函数）与原生 PostgreSQL 17.12（6 函数）单 Schema 对比：确认 `pg_get_functiondef` 差异（`record` + 尾分号 vs `text` + 无尾分号）、两库 `identity_args` 均含参数名与 `OUT` 参数、均无重复键、命名均呈 `<domain>_<subdomain>_f_<name>` | 真实重载、`INOUT`/`VARIADIC`、存储过程、包内例程、自定义类型 Schema、真实华为 DWS 正式验收 |
| [PoC-03 前端原型提交 15ebb63a](https://github.com/Setup-carlos/cloudbeaver/commit/15ebb63a592659a4147f8b0033a53c85ae0916ff) | 隔离插件 `@cloudbeaver/plugin-object-groups` 交互、CE 菜单与对话框服务、动态层级、7 项 Vitest、Oxlint/Oxfmt 及 Vite 构建 | 产品 DI 生命周期挂载、真实目录识别、GraphQL 持久化与原生导航回退 |
| [PoC-04 隔离后端提交 5ce4c133](https://github.com/Setup-carlos/cloudbeaver/commit/5ce4c13367d1c90e66c9146efbe845e958ac40d2) | 独立 H2 2.1.214 + 进程内 GraphQL Java 24.5，`seed` / `reopen` / `rollback` 连续三轮通过 | `CBDatabase` 版本迁移链、CE OSGi/HTTP、`WebSession` 真实鉴权与前端 SDK 联调 |

原生数组读取曾出现 SQLSTATE 57P01，重连并转换为文本后查询通过。会话终止原因尚未确认，不据此认定驱动缺陷。

## PoC-03 · 前端原型

- [x] 核对现有菜单注册、选择上下文和对话框公开接口，遵循仓库前端约定。
- [x] 在实验分支实现最小前端插件或隔离原型；测试数据使用合成例程。
- [x] 验证右键入口、前缀匹配与预览、取消无副作用、多选和目标组选择。
- [x] 核验虚拟分组节点扩展点；若未发现安全扩展方式，保留独立管理器。
- [x] 运行隔离原型检查及浏览器交互验收，记录验证边界。
- [x] 在隔离入口调用 CE 菜单与对话框服务，验证开关和关闭回退，保存[脱敏截图](../evidence/PoC-03/preview.png)。
- [x] [动态层级复验](poc.md#动态分组复验)覆盖新建、子组、重命名、解散预览、取消、对象提升和同级重名拦截。
- [x] 已提交隔离原型 [`15ebb63a5`](https://github.com/Setup-carlos/cloudbeaver/commit/15ebb63a592659a4147f8b0033a53c85ae0916ff)。
- [ ] 产品集成时验证真实目录、菜单挂载和原生导航回退。

本地实验分支 `poc/req-004-routine-groups`（路线同步自 `cf597eb78`）。见[原型源码](../../webapp/packages/plugin-object-groups/src/ObjectGroupsBootstrap.ts)及[验收记录](poc.md#poc-03)。原型尚未加入默认 CE 产品组合。复用入口见[技术设计](design.md)。本阶段不修改业务数据库、不接入正在运行实例的管理库。

## 当前任务 · PoC-04 与 V1.0 产品联调

- [x] [独立 H2 与进程内 GraphQL](poc.md#poc-04) 完成新库建表、含合成用户的存量库增量脚本、跨 JVM 恢复、重跑和备份回退验证。
- [x] 在合成会话下验证两名用户隔离、撤权、失败回滚、层级提升和同版本并发。连续三轮通过。
- [x] 在独立 CE 测试工作区（端口 `18978`，未连接在用工作区）接入 `io.cloudbeaver.service.objectgroups`：6 个 GraphQL 操作已注册、未登录与匿名关闭均被拒绝、`e2e_admin` 与 `e2e_user2` 真实 `WebSession` 登录通过、实时触发 `CB_OBJGRP = 1` 建表且 `CB_CE = 34` 未受影响、前端产物 `assets/core-jSHWZcT-.js` 含 `objectGroupsList`。
- [x] 已修复审查与联调发现的 3 处缺陷：`cb_objgrp_create.sql` 补齐 `ON DELETE CASCADE`（避免删 `CB_USER`/作用域触发 `23503`）、`WebServiceObjectGroups.listRoutines` 补齐 `requireOwnerId` 校验、`ObjectGroupsSchemaVersionManager` 改用 `WeakHashMap` 按 `CBDatabase` 实例跟踪迁移状态；新增 `RoutineKeyResolverTest` 与 `ObjectGroupsStoreTest`（9/9 通过）。
- [x] 已提交隔离实验 [`5ce4c1336`](https://github.com/Setup-carlos/cloudbeaver/commit/5ce4c13367d1c90e66c9146efbe845e958ac40d2) 与 V1.0 骨架提交 `12bf55849`、`5995fa16a`、`0d2b91466`。
- [x] V1.0 体验收尾：前端 `isSupportedObjectGroupDriver` 驱动过滤（接入 `ConnectionInfoResource`）、`RemoteManager` 刷新保留树与列表不卸载；`dissolve` 保留 PoC-04 越权拒绝语义不变；`plugin-object-groups` Vitest 13/13 与 `product-default` bundle（19.54s）通过。
- [x] V1.1 最小核心引擎：新增 `CB_OBJGRP` v1→v2 增量迁移（`cb_objgrp_update_2.sql`）、`RoutineRulesEngine`、`RoutineExportBuilder`（提交 `2629753de`）。
- [x] V1.1 GraphQL 接口、规则持久化与前端 UI 接线：新增 6 个 GraphQL 操作（`objectGroupsRules`、`objectGroupsSaveRule`、`objectGroupsDeleteRule`、`objectGroupsPreviewRules`、`objectGroupsApplyRules`、`objectGroupsExport`）、`RoutineKeyResolver.readRoutineDefinitions`、`core-sdk` 生成及 `RemoteManager` 规则/导出面板；GraphQL Java 24.5 解析校验通过（`types=17`），后端单测 **15/15**、前端 Vitest **14/14**、`oxlint` 0 error、`oxfmt` 及 `product-default` bundle（18.82s）通过。
- [x] V1.2 静态检查与报告：新增 `RoutineStaticValidator`（`STATIC_LEXICAL_STRUCTURAL` 级别：引号/注释/美元符块/括号平衡、`plpgsql` `BEGIN`/`IF`/`LOOP`/`CASE` 结构、`EXECUTE` 动态 SQL 与不支持语言标 `UNVERIFIABLE`、双分号标 `WARNING`、空定义标 `SKIPPED`）及 `objectGroupsValidate` GraphQL / `core-sdk` / `RemoteManager` 报告面板；后端单测 **18/18**、GraphQL Schema（`types=20`）、前端 Vitest **14/14**、`oxlint` 0 error、`oxfmt` 及 `product-default` bundle（22.42s）通过。
- [ ] `zh.ts` 迁移至 `LocaleService`（Lingui）；若需要异步任务/大文件流式下载，按规模评估扩展。
- [ ] 连接真实 PostgreSQL / GaussDB / DWS 实例验证浏览器内右键打开、例程列表读取、跨作用域隔离、冲突提示与完整回归（当前环境未配置测试库环境变量）。
- [ ] 在可联网或完整 p2 缓存的 CI 环境执行全量 Tycho 打包与 `CEServerTestSuite`（本机离线遇到 `io.cloudbeaver.slf4j` 与 `surefire:3.5.0` 阻塞）。

## 正式实施前的待决事项和风险

- [x] 已确认混合分组、单一主组、个人持久化、自动规则默认口径与隔离编译判据，[ADR-0003](../decisions/0003-object-groups.md) 已更新为已采纳；管理库迁移确定为独立 `MODULE_ID = 'CB_OBJGRP'` + 专属 `SQLSchemaVersionManager`。
- [x] 已在 openGauss 6.0.3（11 函数）与原生 PostgreSQL 17.12（6 函数）完成单 Schema 实测对比（[脱敏结论](poc.md#poc-02-原生-postgresql-1712-实测对比2026-12-21)），已修正 `design.md` 的 `object_key` 规范（改用 `proargtypes` 规范化）。
- [ ] 待补测：真实 **华为 DWS**（含包内例程）及两库的存储过程、真实重载、`INOUT`/`VARIADIC`、自定义类型 Schema、`pg_get_functiondef` 结构化读取（不阻塞 V1.0 后端骨架启动）。
- [ ] 确认服务端会话鉴权、撤权与对象重建行为，完成管理库迁移、备份恢复和降级验收。
- [ ] 建立规模性能基线（100 / 1,000 / 5,000 对象），依据实测设定验收阈值。

## 维护方法

本页集中维护开发阶段与当前任务。每次完成或受阻时更新对应状态，关联具体提交 SHA、测试报告及验证边界；需求变更写入需求规格，架构取舍写入 ADR。详细 PoC 证据留在 [实验分支](https://github.com/Setup-carlos/cloudbeaver/tree/poc/req-004-routine-groups/docs/object-groups)，正式路线引用固定提交。原型、通过测试、产品交付三种状态分别记录，未验证事项不得标成完成。
