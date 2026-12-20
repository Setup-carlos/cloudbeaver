# 后续维护规范

[首页](README.md) · 本项目所有二次开发记录统一放在 `docs/`。采用 Markdown 台账与按日期归档的专题记录。

| 时点 | 应更新的文件 | 完成条件 |
|---|---|---|
| 需求提出或范围改变 | [requirements.md](requirements.md) | 新增 REQ 编号，写明目标、排除项、可验证结果、状态和依赖 |
| 重要设计决策或实现落地 | `changes/YYYY-MM-DD.md`、[架构](architecture.md)、[评估](assessment.md) | 关联 REQ、影响范围、备选方案、取舍、兼容与回退，记录提交与验证证据 |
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
