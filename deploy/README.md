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

## 1. 准备配置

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
| `MATERIALCRAFT_VERSION` | `a1b2c3d` | 建议填写 git commit 短号，便于保留上一版镜像 |
| `CADDY_CONTAINER` | `code-resume-caddy-1` | 服务器上正在运行的 Caddy 容器名 |
| `CADDY_NETWORK` | `code-resume_default` | Caddy 所在的 Docker 网络，留空可自动检测 |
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
```

然后只重建 Caddy 服务，确认证书文件名。站点片段默认使用 `fullchain.pem` 和 `privkey.pem`，实际文件名不同时修改 [MaterialCraft.caddy](caddy/MaterialCraft.caddy)。

站点域名必须与证书 SAN 和 `.env.production` 中的 `MATERIALCRAFT_DOMAIN` 一致。使用静态证书时 Caddy 不会自动续期，证书文件更新后需要重新加载 Caddy。如果现有 Caddy 已为该域名启用自动 HTTPS，可以删除站点块中的 `tls ...` 一行。

## 3. 部署 MaterialCraft

```bash
./deploy/deploy.sh
```

脚本会完成以下检查与操作：

1. 校验 `.env.production`、强密码、域名和 Caddy 容器。
2. 校验 Caddy 是否在指定 Docker 网络中，以及证书目录是否已挂载。
3. 执行 `docker compose -f compose.prod.yaml config`。
4. 构建并启动 `materialcraft-mysql`、`materialcraft-redis`、`materialcraft-api`、`materialcraft-web`。
5. 等待四项服务全部 `healthy`，并确认 API、Web 与 Caddy 位于同一网络。

应用容器不映射宿主机端口，只通过共享的 Caddy 网络访问。

## 4. 接入现有 Caddy

先备份现有 Caddy 配置，再按实际挂载路径修改。假设 Caddy 容器内读取 `/etc/caddy/Caddyfile`：

```bash
docker exec code-resume-caddy-1 cat /etc/caddy/Caddyfile > /tmp/code-resume-Caddyfile.backup
```

把 [MaterialCraft.caddy](caddy/MaterialCraft.caddy) 中的站点块加入现有 Caddyfile，替换域名和证书文件名。如果现有 Caddyfile 已启用 `import`，也可以把该文件放到导入目录，再在 Caddyfile 中添加对应 `import`。

校验并热重载，不要重建或停止现有 Caddy：

```bash
docker exec code-resume-caddy-1 caddy validate --config /etc/caddy/Caddyfile
docker exec code-resume-caddy-1 caddy reload --config /etc/caddy/Caddyfile
```

如果 Caddy 容器内配置路径不是 `/etc/caddy/Caddyfile`，先把命令中的路径替换为实际路径。

## 5. 验证

```bash
curl -I https://materialcraft.your-domain.com/
curl -sS https://materialcraft.your-domain.com/api/v1/templates
docker compose -f compose.prod.yaml --env-file .env.production ps
docker logs --tail=100 materialcraft-api
```

浏览器打开正式域名，确认：

- 模板列表和 6 张封面可以加载。
- 首次访问创建匿名身份，Cookie 带 `Secure` 属性。
- 上传两张图片并提交后，三步任务可以完成并预览结果。
- A/B 档案历史互相隔离。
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

升级代码后修改 `.env.production` 中的 `MATERIALCRAFT_VERSION`，重新执行 `./deploy/deploy.sh`。旧版本镜像会保留在服务器上。

回滚时把 `MATERIALCRAFT_VERSION` 改回上一版，然后执行：

```bash
docker compose --env-file .env.production -f compose.prod.yaml up -d --no-build --wait
```

如果数据结构发生不兼容变更，再同时恢复对应时间的 MySQL 和文件卷备份。Caddy 配置未改变时无需重启 Caddy。

## 7. 日志与资源边界

- 每个应用容器日志限制为 10 MiB，保留 3 个文件。
- MySQL 和素材数据使用独立命名卷 `materialcraft-prod_mysql_data`、`materialcraft-prod_material_data`。
- Redis 只保存短周期限流计数，不持久化，重启后清零。
- 脚本不会自动清理已有镜像和卷，避免误删 `code-resume` 或 MaterialCraft 数据。
