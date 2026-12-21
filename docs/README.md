# CloudBeaver CE 二次开发档案

**2026-12-21 · 五库精简版 · 本地构建已验证，尚未完成真实业务库验收。** 当前面向全新工作区，内部管理库使用 H2 2.1.214。本次未改动原部署或测试服务器。

| 要解决的问题 | 阅读或更新位置 |
|---|---|
| 如何启动前后端、联调与验证 | [二次开发与本地启动](development.md) |
| 请求如何到达数据库，在哪里扩展 | [系统架构与代码导航](architecture.md) · [架构图](diagrams/cloudbeaver.svg) |
| 哪些需求已实现，还缺什么证据 | [二次开发需求台账](requirements.md) |
| REQ-004 当前做到哪里，接下来开发什么 | [整体开发路线](object-groups/roadmap.md) |
| 如何按业务管理函数与存储过程 | [REQ-004 需求规格](object-groups/requirements.md) · [技术设计](object-groups/design.md) · [待评审决策](decisions/0003-object-groups.md) |
| 哪些方案待评审或已采纳，何时重新评估 | [架构决策记录](decisions/README.md) |
| 为什么裁剪，怎样复现和回退 | [五库版变更记录](changes/2026-12-21.md) |
| 体积节省多少，运行性能如何测 | [基线与性能测试方案](performance/README.md) |
| 当前方案的收益、局限和演进条件 | [架构评估](assessment.md) |
| 增加需求、发布、压测时怎么记录 | [维护规范与模板](maintenance.md) |

![系统上下文](diagrams/context.svg)

## 交付与验证

| 变更记录提交 | 本机 ZIP 字节数 | 英文环境平台测试 |
|---|---:|---|
| [dfb511a6](https://github.com/Setup-carlos/cloudbeaver/commit/dfb511a6ba1a2143b05b7697a9edabc24696d6b4) · 五库与 H2 v2 | [78,852,243](https://github.com/Setup-carlos/cloudbeaver/blob/dfb511a6ba1a2143b05b7697a9edabc24696d6b4/docs/evidence/release.sha256) | [353 项](evidence/test-summary.json) |
| [e6320c1a](https://github.com/Setup-carlos/cloudbeaver/commit/e6320c1a0abb9774903aca4113bc82ab7aac8122) · GaussDB 标签和参数解析 | [78,838,246](evidence/release.sha256) | [354 项](evidence/CHG-004/test-summary.json) |

两次交付均使用 `cloudbeaver-five-db.zip`。点击字节数查看对应校验清单，首行是 ZIP 的 SHA-256。提交记录说明何时登记证据，无法据此确定本机打包时的完整工作区状态。测试数按版本分别统计。

[首轮裁剪](https://github.com/Setup-carlos/cloudbeaver/commit/dfb511a6ba1a2143b05b7697a9edabc24696d6b4)涉及 13 个后端文件。[从基点到审计快照的累计差异](https://github.com/Setup-carlos/cloudbeaver/compare/b20821a783cafee69c151c55b83dbe19273e73bb...d13aeef8a3f4820b1b548f82b99a78eddc4eaf99)涉及 15 个不同的后端文件，未修改前端源码。

**下一步** 用授权测试账号完成 PostgreSQL 及真实华为 GaussDB(DWS) 的只读验证。测试环境的 openGauss 只能提供额外兼容性证据。

本目录是该项目的文档入口。后续按需求编号关联变更、验证与评估。源码链接均相对当前仓库解析。
