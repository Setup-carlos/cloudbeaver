# 二次开发与本地启动

[文档首页](README.md) · [系统架构](architecture.md) · [需求台账](requirements.md) · [维护规范](maintenance.md)

适用于 Windows PowerShell。下列终端均从 CloudBeaver 仓库根目录打开。**首次使用先完成下方「首次准备」，之后每天只需启动两个终端。** 示例将五库版放在 Git 忽略的 `deploy/build/dev/cloudbeaver`，独立于原来的 `deploy/cloudbeaver`。

## 每日启动

### 终端 A · 后端

```powershell
Set-Location .\deploy\build\dev\cloudbeaver -ErrorAction Stop
$env:workspacePath = 'workspace'
$env:CLOUDBEAVER_WEB_SERVER_PORT = '8978'
.\run-cloudbeaver-server.bat
```

保持窗口运行。启动脚本按当前目录解析 `server`、`conf` 和 `workspace`。如使用已有工作区，先确认它采用 H2 v2。不要让两个进程同时打开同一工作区。

### 终端 B · 前端

```powershell
Invoke-RestMethod 'http://127.0.0.1:8978/status' -ErrorAction Stop
Set-Location .\webapp\packages\product-default -ErrorAction Stop
$env:server = 'http://127.0.0.1:8978'
pnpm dev
```

等 Vite 输出就绪后，浏览器打开 **[http://localhost:8080](http://localhost:8080)**。首次进入按向导初始化本地实例。开发时访问 8080，8978 提供后端 API。只改前端且已有兼容后端时，可跳过终端 A，将 `$env:server` 指向该服务根地址，不追加 `/api/gql`。

[启动脚本](../webapp/packages/product-default/package.json) 会先生成 SDK 和编译 TypeScript，再启动 Vite 与 GraphQL 文件监听。[代理配置](../webapp/packages/product-base/src/baseConfigurationPlugin.ts) 从环境变量 `server` 读取目标，修改后要重启前端。结束时在两个终端分别按 Ctrl+C，等待 Java 退出后再操作工作区。

### 联调自检 · 可选第三个终端

```powershell
$query = @{ query = '{ driverList { id enabled driverInstalled } }' } | ConvertTo-Json
$result = Invoke-RestMethod -Uri 'http://localhost:8080/api/gql' -Method Post -ContentType 'application/json' -Body $query
if ($result.errors) { throw ($result.errors.message -join ', ') }
$result.data.driverList | Format-Table id, enabled, driverInstalled
```

全新五库版默认应只返回 `dws:dws-jdbc`、`postgresql:postgres-jdbc`、`mysql:mysql8`、`dameng:dameng` 和 `oracle:oracle_thin`，两个布尔值均为真。H2 只供内部使用。若实例限制匿名访问，请登录后在浏览器网络面板核对同一请求。驱动可见性和真实数据库连接需分别验收。

## 首次准备

### 前端依赖

Node 版本依照 [前端 CI](../.github/workflows/frontend-build.yml)，pnpm 依照 [packageManager](../webapp/package.json)。Java 版本参见 [后端 CI](../.github/workflows/backend-build.yml)。先检查工具，再安装锁文件中的依赖。

```powershell
java -version
node --version
corepack enable pnpm
Push-Location .\webapp
pnpm --version
pnpm install --frozen-lockfile
Pop-Location
```

### 后端准备 · 两条路径任选其一

**路径 A · 已有本地五库 ZIP，适合前端开发。** ZIP 是本机构建产物，Git 克隆不包含该文件。以下命令仅适用于[清单](evidence/release.sha256)对应的版本。

```powershell
$zip = '.\deploy\build\cloudbeaver-five-db.zip'
$expected = ((Get-Content .\docs\evidence\release.sha256 -First 1) -split '\s+')[0]
if ((Get-FileHash $zip -Algorithm SHA256 -ErrorAction Stop).Hash -ne $expected) { throw 'ZIP 校验失败' }
if (Test-Path .\deploy\build\dev) { throw '开发目录已存在，请先检查工作区' }
Expand-Archive -LiteralPath $zip -DestinationPath .\deploy\build\dev -ErrorAction Stop
```

**路径 B · 从源码构建，适合后端开发或没有 ZIP 时。** 按 [聚合 POM](../server/product/aggregate/pom.xml) 在仓库同级准备兼容的 `dbeaver-common`、`datadam-api`、`dbeaver`。使用独立、干净的构建环境，确认 `deploy/drivers` 中没有旧版本的驱动残留。

```powershell
$ErrorActionPreference = 'Stop'
$mvn = (Resolve-Path ..\dbeaver-common\mvnw.cmd).Path
& $mvn -B -ntp -f server/product/aggregate verify -Dheadless-platform "-DdebugArgs=-Duser.language=en -Duser.country=US"
if ($LASTEXITCODE) { throw '后端构建或测试失败' }

$dev = Join-Path $PWD 'deploy/build/dev/cloudbeaver'
if (Test-Path $dev) { throw '目标目录已存在，请保留原工作区，改用新目录组装' }
New-Item -ItemType Directory -Path "$dev/conf","$dev/workspace","$dev/web" | Out-Null
Copy-Item -Recurse server/product/web-server/target/products/io.cloudbeaver.product/all/all/all "$dev/server"
Copy-Item -Recurse deploy/drivers "$dev/drivers"
Copy-Item deploy/scripts/* $dev
Copy-Item config/core/* "$dev/conf"
Copy-Item config/GlobalConfiguration/.dbeaver/data-sources.json "$dev/conf/initial-data-sources.conf"
& $mvn -f apps/config-generator compile exec:java "-Dconfig.output=$dev/conf/cloudbeaver.conf"
if ($LASTEXITCODE) { throw '配置生成失败' }
```

路径 B 通过 Vite 提供页面，`web` 目录初始为空。Java 改动后重新构建并组装到新的空目录，再从新目录启动；需要保留数据时先停服并备份工作区与配置。只运行 Maven 不会更新已经解压的 ZIP 实例。**不要在存放唯一工作区的环境直接运行 [deploy/build.bat](../deploy/build.bat)**，该脚本会清理 `deploy/cloudbeaver` 和 `deploy/drivers`。

## 一次需求的开发流程

1. 在[需求台账](requirements.md)记录目标和验收条件。用 `git status -sb` 确认分支和已有改动，按[架构导航](architecture.md)定位所属模块。
2. 启动前后端，复现现状。前端修改所属插件，后端修改对应服务。GraphQL 契约变化后从 `webapp` 运行 `pnpm --filter @cloudbeaver/core-sdk gql:gen`，不要手改生成的 `sdk.ts`。
3. 补充回归测试。后端运行路径 B 的 `verify`。前端先检查受影响包已有脚本，执行相应 lint 和 test。跨包或产品组成变化时，从 `webapp` 依次运行以下命令，并验证受影响页面和接口。

```powershell
pnpm lint
pnpm format:check
pnpm test
pnpm validate-dependencies
pnpm --filter @cloudbeaver/product-default bundle
```

4. 按[维护规范](maintenance.md)更新变更、验收结果与未验证项。重要取舍补充 [ADR](decisions/README.md)。提交前检查 `git diff --check`、`git diff --cached --stat` 和 `git diff --cached --check`，只提交本次范围内的源码、测试及文档。

## 常见问题

| 现象 | 排查顺序 |
|---|---|
| 前端启动时提示 8080 被占用 | Vite 启用了 strictPort。运行 `Get-NetTCPConnection -LocalPort 8080 -State Listen` 确认占用者 |
| 页面能打开但 API 请求失败 | 先查 8978 的 /status，再检查终端 B 的 `$env:server` 和 8080 的 /api/gql。改后端端口时同步修改两端和自检地址 |
| 仍显示旧驱动或后端改动不生效 | 检查实际启动目录、代理目标和产品插件，核对是否仍在运行旧包 |
| 编辑器提示 SDK 缺失 | 确认依赖安装完成，检查 [codegen 配置](../webapp/packages/core-sdk/codegen.ts) 引用的后端 schema 和生成日志 |

更多前端选项见 [webapp 开发说明](../webapp/readme.md)。修改启动参数、配置路径或常用脚本时同步更新本页。
