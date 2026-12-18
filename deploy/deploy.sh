#!/usr/bin/env bash
set -Eeuo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
COMPOSE_FILE="$ROOT/compose.prod.yaml"
ENV_FILE="${ENV_FILE:-$ROOT/.env.production}"
SKIP_GIT_PULL="${SKIP_GIT_PULL:-false}"

die() {
  printf '错误：%s\n' "$*" >&2
  exit 1
}

note() {
  printf '%s\n' "$*"
}

read_env() {
  local key="$1"
  local value
  value="$(sed -n "s/^[[:space:]]*${key}=//p" "$ENV_FILE" | tail -n 1 | tr -d '\r')"
  if [[ ${#value} -ge 2 && "${value:0:1}" == '"' && "${value: -1}" == '"' ]]; then
    value="${value:1:${#value}-2}"
  elif [[ ${#value} -ge 2 && "${value:0:1}" == "'" && "${value: -1}" == "'" ]]; then
    value="${value:1:${#value}-2}"
  fi
  printf '%s' "$value"
}

for arg in "$@"; do
  case "$arg" in
    --skip-pull)
      SKIP_GIT_PULL=true
      ;;
    -h|--help)
      printf '用法：%s [--skip-pull]\n' "$0"
      printf '默认先增量拉取当前 Git 分支，再构建并部署 MaterialCraft。\n'
      printf '%s\n' '--skip-pull  跳过 Git 更新，直接部署当前工作区文件。'
      exit 0
      ;;
    *)
      die "未知参数：$arg"
      ;;
  esac
done

sync_repo() {
  if [[ "$SKIP_GIT_PULL" == "true" ]]; then
    note "已跳过 Git 更新，直接部署当前工作区文件。"
    return
  fi
  if [[ ! -d "$ROOT/.git" ]]; then
    note "当前目录不是 Git 仓库，跳过代码拉取，按现有文件部署。"
    return
  fi
  command -v git >/dev/null 2>&1 || die "未找到 git，无法自动拉取代码。可使用 --skip-pull。"

  local dirty branch upstream before after
  dirty="$(git -C "$ROOT" status --porcelain)"
  if [[ -n "$dirty" ]]; then
    die "工作区存在未提交修改，已中止自动更新。请先处理这些文件，或使用 --skip-pull。"
  fi
  branch="$(git -C "$ROOT" symbolic-ref --quiet --short HEAD || true)"
  [[ -n "$branch" ]] || die "当前为 detached HEAD，无法自动更新。"
  upstream="$(
    git -C "$ROOT" rev-parse --abbrev-ref --symbolic-full-name '@{u}' 2>/dev/null || true
  )"
  [[ -n "$upstream" ]] || die "分支 $branch 未配置 upstream，无法自动更新。"

  before="$(git -C "$ROOT" rev-parse HEAD)"
  note "检查远端代码更新：$branch -> $upstream"
  git -C "$ROOT" fetch --prune
  git -C "$ROOT" merge --ff-only "$upstream"
  after="$(git -C "$ROOT" rev-parse HEAD)"

  if [[ "$before" != "$after" ]]; then
    note "代码已更新：${before:0:7} -> ${after:0:7}，重新加载部署脚本。"
    exec "$ROOT/deploy/deploy.sh" --skip-pull
  fi
  note "代码已是最新：${after:0:7}"
}

sync_repo

command -v docker >/dev/null 2>&1 || die "未找到 docker"
docker compose version >/dev/null 2>&1 || die "未找到 docker compose 插件"
[[ -f "$ENV_FILE" ]] || die "缺少 ${ENV_FILE}，请从 .env.production.example 复制并填写"
[[ -f "$COMPOSE_FILE" ]] || die "缺少 $COMPOSE_FILE"

DOMAIN="$(read_env MATERIALCRAFT_DOMAIN)"
[[ -n "$DOMAIN" && "$DOMAIN" != "materialcraft.example.com" ]] \
  || die "请在 $ENV_FILE 中把 MATERIALCRAFT_DOMAIN 改为真实域名"
[[ "$DOMAIN" =~ ^[A-Za-z0-9.-]+$ ]] \
  || die "MATERIALCRAFT_DOMAIN 只填写域名，不要包含 https://、路径或空格"

DB_PASSWORD="$(read_env MYSQL_PASSWORD)"
ROOT_PASSWORD="$(read_env MYSQL_ROOT_PASSWORD)"
for pair in "MYSQL_PASSWORD:$DB_PASSWORD" "MYSQL_ROOT_PASSWORD:$ROOT_PASSWORD"; do
  key="${pair%%:*}"
  value="${pair#*:}"
  [[ -n "$value" ]] || die "$key 不能为空"
  [[ "$value" != *CHANGE_ME* ]] || die "$key 仍为示例占位值"
  [[ "$value" != "demo_app_only" && "$value" != "demo_root_only" ]] \
    || die "$key 不能使用演示默认密码"
  [[ ${#value} -ge 16 ]] || die "$key 至少需要 16 个字符"
done
[[ "$DB_PASSWORD" != "$ROOT_PASSWORD" ]] || die "MYSQL_PASSWORD 与 MYSQL_ROOT_PASSWORD 不能相同"

CADDY_CONTAINER="$(read_env CADDY_CONTAINER)"
CADDY_CONTAINER="${CADDY_CONTAINER:-code-resume-caddy-1}"
docker inspect "$CADDY_CONTAINER" >/dev/null 2>&1 \
  || die "找不到现有 Caddy 容器 $CADDY_CONTAINER"
[[ "$(docker inspect -f '{{.State.Running}}' "$CADDY_CONTAINER")" == "true" ]] \
  || die "Caddy 容器 $CADDY_CONTAINER 当前未运行"

CADDY_NETWORKS="$(
  docker inspect \
    -f '{{range $name, $_ := .NetworkSettings.Networks}}{{$name}}{{"\n"}}{{end}}' \
    "$CADDY_CONTAINER"
)"
CADDY_NETWORK="$(read_env CADDY_NETWORK)"
if [[ -z "$CADDY_NETWORK" ]]; then
  CADDY_NETWORK="$(
    printf '%s\n' "$CADDY_NETWORKS" \
      | awk 'NF && $0 != "bridge" && $0 != "host" && $0 != "none" {print; exit}'
  )"
fi
[[ -n "$CADDY_NETWORK" ]] || die "无法自动识别 Caddy 网络，请在 $ENV_FILE 设置 CADDY_NETWORK"
docker network inspect "$CADDY_NETWORK" >/dev/null 2>&1 \
  || die "Docker 网络 $CADDY_NETWORK 不存在"
grep -Fxq "$CADDY_NETWORK" <<<"$CADDY_NETWORKS" \
  || die "Caddy 容器未加入网络 $CADDY_NETWORK，可用网络：$(printf '%s' "$CADDY_NETWORKS" | tr '\n' ' ')"

export CADDY_CONTAINER CADDY_NETWORK

CADDY_MOUNTS="$(
  docker inspect -f '{{range .Mounts}}{{println .Destination}}{{end}}' "$CADDY_CONTAINER"
)"

TLS_CERT="$(read_env CADDY_TLS_CERT)"
TLS_KEY="$(read_env CADDY_TLS_KEY)"
TLS_CERT="${TLS_CERT:-/opt/material-craft-caddy-certs/fullchain.pem}"
TLS_KEY="${TLS_KEY:-/opt/material-craft-caddy-certs/privkey.pem}"
for pair in "CADDY_TLS_CERT:$TLS_CERT" "CADDY_TLS_KEY:$TLS_KEY"; do
  key="${pair%%:*}"
  value="${pair#*:}"
  [[ "$value" =~ ^/[A-Za-z0-9._/-]+$ ]] \
    || die "$key 必须是 Caddy 容器内的绝对路径，且不能包含空格或特殊字符"
done
[[ "$TLS_CERT" != "$TLS_KEY" ]] || die "CADDY_TLS_CERT 与 CADDY_TLS_KEY 不能相同"

caddy_path_mounted() {
  local target="$1"
  local mount
  while IFS= read -r mount; do
    [[ -n "$mount" ]] || continue
    if [[ "$mount" == "/" || "$target" == "$mount" || "$target" == "$mount/"* ]]; then
      return 0
    fi
  done <<<"$CADDY_MOUNTS"
  return 1
}

if ! caddy_path_mounted "$TLS_CERT" || ! caddy_path_mounted "$TLS_KEY"; then
  note "提示：Caddy 容器内未检测到证书路径所在目录挂载。"
  note "      证书：$TLS_CERT"
  note "      私钥：$TLS_KEY"
  note "      请在现有 Caddy 的 Compose 中挂载对应证书目录。"
fi

if command -v stat >/dev/null 2>&1; then
  ENV_MODE="$(stat -c '%a' "$ENV_FILE" 2>/dev/null || stat -f '%Lp' "$ENV_FILE" 2>/dev/null || true)"
  if [[ -n "$ENV_MODE" && "$ENV_MODE" != "600" && "$ENV_MODE" != "400" ]]; then
    note "提示：建议执行 chmod 600 $ENV_FILE 保护数据库密码。"
  fi
fi

DEPLOY_VERSION="$(read_env MATERIALCRAFT_VERSION)"
if [[ -z "$DEPLOY_VERSION" || "$DEPLOY_VERSION" == "auto" ]]; then
  if [[ -d "$ROOT/.git" ]] && command -v git >/dev/null 2>&1; then
    DEPLOY_VERSION="$(git -C "$ROOT" rev-parse --short=12 HEAD)"
  else
    DEPLOY_VERSION="prod"
  fi
  export MATERIALCRAFT_VERSION="$DEPLOY_VERSION"
fi

CADDY_TEMPLATE="$ROOT/deploy/caddy/MaterialCraft.caddy.template"
[[ -f "$CADDY_TEMPLATE" ]] || die "缺少 $CADDY_TEMPLATE"
CADDY_SITE_OUTPUT="$(read_env CADDY_SITE_OUTPUT)"
CADDY_SITE_OUTPUT="${CADDY_SITE_OUTPUT:-$ROOT/deploy/caddy/MaterialCraft.generated.caddy}"
if [[ "$CADDY_SITE_OUTPUT" != /* ]]; then
  CADDY_SITE_OUTPUT="$ROOT/$CADDY_SITE_OUTPUT"
fi
mkdir -p "$(dirname "$CADDY_SITE_OUTPUT")"
sed \
  -e "s|__MATERIALCRAFT_DOMAIN__|$DOMAIN|g" \
  -e "s|__CADDY_TLS_CERT__|$TLS_CERT|g" \
  -e "s|__CADDY_TLS_KEY__|$TLS_KEY|g" \
  "$CADDY_TEMPLATE" >"$CADDY_SITE_OUTPUT"

COMPOSE=(docker compose --project-directory "$ROOT" --env-file "$ENV_FILE" -f "$COMPOSE_FILE")
"${COMPOSE[@]}" config --quiet
"${COMPOSE[@]}" up -d --build --wait

for container in materialcraft-mysql materialcraft-redis materialcraft-api materialcraft-web; do
  status="$(
    docker inspect \
      -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' \
      "$container" 2>/dev/null || true
  )"
  [[ "$status" == "healthy" ]] || die "$container 未达到 healthy 状态，当前：${status:-missing}"
done

NETWORK_MEMBERS="$(
  docker network inspect -f '{{range .Containers}}{{println .Name}}{{end}}' "$CADDY_NETWORK"
)"
for member in "$CADDY_CONTAINER" materialcraft-api materialcraft-web; do
  grep -Fxq "$member" <<<"$NETWORK_MEMBERS" \
    || die "$member 未加入 Caddy 网络 $CADDY_NETWORK"
done

note "MaterialCraft 应用服务已部署并通过健康检查。"
note "域名：https://$DOMAIN"
note "Caddy 容器：$CADDY_CONTAINER"
note "共享网络：$CADDY_NETWORK"
note "站点文件：$CADDY_SITE_OUTPUT"
note "镜像版本：$DEPLOY_VERSION"
note "未占用宿主机 80/443/3306/3307 端口，未修改现有 code-resume 数据。"
note ""
note "下一步：确保现有 Caddy 只读挂载 $ROOT/deploy/caddy，并在 Caddyfile 中"
note "首次添加 import /etc/caddy/materialcraft/MaterialCraft.generated.caddy，再执行："
note "  docker exec $CADDY_CONTAINER caddy validate --config /etc/caddy/Caddyfile"
note "  docker exec $CADDY_CONTAINER caddy reload --config /etc/caddy/Caddyfile"
