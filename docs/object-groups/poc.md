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
