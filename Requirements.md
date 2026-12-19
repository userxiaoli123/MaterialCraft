# MaterialCraft | Requirements Document · 产品需求文档

[文档导航](README.md) · [开发设计](docs/Development.md) · [验收用例](docs/Acceptance.md)

本文定义开发和验收范围，实测结果见[验收记录](docs/Acceptance.md)。R 编号用于基础需求追踪，英文概述对应下方中文细则。本文中具体名称、路由、数量、时长和身份机制是本项目选定的实现方案。R-14 为容器交付推荐方案，本项目已提供 Compose 配置。

[工程质量要求](docs/Engineering.md)列出本项目追加的可靠性和安全边界，采用单实例演示规模。验收时分开记录基础需求覆盖和项目增强。

## 1. Background and Goals · 背景与目标

After selecting a shared account, a user can select a template, upload the required images, submit several jobs and review that account’s results. Java runs the jobs independently of the browser. Refreshing the page restores progress from MySQL.

用户登录后选好模板并上传图片后，可以提交任务、继续浏览网站，稍后再查看结果。界面应随时说明素材是否就绪、任务是否已被受理，以及用户现在应等待还是需要操作。演示数据与模拟生成器应允许验收者稳定复现每个阶段的成功和失败。

**一条完整旅程**　用户以 demo01 登录并 打开「旅行明信片」，按顺序上传两张图片，点击制作，看到历史区增加一张任务卡。无需等待，用户可以再创建一项任务、返回列表或关页。之后用同一账号打开「我的记录」，能区分两项任务，预览成功结果，查看失败阶段及原因。切到 demo02 时只看到 demo02 的记录。

## 2. Users and Use Cases · 身份与入口

| 入口 | 用户要做的事 | 进入和离开时的行为 |
| --- | --- | --- |
| `/` 模板库 | 浏览、筛选、进入详情 | 默认全部。分类写入地址栏，返回列表恢复选择。可直达我的记录 |
| `/templates/{templateId}` 制作页 | 查要求、传图、提交，观察多个任务 | 详情与个人历史分区加载。右栏为当前身份的全部任务，跨模板展示。离开可丢弃未提交的草稿 |
| `/history` 我的记录 | 重新进入、追踪进度、预览结果 | 无需再次选择模板。刷新从服务端恢复，默认新任务在前 |
| `/login` 登录 | 点选林溪 demo01 或陆遥 demo02 | 提醒共享风险，一键登录进入个人主页，不提供注册或访客身份 |
| `/profile` 个人主页 | 查看当前账号、任务统计与作品 | 可切换账号或退出，切换后取消原身份的请求 |
| 右上角账号入口 | 未登录显示「登录」，登录页不重复显示。已登录仅显示当前账号入口 | 点击头像进入个人主页。未登录直接访问制作、历史或个人主页可就地选择账号 |

### R-01 · 技术职责

Next.js App Router, React and TypeScript present the interface. Java, Spring Boot and MyBatis own business operations and persist jobs and history in MySQL.

前端维护交互和请求状态，Java 提供模板、素材、受理、查询、身份、历史和结果接口。任务进度由后台实际执行决定。文件持久化在服务端数据卷。独立运行只需要本项目和约定的运行环境。

## 3. Template Discovery · 模板与数据（R-02）

Users can filter Java-provided templates by category and open a card to see its specific upload rules.

列表包含「全部」、分类、封面、标题及所需图片数。分类和卡片来自 Java。分类以稳定 ID 筛选，快速切换仅展示最后一次选择。整个卡片可通过键盘或点击打开。封面失败显示占位，保留标题和入口。

提供以下 6 个模板，每个包含标题、短描述、独立封面、示例结果及素材规则。描述应说明槽位顺序，例如「第 1 张作为主图，第 2 张作为旅行细节」。所有模板单张上限 5 MiB（5,242,880 字节，含边界）。

| 分类及 ID | 模板 ID | 标题 | 图片数 | 允许格式 |
| --- | --- | --- | ---: | --- |
| 创意图片 `creative` | `demo-postcard` | 旅行明信片 | 2 | JPEG、PNG |
| 创意图片 | `demo-poster` | 城市海报 | 1 | JPEG、PNG |
| 生活记录 `life` | `demo-diary` | 日常拼贴 | 3 | JPEG、PNG |
| 生活记录 | `demo-frame` | 晨光相框 | 1 | PNG |
| 宠物写真 `pets` | `demo-pet` | 萌宠写真 | 1 | JPEG、PNG |
| 宠物写真 | `demo-pair` | 双宠合影 | 2 | JPEG、PNG |

验收时应能在离线运行的已构建容器中加载全部本地资源。制作按位置读取真实上传图，居中裁切并合成为 1200 × 1500 JPEG。保留模拟延时和指定阶段失败入口。

## 4. Creation · 详情、上传与提交（R-03、R-04）

Each slot supports preview, replacement and removal. Submission requires a complete, validated set of server assets. A successful response identifies a durable job and releases the form immediately.

1. 展示返回入口、标题、描述、示例图、数量、格式、单张大小、像素总数和单边上限。严格按模板渲染 N 个有序上传位，每位一次选一张，显示「已就绪 x/N」。取消文件选择保留原状态。
2. 本地先验类型、大小和空文件。无效选择不发请求，保留原有效图，并指出哪个位置需要哪种文件。通过后立即预览，替换时原素材退出待提交集合。每个槽位独立显示上传中、已就绪、失败及重试入口。
3. 允许上传期间移除或重选。移除立即腾空该位置，其他位置不前移。旧请求迟到不恢复被移除或替换的图片。上传失败后可重试该文件、重新选择或移除，其他成功位置保持可用。
4. 仅当详情有效、身份可用、N 个位置均有有效服务端素材 ID 且当前未提交时启用「开始制作」。按钮旁说明禁用原因。按槽位顺序提交，提交期间锁定表单并显示「正在提交」，连续点击只发送一次。
5. Java 复核模板、数量、顺序、素材归属、格式、大小和可用性。明确拒绝时不建任务，保留仍可用的素材。若响应丢失，提示「未能确认是否提交成功」，提供查看历史和「确认原提交」入口。确认时使用同一个提交键，确保只对应一个任务。
6. 受理后立即显示带 ID 的任务卡并恢复表单，保留可复用的就绪素材，允许再次主动提交。失败的后台任务不锁定表单。小屏以可点击的「已受理，查看记录」提示引导至历史区。已有任务达到容量上限时保留表单并提示稍后再试。

## 5. Job Lifecycle · 后台行为（R-04 至 R-06）

Jobs advance through seven observable stages without a connected client. A failure stops execution at that stage. Reads never advance a job or alter a terminal state.

| 服务端状态 | 卡片显示 | 用户可观察的事实 |
| --- | --- | --- |
| `QUEUED` | 等待处理 | 已有任务 ID、模板名和创建时间，尚未进入第一步 |
| `RUNNING / CHECK` | 处理中 · 1/7 素材检查 | 后台读取任务关联的真实素材，确认仍可使用 |
| `RUNNING / PREPARE` | 处理中 · 2/7 图片解码 | 按需采样读取每个位置 |
| `RUNNING / LAYOUT` | 处理中 · 3/7 版式编排 | 确定裁切区域、间距和模板颜色 |
| `RUNNING / GENERATE` | 处理中 · 4/7 画面合成 | 绘制有序照片和模板装饰 |
| `RUNNING / ENCODE` | 处理中 · 5/7 JPEG 编码 | 导出 JPEG 字节 |
| `RUNNING / VERIFY` | 处理中 · 6/7 成品校验 | 回读并核对成品尺寸 |
| `RUNNING / FINALIZE` | 处理中 · 7/7 结果整理 | 原子发布并保存结果引用 |
| `SUCCEEDED` | 制作成功 | 可点缩略图查看大图，刷新和重复查询仍为成功 |
| `FAILED` | 制作失败 | 展示失败时的阶段及易懂原因，无成功图，无后续步骤 |

默认单个执行器排队，七步各模拟 3 秒。支持按任务调整耗时、指定任一步稳定失败。每步独立保存进度，即使轮询未采到短暂阶段也能核查执行记录。页面关闭、没有轮询或切换身份均不终止后台任务。进程被重启属于另一种情况，见[中断处理](docs/Development.md#restart)。

## 6. Monitoring and Personal History · 跟踪与历史（R-07 至 R-10）

Track each pending job independently. Keep the last known state during read errors. Restore the active identity's history on refresh and isolate all private resources by owner.

- 上传中属于某个位置，提交中属于当前表单，等待、处理、成功、失败属于各自任务。三种活动可以同时出现。每张卡显示模板名、可区分的任务编号、创建时间，以及上表对应信息。
- 制作页与历史页自动跟踪所有未完成任务。某项结束立即停止对它的自动查询，最后一项结束后无定时查询。离开相关页面释放跟踪资源。再次进入重新读取服务端历史。
- 单个查询超时或服务异常仅在对应卡片提示「状态暂时无法更新」和「重新查询」，保留上次数据，其他卡继续。重查成功后按最新状态恢复跟踪或停止。仅服务端返回 `FAILED` 才呈现制作失败。
- 历史加载失败显示重试，已显示的记录保留。允许手动刷新。成功图片读取失败提供「重新加载图片」，不改变任务结论。预览可关闭并返回原卡。历史支持加载更多。刷新后即使活跃项位于后续页，也要立即展示并跟踪。
- 仅开放 demo01 和 demo02。任何人均可登录，登录和退出同步同源标签页。使用同一账号可查看及下载其全部作品，登录和上传前须提示共享风险。旧身份数据不得自动转入共享账号。
- 等待任务显示前方任务数。展开流程可查看数据库事件和实际用时，旧任务按原事件展示。只有成功任务支持下载，勾选 1–20 项可一次导出 ZIP。任何一项越权、未完成或丢失都应整批拒绝。
- 刷新恢复当前会话，到期可重新选择账号。切换时清除原账号素材、历史、结果预览和提示。服务端按当前账号校验归属，不允许直接引用另一账号的任务、素材或结果。

## 7. Interface and Accessibility · 界面与可用性（R-11）

Follow the supplied screen layouts on desktop. Keep controls reachable on narrow screens and operable with a keyboard.

| 参考界面 | 桌面布局 | 窄屏与反馈 |
| --- | --- | --- |
| UI-01 模板库 | 深色背景，顶栏左侧品牌，右侧记录与身份。分类在网格上方。1280px 附近约六列竖图，圆角、底部渐变标题 | 分类可横滑，卡片减至两列，名称和焦点清晰 |
| UI-02 制作区 | 左侧约 1/3 宽的独立面板，返回与标题在上，示例图居中，下方为规则、虚线上传位和醒目主按钮 | 上下排列，按顺序显示制作与历史。多槽位可滚动，按钮不遮挡内容 |
| UI-03 历史区 | 右侧约 2/3 宽，标题和手动刷新在顶部，下方并排约三列等宽任务卡。处理中、失败、成功共用卡片框架 | 减至一至两列，长原因换行，可从提交反馈直达新卡 |
| R-10 身份参考 | 顶栏只显示登录或当前账号，个人主页可切换账号和退出 | 账号按钮可点选，当前账号有文字标识 |

**反馈规则**　列表、详情、历史各自加载和重试。首次加载显示骨架或文字，空分类可回「全部」，空历史可去选模板，详情不存在显示返回入口，请求失败显示重试。详情失败不妨碍查看历史，历史失败不妨碍制作。

**操作规则**　按钮、链接、文件输入和对话框使用对应语义。上传、移除、替换带位置标签，图标操作有可访问名称。键盘可见焦点，弹窗打开后移入焦点并限制在弹窗内，Esc 关闭并还原焦点。状态变化有文字提示，避免每轮重复播报。以 1280px 和 375px 作为代表宽度检查操作和溢出。

## 8. Delivery and Scope · 工程与验收边界

CI must check both applications. The final submission must include reproducible setup, evidence of core tests and an accurate account of scope, effort, AI usage and reused materials.

| 编号 | 完成条件 |
| --- | --- |
| R-12 | push 和 PR 自动执行前端 lint、类型检查、构建及 Java 测试、构建。本项目另将前端核心测试纳入 CI。用例见[验收计划](docs/Acceptance.md) |
| R-13 | 完整源码、版本与锁文件、结构和种子数据、素材、CI、README 齐备。写明身份、模拟、限制、投入、AI 和来源，可提交可读源码仓库、本地项目目录或源码压缩包，按约定渠道与日期交付 |
| R-14 | 优先实现容器一键启动和自动初始化。若最终缺失，明确说明并提供等价的容器准备、启动、连接和初始化步骤 |

**本期范围外**　真实 AI、支付与积分、会员订阅、复杂模板管理、第三方登录、密码重置、国际化、视频处理、删除、重新制作入口、跨区域部署和集群运维。无需精确百分比、随机失败、自动重试、断点续跑、重启后自动恢复执行、端到端浏览器测试或公网发布。参考图中未实现的额外按钮不设置无效入口。

通过条件按 [R-01 至 R-14 验收矩阵](docs/Acceptance.md) 逐项核对。仅有设计、源码已实现、运行已验证是不同状态，交付前分别记录。
