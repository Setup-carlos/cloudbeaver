# 系统架构与代码导航

[返回首页](README.md) · [架构图](diagrams/cloudbeaver.svg) · [可编辑图源](diagrams/candidate.json)

## 总体结构

CloudBeaver CE 是浏览器端数据库管理工具。前端按功能插件组合，后端在同一 Java 进程中运行嵌入式 Jetty 和 OSGi 插件。Maven/Tycho 在构建时选择产品插件，独立 JDBC 文件随发行包交付。数据库客户端与内部管理库的连接生命周期分开。

![运行容器](diagrams/containers.svg)

下图展开 Java 进程内部的服务关系。注册表参与驱动发现，查询使用已选连接的 SQL 上下文。

![运行架构](diagrams/cloudbeaver.svg)

| 边界 | 职责与代码入口 | 二次开发落点 |
|---|---|---|
| 浏览器 | [CE 产品组合](../webapp/packages/product-default-impl)、[SQL 编辑器](../webapp/packages/plugin-sql-editor)、[SDK](../webapp/packages/core-sdk) | 交互放所属插件，通用能力放 core。驱动列表由服务端返回 |
| Web 接入 | [CBApplication](../server/bundles/io.cloudbeaver.server.ce/src/io/cloudbeaver/server/CBApplication.java)、[GraphQL 契约](../server/bundles/io.cloudbeaver.server/schema) | 服务启动、会话与 API 入口。接口变更同时核对 SDK 操作与兼容性 |
| 业务服务 | [连接配置](../server/bundles/io.cloudbeaver.model/src/io/cloudbeaver/WebConnectionConfigInputHandler.java)、[SQL 服务](../server/bundles/io.cloudbeaver.server/src/io/cloudbeaver/service/sql/impl/WebServiceSQL.java)、[管理服务](../server/bundles/io.cloudbeaver.service.admin) | 连接、执行任务、结果读取、权限管理 |
| 数据库适配 | [产品插件清单](../server/features/io.cloudbeaver.ce.drivers.feature/feature.xml)、[驱动声明](../server/bundles/io.cloudbeaver.resources.drivers.base/plugin.xml)、[JDBC 聚合](../server/drivers/pom.xml) | 方言和元数据来自 DBeaver 扩展，协议由 JDBC 实现 |
| 内部持久化 | [配置模板](../config/template/cloudbeaver-base.conf)、[CBDatabase](../server/bundles/io.cloudbeaver.service.security/src/io/cloudbeaver/service/security/db/CBDatabase.java) | 管理库初始化和连接池。备份要覆盖工作区、配置与必要密钥，不能仅保留安装包 |

## 三条关键路径

**1. 新建连接时看见哪些驱动。** [driverList.gql](../webapp/packages/core-sdk/src/queries/connections/driverList.gql) → [WebServiceBindingCore](../server/bundles/io.cloudbeaver.server/src/io/cloudbeaver/service/core/WebServiceBindingCore.java) → [WebServiceCore.getDriverList](../server/bundles/io.cloudbeaver.server/src/io/cloudbeaver/service/core/impl/WebServiceCore.java) → [WebDriverRegistry](../server/bundles/io.cloudbeaver.model/src/io/cloudbeaver/registry/WebDriverRegistry.java)。启动或刷新时，注册表对照 `io.cloudbeaver.driver` 的完整 ID，筛选已启用提供者的驱动，并检查库文件。未注册的 ID 不进入列表。发现可用 JAR 时检查可以提前返回，因此已安装标志不能证明所有依赖和 SQL 功能正常。

**2. 建连和查询。** 连接输入处理器通过 [WebDataSourceUtils.getDriverById](../server/bundles/io.cloudbeaver.model/src/io/cloudbeaver/utils/WebDataSourceUtils.java) 将 `providerId:driverId` 解析为驱动，再构造数据源。SQL 请求经 [WebServiceBindingSQL](../server/bundles/io.cloudbeaver.server/src/io/cloudbeaver/service/sql/WebServiceBindingSQL.java) 携带会话、项目和 SQL 上下文，`asyncSqlExecuteQuery` 提交任务，`asyncSqlExecuteResults` 取结果。定位慢查询时应分别测量提交、执行、取数和前端呈现。

![异步查询时序](diagrams/query.svg)

提交时，服务检查连接的脚本执行权限，随后调用 `WebSQLUtils.createAsyncTaskExecuteSqlQuery`。取结果时，服务用当前会话的 `asyncTaskStatus` 查询任务。图中省略等待、轮询和失败分支。排查时先核对会话与任务 ID，再区分提交失败、执行异常和取结果失败。

**3. 服务启动。** [内部安全控制器工厂](../server/bundles/io.cloudbeaver.service.security/src/io/cloudbeaver/service/security/EmbeddedSecurityControllerFactory.java) 创建 CBDatabase，按配置初始化内部数据库。默认 `h2_embedded_v2`，文件位于 `workspace/.data/cb.h2v2.dat.mv.db`。H2 不出现在正式版业务连接列表。旧配置若仍指向 `h2_embedded`，应先用具备旧驱动的版本迁移。

## 驱动变更检查顺序

1. 核对 [Maven 模块](../server/drivers/pom.xml)、[CE 产品组成](../server/features/io.cloudbeaver.product.ce.feature/feature.xml)与[驱动注册](../server/bundles/io.cloudbeaver.resources.drivers.base/plugin.xml)。测试产品另行注册 H2 v2。
2. 对照 [DWS 适配器](../server/bundles/io.cloudbeaver.resources.drivers.base/src/io/cloudbeaver/drivers/dws/DwsDataSourceProvider.java)和[回归用例](../server/test/io.cloudbeaver.test.platform/src/io/cloudbeaver/test/platform/ProductDriversTest.java)。适配器识别华为 PGobject，其他类型交回父类。驱动配置含 `prepareThreshold=0`，当前档案未记录选值依据，调整前先在同版本 DWS 上对照验证。
3. 分别验收向导展示、授权建连和真实元数据。注册表筛选与按 ID 解析走不同路径。如需限制所有建连入口，先明确策略并覆盖已有连接和导入场景。

## 如何定位裁剪问题

| 症状 | 优先检查 |
|---|---|
| 包里有 JAR，向导里没有 | 产品 feature 是否带提供者、完整 ID 和资源目录是否匹配、注册表刷新日志 |
| 向导可见，连接失败 | URL 和端口、认证、驱动依赖、数据库版本与账号权限 |
| 连接成功，展开表或查看类型失败 | 数据库方言、系统视图兼容性、元数据权限。DWS 重点检查复用的 GaussDB 模型 |
| 未连接业务库就启动失败 | 内部 H2 版本、工作区路径、文件权限及旧配置 |

本图描述本地五库发行版的逻辑边界。尚未部署至测试服务器。
