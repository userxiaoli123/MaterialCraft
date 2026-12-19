# MaterialCraft · 素材制作网站

在项目根目录执行 `docker compose up --build`，待四个服务就绪后打开 [MaterialCraft](http://localhost:3000)。首次使用无需配置密钥。进入「旅行明信片」，从 [examples/uploads](examples/uploads) 选择两张图片，提交后可以继续浏览、再次制作或查看记录。默认七步各延时 3 秒，另计排队、读图、合成与写盘耗时。

网站以 Java 和 MySQL 执行持久化任务，使用 Java2D 按模板合成实际上传的图片。原图和成品保存在独立文件卷。验收结果及未验证项见[验收记录](docs/Acceptance.md)。

本轮功能验收提交为 `583aa8e`，包含后端提交 `5a8bfb6`。后续交付说明与测试记录随源码包提供。

## 登录和下载

打开 [登录页](http://localhost:3000/login)，点击演示账号卡片填入账号密码，然后点「登录」。也可注册私人账号，或保留访客身份直接制作。

| 演示用户 | 账号 | 公开演示密码 |
| --- | --- | --- |
| 林溪 | `demo01` | `CraftDemo01` |
| 陆遥 | `demo02` | `CraftDemo02` |

两个账号的记录相互隔离。**同一演示账号的所有使用者都可查看和下载该账号的作品，请勿上传私人照片。** 正式私有服务应设置 `DEMO_ACCOUNTS=false` 和 `DEMO_ENABLED=false`。私人账号使用独立身份，密码只保存带随机盐的 PBKDF2 摘要。登录会话有效期 12 小时，退出时服务端立即撤销该会话。访客历史留在原档案。

在「个人主页」查看账号、加入时间及全部任务统计。任务卡可展开「制作流程」，查看排队、每个阶段的开始时间、实际用时以及终态。成功后点击缩略图预览或点「下载」保存 1200 × 1500 JPEG。勾选成品后点「批量下载 ZIP」，每批 1–20 张，成品文件总量上限 64 MiB。全选只覆盖已加载的成品，超过上限时选前 20 张。

## 文档导航

| 阅读目的 | 文件 |
| --- | --- |
| 确定要做什么、页面如何反馈、哪些功能不在范围内 | [Requirements.md](Requirements.md) |
| 按顺序开发，理解后台执行、并发、前端状态与恢复 | [Development.md](docs/Development.md) |
| 核对各模块的权限、流转、故障与容量限制 | [Engineering.md](docs/Engineering.md) |
| 对齐请求、响应、错误码和演示参数 | [API.md](docs/API.md) |
| 准备 MySQL、事务、模拟数据和文件存储 | [Database.md](docs/Database.md) |
| 按 R-01 至 R-14 检查源码与运行效果 | [Acceptance.md](docs/Acceptance.md) |
| 准备 CI、容器、部署、回滚和最终提交 | [Delivery.md](docs/Delivery.md) |
| 部署到已有 Caddy 的服务器 | [deploy/README.md](deploy/README.md) |

## 1. 技术版本与目录

| 子系统 | 本次验证版本 | 依赖与构建入口 |
| --- | --- | --- |
| Web | Node.js 22.24.0、Next.js 16.5.3 App Router、React 19.2.9、TypeScript 5.9.3、npm 10、原生 CSS | frontend/package.json、package-lock.json、Dockerfile |
| Java API 与执行器 | Java 21、Spring Boot 3.5.16、MyBatis Spring Boot Starter 3.0.5、Maven 3.9.16 | backend/pom.xml、Dockerfile |
| 数据与限流 | MySQL 8.4.13、MyBatis、Redis 7.4、服务端本地卷 | compose.yaml、数据库初始化目录 |
| 检查与交付 | ESLint 9.39.5、Vitest 4.1.12、React Testing Library 16.3.3、JUnit 5、GitHub Actions、Docker Compose 2.40.3 | 前后端依赖、CI 工作流、Compose 配置 |

版本选择参考 [Next.js 安装要求](https://nextjs.org/docs/app/getting-started/installation)、[Next.js 16 与 React](https://nextjs.org/blog/next-16)、[Spring Boot 3.5 系统要求](https://docs.spring.io/spring-boot/3.5/system-requirements.html)和 [MyBatis Starter 兼容表](https://mybatis.org/spring-boot-starter/mybatis-spring-boot-autoconfigure/)。镜像使用系列标签，重新拉取时补丁版本可能变化。

主要文件如下。

```text
frontend/
  src/app/                     路由、页面和布局
  src/features/                身份、模板、上传、任务及测试
  src/pages/api/v1/            同源 API 代理与客户端来源注入
  src/lib/api.ts               API 类型与请求封装
  package.json
  package-lock.json
  Dockerfile
backend/
  src/main/java/               Java Web、服务、Mapper、执行器
  src/main/resources/upgrade.sql  启动时升级旧库并初始化账号
  src/main/resources/demo/     covers、samples
  src/test/                    JUnit 与 MySQL 集成测试
  pom.xml
  Dockerfile
database/init/
  01-schema.sql
  02-seed.sql
examples/uploads/              演示用 JPEG 和 PNG
verification/                 可选 Chromium 联调脚本
deploy/                       服务器部署脚本与 Caddy 配置模板
.github/workflows/ci.yml
.env.example
.env.production.example
compose.yaml
compose.prod.yaml
```

## 2. 容器构建、测试与启动约定

在项目根目录通过 Compose 操作。应用脚本仅在容器内执行。首次构建需要获取基础镜像和依赖，运行时素材来自本地。

| 目的 | 命令 |
| --- | --- |
| 构建并启动四项服务和初始化数据 | `docker compose up --build` |
| 仅构建应用 | `docker compose build web api` |
| 安装前端依赖、lint、类型检查、测试、构建 | `docker compose --profile checks run --build --rm web-check` |
| 启动隔离测试库，执行 Java 测试与打包 | `docker compose --profile checks run --build --rm api-check` |
| 查看就绪状态和日志 | `docker compose ps`、`docker compose logs --tail=100 mysql redis api web` |
| 停止并保留数据 | `docker compose --profile checks down` |

检查服务封装完整步骤，具体 npm、Maven 命令和 CI 触发方式见[工程交付](docs/Delivery.md)。镜像构建默认通过 [backend/settings.xml](backend/settings.xml) 和 [frontend/.npmrc](frontend/.npmrc) 使用腾讯云 Maven 与 npm 镜像，其他网络环境可直接替换这两个文件。浏览器打开 `http://localhost:3000`，同源 `/api/v1` 由 web 代理至 `http://api:8080/api/v1`。Java 通过 Compose 内部网络连接 `jdbc:mysql://mysql:3306/materialcraft`。浏览器不使用容器服务名。 访问地址请使用 localhost，切换为其他域名或端口时同步设置 TRUSTED_ORIGIN。

### 非敏感配置示例

| 配置项 | 本地示例值 | 使用方 |
| --- | --- | --- |
| WEB_PORT | 3000 | web 宿主机入口 |
| TRUSTED_ORIGIN | http://localhost:3000 | Java 写请求的精确来源，跟随外部访问地址调整 |
| COOKIE_SECURE | false | 仅限本机 HTTP 演示，HTTPS 环境必须开启 |
| ACTIVE_LIMIT_PER_USER / ACTIVE_LIMIT_GLOBAL | 8 / 64 | Java 按用户及全局限制排队加运行中的任务数 |
| API_INTERNAL_ORIGIN | http://api:8080 | web 运行时 HTTP 上游地址 |
| MYSQL_DATABASE / MYSQL_USER | materialcraft / material_app | MySQL 初始化、Java 数据源 |
| MYSQL_PASSWORD | demo_app_only | MySQL 应用账号和 Java 数据源 |
| MYSQL_ROOT_PASSWORD | demo_root_only | 仅 MySQL 首次初始化 |
| SPRING_DATASOURCE_URL | jdbc:mysql://mysql:3306/materialcraft | Java，库名须与 MYSQL_DATABASE 同步 |
| STORAGE_ROOT | /data/materialcraft | Java 上传与结果的命名卷挂载点 |
| DEMO_ACCOUNTS | true | 允许两个公开演示账号登录和使用既有会话 |
| DEMO_ENABLED | true | Java 是否接受每项任务的演示参数 |
| DEMO_STEP_MS | 3000 | Java 每步默认模拟耗时，范围 0–30000 |

Compose 将应用账号与密码分别映射到 `SPRING_DATASOURCE_USERNAME`、`SPRING_DATASOURCE_PASSWORD`。Compose 自带本机演示默认值，允许用本地环境文件覆盖。示例均非真实凭据。

**初始化**　首装空卷按文件名依次建表、写入 3 类 6 个模板。每个模板准备同 ID 的 JPG 封面与结果样图。examples/uploads 包含 3 张合规图片，含 PNG 和 JPEG。首位访客创建独立身份，初始历史为空。再次启动保留 MySQL 和素材卷。Java 启动会执行 [upgrade.sql](backend/src/main/resources/upgrade.sql) 升级旧卷并建立账号和会话表，升级前先备份数据库与文件卷，详见[数据设计](docs/Database.md)和 [MySQL 容器说明](https://dev.mysql.com/doc/refman/8.4/en/docker-mysql-more-topics.html)。

### Redis 接口限流

独立 Redis 7.4 仅在容器网络内使用，未映射宿主端口，api-check 使用 redis-test。Java 按客户端 IP、HTTP 方法和 Spring 路由模板分别计数，不按具体任务 ID 或查询参数拆分。窗口由首次请求开启，默认 60 秒，使用 Redis Lua 原子递增和过期。HEAD 与 GET 共享额度，同一出口 IP 下的多个用户共享同一接口额度。

| 环境变量 | 默认值 | 用途 |
| --- | ---: | --- |
| RATE_TRUSTED_PROXY | web | API 只信任与该主机名或地址匹配的直连上游传入客户端 IP |
| RATE_WINDOW_SECONDS | 60 | 窗口秒数 |
| RATE_IDENTITIES | 10 | 创建访客、登录、注册、批量下载分别计数 |
| RATE_UPLOAD | 30 | POST /assets |
| RATE_SUBMIT | 20 | POST /tasks |
| RATE_POLL | 1200 | GET /tasks/{id} |
| RATE_DEFAULT | 120 | 其他业务接口，每个路由独立 |

修改 .env 后执行 `docker compose up -d api`。Next.js 代理只转发白名单业务头，移除客户端伪造的 `X-Forwarded-For` 和 `X-MC-Client-IP`，再以 TCP 连接源地址写入 `X-MC-Client-IP`。Java 仅当直连对端与 `RATE_TRUSTED_PROXY` 匹配时才采用该值，否则按对端地址计数。

超过额度返回 429 `RATE_LIMITED`、`X-RateLimit-Limit` 和剩余等待秒数，拒绝请求不会延长窗口。Redis 不可用或超时时业务接口返回 503 `SERVICE_UNAVAILABLE`，`/internal/ready` 同时报告未就绪，已受理任务仍由 MySQL 队列继续处理。Redis 不持久化计数，重启后窗口清零。若前置额外代理或 NAT，限流可能看到统一出口地址，需在可信入口处显式配置来源传递。

## 3. 接口、状态与身份

以下路径相对于 `/api/v1`。完整报文、私有资源读取和错误处理见 [API 契约](docs/API.md)。

| 调用 | 关键字段 |
| --- | --- |
| POST /identities、GET /me | 以 X-Profile 选档案，创建时设置 HttpOnly Cookie，返回 id、expiresAt。其余私有接口同时校验 X-Expected-User |
| POST /auth/login、/auth/register、/auth/logout | 登录和注册提交 username、password，返回身份并设置 Cookie。退出注销当前会话 |
| GET /profile | joinedAt、total、active、succeeded、failed，当前身份的全量统计 |
| GET /categories | items 中每项包含分类 id 和 name |
| GET /templates | 可按 categoryId 筛选，items 中每项包含模板 id、title、coverUrl、requiredImageCount 等 |
| GET /templates/{id}、GET /covers/{id} | 详情含 description、acceptedMimeTypes、maxFileSizeBytes，封面接口返回图片 |
| POST /assets | multipart 上传 templateId、file，返回 id、mimeType、sizeBytes 与 templateId |
| POST /tasks | Idempotency-Key、templateId 和按位置排列的 assetIds，新建 202，同键同内容重放 200，返回 Task |
| GET /tasks、GET /tasks/{id} | 按 limit 和 cursor 读取 items、nextCursor，首页另含 activeItems。单项含 id、status、stage、version、createdAt、resultUrl、failure 等 |
| GET /tasks/{id}/events | 读取当前任务事件，按 version 排序 |
| GET /tasks/{id}/result | 当前身份成功任务的图片二进制，支持 ?download=true |
| POST /tasks/archive | taskIds 数组，整批校验通过后按所选顺序返回 ZIP |

Java 在事务中保存任务后立即返回。后台单线程领取 QUEUED，按 CHECK（素材检查）、PREPARE（图片解码）、LAYOUT（版式编排）、GENERATE（画面合成）、ENCODE（JPEG 编码）、VERIFY（成品校验）、FINALIZE（结果整理）依次执行 RUNNING 阶段。每步都有数据库记录。成功写入 SUCCEEDED 和结果引用，失败写入 FAILED、所在阶段及原因并停止。查询只读。浏览器在制作页、记录页和个人主页跟踪未完成任务，查询异常保留上次状态并允许恢复。

## 4. 演示手册

所有路径相对站点根目录。以本机身份 A 开始，每次进入下列制作链接后选择合规素材并点击「开始制作」。当前链接的演示参数适用于该页面的每次提交，去掉参数恢复默认，已受理任务保留自己的设置。建议先用默认成功流程核对环境。

| 场景 | 操作 | 预期 |
| --- | --- | --- |
| 成功 | 打开 `/templates/demo-postcard`，上传两张图后提交 | 受理即可继续使用网站，七步完成后点击卡片预览 |
| 检查失败 | `/templates/demo-pet?failAt=CHECK`，上传一张图 | 失败留在素材检查 |
| 解码、排版、编码或校验失败 | 将 `failAt` 依次改为 `PREPARE`、`LAYOUT`、`ENCODE`、`VERIFY` | 流程在对应位置终止，不提供下载 |
| 生成失败 | `/templates/demo-pet?failAt=GENERATE` | 经过检查，生成失败，无整理 |
| 整理失败 | `/templates/demo-pet?failAt=FINALIZE` | 经过前六步，整理失败，无结果图 |
| 调速与多任务 | `/templates/demo-pet?stepMs=5000`，受理后复用就绪素材再提交一次 | 不同 ID，通常一项处理、一项等待。每步约 5 秒，终态分别停止跟踪 |
| 刷新与关页 | 慢任务运行中刷新，随后关页，稍后用相同浏览器访问 `/history` | 刷新恢复进度，关页期间仍执行，重开可查看结果 |
| 查询异常 | 受理后临时阻断某一任务详情请求，再解除并点击重新查询 | 保留阶段和其他卡片，恢复查询后显示服务端状态 |
| 提交响应丢失 | 在隔离环境让服务端已受理的请求丢失响应，再点击「确认原提交」 | 原键返回同一个任务 ID，历史中只有一条，主动再次制作才会新增任务 |
| 个人隔离 | A 创建任务，顶栏切换 B，创建另一项，再切回 A | 两组历史独立，原任务在切换期间继续处理 |

A/B 为同一浏览器的独立匿名档案，分别使用有效期 30 天的 HttpOnly Cookie。Java 只保存凭据摘要，按身份限定素材、历史和结果。刷新使用当前档案，重开默认 A，可切回 B。凭据被清除或到期后无法找回该身份。共享浏览器可主动切换档案，只适用于本机演示。

## 5. 部署、回滚与限制

本地演示使用 `compose.yaml`。已有 Caddy 的服务器使用独立的 `compose.prod.yaml`、[deploy/deploy.sh](deploy/deploy.sh) 和 [服务器部署说明](deploy/README.md)。在 Git clone 中执行脚本会先增量拉取当前分支，再使用 Docker 缓存构建部署，不占用宿主机 80/443 或现有数据库端口。

交付时以验收 commit 构建镜像，备份数据库和文件卷，按 MySQL、Java、Web 顺序启动并核查新旧任务。异常时先停写，恢复匹配的上一版镜像和配置，必要时配套恢复数据及文件。详见[发布与回滚步骤](docs/Delivery.md)。

- **已完成**　前后端源码、数据库初始化、JPEG 和 PNG 示例、容器、CI 配置与核心测试。本地容器中 28 项 Java 测试、14 项前端测试、lint、类型检查及生产构建通过，覆盖 Redis 限流和 Next.js 代理转发边界。
- **验证范围**　本机容器已运行浏览器联调，并验证经由 Web 代理连续请求时 120 次后返回 429、Redis 中断返回 503、恢复后返回 200。未触发远程 Actions，未做生产发布、真实磁盘耗尽或压力测试。持续无法确认事务时执行器暂停领取，需排查数据库与事件一致性后重启。
- **已知限制**　单实例串行执行，Redis 采用固定窗口且重启会清空计数，分页历史和有上限的并发跟踪，模板固定、按中心裁切，未接入真实 AI，未按 EXIF 自动旋转。服务重启不续跑，遗留任务记为中断失败。提交支持同键确认，业务步骤不自动重试。保留已登记素材，尚无密码找回、邮箱验证、自动过期清理素材或水平扩展方案。
- **取舍**　任务队列与状态继续由 MySQL 保存，Redis 只承担短周期限流计数。代价是多一个运行依赖，并在 Redis 不可用时按 503 关闭业务接口。小规模演示使用数据库队列和轮询，方便按任务核查步骤。

## 6. 投入、AI 与来源记录

| 环节 | 本次实际投入 | 说明 |
| --- | --- | --- |
| 需求分析、设计与文档 | 未独立计时 | 先前完成，未计入本轮开发时长 |
| 账号、七阶段制作、下载与联调 | 本轮约 15 分钟墙钟时间 | 依据隔离容器构建与测试记录估算，包含实现与回归 |
| 初版开发、验证、交付整理 | 初版约 20 分钟墙钟时间 | 依据本机 21:31 开始的容器和工作区记录估算，包括工具生成、依赖下载、构建、测试与修正，工作有重叠，未按人工工时折算 |

**AI 工作流**　使用 Codex 读取项目需求、参考图与接口约定，拆为数据库、Java 受理与执行、React 状态管理、Redis 限流及容器交付。由 Codex 生成和修改实现、测试与文档，运行容器检查并查看页面截图、接口响应和任务事件。例如首次就绪探针匹配了 HTTP 原因短语，Tomcat 实际只返回状态码 200，导致容器被判未就绪。查看原始响应后将探针改为检查状态码，重新构建确认四个服务 healthy。另用浏览器在服务器完成受理后丢弃响应，确认按原键重试得到同一个任务，并模拟查询 503，验证刷新与恢复。限流则通过 Web 代理发送变化但伪造的 IP 头，确认仍共享同一额度，并实际停止 Redis 验证 503 与恢复。

**来源**　界面参考项目提供的设计截图，代码从空项目编写，使用 Spring Boot、MyBatis、React、Next.js 和 Lucide React 图标，依赖清单见 pom.xml 与 package-lock.json。封面、结果和上传样例的来源及复用范围见 [素材清单](docs/Assets.md)。

**开发辅助**　已为本项目准备 [materialcraft-flow-review](.agents/skills/materialcraft-flow-review/SKILL.md)，用于追踪跨模块变更。另在本机安装 Vercel 的 [React 实践](https://github.com/vercel-labs/agent-skills/tree/18e8440f8e9eebe072fe1617bf19af957e942a97/skills/react-best-practices)与[组件设计](https://github.com/vercel-labs/agent-skills/tree/18e8440f8e9eebe072fe1617bf19af957e942a97/skills/composition-patterns)技能。应用构建、运行和验收均不依赖这些技能。
