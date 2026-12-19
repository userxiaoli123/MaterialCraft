# Java API 契约

[导航](../README.md) · [产品规则](../Requirements.md) · [表结构](Database.md) · [调用与执行时序](Development.md)

本文件描述 Java API 与客户端的调用约定。示例值用于说明报文，不代表真实凭据、运行结果或已存在的文件。

## 1. 通用约定

- 浏览器请求同源 `/api/v1`，下文路径均省略此前缀，响应中的资源地址包含前缀。Next.js 只转发，Java 决定所有业务响应。JSON 使用 UTF-8，字段用 camelCase。文件上传为 multipart，图片响应为二进制。
- ID 为不透明字符串。模板与分类使用种子 ID，其余由服务端生成 UUID，示例缩短。时间为 UTC ISO 8601（含毫秒），前端转为当地时间。大小按字节计，延时按毫秒计。下表未标可选的输入均必填。
- 私有请求通过同源 HttpOnly Cookie 认证，携带 `X-Profile: A`、`B` 或 `USER` 指定读取哪一个档案。除身份初始化和 /me 外，私有请求另带 `X-Expected-User`（已确认的用户 ID），用于发现跨标签页的身份变更。身份以服务端验证的 Cookie 为准。禁止在业务入参指定 owner、状态或结果路径。
- 私有响应及身份创建响应设 `Cache-Control: no-store`。每次请求返回服务端生成的 `X-Request-Id`。网关须转发 Cookie、Set-Cookie、Origin、档案、幂等和演示头。令牌不写入响应正文、URL 或日志。
- 成功直接返回对象，列表分页使用 `items`，任务事件直接返回数组，无记录返回空数组。失败统一返回错误对象。任务执行失败是成功读取到的业务状态，查询仍为 200。

| 方法与路径 | 可见性 | 请求 | 成功响应 |
| --- | --- | --- | --- |
| POST `/identities` | 同源初始化 | X-Profile 和空 JSON 对象 | 201，新档案并设置 Cookie，已有有效档案返回 200 |
| GET `/auth/options` | 公开 | 无 | 200，demos 指示是否允许演示账号 |
| POST `/auth/login`、`/auth/register` | 同源，USER | username、password | 200，身份及 HttpOnly Cookie |
| POST `/auth/logout` | 私有，USER | 无 | 200，撤销当前会话并清除 Cookie |
| GET `/profile` | 私有 | 无 | 200，joinedAt、total、active、succeeded、failed |
| GET `/me` | 私有 | 无 | 200，当前身份 |
| GET `/categories` | 公开 | 无 | 200，分类集合 |
| GET `/templates` | 公开 | 可选查询参数 `categoryId` | 200，模板摘要集合 |
| GET `/templates/{templateId}` | 公开 | 路径 ID | 200，模板详情 |
| GET `/covers/{templateId}` | 公开 | 路径 ID | 200，示例封面 |
| POST `/assets` | 私有 | 表单字段 `templateId` 和单个 `file` | 201，已落盘素材 |
| POST `/tasks` | 私有 | Idempotency-Key、模板 ID 和有序素材 ID 数组 | 202，新建 Task。相同请求重放返回 200 和当前 Task |
| GET `/tasks` | 私有 | 可选 limit、cursor | 200，个人历史页，首页附全部活跃任务 |
| GET `/tasks/{taskId}` | 私有 | 路径 ID | 200，单个 Task |
| GET `/tasks/{taskId}/events` | 私有 | 路径 ID | 200，按版本排列的事件数组，含 version、status、stage、occurredAt |
| GET `/tasks/{taskId}/result` | 私有 | 路径 ID、可选 download=true | 200，JPEG，下载时设置 attachment |
| POST `/tasks/archive` | 私有 | JSON 对象中传 taskIds 数组 | 200，application/zip，按请求顺序排列 |

### 1.1 接口限流

Java 在业务处理前按「客户端 IP + HTTP 方法 + Spring 路由模板」执行 Redis 固定窗口计数。窗口由首次请求开启，默认 60 秒，Lua 原子完成递增和过期设置。`HEAD` 与 `GET` 共享额度，路径中的具体任务 ID 和查询参数不产生新桶。同一出口 IP 下的多个用户共享同一路由额度。

| 路由 | 默认额度 / 60 秒 |
| --- | ---: |
| `POST /api/v1/identities`、登录、注册和导出 ZIP 分别计数 | 10 |
| `POST /api/v1/assets` | 30 |
| `POST /api/v1/tasks` | 20 |
| `GET /api/v1/tasks/{id}` | 1200 |
| 其他业务路由，逐路由独立 | 120 |

每个受管响应带 `X-RateLimit-Limit`。超过额度返回 429 `RATE_LIMITED` 和 `Retry-After`，剩余秒数向上取整，拒绝请求不延长窗口。Redis 不可用或超时返回 503 `SERVICE_UNAVAILABLE` 和 `Retry-After: 3`，不会执行后续业务写入。`/internal/ready` 的 Redis 探测失败时同样返回 503，后台已受理任务继续由 MySQL 状态推进。

浏览器只能访问同源 Next.js 代理。代理只转发业务白名单头，删除客户端提供的 `X-Forwarded-For` 和 `X-MC-Client-IP`，再以 TCP 连接源地址写入 `X-MC-Client-IP`。Java 仅当直连对端与 `RATE_TRUSTED_PROXY` 匹配时采纳该头，否则使用直连对端地址，且始终不信任 `X-Forwarded-For`。

## 2. 身份与资源读取（R-10）

账号请求选择 `X-Profile: USER`。登录和注册只接受配置的同源 Origin，免传预期用户。账号为 4–32 位字母、数字、下划线，统一小写，注册保留 demo 前缀，密码去掉首尾空白后至少 12 位，原文至多 128 位。登录失败返回 401 INVALID_LOGIN，重名注册返回 409 ACCOUNT_EXISTS。登录成功及 /me 返回 id、username、displayName、demo、expiresAt。12 小时 `mc_user` Cookie 与访客 Cookie 隔离，切换账号时撤销该浏览器旧会话。私有资源与退出操作必须携带 X-Expected-User。

首次选择访客档案调用 `GET /me`，成功返回 `{"id":"u1","expiresAt":"2027-01-17T12:00:00.000Z"}`。没有用过的档案收到 401 后调用 `POST /identities`，返回同结构。Java 生成 32 字节随机凭据，仅以所选档案的 `mc_a` 或 `mc_b` Cookie 返回。设置 HttpOnly、SameSite=Strict、Path=/api/v1、无 Domain，固定有效期 30 天。HTTPS 强制 Secure，仅本机 HTTP 演示可关闭。即使另一档案有效也不得回退使用。

所有写请求包括初始化都要求受信的精确 Origin 和有效 X-Profile，拒绝缺失或跨源请求，不开放跨域凭据访问。私有请求未认证或过期返回 401，档案与预期身份不符返回 409，均不得读取或写入其他人的数据。已用档案失效时须明确提示后才能新建。临时断网保留档案并允许重试。其他用户的任务和结果按不存在处理。私有图片用携带档案头的同源 fetch 获取，预览关闭回收对象 URL。原件不开放静态目录。

## 3. 分类与模板（R-02、R-03）

分类条目含 `id`、`name`，例如 `{"items":[{"id":"creative","name":"创意图片"}]}`。Java 按种子顺序返回，前端增加「全部」，选择全部时省略参数。未知分类返回 200 空集合。列表复用详情对象，卡片使用其中的 `id`、`title`、`categoryId`、`coverUrl`、`requiredImageCount`。未知模板详情或封面返回 404。

```json
{
  "id": "demo-postcard",
  "title": "旅行明信片",
  "categoryId": "creative",
  "description": "第 1 张作为主图，第 2 张作为旅行细节。按画面中心裁切。",
  "coverUrl": "/api/v1/covers/demo-postcard",
  "requiredImageCount": 2,
  "acceptedMimeTypes": ["image/jpeg", "image/png"],
  "maxFileSizeBytes": 5242880,
  "maxImagePixels": 24000000,
  "maxImageSide": 8192
}
```

## 4. 素材（R-03）

每次上传一个文件，浏览器生成 multipart 边界。Java 先校验身份与模板，再限制流长度、验证文件签名和图片可读性，核对声明 MIME 与实际格式。禁止信任扩展名或客户端路径。空文件、非图片、损坏图片、超限文件、模板不允许的类型均拒绝。解析器限制需允许合法文件及 multipart 额外开销，超限统一映射 413。详情中的 maxImagePixels 和 maxImageSide 由 Java 统一配置，限制每张不超过 2400 万像素，单边不超过 8192 像素。读取头部尺寸并用长整数校验后才允许受限解码。超限或尺寸非法返回 400 / INVALID_IMAGE_DIMENSIONS。multipart 总请求上限为 6 MiB。

成功报文如下。只有写入文件和元数据均成功才返回素材 ID。槽位编号由表单维护，上传完成先后不影响最终顺序。

```json
{"id":"a1","templateId":"demo-postcard","mimeType":"image/png","sizeBytes":204800}
```

## 5. 受理与模拟（R-04、R-06）

`POST /tasks` 的正文示例

```json
{"templateId":"demo-postcard","assetIds":["a1","a2"]}
```

数组下标 0 对应第 1 位。长度须等于模板要求，每个 ID 非空且不能重复，允许不同任务复用同一组 ID。Java 校验全部素材属于当前身份且绑定同一模板，重新核对元数据和文件可用性。缺失、他人或错模板素材统一返回 `ASSET_INVALID`，可指出本次输入的位置。校验不通过无任务。

每次新意图生成一个 UUID v4 格式的 `Idempotency-Key`，首次提交和重试必传。Java 先验证身份和请求结构，再按用户与键查重。相同模板、有序素材和显式模拟参数重复提交只返回原任务的最新快照，已结束也不重新执行。相同键不同内容返回 409 / IDEMPOTENCY_CONFLICT。只有新键才执行业务受理校验和容量检查。首次提交成功返回 202，重放返回 200，两者均以 `id` 跟踪。键与任务同寿命。详见[并发裁决](Engineering.md#submission)。

演示开关 `DEMO_ENABLED=true` 时仅创建任务可传以下可选请求头，随任务保存快照。普通请求无需演示参数。

| 请求头 | 合法取值 | 缺省 |
| --- | --- | --- |
| `X-Demo-Fail-At` | `CHECK`、`PREPARE`、`LAYOUT`、`GENERATE`、`ENCODE`、`VERIFY`、`FINALIZE`，指定阶段延时后失败 | 无注入失败 |
| `X-Demo-Step-Ms` | 十进制整数 0 至 30000，分别应用于每一步 | `DEMO_STEP_MS`，初始 3000 |

非法参数返回 400，关闭演示时显式传头返回 403。前端演示链接的 `failAt`、`stepMs` 分别映射到这两个头，缺省不发送，在制作区显示本次模拟选项与「恢复默认」入口。演示开关在本地 Compose 环境开启，关闭时普通制作仍可运行。参数不影响其他任务。

## 6. Task 与历史（R-05 至 R-09）

受理、详情与列表条目共用 Task 结构。以下为创建响应示意。

```json
{
  "id":"t1",
  "templateId":"demo-postcard",
  "templateTitle":"旅行明信片",
  "createdAt":"2026-12-18T12:00:00.000Z",
  "updatedAt":"2026-12-18T12:00:00.000Z",
  "finishedAt":null,
  "version":0,
  "stepMs":3000,
  "ahead":null,
  "status":"QUEUED",
  "stage":null,
  "failure":null,
  "resultUrl":null
}
```

| status | stage | failure | resultUrl | finishedAt |
| --- | --- | --- | --- | --- |
| QUEUED | null | null | null | null |
| RUNNING | 上述七个阶段之一 | null | null | null |
| SUCCEEDED | FINALIZE | null | 本任务结果相对 URL | 完成时间 |
| FAILED | 失败时的阶段，开始前中断可为 null | 含 code、message 的对象 | null | 失败时间 |

- `version` 是该任务的单调递增整数。持久化迁移加一，查询不改版本。历史按 `createdAt DESC, id DESC` 排序，limit 默认 20，范围 1–50。第一页在同一只读一致性快照中返回 `items`、`nextCursor` 和 `activeItems`。后者列出本人的全部 QUEUED、RUNNING 任务，允许与本页重叠。后续页 activeItems 为 null，不能据此清空跟踪。无下一页时 nextCursor 为 null。
- cursor 是上一页末项的创建时间与 ID 组成的不透明字符串，严格解析格式，按同一排序继续取更小的二元组，任何游标都要重新限定 user_id。空首页示意为 `{"items":[],"activeItems":[],"nextCursor":null}`。每项均为完整 Task。
- 处理中的关键字段示例为 `"status":"RUNNING","stage":"GENERATE","version":4`。若此步模拟失败，下一版本为 5，`failure` 为 `{"code":"SIMULATED_FAILURE","message":"已触发指定阶段的模拟失败"}`，阶段仍为 GENERATE。
- 新任务正常完成版本为 8，结果地址如 `/api/v1/tasks/t1/result`。读取结果需校验身份、归属、状态和文件。未成功返回 409，文件丢失返回 404 并记录日志。图像响应设置实际 Content-Type，读取失败不回写任务。
- 其他执行失败码包括 `INPUT_UNAVAILABLE`（素材不可读）、`RENDER_FAILED`（合成、编码或校验失败）、`RESULT_WRITE_FAILED`（结果保存失败）、`STEP_TIMEOUT`（步骤超时）、`INTERRUPTED`（服务中断）、`INTERNAL_ERROR`（处理异常）。对用户给出阶段和可读原因，不返回内部路径或堆栈。

- `stepMs` 是受理时的单步模拟延时。单项查询的 `ahead` 表示等待任务前方的运行中任务和更早排队项总数，其他情况下为空。队列变化不推进任务版本。
- ZIP 一次接受 1–20 个不同的成功任务 ID。空选、重复、超量返回 400 INVALID_SELECTION。单个任务越权、文件缺失返回 404，未成功返回 409，成品合计超过 64 MiB 返回 413 ARCHIVE_LIMIT。先完成整批权限、状态和文件预检，再流式写出，文件名为 `material-{taskId}.jpg`。传输中断需重新下载。

## 7. 请求错误与恢复

```json
{"code":"ASSET_INVALID","message":"第 2 张素材不可用，请重新上传","field":"assetIds[1]"}
```

`field` 可省略，指向输入字段或从零开始的数组位置。网络断开、超时或网关非 JSON 响应由客户端补充通用提示。

| HTTP | code | 客户端行为 |
| --- | --- | --- |
| 400 | INVALID_REQUEST（含缺失或无效的档案头、缺少预期身份）、INVALID_IMAGE、INVALID_IMAGE_DIMENSIONS、INVALID_CURSOR、INVALID_IDEMPOTENCY_KEY、INVALID_IMAGE_COUNT、INVALID_DEMO_OPTION | 指向具体输入，保留其余有效选择 |
| 401 | UNAUTHORIZED | 暂停该身份的私有查询，进入身份恢复流程 |
| 403 | ORIGIN_DENIED / DEMO_DISABLED | 拒绝非受信来源，或移除已禁用的演示选项 |
| 404 | TEMPLATE_NOT_FOUND、TASK_NOT_FOUND、RESULT_NOT_FOUND | 模板可返回列表，任务可刷新记录，图片可重新加载 |
| 409 | RESULT_NOT_READY | 重新读取任务，勿假设成功 |
| 409 | PROFILE_CHANGED / IDEMPOTENCY_CONFLICT | 清空旧视图并重新核对身份，或提示原提交内容已变化，禁止静默换键重发 |
| 413 / 415 | FILE_TOO_LARGE / UNSUPPORTED_TYPE | 展示模板大小或格式要求 |
| 422 | ASSET_INVALID | 标记相关位置需重新上传 |
| 429 | ACTIVE_LIMIT / RATE_LIMITED | 保留输入，按 Retry-After 秒数提示稍后再试，不自动重发提交 |
| 503 | QUEUE_FULL / STORAGE_UNAVAILABLE / SERVICE_UNAVAILABLE | 新受理或上传被拒绝，接口限流服务不可用时保持原状态，提示稍后重试并保留原提交键 |
| 500 | SERVER_ERROR | 上传可重试，受理结果未知先查历史，查询保留原状态并提示恢复 |
