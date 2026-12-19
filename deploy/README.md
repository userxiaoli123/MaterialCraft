# 在已有 Caddy 的服务器上部署

[项目首页](../README.md) · [交付设计](../docs/Delivery.md) · [验收记录](../docs/Acceptance.md)

本方案复用服务器已有的 `code-resume-caddy-1`，不新建占用 80/443 的 Caddy，也不占用宿主机 3306、3307 端口。MaterialCraft 使用独立的 MySQL、Redis 和命名卷，不会改动 `code-resume` 的数据。

```text
浏览器
  └─ HTTPS 443 -> 现有 Caddy
                   ├─ /api/v1/* -> materialcraft-api:8080
                   └─ 其他路径  -> materialcraft-web:3000
                        materialcraft-api -> materialcraft-mysql / materialcraft-redis
```

API 由 Caddy 直接转发，Caddy 用 `{remote_host}` 覆盖 `X-MC-Client-IP`。Java 只信任 `RATE_TRUSTED_PROXY` 对应的直连 Caddy 容器，因此 Redis 限流仍按真实客户端 IP 生效。

## 为什么没有在 Compose 中再启动 Caddy

服务器上的 Caddy 本身已经是容器，即 `code-resume-caddy-1`，由原有 `code-resume` 项目管理，并长期占用宿主机 `80/443`。如果在 `compose.prod.yaml` 中再启动一个 Caddy，它无法绑定相同端口，还会破坏现有站点。

当前实现让现有 Caddy 继续作为统一入口，只把 MaterialCraft 的 `materialcraft-api` 和 `materialcraft-web` 加入 Caddy 所在 Docker 网络。站点域名和证书路径来自 `.env.production`，部署脚本据此在项目目录生成最终的 Caddy 站点文件。现有 Caddy 直接只读挂载该目录，不需要在 `/opt` 下另建站点目录。

## 1. 准备配置

从三阶段版本升级前，先停写、等待任务结束并备份 MySQL 与文件卷。Java 启动时执行 [upgrade.sql](../backend/src/main/resources/upgrade.sql) 扩展枚举并建立账号表。无需重置数据卷。旧版本不能直接读取新增阶段，回滚限制见[交付文档](../docs/Delivery.md)。

在仓库根目录执行：

```bash
cp .env.production.example .env.production
chmod 600 .env.production
openssl rand -hex 24
openssl rand -hex 24
```

把两次生成的随机值分别写入 `MYSQL_PASSWORD` 和 `MYSQL_ROOT_PASSWORD`，并修改：

| 配置项 | 示例 | 说明 |
| --- | --- | --- |
| `MATERIALCRAFT_DOMAIN` | `materialcraft.your-domain.com` | 真实域名，不带 `https://` |
| `MATERIALCRAFT_VERSION` | `auto` | 自动使用当前 Git commit 短号，旧版本镜像会保留 |
| `CADDY_CONTAINER` | `code-resume-caddy-1` | 服务器上正在运行的 Caddy 容器名 |
| `CADDY_NETWORK` | `code-resume_default` | Caddy 所在的 Docker 网络，留空可自动检测 |
| `CADDY_TLS_CERT` | `/opt/material-craft-caddy-certs/fullchain.pem` | Caddy 容器内看到的证书链路径 |
| `CADDY_TLS_KEY` | `/opt/material-craft-caddy-certs/privkey.pem` | Caddy 容器内看到的私钥路径 |
| `CADDY_SITE_OUTPUT` | 留空 | 通常留空，生成到 `deploy/caddy/MaterialCraft.generated.caddy` |
| `DEMO_ACCOUNTS` | `true` | 唯一登录方式是两个公开测试账号。设为 `false` 会禁用全部登录及已有会话，制作、历史和下载将不可用 |
| `DEMO_ENABLED` | `true` | 验收演示保持 `true`，正式关闭模拟入口时改为 `false` |

`.env.production` 已被 `.gitignore` 忽略，不会进入 Git 或源码压缩包。不要提交真实密码。

## 2. 核对 Caddy 网络和证书

查看现有 Caddy 使用的网络：

```bash
docker inspect code-resume-caddy-1 \
  --format '{{range $name, $_ := .NetworkSettings.Networks}}{{$name}}{{"\n"}}{{end}}'
```

确认 Caddy 容器内能读取证书：

```bash
docker exec code-resume-caddy-1 ls -l /opt/material-craft-caddy-certs
```

如果没有这个目录，在现有 `code-resume` 的 Caddy 服务中增加只读挂载：

```yaml
volumes:
  - /opt/material-craft-caddy-certs:/opt/material-craft-caddy-certs:ro
  - /opt/MaterialCraft/deploy/caddy:/etc/caddy/materialcraft:ro
```

第二行把项目中的 `deploy/caddy` 目录直接挂给 Caddy。然后只重建 Caddy 服务，确认证书文件名。默认使用 `fullchain.pem` 和 `privkey.pem`，实际文件名不同时直接修改 `.env.production` 中的 `CADDY_TLS_CERT` 和 `CADDY_TLS_KEY`，不需要编辑 Caddy 模板。

`deploy.sh` 会检查这两个路径是否位于 Caddy 容器已挂载的目录下，并在缺失时提示。

站点域名必须与证书 SAN 和 `.env.production` 中的 `MATERIALCRAFT_DOMAIN` 一致。使用静态证书时 Caddy 不会自动续期，证书文件更新后需要重新加载 Caddy。如果现有 Caddy 已为该域名启用自动 HTTPS，可以删除站点块中的 `tls ...` 一行。

## 3. 部署 MaterialCraft

```bash
./deploy/deploy.sh
```

脚本会完成以下检查与操作：

1. 检查工作区是否干净，执行 `git fetch --prune` 和 `git merge --ff-only` 增量拉取当前分支。
2. 校验 `.env.production`、强密码、域名和 Caddy 容器。
3. 校验 Caddy 是否在指定 Docker 网络中，以及证书路径是否已挂载。
4. 根据 `.env.production` 渲染 Caddy 站点文件。
5. 执行 `docker compose -f compose.prod.yaml config`。
6. 使用 Docker 构建缓存重新构建并启动 `materialcraft-mysql`、`materialcraft-redis`、`materialcraft-api`、`materialcraft-web`。
7. 等待四项服务全部 `healthy`，并确认 API、Web 与 Caddy 位于同一网络。

应用容器不映射宿主机端口，只通过共享的 Caddy 网络访问。

默认生成的站点文件是 `deploy/caddy/MaterialCraft.generated.caddy`，该文件已被 `.gitignore` 忽略。最终域名由 `.env.production` 的 `MATERIALCRAFT_DOMAIN` 决定，API 的 `TRUSTED_ORIGIN` 和 Caddy 站点块会使用同一个值。

服务器上的部署目录必须是 Git clone，才能自动拉取代码。若服务器工作区存在未提交修改，脚本会中止更新，避免覆盖现场文件。临时跳过 Git 更新可使用：

```bash
./deploy/deploy.sh --skip-pull
```

## 4. 接入现有 Caddy

先备份现有 Caddy 配置，再按实际挂载路径修改。假设 Caddy 容器内读取 `/etc/caddy/Caddyfile`：

```bash
docker exec code-resume-caddy-1 cat /etc/caddy/Caddyfile > /tmp/code-resume-Caddyfile.backup
```

推荐保持 `CADDY_SITE_OUTPUT` 留空，让文件直接生成在项目目录：

```text
/opt/MaterialCraft/deploy/caddy/MaterialCraft.caddy.template
/opt/MaterialCraft/deploy/caddy/MaterialCraft.generated.caddy
```

现有 Caddy 服务挂载 `deploy/caddy` 目录后，在 Caddyfile 中首次增加：

```caddyfile
import /etc/caddy/materialcraft/MaterialCraft.generated.caddy
```

每次运行 `./deploy/deploy.sh` 都会重新生成 `MaterialCraft.generated.caddy`，Caddy 直接从项目目录读取，不需要额外复制或创建独立站点文件夹。模板源文件位于 [MaterialCraft.caddy.template](caddy/MaterialCraft.caddy.template)。

校验并热重载，不要重建或停止现有 Caddy：

```bash
docker exec code-resume-caddy-1 caddy validate --config /etc/caddy/Caddyfile
docker exec code-resume-caddy-1 caddy reload --config /etc/caddy/Caddyfile
```

如果 Caddy 容器内配置路径不是 `/etc/caddy/Caddyfile`，先把命令中的路径替换为实际路径。

## 5. 验证

```bash
DOMAIN="$(sed -n 's/^MATERIALCRAFT_DOMAIN=//p' .env.production | tail -n 1)"
curl -I "https://$DOMAIN/"
curl -sS "https://$DOMAIN/api/v1/templates"
docker compose -f compose.prod.yaml --env-file .env.production ps
docker logs --tail=100 materialcraft-api
```

浏览器打开正式域名，确认：

- 模板列表和 6 张封面可以加载。
- 首次访问可浏览模板，点选共享账号后才签发带 `Secure` 属性的会话 Cookie。
- 上传两张图片并提交后，七步任务可以完成，支持预览、单张下载和勾选下载 ZIP。
- demo01 和 demo02 历史互相隔离，同一账号的使用者共享作品。
- 连续请求超过配置额度后返回 429，`Retry-After` 有值。

## 6. 升级、备份与回滚

升级前备份两个命名卷：

```bash
mkdir -p backups

docker run --rm \
  -v materialcraft-prod_mysql_data:/source:ro \
  -v "$PWD/backups:/backup" \
  alpine tar czf /backup/materialcraft-mysql-$(date +%F-%H%M).tgz -C /source .

docker run --rm \
  -v materialcraft-prod_material_data:/source:ro \
  -v "$PWD/backups:/backup" \
  alpine tar czf /backup/materialcraft-files-$(date +%F-%H%M).tgz -C /source .
```

服务器 Git clone 直接执行 `./deploy/deploy.sh` 即可。脚本会增量拉取当前分支，按新 commit 自动标记镜像，并复用数据库卷、素材卷和 Docker 构建缓存。旧版本镜像会保留在服务器上。

回滚时指定上一版 commit 短号，然后执行：

```bash
MATERIALCRAFT_VERSION=上一版短号 \
  docker compose --env-file .env.production -f compose.prod.yaml \
  up -d --no-build --wait
```

如果数据结构发生不兼容变更，再同时恢复对应时间的 MySQL 和文件卷备份。Caddy 配置未改变时无需重启 Caddy。

## 7. 日志与资源边界

- 每个应用容器日志限制为 10 MiB，保留 3 个文件。
- MySQL 和素材数据使用独立命名卷 `materialcraft-prod_mysql_data`、`materialcraft-prod_material_data`。
- Redis 只保存短周期限流计数，不持久化，重启后清零。
- 脚本不会自动清理已有镜像和卷，避免误删 `code-resume` 或 MaterialCraft 数据。
