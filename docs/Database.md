# 数据库与文件存储设计

[导航](../README.md) · [接口契约](API.md) · [后台执行](Development.md)

实际建表与种子文件见 [database/init](../database/init)，MyBatis 映射见 [Store.java](../backend/src/main/java/app/materialcraft/Store.java)。项目要求 MySQL 持久化状态和历史。以下为单实例、少量模拟数据的设计。

## 1. 关系与约定

```mermaid
erDiagram
    app_user ||--o| member_account : identifies
    member_account ||--o{ login_session : holds
    app_user ||--o{ asset : owns
    app_user ||--o{ creation_task : submits
    template_category ||--o{ material_template : groups
    material_template ||--o{ asset : constrains
    material_template ||--o{ creation_task : defines
    creation_task ||--|{ task_asset : requires
    asset ||--o{ task_asset : supplies
    creation_task ||--|{ task_event : records
```

采用 InnoDB、utf8mb4，业务时间统一 UTC，时间字段为 DATETIME(3)。UUID 使用 CHAR(36)，种子 ID 使用 VARCHAR(64)，ID 按大小写精确匹配，外键双方类型与排序规则一致。除明确写「可空」外均非空。外键默认限制删除。表名和列名使用下划线，Java DTO 转换为接口结构。

## 2. 字段与约束

| 表 | 字段及类型 | 约束与用途 |
| --- | --- | --- |
| app_user | id UUID，token_hash BINARY(32)，created_at 时间，expires_at 时间，revoked_at 时间可空 | id 主键，token_hash 唯一。保留旧身份和关联数据。旧 token_hash 不再用于认证，账号会话见 login_session |
| member_account | user_id UUID，username、display_name VARCHAR(32)，salt BINARY(16)，password_hash BINARY(32)，demo BOOLEAN | 用户外键及主键，用户名唯一。PBKDF2-HMAC-SHA256，600000 轮，按用户独立随机盐。账号对应的 app_user 不签发访客令牌 |
| login_session | token_hash BINARY(32)，user_id UUID，expires_at DATETIME(3) | 令牌摘要主键，账号外键，到期索引。允许独立设备会话，退出删除该会话，定时清理过期行 |
| admission_guard | id SMALLINT | 主键，初始化一条 id=1 的容量锁记录，短事务内串行判定全局队列容量 |
| template_category | id 种子 ID，name VARCHAR(64)，sort_order INT | id 主键，按 sort_order、id 排序 |
| material_template | id 种子 ID，category_id 种子 ID，title VARCHAR(100)，description VARCHAR(500)，cover_key VARCHAR(255)，sample_key VARCHAR(255)，required_image_count SMALLINT，accepted_mime_types JSON，max_file_size_bytes BIGINT，sort_order INT | id 主键，分类外键。所需张数与上限大于零。JSON 映射为非空 MIME 字符串数组。索引 (category_id, sort_order, id) |
| asset | id UUID，user_id UUID，template_id 种子 ID，storage_key VARCHAR(255)，mime_type VARCHAR(64)，size_bytes BIGINT，created_at 时间 | id 主键，用户与模板外键，storage_key 唯一，size_bytes 大于零。索引 (user_id, created_at) |
| task_asset | task_id UUID，slot_no SMALLINT，asset_id UUID | (task_id, slot_no) 联合主键，(task_id, asset_id) 唯一。任务与素材外键。位置从 1 连续编号 |
| task_event | task_id UUID，version INT，status VARCHAR(16)，stage VARCHAR(16) 可空，failure_code VARCHAR(64) 可空，occurred_at 时间 | (task_id, version) 联合主键，任务外键。每次迁移一条不可变记录，用于核对顺序与中断 |

### creation_task 任务主表

| 字段 | 类型 | 规则 |
| --- | --- | --- |
| id | UUID | 主键，受理时生成 |
| user_id / template_id | UUID / 种子 ID | 分别关联 app_user、material_template，受理后固定 |
| idempotency_key / request_hash | CHAR(36) / BINARY(32) | 用户作用域的提交键及规范化请求摘要，创建后不可变 |
| template_title | VARCHAR(100) | 受理时的标题快照，用于历史展示 |
| status | ENUM | QUEUED、RUNNING、SUCCEEDED、FAILED，初始 QUEUED |
| stage | ENUM，可空 | CHECK、PREPARE、LAYOUT、GENERATE、ENCODE、VERIFY、FINALIZE。排队为空，终态保留最后所在阶段 |
| version | INT | 初始 0，乐观并发控制和客户端合并依据 |
| step_ms | INT | 每步耗时快照，0 至 30000 |
| fail_at | ENUM，可空 | 注入失败阶段，空表示正常流程 |
| result_key | VARCHAR(255)，可空 | 成功时唯一有效，Java 按任务 ID 生成对外结果 URL |
| failure_code / failure_message | VARCHAR(64) / VARCHAR(255)，可空 | 仅 FAILED 时两者均必填 |
| created_at / updated_at | 时间 | 同时初始化，迁移只改 updated_at |
| finished_at | 时间，可空 | 只在终态一次性写入 |

创建唯一约束 `(user_id, idempotency_key)` 防止重复建单。增加 `(user_id, status, created_at, id)` 支持活跃任务查询。创建索引 `(user_id, created_at DESC, id DESC)` 支持历史查询，`(status, created_at, id)` 支持领取队首任务。任务主表直接提供历史视图，不额外复制历史表。结果地址从持久化的任务 ID 和 result_key 确定，无需存储域名或临时链接。

**一致性约束**　按 [Task 字段组合](API.md) 实现枚举与跨字段检查。仅排队时和排队中断失败时允许 stage 为空，成功只能在 FINALIZE，失败不得带 result_key。跨表归属、模板一致性和槽位完整性由受理事务保证。任务创建后不得更换输入文件或修改模拟快照。

## 3. 读写边界

| 操作 | 数据访问规则 | 原子性与失败处理 |
| --- | --- | --- |
| 创建身份 | 强随机凭据摘要唯一插入 | 提交后才设置 HttpOnly Cookie，摘要冲突重新生成 |
| 保存上传 | 校验模板和文件，写入私有目录，再插入 asset | 写盘失败不插行。数据库明确回滚时清理新文件，提交结果未知时先核实记录 |
| 受理 | 校验输入后，短事务按固定顺序锁定容量行、复查用户提交键、核对活跃数和素材。查重优先于限额拒绝 | 同一事务写任务、N 条关联及版本 0 事件，任一失败全部回滚。唯一冲突须先回滚再查原任务并对比摘要 |
| 领取 | 查询最早的 QUEUED，按 created_at、id 升序。条件更新要求 id、QUEUED、预期 version 均匹配 | 影响一行才插入同版本的 RUNNING/CHECK 事件并提交。未命中放弃本次执行 |
| 推进或结束 | 按 id、RUNNING、原阶段和原版本更新，写新阶段或终态、时间、version + 1 | 每次更新与新事件同事务。无匹配行时停止，禁止覆盖已完成结果 |
| 个人查询 | 任务明细和结果同时匹配 id 与 user_id。历史分页与活跃项均按 user_id 过滤，首页两次查询共享一致性快照 | 仅 SELECT。服务端从凭据解析身份，忽略客户端缓存中的所有权判断 |
| 进程中断 | 启动时对遗留非终态逐条条件更新为 FAILED，保留原 stage | 补写 INTERRUPTED 事件，与接收新请求、开始扫描互斥。已完成任务不改动 |

成功事件序列应为 `0 QUEUED → 1 RUNNING/CHECK → 2 RUNNING/PREPARE → 3 RUNNING/LAYOUT → 4 RUNNING/GENERATE → 5 RUNNING/ENCODE → 6 RUNNING/VERIFY → 7 RUNNING/FINALIZE → 8 SUCCEEDED/FINALIZE`。若第二步失败，版本 3 应为 `FAILED/PREPARE`，之后无事件。执行步骤跨事务，禁止在等待模拟耗时期间占用数据库连接或行锁。

## 4. 文件生命周期

| 资源 | 预定位置 | 读取策略 |
| --- | --- | --- |
| 模板封面 | Java 包内 `demo/covers/{templateId}.jpg` | Java 按模板 key 公开返回 |
| 预置样图 | Java 包内 `demo/samples/{templateId}.jpg` | 用于测试和示例，不参与实际合成 |
| 上传原件 | `{STORAGE_ROOT}/uploads/{userId}/{assetId}.{ext}` | 后缀按验证后的格式生成，按槽位读取 |
| 成功结果 | `{STORAGE_ROOT}/results/{userId}/{taskId}.jpg` | 成功后通过私有结果接口读取 |

服务端自行生成相对 key，解析后的路径必须位于规定根目录。临时文件与目标放同一卷，完整写入并确认可读后再移动到最终位置。结果写完再提交成功事务。写盘失败清理临时文件并落失败状态。数据库提交结果不明确时先按任务 ID 复查，避免误删已生效结果。

移除或替换只改变未提交表单，其他任务可能仍引用原件。首版保留全部已登记素材，清理仅针对超过宽限期且可确认无对应业务记录的临时或孤立文件，规则见[文件与容量边界](Engineering.md#storage)。备份与回滚同时覆盖 MySQL 和文件卷。

## 5. 初始数据与检查

Java 初始化数据源时执行 [upgrade.sql](../backend/src/main/resources/upgrade.sql)。旧库先检查 stage 枚举，按原枚举顺序追加四个值并同步 fail_at。再按需创建账号、会话表及两个公开演示账号，重复启动不会覆盖现有密码和账号，也不重写历史事件。新库通过同一路径补全账号表。应用库用户需有本库的建表与 ALTER 权限。旧任务按原版本和事件展示，升级前先排空队列并备份两类卷。

1. 首次在空库按分类、模板、用户、素材、任务、关联、事件的依赖顺序建表。另建 admission_guard 并插入容量锁记录。业务种子插入[模板清单](../Requirements.md)中的 3 个分类和 6 个模板，Java 启动脚本初始化 demo01 和 demo02。新库账号历史为空，旧身份的素材及任务归属保持不变。
2. 分类顺序为创意图片、生活记录、宠物写真。模板按清单顺序编号排序。除相框只接受 PNG 外，均允许 image/jpeg 与 image/png，限制 5242880 字节。逐项填好展示描述、cover_key 和 sample_key。
3. 新库初始化与旧库升级分开。重复启动沿用已有卷，不清库。后续种子修订按稳定 ID 显式更新，结构变更提供有序迁移和回退说明。
4. 验收按 task_id 查主表、按 slot_no 查输入、按 version 查事件。核对末条事件与主表的状态、阶段、版本一致。失败任务没有结果引用，成功任务结果文件可读，历史接口只返回当前用户的行。
