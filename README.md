# MaterialCraft · 图片素材制作平台

**演示地址**　[https://materialcraft.zxli.online/](https://materialcraft.zxli.online/)

用一张照片做海报，用两张照片做明信片，或用三个生活片段拼成一页日记。MaterialCraft 提供 **6 套模板**，自动裁切和排版，输出 **1200 × 1500 像素的 JPEG**。任务在服务端运行，关掉页面后仍会继续制作。

[快速开始](#快速开始) · [制作与下载](#制作与下载) · [移动端预览](#移动端预览) · [运行架构](#运行架构) · [常见问题](#常见问题) · [开发文档](#开发文档) · [服务器部署](deploy/README.md)

![MaterialCraft 模板库，展示创意图片、生活记录和宠物写真三个分类下的六套模板](docs/screenshots/templates.jpg)

## 快速开始

本地只需安装 Docker 和 Docker Compose v2。首次构建需要联网获取镜像和依赖，无需在宿主机安装 Java、Node.js 或数据库。在仓库根目录执行以下命令。

```bash
docker compose up -d --build --wait
docker compose ps
```

当 `web`、`api`、`mysql` 和 `redis` 都显示 `healthy` 时，打开 [本地模板库](http://localhost:3000)。默认配置可直接使用。停止服务并保留数据库与作品，请运行 `docker compose down`。

> **共享账号提醒**　[登录页](http://localhost:3000/login)提供林溪（`demo01`）和陆遥（`demo02`）两个账号，点击即可登录，无需注册或输入密码。两个账号分别保存记录，任何人都能选择其中任一个，查看和下载该账号的作品。请使用[仓库示例图片](examples/uploads)，避免上传私密素材。

## 制作与下载

### 做一张旅行明信片

1. 打开 [旅行明信片](http://localhost:3000/templates/demo-postcard)。如果还没登录，可在当前页面选择测试账号。
2. 在「主图 · 上方」选择 [postcard.jpg](examples/uploads/postcard.jpg)，在「特写 · 下方」选择 [flower.png](examples/uploads/flower.png)。两张图都显示「已就绪」后，点击「开始制作」。
3. 在「我的记录」展开「制作流程」。默认每步延时 3 秒，七步合计约 21 秒，另计排队和图片处理时间。任务受理后可以继续提交其他作品。
4. 点击完成的缩略图预览，或点击「下载」保存 JPEG。也可以直接查看这次制作的[原尺寸明信片](docs/screenshots/postcard-result.jpg)。

![左侧已上传湖景和花卉照片，右侧展开了旅行明信片的制作流程，当前为第 4 步画面合成](docs/screenshots/workspace.jpg)

<details>
<summary>查看六套模板的照片数量、格式和排版</summary>

| 分类 | 模板（本地入口） | 张数 | 文件格式 | 画面布局 |
| --- | --- | ---: | --- | --- |
| 创意图片 | [旅行明信片](http://localhost:3000/templates/demo-postcard) | 2 | JPEG / PNG | 上方主图，下方特写 |
| 创意图片 | [城市海报](http://localhost:3000/templates/demo-poster) | 1 | JPEG / PNG | 大幅竖图，底部留边 |
| 生活记录 | [日常拼贴](http://localhost:3000/templates/demo-diary) | 3 | JPEG / PNG | 上方主图，左下和右下各一个片段 |
| 生活记录 | [晨光相框](http://localhost:3000/templates/demo-frame) | 1 | 仅 PNG | 暖色边框与圆角照片 |
| 宠物写真 | [萌宠写真](http://localhost:3000/templates/demo-pet) | 1 | JPEG / PNG | 淡紫底色，圆角特写 |
| 宠物写真 | [双宠合影](http://localhost:3000/templates/demo-pair) | 2 | JPEG / PNG | 第一张在上，第二张在下 |

每张图片最大 5 MiB，最长边不超过 8192 像素，总像素不超过 2400 万。图片会居中裁切以填满对应区域，建议把主体放在照片中间。可用 [pet.jpg](examples/uploads/pet.jpg) 体验单图模板。

</details>

### 管理作品与批量下载

点击右上角头像进入[个人主页](http://localhost:3000/profile)，查看成功、进行中和失败的任务，也可切换账号或退出。勾选已完成作品左上角的复选框，再点击「批量下载 ZIP」。下图选择了日常拼贴、旅行明信片和萌宠写真三件作品。

![陆遥的个人主页，共五件作品，已勾选三件准备批量下载 ZIP](docs/screenshots/downloads.jpg)

每批可导出 **1–20 张**，成品文件合计不超过 **64 MiB**。「全选成品」只选中已加载的成功作品，超过 20 张时可选前 20 张。服务端会先核对整批作品的归属、状态和文件可用性。

## 移动端预览

| 一键登录 | 个人主页 | 成品预览 |
| :---: | :---: | :---: |
| ![手机端两个共享账号的选择按钮](docs/screenshots/phone-login.jpg) | ![手机端双列作品列表和批量下载入口](docs/screenshots/phone-profile.jpg) | ![手机端打开旅行明信片大图](docs/screenshots/phone-result.jpg) |

以上截图来自本地 Chromium，桌面视口宽 1360 像素，手机视口宽 390 像素。作品使用[示例素材](docs/Assets.md)在隔离测试库中生成，新安装的账号历史为空。

## 运行架构

本地由 Next.js 提供页面和同源 API 代理。Spring Boot 接收任务，Java2D 根据上传的原图进行合成，无需外部图像生成服务。服务器部署时由[现有 Caddy](deploy/README.md)分别转发页面和 API 请求。

```mermaid
flowchart LR
    Browser["浏览器"] --> Web["Next.js · React"]
    Web -->|/api/v1| API["Spring Boot API"]
    API -->|接口限流| Redis["Redis"]
    API -->|受理与查询| DB[("MySQL")]
    API -->|上传与下载| Files[("素材文件卷")]
    DB <-->|任务与进度| Worker["Java 异步执行器"]
    Files <-->|原图与成品| Worker
```

- **提交**　API 将任务、素材顺序和初始事件写入同一个事务，再返回任务编号。响应丢失时可用原提交键确认，避免重复创建。
- **执行**　Java 执行器和 API 在同一个容器中运行。执行器依次完成素材检查、图片解码、版式编排、画面合成、JPEG 编码、成品校验和结果整理。失败时记录阶段及原因。
- **跟踪**　浏览器只轮询未完成的任务。刷新页面或重新登录同一账号后，[我的记录](http://localhost:3000/history)会从服务端恢复进度。
- **限流**　Redis 按客户端 IP、请求方法和接口路由计数。任务与进度保存在 MySQL，原图和成品保存在文件卷。备份时应同时保留数据库和文件卷。

## 常见问题

| 遇到的情况 | 处理方法 |
| --- | --- |
| 本机 3000 端口被占用 | 在根目录 `.env` 中分别设置 `WEB_PORT=3100` 和 `TRUSTED_ORIGIN=http://localhost:3100`，重新运行启动命令，再访问新端口。 |
| 换用 127.0.0.1 后需要重新登录 | `localhost` 和 `127.0.0.1` 各自保存 Cookie。同端口本地 HTTP 演示支持这两个地址，选回同一账号即可查看原作品。 |
| 上传提示「图片处理中，请稍后再试」 | 等其他图片完成上传，再点出错图片下的「重试」。已经就绪的图片可以保留。 |
| 提交后不知道是否成功 | 先查看「我的记录」。若页面仍提示待确认，点击「确认原提交」，沿用原请求的幂等键。 |
| 刷新后没有看到原作品 | 核对当前账号和部署环境。会话有效期 12 小时，重新登录可找回记录。旧版访客及其他账号的作品不会转入共享账号。 |
| 服务未就绪或返回 503 | 运行 `docker compose ps` 和 `docker compose logs --tail=100 mysql redis api web`，先检查数据库、Redis 和 API 的健康状态。 |

## 开发文档

| 阅读目的 | 文件 |
| --- | --- |
| 确定要做什么、页面如何反馈、哪些功能不在范围内 | [Requirements.md](Requirements.md) |
| 按顺序开发，理解后台执行、并发、前端状态与恢复 | [Development.md](docs/Development.md) |
| 核对各模块的权限、流转、故障与容量限制 | [Engineering.md](docs/Engineering.md) |
| 对齐请求、响应、错误码和演示参数 | [API.md](docs/API.md) |
| 查阅模板、示例照片和来源说明 | [Assets.md](docs/Assets.md) |
| 准备 MySQL、事务、模拟数据和文件存储 | [Database.md](docs/Database.md) |
| 按 R-01 至 R-14 检查源码与运行效果 | [Acceptance.md](docs/Acceptance.md) |
| 准备 CI、容器、部署、回滚和最终提交 | [Delivery.md](docs/Delivery.md) |
| 部署到已有 Caddy 的服务器 | [deploy/README.md](deploy/README.md) |

### 技术版本与目录

| 子系统 | 本次验证版本 | 依赖与构建入口 |
| --- | --- | --- |
| Web | Node.js 22.24.0、Next.js 16.5.3 App Router、React 19.2.9、TypeScript 5.9.3、npm 10、原生 CSS | frontend/package.json、package-lock.json、Dockerfile |
| Java API 与执行器 | Java 21、Spring Boot 3.5.16、MyBatis Spring Boot Starter 3.0.5、Maven 3.9.16 | backend/pom.xml、Dockerfile |
| 数据与限流 | MySQL 8.4.13、MyBatis、Redis 7.4、服务端本地卷 | compose.yaml、数据库初始化目录 |
| 检查与交付 | ESLint 9.39.5、Vitest 4.1.12、React Testing Library 16.3.3、JUnit 5、GitHub Actions、Docker Compose 2.40.3 | 前后端依赖、CI 工作流、Compose 配置 |

版本选择参考 [Next.js 安装要求](https://nextjs.org/docs/app/getting-started/installation)、[Next.js 16 与 React](https://nextjs.org/blog/next-16)、[Spring Boot 3.5 系统要求](https://docs.spring.io/spring-boot/3.5/system-requirements.html)和 [MyBatis Starter 兼容表](https://mybatis.org/spring-boot-starter/mybatis-spring-boot-autoconfigure/)。镜像使用系列标签，重新拉取时补丁版本可能变化。

<details>
<summary>项目目录与源码入口</summary>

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
docs/screenshots/             桌面与手机端截图、明信片成品
verification/                 可选 Chromium 联调脚本
deploy/                       服务器部署脚本与 Caddy 配置模板
.github/workflows/ci.yml
.env.example
.env.production.example
compose.yaml
compose.prod.yaml
```

</details>

### 容器构建与测试

[GitHub Actions](.github/workflows/ci.yml) 在 push 和 pull request 时并行运行前后端检查。工作流结束后清理临时容器和卷，不会发布镜像或部署到服务器。以下命令可在项目根目录本地复现检查。

| 目的 | 命令 |
| --- | --- |
| 构建并启动四项服务和初始化数据 | `docker compose up -d --build --wait` |
| 仅构建应用 | `docker compose build web api` |
| 安装前端依赖、lint、类型检查、测试、构建 | `docker compose --profile checks run --build --rm web-check` |
| 启动隔离测试库，执行 Java 测试与打包 | `docker compose --profile checks run --build --rm api-check` |
| 查看就绪状态和日志 | `docker compose ps`、`docker compose logs --tail=100 mysql redis api web` |
| 停止并保留数据 | `docker compose --profile checks down` |

完整的 npm 和 Maven 命令见[工程交付](docs/Delivery.md)。镜像构建默认通过 [backend/settings.xml](backend/settings.xml) 和 [frontend/.npmrc](frontend/.npmrc) 使用腾讯云 Maven 与 npm 镜像，其他网络环境可按需修改这两个文件。

<details>
<summary>本地配置、默认值与数据初始化</summary>

| 配置项 | 本地示例值 | 使用方 |
| --- | --- | --- |
| WEB_PORT | 3000 | web 宿主机入口 |
| TRUSTED_ORIGIN | http://localhost:3000 | Java 校验写请求的来源，域名或端口变更时同步调整。仅在本地 HTTP 且 COOKIE_SECURE=false 时允许 localhost 和 127.0.0.1 在同端口互换 |
| COOKIE_SECURE | false | 仅限本机 HTTP 演示，HTTPS 环境必须开启 |
| ACTIVE_LIMIT_PER_USER / ACTIVE_LIMIT_GLOBAL | 8 / 64 | Java 按用户及全局限制排队加运行中的任务数 |
| API_INTERNAL_ORIGIN | http://api:8080 | web 运行时 HTTP 上游地址 |
| MYSQL_DATABASE / MYSQL_USER | materialcraft / material_app | MySQL 初始化、Java 数据源 |
| MYSQL_PASSWORD | demo_app_only | MySQL 应用账号和 Java 数据源 |
| MYSQL_ROOT_PASSWORD | demo_root_only | 仅 MySQL 首次初始化 |
| SPRING_DATASOURCE_URL | jdbc:mysql://mysql:3306/materialcraft | Java，库名须与 MYSQL_DATABASE 同步 |
| STORAGE_ROOT | /data/materialcraft | Java 上传与结果的命名卷挂载点 |
| DEMO_ACCOUNTS | true | 设为 false 时禁用全部登录及现有会话的访问，无法制作和查看记录 |
| DEMO_ENABLED | true | Java 是否接受每项任务的演示参数 |
| DEMO_STEP_MS | 3000 | Java 每步默认模拟耗时，范围 0–30000 |

Compose 将应用账号与密码分别映射到 `SPRING_DATASOURCE_USERNAME`、`SPRING_DATASOURCE_PASSWORD`。Compose 自带本机演示默认值，允许用本地环境文件覆盖。示例均非真实凭据。

**初始化**　首装空卷按文件名依次建表、写入 3 类 6 个模板。每个模板准备同 ID 的 JPG 封面与结果样图。examples/uploads 包含 3 张合规图片，含 PNG 和 JPEG。首次启动初始化两个共享测试账号，历史为空。再次启动保留 MySQL 和素材卷。Java 启动会执行 [upgrade.sql](backend/src/main/resources/upgrade.sql) 升级旧卷并建立账号和会话表，升级前先备份数据库与文件卷，详见[数据设计](docs/Database.md)和 [MySQL 容器说明](https://dev.mysql.com/doc/refman/8.4/en/docker-mysql-more-topics.html)。

</details>

<details>
<summary>Redis 接口限流与代理信任范围</summary>

独立 Redis 7.4 仅在容器网络内使用，未映射宿主端口，api-check 使用 redis-test。Java 按客户端 IP、HTTP 方法和 Spring 路由模板分别计数，不按具体任务 ID 或查询参数拆分。窗口由首次请求开启，默认 60 秒，使用 Redis Lua 原子递增和过期。HEAD 与 GET 共享额度，同一出口 IP 下的多个用户共享同一接口额度。

| 环境变量 | 默认值 | 用途 |
| --- | ---: | --- |
| RATE_TRUSTED_PROXY | web | API 只信任与该主机名或地址匹配的直连上游传入客户端 IP |
| RATE_WINDOW_SECONDS | 60 | 窗口秒数 |
| RATE_IDENTITIES | 10 | 登录、批量下载分别计数 |
| RATE_UPLOAD | 30 | POST /assets |
| RATE_SUBMIT | 20 | POST /tasks |
| RATE_POLL | 1200 | GET /tasks/{id} |
| RATE_DEFAULT | 120 | 其他业务接口，每个路由独立 |

修改 .env 后执行 `docker compose up -d api`。Next.js 代理只转发白名单业务头，移除客户端伪造的 `X-Forwarded-For` 和 `X-MC-Client-IP`，再以 TCP 连接源地址写入 `X-MC-Client-IP`。Java 仅当直连对端与 `RATE_TRUSTED_PROXY` 匹配时才采用该值，否则按对端地址计数。

超过额度返回 429 `RATE_LIMITED`、`X-RateLimit-Limit` 和剩余等待秒数，拒绝请求不会延长窗口。Redis 不可用或超时时业务接口返回 503 `SERVICE_UNAVAILABLE`，`/internal/ready` 同时报告未就绪，已受理任务仍由 MySQL 队列继续处理。Redis 不持久化计数，重启后窗口清零。若前置额外代理或 NAT，限流可能看到统一出口地址，需在可信入口处显式配置来源传递。

</details>

### 接口、状态与身份

以下路径相对于 `/api/v1`。完整报文、私有资源读取和错误处理见 [API 契约](docs/API.md)。

<details>
<summary>接口速查、会话与任务状态</summary>

页面会自动提交公开测试凭据。直接联调登录接口时，林溪使用 `demo01` / `CraftDemo01`，陆遥使用 `demo02` / `CraftDemo02`。请勿将这些公开密码用于其他服务。

| 调用 | 关键字段 |
| --- | --- |
| GET /auth/options、GET /me | 前者返回 demos 和 person（未登录时为 null），后者以 X-Profile: USER 查询当前账号。其余私有接口同时校验 X-Expected-User |
| POST /auth/login、/auth/logout | 登录提交共享账号的 username、password，设置 HttpOnly Cookie。退出注销当前会话 |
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

</details>

### 演示手册

以下示例需要 `DEMO_ENABLED=true`，建议在独立测试环境运行。所有路径相对站点根目录。以 demo01 登录后开始，每次进入下列制作链接后选择合规素材并点击「开始制作」。当前链接的演示参数适用于该页面的每次提交，去掉参数恢复默认，已受理任务保留自己的设置。建议先用默认成功流程核对环境。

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
| 账号隔离 | demo01 创建任务，从个人主页切换 demo02，创建另一项，再切回 demo01 | 两组历史独立，原任务在切换期间继续处理 |

浏览器联调脚本见 [verification](verification)。共享账号与界面回归对应提交 `75cd614`，包含后端提交 `1979230`，具体步骤与结果见[验收记录](docs/Acceptance.md)。

## 部署、回滚与限制

本地演示使用 `compose.yaml`。已有 Caddy 的服务器使用独立的 `compose.prod.yaml`、[deploy/deploy.sh](deploy/deploy.sh) 和 [服务器部署说明](deploy/README.md)。在 Git clone 中执行脚本会先增量拉取当前分支，再使用 Docker 缓存构建部署，不占用宿主机 80/443 或现有数据库端口。

交付时以验收 commit 构建镜像，备份数据库和文件卷，按 MySQL、Java、Web 顺序启动并核查新旧任务。异常时先停写，恢复匹配的上一版镜像和配置，必要时配套恢复数据及文件。详见[发布与回滚步骤](docs/Delivery.md)。

- **已完成**　前后端源码、数据库初始化、JPEG 和 PNG 示例、容器、CI 配置与核心测试。本地容器中 28 项 Java 测试、14 项前端测试、lint、类型检查及生产构建通过，覆盖 Redis 限流和 Next.js 代理转发边界。
- **验证范围**　本机容器已运行浏览器联调，并验证经由 Web 代理连续请求时 120 次后返回 429、Redis 中断返回 503、恢复后返回 200。未触发远程 Actions，未做生产发布、真实磁盘耗尽或压力测试。持续无法确认事务时执行器暂停领取，需排查数据库与事件一致性后重启。
- **已知限制**　单实例串行执行，Redis 采用固定窗口且重启会清空计数，分页历史和有上限的并发跟踪，模板固定、按中心裁切，未接入真实 AI，未按 EXIF 自动旋转。服务重启不续跑，遗留任务记为中断失败。提交支持同键确认，业务步骤不自动重试。保留已登记素材，尚无密码找回、邮箱验证、自动过期清理素材或水平扩展方案。
- **取舍**　任务队列与状态继续由 MySQL 保存，Redis 只承担短周期限流计数。代价是多一个运行依赖，并在 Redis 不可用时按 503 关闭业务接口。小规模演示使用数据库队列和轮询，方便按任务核查步骤。

## 投入、AI 与来源记录

<details>
<summary>开发记录、AI 辅助过程与素材来源</summary>

| 环节 | 已记录的投入 | 说明 |
| --- | --- | --- |
| 需求分析、设计与文档 | 未独立计时 | 先前完成，未计入本轮开发时长 |
| 账号、七阶段制作、下载与联调 | 约 15 分钟墙钟时间 | 依据隔离容器构建与测试记录估算，包含实现与回归 |
| 初版开发、验证、交付整理 | 初版约 20 分钟墙钟时间 | 依据本机 21:31 开始的容器和工作区记录估算，包括工具生成、依赖下载、构建、测试与修正，工作有重叠，未按人工工时折算 |

**AI 工作流**　使用 Codex 读取项目需求、参考图与接口约定，拆为数据库、Java 受理与执行、React 状态管理、Redis 限流及容器交付。由 Codex 生成和修改实现、测试与文档，运行容器检查并查看页面截图、接口响应和任务事件。例如首次就绪探针匹配了 HTTP 原因短语，Tomcat 实际只返回状态码 200，导致容器被判未就绪。查看原始响应后将探针改为检查状态码，重新构建确认四个服务 healthy。另用浏览器在服务器完成受理后丢弃响应，确认按原键重试得到同一个任务，并模拟查询 503，验证刷新与恢复。限流则通过 Web 代理发送变化但伪造的 IP 头，确认仍共享同一额度，并实际停止 Redis 验证 503 与恢复。

**来源**　界面参考项目提供的设计截图，代码从空项目编写，使用 Spring Boot、MyBatis、React、Next.js 和 Lucide React 图标，依赖清单见 pom.xml 与 package-lock.json。封面、结果和上传样例的来源及复用范围见 [素材清单](docs/Assets.md)。

**开发辅助**　已为本项目准备 [materialcraft-flow-review](.agents/skills/materialcraft-flow-review/SKILL.md)，用于追踪跨模块变更。另在本机安装 Vercel 的 [React 实践](https://github.com/vercel-labs/agent-skills/tree/18e8440f8e9eebe072fe1617bf19af957e942a97/skills/react-best-practices)与[组件设计](https://github.com/vercel-labs/agent-skills/tree/18e8440f8e9eebe072fe1617bf19af957e942a97/skills/composition-patterns)技能。应用构建、运行和验收均不依赖这些技能。

</details>
