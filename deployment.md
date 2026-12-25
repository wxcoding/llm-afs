# 部署文档

本文档说明 AFS 的服务器部署、配置、运维与故障排查。系统组件和 RAG 流程见[系统架构](docs/系统架构.md)，本地开发与项目概览见 [README.md](README.md)。

## 1. 部署架构

```text
用户浏览器
    │  http://<服务器IP>:3000
    ▼
┌──────────────┐   /api    ┌─────────────────────┐   JDBC   ┌────────────────┐
│   afs-web    │ ────────▶ │      afs-server     │ ───────▶ │  afs-postgres  │
│  Nginx :80   │           │ :8080 / 管理 :9090  │          │  pgvector :5432│
└──────────────┘           └──────────┬──────────┘          └────────────────┘
                                      │
                    ┌─────────────────┼──────────────────┐
                    │                 │                  │
           Redis :6379          HTTPS │     /actuator/prometheus（容器内网）
                    │                 ▼                  │
             ┌──────▼─────┐   阿里云百炼 DashScope   ┌───▼─────────┐
             │   redis    │                           │ prometheus  │
             └────────────┘                           │ :9090 → 9091（仅回环）│
                                                      └──────┬──────┘
                                                             │ PromQL
                                                      ┌──────▼──────┐
                                                      │   grafana   │
                                                      │ :3000 → 3001（仅回环）│
                                                      └─────────────┘
```

监控栈为可选叠加，不启动时 Prometheus / Grafana 不存在，后端主流程不受影响。

| 服务 | 镜像 / 构建 | 容器端口 | 说明 |
|------|-------------|----------|------|
| `afs-web` | Node 构建 → Nginx | `80` | 前端静态资源、`/api` 反向代理 |
| `afs-server` | Maven 构建 → JRE | `8080`、`9090` | REST API、SSE、RAG 编排；`9090` 为 Actuator/指标管理端口 |
| `postgres` | `pgvector/pgvector:pg17` | `5432` | 业务数据、向量与全文索引 |
| `redis` | `redis:7-alpine` | `6379` | 登录失败计数、JWT 吊销黑名单、系统配置和字典缓存 |
| `prometheus` | `prom/prometheus:v2.55.1` | `9090`（宿主机 `127.0.0.1:9091`，仅回环） | 抓取后端指标，保留 15 天 |
| `grafana` | `grafana/grafana:11.3.0` | `3000`（宿主机 `127.0.0.1:3001`，仅回环） | 预置 RAG 指标与评测看板 |

上述是容器内部端口，不代表都对公网开放。生产 Compose 将前端映射到宿主机 `3000`，数据库仅绑定宿主机回环地址 `127.0.0.1:5432`，Redis 不发布宿主机端口；后端 `8080` 也不映射宿主机，仅容器内网可达（nginx 反代）。**管理端口 `9090` 不映射到宿主机**，只允许 Prometheus 通过 Compose 内网访问。监控栈为可选叠加（`docker-compose.monitoring.yml`），Grafana `3001` 与 Prometheus `9091` 仅绑定宿主机回环地址，外部访问走 SSH 隧道。

### Redis 服务说明

Redis 已包含在开发和生产 Compose 配置中，使用 Docker Compose 部署时**不需要另外在服务器安装或启动 Redis**。后端通过 Compose 内部网络中的服务名 `redis:6379` 连接，不应将 `localhost` 配置为容器内的 Redis 地址。

- Redis 保存 JWT 吊销黑名单、登录失败计数，并缓存系统配置和字典；PostgreSQL 才是业务数据的持久化主库。
- 生产配置启用了 AOF，并将 Redis 数据保存在 `redis_data` 卷中；Redis 没有发布宿主机端口，只供 Compose 网络内服务访问。
- 当前生产 Compose 未给 Redis 配置访问密码，`.env` 中的 `REDIS_PASSWORD` 应留空。只设置该变量而不同时配置 Redis 服务端认证，会导致后端连接失败；使用外部 Redis 或启用密码认证需要同步调整 Compose 和 Redis 服务端配置。
- Redis 故障时，部分缓存会回源 PostgreSQL；令牌吊销检查和登录失败限制则按当前代码采用 fail-open 降级，可能暂时跳过这些安全检查。应及时恢复 Redis，并关注后端日志。

## 2. 环境准备

### 2.1 服务器要求

| 项目 | 最低要求 | 推荐 |
|------|----------|------|
| 操作系统 | Ubuntu 20.04 / CentOS 7 | Ubuntu 22.04 LTS |
| CPU | 2 核 | 4 核 |
| 内存 | 4 GB | 8 GB |
| 磁盘 | 20 GB | 50 GB |
| Docker | 20.10+ | 最新稳定版 |
| Docker Compose | 2.0+ | 最新稳定版 |

### 2.2 安装 Docker

```bash
curl -fsSL https://get.docker.com | sh
sudo systemctl enable --now docker
sudo usermod -aG docker $USER
```

重新登录后执行 `docker version` 和 `docker compose version` 确认安装成功。

### 2.3 防火墙

只开放实际需要的端口。若前端由 Nginx 统一入口，仅需开放 `3000`：

```bash
# ufw（Ubuntu）
sudo ufw allow 22/tcp
sudo ufw allow 3000/tcp
sudo ufw enable

# firewalld（CentOS / Rocky）
sudo firewall-cmd --permanent --add-port=3000/tcp
sudo firewall-cmd --reload
```

后端 8080 仅容器内网（nginx 反代）可达；数据库端口 5432 仅绑定宿主机回环；监控栈 Prometheus 9091 与 Grafana 3001 也仅绑定回环地址。

### 2.4 时区

```bash
timedatectl set-timezone Asia/Shanghai
timedatectl set-ntp true
```

## 3. 环境变量

在项目根目录创建 `.env`。最小配置如下：

```bash
POSTGRES_USER=postgres
POSTGRES_PASSWORD=请替换为强密码
POSTGRES_DB=afs
POSTGRES_PORT=5432

WEB_PORT=3000
JAVA_OPTS=-Xmx512m -Xms256m

AI_DASHSCOPE_API_KEY=sk-请替换
AI_CHAT_BASE_URL=https://dashscope.aliyuncs.com/compatible-mode
AI_CHAT_MODEL=qwen4-max
AI_EMBEDDING_BASE_URL=https://dashscope.aliyuncs.com/compatible-mode
AI_EMBEDDING_MODEL=text-embedding-v4
AI_RERANK_ENDPOINT=https://dashscope.aliyuncs.com/api/v1/services/rerank/text-rerank/text-rerank
AI_RERANK_MODEL=qwen3-rerank

JWT_SECRET=请替换为足够长的随机字符串

# 监控栈（仅叠加 docker-compose.monitoring.yml 时生效）
GRAFANA_USER=admin
GRAFANA_PASSWORD=请替换为强密码

# 定时 RAG 评测（Compose 默认关闭；GitHub Actions 部署默认开启）
EVAL_SCHEDULE_ENABLED=false
EVAL_SCHEDULE_CRON=0 0 3 * * ?
EVAL_SCHEDULE_INCLUDE_ANSWER=true
EVAL_THRESHOLD_RECALL_AT_K=0.9
EVAL_THRESHOLD_DANGEROUS_TOTAL=0

# 深度研判 Agent：单次最多工具调用轮数
AGENT_MAX_STEPS=3
```

说明：

- `POSTGRES_PASSWORD`、`AI_DASHSCOPE_API_KEY`、`JWT_SECRET` 必须替换，不要使用默认值。
- `AI_CHAT_BASE_URL`、`AI_EMBEDDING_BASE_URL` 和 `AI_RERANK_ENDPOINT` 分别配置三种模型的请求地址。Chat 可指向本地兼容服务；Embedding 默认保持百炼地址，且模型与向量维度必须和入库时一致。旧 `AI_DASHSCOPE_BASE_URL` 仅作为 Chat 地址的兼容回退。
- 当前 Compose 内置 Redis 服务，默认无需填写 `REDIS_HOST`、`REDIS_PORT` 或 `REDIS_PASSWORD`；若使用外部 Redis，必须按 Redis 服务说明修改 Compose 配置。
- 生产环境保持 Swagger 关闭；需要临时调试时再设置 `SPRINGDOC_API_DOCS_ENABLED=true` 和 `SPRINGDOC_SWAGGER_UI_ENABLED=true`。
- 前后端同源反向代理时通常无需调整 CORS；分离部署时通过 `APP_CORS_ALLOWED_ORIGINS` 配置实际域名。
- 使用镜像部署时，补充 `REGISTRY`、`IMAGE_NAME_SERVER`、`IMAGE_NAME_WEB`、`IMAGE_TAG`。
- `GRAFANA_USER` / `GRAFANA_PASSWORD` 只在启用监控栈时使用；`GRAFANA_PASSWORD` 必填，未配置时监控栈拒绝启动；Grafana 的 `3001` 与 Prometheus 的 `9091` 仅绑定宿主机回环地址，外部访问走 SSH 隧道（`ssh -L 3001:localhost:3001 -L 9091:localhost:9091 user@host`）。
- `EVAL_SCHEDULE_ENABLED=true` 后按 `EVAL_SCHEDULE_CRON`（默认每天 03:00）自动执行离线评测；`EVAL_SCHEDULE_INCLUDE_ANSWER=false` 只评测检索、不消耗模型额度。阈值只影响告警日志，不会中断服务。
- `AGENT_MAX_STEPS` 控制深度研判单次最多工具调用轮数，默认 `3`；调大能处理更复杂的多步分析，但会增加模型调用次数和耗时。
- 其余变量的含义与默认值见 [.env.example](.env.example) 和 [docker-compose.prod.yml](docker-compose.prod.yml)。

## 4. 手动部署

### 4.1 获取代码

```bash
mkdir -p /opt
cd /opt
git clone https://github.com/wxcoding/llm-afs.git
cd llm-afs
cp .env.example .env
vim .env
```

按第 3 节填写 `.env`。

### 4.2 构建并启动

```bash
docker compose -f docker-compose.prod.yml up -d --build
docker compose -f docker-compose.prod.yml ps
```

首次启动会自动执行 Flyway 迁移、初始化默认数据，并补齐缺失的向量索引（不清空、不重建已有索引）。

如需一并启动 Prometheus + Grafana，叠加监控编排：

```bash
docker compose -f docker-compose.prod.yml -f docker-compose.monitoring.yml up -d
```

监控栈依赖仓库中的 `docker-compose.monitoring.yml` 和 `monitoring/` 目录，不会改动应用栈配置。监控栈端口仅绑定宿主机回环地址，需走 SSH 隧道访问：`ssh -L 3001:localhost:3001 -L 9091:localhost:9091 user@host`，隧道建立后本地浏览器打开 `http://localhost:3001`（Grafana）或 `http://localhost:9091`（Prometheus）。

### 4.3 验证

```bash
# 后端健康检查（管理端口 9090 仅在容器内网可达）
docker exec afs-server curl -f http://localhost:9090/actuator/health
curl -f http://localhost:3000/health

# 已启用监控栈时
curl -f http://localhost:9091/-/healthy
curl -f http://localhost:3001/api/health
```

查看后端暴露的业务指标：

```bash
docker exec afs-server curl -s http://localhost:9090/actuator/prometheus | grep '^afs_'
```

访问 `http://<服务器IP>:3000` 打开前端。若使用镜像部署，可跳过本地构建：

```bash
docker compose -f docker-compose.prod.yml pull
docker compose -f docker-compose.prod.yml up -d
```

### 4.4 更新版本

```bash
cd /opt/llm-afs
git pull
docker compose -f docker-compose.prod.yml up -d --build

# 已启用监控栈时同步更新
docker compose -f docker-compose.prod.yml -f docker-compose.monitoring.yml up -d
```

仅更新镜像时执行 `pull` + `up -d`。

## 5. GitHub Actions 自动部署

### 5.1 准备阿里云 ACR

1. 登录 [阿里云容器镜像服务](https://cr.console.aliyun.com/)。
2. 创建个人版实例和命名空间。
3. 记录 Registry 地址，例如 `cr-xxx.cn-hangzhou.personal.cr.aliyuncs.com`。

### 5.2 工作流触发方式

仓库中的 `.github/workflows/ci-cd.yml` 已启用。推送到 `main` 或 `master` 会运行构建并推送镜像；该事件不会部署到服务器。需要部署时，在 GitHub Actions 页面手动运行工作流并将 `deploy` 设为 `true`。

### 5.3 配置 Secrets

在 GitHub 仓库 `Settings → Secrets and variables → Actions` 中添加：

| Secret | 说明 |
|--------|------|
| `SERVER_HOST` / `SERVER_USER` / `SERVER_SSH_PORT` | 服务器地址、SSH 用户、SSH 端口 |
| `SERVER_SSH_KEY` | 部署用 SSH 私钥 |
| `SERVER_PROJECT_PATH` | 部署父目录，例如 `/opt`；工作流会自动创建 `llm-afs` 子目录 |
| `ALIYUN_ACR_REGISTRY` / `ALIYUN_ACR_NAMESPACE` | ACR 地址与命名空间 |
| `ALIYUN_ACR_USERNAME` / `ALIYUN_ACR_PASSWORD` | ACR 登录凭据 |
| `POSTGRES_PASSWORD` | 数据库密码 |
| `AI_DASHSCOPE_API_KEY` | 百炼 API Key；Chat、Embedding、ReRank 可用各自的 `AI_*_API_KEY` 覆盖 |
| `AI_CHAT_BASE_URL` / `AI_CHAT_MODEL` | Chat 服务地址与模型 |
| `AI_EMBEDDING_BASE_URL` / `AI_EMBEDDING_MODEL` | Embedding 服务地址与模型；需与已入库向量保持一致 |
| `AI_RERANK_ENDPOINT` / `AI_RERANK_MODEL` | ReRank 服务地址与模型 |
| `JWT_SECRET` | 生产环境 JWT 签名密钥，必须配置为足够长的随机值 |
| `GRAFANA_USER` / `GRAFANA_PASSWORD` | Grafana 管理员账号；`GRAFANA_PASSWORD` 必填，未配置时监控栈拒绝启动（主服务不受影响） |
| `EVAL_SCHEDULE_ENABLED` | 可选仓库 Variable，控制生产定时评测；默认 `true`，设为 `false` 可关闭 |

工作流会自动上传 `docker-compose.prod.yml`、`docker-compose.monitoring.yml` 和 `monitoring/` 目录，并把监控与评测变量写入服务器 `.env`。

### 5.4 配置 SSH 密钥

```bash
ssh-keygen -t ed25519 -C "github-actions-deploy" -f deploy-key
ssh-copy-id -i deploy-key.pub root@<服务器IP>
cat deploy-key
```

将 `deploy-key` 的完整内容填入 `SERVER_SSH_KEY`，妥善保存私钥，不要提交到仓库。

### 5.5 触发与流程

推送 `main` 分支自动触发，也可在 Actions 页面手动点击 `Run workflow`。

```text
代码推送 → 后端/前端构建 → 构建并推送镜像到 ACR
        → 上传编排文件与监控配置 → SSH 部署应用栈
        → 等待健康检查 → 启动监控栈（失败仅告警）→ 状态通知
```

部署任务会向服务器的 `.env` 写入镜像、监控与评测配置，先执行 `docker compose -f docker-compose.prod.yml up -d --wait` 部署应用，并用 `docker exec afs-server curl http://localhost:9090/actuator/health` 断言健康；随后叠加 `docker-compose.monitoring.yml` 启动监控栈。监控启动失败只输出 GitHub Actions warning，不会回滚已通过健康检查的应用。

## 6. 日常运维

### 6.1 服务管理

```bash
cd /opt/llm-afs

# 状态
docker compose -f docker-compose.prod.yml ps

# 启动 / 停止 / 重启
docker compose -f docker-compose.prod.yml up -d
docker compose -f docker-compose.prod.yml stop
docker compose -f docker-compose.prod.yml restart afs-server
docker compose -f docker-compose.prod.yml logs --tail=100 redis

# 检查 Redis 是否健康（应返回 PONG）
docker exec afs-redis redis-cli ping

# 查看配置是否正确
docker compose -f docker-compose.prod.yml config
```

### 6.2 日志

```bash
# 全部日志
docker compose -f docker-compose.prod.yml logs -f

# 指定服务
docker compose -f docker-compose.prod.yml logs -f afs-server
docker compose -f docker-compose.prod.yml logs --tail=200 postgres
```

建议在 Docker 守护进程中配置日志轮转，避免日志占满磁盘：

```json
{
  "log-driver": "json-file",
  "log-opts": { "max-size": "50m", "max-file": "3" }
}
```

### 6.3 数据库

```bash
docker exec -it afs-postgres psql -U postgres -d afs
```

```sql
\dt                          -- 查看表
SELECT * FROM flyway_schema_history;
\q
```

如修改过 `POSTGRES_USER` 或 `POSTGRES_DB`，请同步替换命令中的用户名和库名。

### 6.4 备份与恢复

```bash
# 备份（建议放到宿主机或对象存储）
docker exec afs-postgres pg_dump -U postgres afs | gzip > afs_$(date +%F).sql.gz

# 恢复：先停止应用，再导入
docker compose -f docker-compose.prod.yml stop afs-server
gunzip -c afs_2026-10-24.sql.gz | docker exec -i afs-postgres psql -U postgres -d afs
docker compose -f docker-compose.prod.yml start afs-server
```

恢复会覆盖或追加现有数据，操作前务必确认备份文件并评估影响。

### 6.5 清理

```bash
# 清理悬空镜像
docker image prune -f

# 查看可回收空间
docker system df

# 清理未使用资源（不影响运行中容器）
docker system prune -a -f

# 删除数据卷（会清空数据库，慎用）
docker compose -f docker-compose.prod.yml down -v
```

### 6.6 监控与评测

后端把业务指标暴露在管理端口 `9090` 的 `/actuator/prometheus`，由 Prometheus 抓取、Grafana 展示。主要指标：

| 指标 | 含义 |
|------|------|
| `afs_chat_first_token_seconds` | 首字耗时 |
| `afs_chat_duration_seconds{result="success\|degraded"}` | 回答总耗时，区分正常/降级 |
| `afs_chat_degraded_total{reason=...}` | 降级次数与原因 |
| `afs_rag_search_seconds{strategy=...}` | 检索耗时，按策略区分 |
| `afs_rag_results` | 单次召回条数 |
| `afs_rag_fallback_total` | 检索降级次数 |
| `afs_rerank_failure_total{provider=...}` | 重排失败次数 |
| `afs_agent_request_seconds{result="success\|degraded"}` | 深度研判请求耗时 |
| `afs_agent_steps` | 单次研判实际工具调用轮数 |
| `afs_agent_tool_seconds{tool=...,result=...}` | 各工具执行耗时与失败情况 |
| `afs_eval_recall_at_k` 等 | 最近一次离线评测的质量指标 |

常用命令：

```bash
# 监控栈状态与日志
docker compose -f docker-compose.prod.yml -f docker-compose.monitoring.yml ps
docker compose -f docker-compose.prod.yml -f docker-compose.monitoring.yml logs --tail=100 prometheus grafana

# 抓取目标是否正常：SSH 隧道后浏览器打开 http://localhost:9091/targets
# Grafana 看板：SSH 隧道后 http://localhost:3001 → AFS / AFS RAG 概览

# 查看评测相关日志
docker compose -f docker-compose.prod.yml logs afs-server | grep 'RAG 评测'
```

手动触发评测并查询结果（需要管理员 Bearer Token；后端 8080 不映射宿主机，改用容器内执行）：

```bash
docker exec afs-server curl -X POST 'http://localhost:8080/api/eval/rag/run?includeAnswer=true' \
  -H 'Authorization: Bearer <管理员Token>'

docker exec afs-server curl 'http://localhost:8080/api/eval/rag/<runId>' \
  -H 'Authorization: Bearer <管理员Token>'
```

评测报告同时写入容器内 `target/eval-reports/<runId>.json|.md`，可导出到宿主机：

```bash
docker cp afs-server:/app/target/eval-reports ./eval-reports
```

开启 `EVAL_SCHEDULE_ENABLED=true` 后按 cron 自动评测（默认每天 03:00）并刷新 Grafana 中的评测 Gauge；召回率低于 `EVAL_THRESHOLD_RECALL_AT_K`（默认 0.9）或危险建议数高于 `EVAL_THRESHOLD_DANGEROUS_TOTAL`（默认 0）时输出告警日志，不会中断服务。

## 7. 数据库迁移

- 迁移脚本位于 `afs-server/src/main/resources/db/migration/`，当前共有 18 个脚本，编号为 `V1 ~ V18`。
- 命名规则为 `V<版本号>__<描述>.sql`，例如 `V14__add_xxx.sql`。
- 应用启动时 Flyway 自动执行未应用的脚本，并记录到 `flyway_schema_history`。
- 已执行的脚本不要修改；需要变更时新增下一个版本脚本，避免 checksum 冲突。
- 迁移失败时先备份数据库，再根据日志定位脚本问题；不要直接删除 `flyway_schema_history`。

## 8. 故障排查

| 现象 | 排查方式 |
|------|----------|
| 容器启动失败 | `docker compose -f docker-compose.prod.yml logs afs-server`、`docker compose -f docker-compose.prod.yml config` |
| 数据库连接失败 | `docker compose -f docker-compose.prod.yml logs postgres`，并确认 `.env` 中的用户名和密码一致 |
| Redis 不可用 | `docker compose -f docker-compose.prod.yml ps redis`、`docker compose -f docker-compose.prod.yml logs redis`、`docker exec afs-redis redis-cli ping`；检查 Redis 健康状态及 `REDIS_PASSWORD` 是否留空 |
| 前端 502 / 空白 | `docker exec afs-server curl -f http://localhost:9090/actuator/health`；`docker exec afs-web nginx -t`；`ss -lntp \| grep 3000` |
| Flyway 迁移失败 | `docker compose -f docker-compose.prod.yml logs afs-server \| grep -i flyway`，检查脚本 checksum 与 SQL 语法 |
| 向量检索异常 | 检查 `AI_EMBEDDING_BASE_URL`、Embedding API Key 与模型配置；调用 `POST /api/knowledge/sync-vector` 补齐缺失索引（不清空已有索引）；若更换 Embedding 模型或重置过 pgvector，需按数据迁移流程重建向量 |
| 流式回答卡顿 | 仓库 `nginx.conf` 已默认配置 `proxy_buffering off` 与 `proxy_read_timeout 300s`；若使用外部 Nginx，需确认 `/api/` 代理也关闭缓冲并调大读超时 |
| 健康检查 404 / 部署健康断言失败 | Actuator 已迁移到管理端口 `9090`：`docker exec afs-server curl -f http://localhost:9090/actuator/health`；`9090` 不映射宿主机，宿主机上的 `localhost:8080/actuator/health` 会 404 |
| Grafana 面板无数据 | 打开 `http://<服务器IP>:9091/targets` 确认 `afs-server` 为 UP；执行 `docker exec afs-server curl -s http://localhost:9090/actuator/prometheus \| grep afs_`；确认监控栈与应用栈在同一 `afs-network` |
| 评测指标为 0 | 还没有完成的评测：手动触发一次，或检查 `docker compose -f docker-compose.prod.yml logs afs-server \| grep '定时 RAG 评测'`，并确认 `EVAL_SCHEDULE_ENABLED=true` |
| 监控栈启动失败 | `docker compose -f docker-compose.prod.yml -f docker-compose.monitoring.yml logs prometheus grafana`；确认服务器能拉取 Docker Hub 镜像，且 `3001`、`9091` 未被占用 |
| 磁盘占用过高 | `df -h`、`docker system df`、清理悬空镜像与旧日志 |
| 端口被占用 | `ss -lntp \| grep -E '3000|3001|8080|9091|5432'`，修改 `.env` 中的映射端口后重启 |

## 9. 安全清单

| 项目 | 要求 |
|------|------|
| 数据库密码 | 使用强密码，禁止默认值 |
| JWT 密钥 | 使用足够长的随机字符串，定期轮换 |
| AI API Key | 仅通过环境变量或 Secret 注入 |
| 端口暴露 | 只开放前端入口；数据库与后端不直接对公网开放；管理端口 `9090` 不映射宿主机 |
| 监控入口 | Grafana `3001` 与 Prometheus `9091` 仅对可信 IP 开放，或通过 SSH 隧道访问 |
| Grafana 账号 | 修改默认 `admin/admin`，使用强密码 |
| 接口文档 | 生产环境保持 Swagger 关闭 |
| 传输安全 | 建议在 Nginx 或云负载均衡上配置 HTTPS |
| 数据备份 | 定期备份数据库，并将备份文件存放在独立位置 |
