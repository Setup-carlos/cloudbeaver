# ADR-0003 · 将业务分组作为 CloudBeaver 的独立功能模块

**已采纳** · 2026-12-21 · [REQ-004](../object-groups/requirements.md) · [技术设计](../object-groups/design.md) · [整体路线](../object-groups/roadmap.md)

## 背景

开发人员需要将数百个函数和存储过程按业务组织，进行筛选、移动、导出和检查。业务数据库必须保留原始定义、结构及调用关系。两种目标驱动的导航组织方式存在差异。

## 方案比较

| 方案 | 收益 | 主要代价 |
|---|---|---|
| 直接改导航树或数据库驱动 | 初始入口直观 | 业务分类耦合真实元数据，容易影响其他驱动和上游升级 |
| 仅开发前端插件 | 适合验证筛选、树展示和多选 | 仅用浏览器本地存储难以跨设备恢复，也难以统一执行服务端批量任务 |
| 前端插件与进程内后端模块 | 复用会话、项目、元数据和存储，支持持久化与后台任务 | 需要接口、权限和管理库迁移测试 |
| 独立微服务 | 可以独立部署和扩缩容 | 需解决连接上下文传递、授权和运维，目前没有独立部署需求 |

## 决策

1. **模块边界**：采用前端插件（`@cloudbeaver/plugin-object-groups`）与进程内后端 OSGi bundle（`io.cloudbeaver.service.objectgroups`）。前端负责分类展示与交互，服务端保存引用并复核权限。保留原导航，分组操作不对业务库执行 DDL。第一阶段限 GaussDB 与 PostgreSQL 的函数和存储过程。
2. **业务口径**（对应 [REQ-004 第 6 节](../object-groups/requirements.md#6-评审需要决定的事项)）：
   - **混合分组**：同一 Schema 下允许函数与存储过程混放，成员表通过对象类型区分。
   - **归属语义**：V1.0 采用单一主组（`PRIMARY KEY (SCOPE_ID, OBJECT_ID)`），移动替换原归属，计数无重复。
   - **作用域**：V1.0 采用个人持久化（作用域含 `OWNER_ID`、`PROJECT_ID`、`CONNECTION_ID`、`CATALOG_NAME`、`SCHEMA_NAME`），团队共享另行评审。
   - **自动规则口径**：归属 V1.1；默认大小写敏感前缀匹配与 1-based 分隔符取段，通过真实命名样例复核。
   - **隔离编译判据**：归属 V1.3；静态检查与隔离库编译分开报告。编译必须使用经服务端确认的独立实例或独立 database，否则禁用。
3. **管理库迁移方案**：采用独立模块版本标识 **`MODULE_ID = 'CB_OBJGRP'`**（受 `CB_SCHEMA_INFO.MODULE_ID VARCHAR(10)` 限制），实现专属 `SQLSchemaVersionManager` 严格按 `WHERE MODULE_ID = ?` 读写，不耦合 `CB_CE` 的版本链（当前 `34`）。
   - **源码核对约束**：禁止复用 `CBSchemaVersionManager`——其在目标 `MODULE_ID` 不存在时会回退读取无条件 `SELECT VERSION FROM CB_SCHEMA_INFO`，且表内仅有一行时会无条件 `UPDATE` 全表覆盖 `CB_CE` 版本记录。
   - **初始化入口**：`EmbeddedSecurityControllerFactory.makeDatabase(...)` 未提供外部 `SQLSchemaConfig` 扩展点，模块通过现有 `CBDatabase` 连接池（`EmbeddedSecurityControllerFactory.getDbInstance().openConnection()`）幂等执行自身 `SQLSchemaManager`，严禁直接打开工作区 H2 文件。

## 重评条件

若后续明确要求团队共享或跨组标签，需新增 ADR 评估 ACL、并发锁定与唯一约束变更。若未来隔离编译需要独立资源或故障边界，单独评估编译执行环境，无需同时拆分分组管理服务。PoC-02 完成原生 PostgreSQL 与华为 DWS 真实库验证后，再锁定跨环境对象键格式并启动 V1.0 产品代码实施。
