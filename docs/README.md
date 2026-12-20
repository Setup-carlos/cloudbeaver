# CloudBeaver CE 二次开发档案

**2026-12-21 · 五库精简版 · 本地构建已验证，尚未完成真实业务库验收。** 当前面向全新工作区，内部管理库使用 H2 2.1.214。本次未改动原部署或测试服务器。

| 要解决的问题 | 阅读或更新位置 |
|---|---|
| 如何启动前后端、联调与验证 | [二次开发与本地启动](development.md) |
| 请求如何到达数据库，在哪里扩展 | [系统架构与代码导航](architecture.md) · [架构图](diagrams/cloudbeaver.svg) |
| 哪些需求已实现，还缺什么证据 | [二次开发需求台账](requirements.md) |
| 如何按业务管理函数与存储过程 | [REQ-004 需求规格](object-groups/requirements.md) · [技术设计](object-groups/design.md) · [待评审决策](decisions/0003-object-groups.md) |
| 哪些方案待评审或已采纳，何时重新评估 | [架构决策记录](decisions/README.md) |
| 为什么裁剪，怎样复现和回退 | [五库版变更记录](changes/2026-12-21.md) |
| 体积节省多少，运行性能如何测 | [基线与性能测试方案](performance/README.md) |
| 当前方案的收益、局限和演进条件 | [架构评估](assessment.md) |
| 增加需求、发布、压测时怎么记录 | [维护规范与模板](maintenance.md) |

![五库版运行架构](diagrams/cloudbeaver.svg)

浏览器经 GraphQL 操作数据库。业务连接走各自的 JDBC，内部 H2 负责服务管理数据。驱动列表控制可见范围，权限仍需要单独验证。

## 当前交付

- 精简包 `cloudbeaver-five-db.zip` 为本机生成物，78,838,246 字节。文件名可复用，核对版本请用 [SHA-256 清单](evidence/release.sha256)。
- 分支 `dev_1220`，基点 `b20821a78`。裁剪涉及 13 个后端文件，源码与文档一同纳入版本管理。
- **下一步** 用授权测试账号完成 PostgreSQL 及真实华为 GaussDB(DWS) 的只读验证。测试环境的 openGauss 只能提供额外兼容性证据。

本目录是该项目的文档入口。后续按需求编号关联变更、验证与评估。源码链接均相对当前仓库解析。
