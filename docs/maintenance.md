# 后续维护规范

[首页](README.md) · 本项目所有二次开发记录统一放在 `docs/`。采用 Markdown 台账与按日期归档的专题记录。

| 时点 | 应更新的文件 | 完成条件 |
|---|---|---|
| 需求提出或范围改变 | [requirements.md](requirements.md) | 新增 REQ 编号，写明目标、排除项、可验证结果、状态和依赖 |
| 重要设计决策或实现落地 | `changes/YYYY-MM-DD.md`、[架构](architecture.md)、[评估](assessment.md) | 关联 REQ、影响范围、备选方案、取舍、兼容与回退，记录提交与验证证据 |
| REQ-004 阶段完成、受阻或进入下一阶段 | [整体开发路线](object-groups/roadmap.md) | 同步阶段状态、下一步、固定提交证据及未验证边界 |
| 性能验证 | [performance/README.md](performance/README.md) 和单次报告 | 指明环境、样本、指标定义、对照和限制；未测项显式保留 |
| 发布或回滚 | [首页](README.md)、相应变更记录、`evidence/` | 标明构建、测试、部署分别完成到哪一步，记录制品校验值和遗留问题 |

架构取舍写入 [ADR 索引](decisions/README.md)，每项决策单独编号。变更已采纳的决策时新增记录，注明替代关系。

编号按类别递增。保留历史结论，修正时追加日期与原因。重复测试新建报告并关联旧报告。后续证据按变更编号分目录存放，勿覆盖既有基线。禁止归档密码、令牌、真实业务查询结果或未经脱敏的工作区。

## 变更记录模板

```markdown
# YYYY-MM-DD · CHG-NNN · 标题
- 需求与状态：REQ-NNN，已设计 / 已实现 / 已验证 / 已发布 / 已回退
- 背景与边界：要解决什么，哪些行为保持不变
- 决策：可选方案、选择理由、适用条件
- 实现：仓库、分支、提交、涉及模块、接口、配置与数据影响
- 迁移与回退：前置检查、备份、切换、失败条件和恢复验证
- 证据：构建命令、测试结果、性能报告、制品哈希与位置
- 未验证项：风险、下一步、负责人
```

## 更新架构图

运行边界或调用链变化时，先修改 [图源](diagrams/candidate.json) 内的组件、关系和源码说明，再从仓库根目录执行下列命令生成 HTML 与 SVG。保留图源，避免手改生成文件。

```powershell
Set-Location docs/diagrams
$bin = "$HOME/.codex/skills/archify/bin"
node "$bin/archify.mjs" finalize architecture candidate.json cloudbeaver.html --quality standard --json
node "$bin/export-svg.mjs" cloudbeaver.html cloudbeaver.svg light
```

项目文档与对应源码同步提交。交互 HTML、生成日志和安装包保存在仓库之外或本地忽略目录。

上述命令仅生成 `cloudbeaver.svg`。系统上下文、运行容器和查询时序分别使用 [context.svg](diagrams/context.svg)、[containers.svg](diagrams/containers.svg) 和 [query.svg](diagrams/query.svg) 作为独立源文件。修改后在窄屏与桌面检查文字、箭头及深浅背景下的可读性。

## 提交与发布验收

在仓库根目录运行 `python docs/check_docs.py`（Python 3.9+），再运行 `git diff --cached --check`。前者检查本地 Markdown 行内链接的目标路径、SVG XML 和图源标签，后者检查暂存差异。页面锚点、外链和图示语义需人工核对。

| 验收环节 | 应保留的证据 | 未通过时 |
|---|---|---|
| 源码 | 四个仓库各自的完整 HEAD 和工作区状态，JDK、构建命令、语言环境 | 有本地修改时记录差异来源，标明复现限制 |
| 制品 | 同一 CHG 目录下的 ZIP 文件名、字节数、SHA-256、依赖清单、测试摘要 | 校验不符时停止分发，保留上一版证据 |
| 功能 | 空工作区启动、五个驱动 ID、[逐库验收](requirements.md)与中文环境复测 | 按库登记通过、失败或未测，注明影响范围 |
| 恢复 | 在副本上复核登录、权限、连接和项目文件 | 恢复未验证时保留旧实例及匹配备份，暂缓替换 |

每轮复测在变更目录内使用新文件名。发布时同步更新首页的证据链接。记录测试执行者、日期、环境和未测项，禁止把历史测试记作本轮执行。
