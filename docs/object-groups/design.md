# REQ-004 · 函数与存储过程业务分组技术设计

2026-12-21 · V1.0 骨架已提交（`12bf55849`、`5995fa16a`、`0d2b91466`），待真实库端到端回归 · [需求规格与验收](requirements.md) · [ADR-0003](../decisions/0003-object-groups.md) · [当前系统架构](../architecture.md)

## 1. 建议方案

新增一个前端功能插件和一个进程内后端模块。前端维护分组视图和操作入口，后端管理分组关系、权限、批量操作和持久化。继续复用 CloudBeaver 的项目、连接、会话、元数据服务及内部存储。无需新增部署单元。

**分组只是对象引用的另一种组织方式。** 保留原生导航树及对象 ID。分组中的叶子节点指向原对象，打开定义等操作仍由现有对象处理器执行。分组增删改只写内部管理存储，业务库不建分组表、不建包、不复制函数定义。

下文采用个人持久化、同一 Schema 混合两类对象、单一主组口径（已于 2026-12-21 采纳，见[决策记录](requirements.md#6-评审决策记录已于-2026-12-21-确认)与 [ADR-0003](../decisions/0003-object-groups.md)）。

## 2. 现有能力与新增职责

| 层次 | 已核对的实现入口 | 建议新增内容 |
|---|---|---|
| 右键菜单 | [NavigationTreeFiltersBootstrap](../../webapp/packages/plugin-navigation-tree-filters/src/NavigationTreeFiltersBootstrap.ts) 使用 MenuService 注册上下文动作 | 新插件按驱动、节点类型和权限展示分组操作，避免硬编码中文目录名 |
| 选择与节点 | [getNodesFromContext](../../webapp/packages/core-navigation-tree/src/NodesManager/getNodesFromContext.ts)、[NavTreeResource](../../webapp/packages/core-navigation-tree/src/NodesManager/NavTreeResource.ts) | 复用已公开的选择上下文。管理器单独保存跨页选择，不改变原树父子关系 |
| 对象定义 | [元数据契约](../../server/bundles/io.cloudbeaver.service.metadata/schema/service.metadata.graphqls) 提供 `metadataGetNodeDDL` 和扩展定义接口 | 验证两种驱动对函数、过程和重载的定义完整性，新增受控批量读取及文件组织 |
| 脚本导出 | [ScriptExportService](../../webapp/packages/plugin-script-export/src/ScriptExportService.ts) 提供脚本导出对话框入口 | 复用可用交互，补充递归、清单、重名处理和失败重试 |
| SQL 解析 | [SQL 契约](../../server/bundles/io.cloudbeaver.server/schema/service.sql.graphqls) 的 `sqlParseScript` 返回语句起止位置 | 单独评估过程语言解析能力和隔离编译，不用分句结果代替验证 |
| 管理存储 | [内部库初始化](../../server/bundles/io.cloudbeaver.service.security/src/io/cloudbeaver/service/security/db/CBDatabase.java)、[现有建库与迁移脚本](../../server/bundles/io.cloudbeaver.service.security/db) | 通过现有 `CBDatabase` 连接池以独立 `MODULE_ID = 'CB_OBJGRP'`（受 `CB_SCHEMA_INFO.MODULE_ID VARCHAR(10)` 限制）和专属 `SQLSchemaVersionManager` 严格按 `WHERE MODULE_ID = ?` 管理迁移，不复用 `CBSchemaVersionManager`，不耦合 `CB_CE` 版本号；禁止插件直接打开工作区 H2 文件 |

上述接口是复用候选。尚未验证 CE 是否有可直接插入任意 Schema 虚拟子节点的公共扩展点，也未确认两个驱动的所有过程语言都能取到完整 DDL。

## 3. 模块组织与交互

### 前端

拟新增 `webapp/packages/plugin-object-groups`，在 `src/module.ts` 注册服务和启动逻辑，`src/index.ts` 只暴露需要复用的接口。注册到 CE 产品组合，遵循插件到 core 的依赖方向。界面文案进入本地化文件。

- **入口**。函数、存储过程目录右键打开管理器；选中对象后右键直接移动。先核对公共导出，禁止跨包引用别人的 src。
- **导航**。原始视图始终可用。推荐在 Schema 下显示“业务分组”，混合展示两类对象。若缺少安全扩展点，先在管理器左侧渲染分组树，待评审后补导航入口。不要将分组伪装成可执行数据库 DDL 的真实节点。
- **管理器**。树、候选列表、已选对象和目标组分开维护。切换连接、Schema 或用户时清空选择与旧缓存。列表复用虚拟滚动或分页，避免一次渲染全部行。
- **动作**。分组 ID 和原对象节点 ID 分开传递。解散动作只能调用分组服务。对象查看与编辑先解析到真实节点，再走现有权限与处理器。分组失效时回退原树。

### 后端

拟新增 `server/bundles/io.cloudbeaver.service.objectgroups`，作为已有服务端的 OSGi bundle。按现有惯例注册 GraphQL 绑定、模块依赖和产品 feature。服务内部按职责分为分组及成员管理、对象解析、规则匹配、批量导出和检查。首版只引入已交付能力需要的组件。

GaussDB 的上游模型分别提供函数和过程目录，PostgreSQL 在导航定义中使用 `PostgreProcedure` 条目。服务端按实际例程元数据识别类型，不能依据目录标题或 Java 类名直接断言数据库对象是过程。优先复用模型公开接口，若信息不足，增加限定在目标驱动的只读适配。识别不明确时返回具体原因，禁止误绑。

### 操作链路

1. **展开**。客户端提交项目、连接、数据库与 Schema。服务端校验当前会话并取得可见对象摘要，将摘要与分组关系关联，返回树节点和计数。此时不读取全部函数体。
2. **移动**。客户端提交稳定对象引用、目标组和预期版本。服务端复核作用域、对象可见性与目标，事务内更新归属并递增版本。提交成功后刷新旧组、新组及祖先计数。
3. **打开对象**。通过引用查找当下真实节点，交给现有对象查看器。断连时提示重连；无权或未解析时禁止继续操作。
4. **批量处理**。在发起时固定成员清单，按权限逐项取得最新定义，执行所选导出或检查。任务过程中新增的成员不自动加入本次任务。

## 4. 数据模型与一致性

### 作用域和对象标识

建议分组作用域由当前用户、项目、连接、数据库及 Schema 共同确定。用户从服务端会话取得。混合分组时，对象类型属于成员标识，不属于分组范围。跨连接、跨 Schema 移动首版不开放。

对象键使用结构化字段组合：包名（无包为空）、对象类型（`prokind`）、原始对象名、以及**仅从 `proargtypes` 按声明顺序解析**的输入参数类型（经 `pg_type` + `pg_namespace` 规范化为带 Schema 的类型名，保留引号标识符的大小写，区分数组和自定义类型）。**不得直接使用 `pg_get_function_identity_arguments(oid)`**：PoC-02 实测 **PostgreSQL 17.12 与 openGauss 6.0.3 两库**的返回值均包含参数名和 `OUT` 参数，改参数名或 `OUT` 参数名会导致断绑。纯 `IN` 函数出现 `proallargtypes` / `proargmodes` 为 `NULL` 时按全 `IN` 处理。通过驱动继续确认 `INOUT`、`VARIADIC` 和 `OUT` 的签名边界。示例中的 `fn_price(integer)` 与 `fn_price(numeric)` 是两个成员。

原生 OID 或导航节点路径只能辅助定位。遇到改名、签名变化、对象重建或多个候选时提示核对；不依据同名自动恢复旧绑定。切换连接目标后重新确认作用域。元数据不完整、暂时断连或权限不足不触发自动清理。

### 逻辑表草案

| 表 | 主要字段 | 约束与用途 |
|---|---|---|
| `CB_OBJECT_GROUP` | group_id、owner_id、project_id、connection_id、catalog_name、schema_name、parent_id、name、description、sort_order、revision | 每个作用域可用一个隐藏根组存放版本。父子必须同域，同级名称唯一，拒绝循环 |
| `CB_OBJECT_GROUP_MEMBER` | scope_id、object_key、object_type、object_name、identity_args、group_id、assign_type、rule_id | 以作用域根组 ID 和对象键唯一定位。手动移动标记 MANUAL，自动分配标记 AUTO；手动排除以 EXCLUDED 和空 group_id 表示，EXCLUDED 记录的对象仍在「未分组」集合中可见，仅禁止规则重新匹配，从未分配的对象不写记录 |
| `CB_OBJECT_GROUP_RULE` | rule_id、scope_id、priority、match_kind、pattern、target_group_id、enabled | 目标必须同域。指定组规则引用稳定 ID，组改名不影响规则。取段生成新组时在预览中确定父组和名称 |

`scope_id` 指向该范围的隐藏根组。未分组是可见对象集合减去有效分配的集合，无需给每个未分类对象预建记录。隐藏根组和“未分组”均禁止重命名、移动和解散。未启用规则时可推迟创建规则表。具体实现表 `CB_GROUP_SCOPE` / `CB_OBJECT_GROUP` / `CB_OBJECT_GROUP_MEMBER` 中，自引用父子外键与成员外键均须声明 `ON DELETE CASCADE`，确保删除 `CB_USER` 或作用域时不会触发 `23503` 外键冲突（已于 2026-12-21 在 H2 2.1.214 实测通过）。

### 写入和冲突

- 修改组、移动成员、应用规则在内部库事务中完成。统一校验根组 revision，过期则返回冲突，提示重载。revision 覆盖组与成员两类写入，成员移动同样递增根组 revision，否则并发移动同一对象无法检测。避免并发移动产生环或重复成员。
- 新建并移入共用事务。提交前对完整选择集去重并验证，失败时返回受影响的条目，不保留半成品空组。
- 解散组先预览直属成员、直接子组和关联规则。直属成员上移，回到未分组时保留手动排除；子组整体提升后重跑环检测，避免中间组解散使父组落入自身后代，重名先由用户处理。指向已解散组的规则停用，避免自动重建。
- 不在内部数据库事务中等待远端批量 DDL 读取。业务库中的对象可能随时变化，后续操作必须重新解析和鉴权。

## 5. 接口设计草案

所有名称均为提案。沿用项目 GraphQL 约定，ID 字段使用 `ID`，入参以 `Id` 结尾，新增公开字段标注 `@since`。输入中的作用域不得代替权限检查。服务端以 object_key 通过元数据可见性接口重新解析当下对象并二次鉴权，复用 `metadataGetNodeDDL` 的对象解析。操作放在 core-sdk 的 .gql 文件中，按项目脚本生成客户端。

| 操作 | 核心输入 | 输出及关键行为 |
|---|---|---|
| `objectGroupsList` | 作用域、父组 ID | 当前可见分组、计数、revision |
| `objectGroupsCandidates` | 作用域、筛选、游标、页长 | 例程摘要、签名、当前分组、命中数、下一页 |
| `objectGroupsSaveGroup` | 作用域、可选 groupId、parentId、名称、说明、排序、预期版本 | 创建、重命名或移动后的分组与新版本 |
| `objectGroupsMoveMembers` | 选择集、目标 groupId 或新组信息、预期版本 | 移动数、未变化数、新版本。移出操作明确指定，避免空目标误操作 |
| `objectGroupsDissolve` | groupId、预期版本、是否确认 | 影响预览或解散结果，不提供删除真实对象的参数 |
| `objectGroupsSaveRule` | 匹配方式、模式、优先级、目标、启用状态 | 规则和版本；规则维护包含停用及删除 |
| `objectGroupsPreviewRules` / `objectGroupsApplyRules` | 作用域、规则集、预览版本 | 分配差异、冲突、未匹配项；Apply 校验预览版本与作用域 revision，过期拒绝并重预览 |
| `objectGroupsExport` / `objectGroupsValidate` | 选择集、递归选项、格式或检查级别 | 任务 ID，复用可用的异步进度、取消、结果下载能力 |

选择集可以是显式对象键列表，也可以是服务端保存的筛选结果快照加排除项。跨页全选需绑定用户、作用域、筛选条件和版本，令牌短期有效。预览过期或目标数量变化时重新确认，避免把新出现的对象一并移走。

## 6. 自动规则、导出和检查

**规则匹配**。依次排除无权访问对象、手动锁定项和手动排除项，再按优先级及稳定规则 ID 排序，首条命中生效。未命中保持原归属。预览只展示差异；相同输入与规则重跑结果一致。配置正则时限制长度和计算时间，不允许将用户输入直接拼接成 SQL。

**导出**。组内成员与子组合并后按对象键去重，限定读取并发，逐项复核权限。按组路径、类型、名称、签名稳定排序。保留原始定义、引号和过程体分隔符，禁止简单按分号切割。目录与文件名过滤路径分隔符、保留名和路径穿越字符，重载名称冲突追加签名摘要。ZIP 中的 `manifest.json` 记录对象键、相对路径、状态与脱敏失败原因。合并顺序不承诺满足所有部署依赖。

**检查**。静态检查只对受支持的方言和过程语言给出结论。依赖检查使用可见元数据，动态 SQL 或权限不足标为无法验证。隔离编译必须使用单独配置、确认与源库隔离的受控环境，使用最小权限并设置超时和清理策略。隔离判据待定：独立实例或独立 database，服务端比对连接目标，不信任用户自述；同实例 database 若可经 dblink 或外部表访问源库，仍视为未隔离。若只有原连接、不能确认隔离或缺失所需依赖，拒绝执行并说明原因。禁止向原库提交定义替换语句，也不调用业务函数来验证编译。

**结果保护**。任务创建、查询、取消和下载都验证所属用户及项目。权限撤销后不得继续提供结果。脚本临时文件到期清理；权限撤销或任务取消时立即删除已生成的结果文件，不等待到期。日志只记任务标识、数量、耗时和脱敏错误。分组表不保存数据库口令和函数正文。

## 7. 验证与上线顺序

| 阶段 | 关键验证 | 交付条件 |
|---|---|---|
| 可行性验证 | 两库分别核对例程类型、重载签名、节点定位和完整 DDL。验证右键上下文与原树扩展点 | 对差异有明确的兼容方案，未证实的能力标明限制 |
| V1.0 | 分组层级、筛选、多选、事务、重启恢复和权限隔离 | 通过 AC-01、02 的分组部分、03、05、08、09，业务库无分组写入 |
| V1.1 | 规则预览、重跑、递归导出、重载命名及失败重试 | 通过 AC-02 的导出部分、04、06 |
| V1.2～1.3 | 分别验证静态检查、依赖和隔离编译 | 通过 AC-07，报告真实说明检查级别 |

性能对照参照[项目性能方案](../performance/README.md)。建议构造 100、1,000、5,000 个对象的数据集，对比分组关闭和开启时的展开耗时、筛选 P95、批量移动耗时、请求数、内存与 SQL 数量。禁止每次展开都逐个获取定义。性能阈值待基线测试后确定。

上线前验证全新管理库与存量管理库升级。采用可关闭的插件入口，出错时回到原生导航。回退应用版本时保留新增管理数据，先核对旧版本对管理库版本的兼容性，必要时恢复同一时点的备份。任何回退均不修改业务库对象。
