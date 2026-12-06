# 智能反诈系统

基于 Spring Boot 与 Spring AI 的反诈平台，提供可溯源 RAG 问答与工具调用式深度研判 Agent。

![Java 17](https://img.shields.io/badge/Java-17-007396?logo=openjdk&logoColor=white)
![Spring Boot 3.4](https://img.shields.io/badge/Spring%20Boot-3.4-6DB33F?logo=springboot&logoColor=white)
![Spring AI 1.1](https://img.shields.io/badge/Spring%20AI-1.1-6DB33F)
![Vue 3](https://img.shields.io/badge/Vue-3-4FC08D?logo=vuedotjs&logoColor=white)
[![CI/CD](https://img.shields.io/github/actions/workflow/status/wxcoding/llm-afs/ci-cd.yml?branch=master&label=CI%2FCD)](https://github.com/wxcoding/llm-afs/actions/workflows/ci-cd.yml)

## 在线体验

在线体验：[智能反诈系统](http://111.229.151.104:3000/)，默认账号 `admin`，密码 `admin123`。

> 演示环境为低配单机，内存紧张时可能短暂不可用；不影响评估，可看[界面预览](#界面预览)，或按[快速开始](#快速开始)在本地一键启动。

## 设计与取舍

- **混合检索与引用**：pgvector 与 PostgreSQL 全文并行召回，经 RRF 融合和可选 ReRank 精排；回答保留来源引用，单路检索故障时降级运行。
- **Agent 工具编排**：独立会话模式；先用确定性规则评估风险，再按需检索知识和案例，会话归属校验避免越权。
- **异步索引恢复**：向量入库状态可追踪；并发限流下提供线程池背压，服务重启后恢复中断任务。
- **上下文与容错**：长会话滚动摘要控制上下文；检索或模型异常时逐级降级，尽可能保留可用回答。
- **安全与可观测**：JWT 黑名单、登录限流和会话权限校验；Actuator 指标、RAG 离线评测与 Grafana 看板支持回归和运维。

## 界面预览

<details>
<summary>展开查看登录、首页、运行监控、问答、深度研判、知识库、审核和案例页面</summary>

| 登录 | 首页 |
| :---: | :---: |
| ![登录页](docs/images/login.png) | ![首页看板](docs/images/dashboard.png) |

| 运行监控 |
| :---: |
| ![运行监控](docs/images/monitor.png) |

| 智能问答 | 深度研判 Agent |
| :---: | :---: |
| ![智能问答与引用来源](docs/images/chat-citations.png) | ![深度研判 Agent](docs/images/agent.png) |

| 知识库 | 知识审核 |
| :---: | :---: |
| ![知识库管理](docs/images/knowledge.png) | ![知识审核](docs/images/audit.png) |

| 案例分析 |
| :---: |
| ![案例分析](docs/images/cases.png) |

</details>

## 快速开始

环境要求：Docker Compose 2.0+、阿里云百炼 API Key。Compose 会一并启动前端、后端、PostgreSQL 与 Redis。

```bash
git clone https://github.com/wxcoding/llm-afs.git && cd llm-afs
cp .env.example .env        # 至少填写 POSTGRES_PASSWORD 和 AI_DASHSCOPE_API_KEY
docker compose up -d --build
```

访问 <http://localhost:3000>，默认管理员账号 `admin`，密码 `admin123`（Flyway 迁移脚本 V16 初始化）。

> 默认使用百炼官方兼容接口；Chat、Embedding、ReRank 模型需先在百炼控制台开通并配置。服务器部署与运维见 [deployment.md](deployment.md)。

## 本地开发

- **后端**：JDK 17+、Maven 3.8+；先运行 `docker compose up -d postgres redis`，再执行 `cd afs-server && mvn spring-boot:run`。
- **前端**：Node.js 22+、pnpm 11.1.3；执行 `cd afs-web && pnpm install && pnpm dev`。
- 后端接口文档：<http://localhost:8080/swagger-ui.html>（生产环境默认关闭）。

## 测试与验证

```bash
(cd afs-server && mvn test)
(cd afs-web && pnpm exec vitest run)
```

最近一次验证：后端 **452 项（451 执行、0 失败、1 跳过）**，前端 **53 项通过**。后端跳过项是数据库迁移集成测试；无 Docker 环境时不会验证真实 PostgreSQL/pgvector 迁移链路。

## 监控与评测

- **运行指标**：首字耗时、回答耗时、降级率、检索耗时/召回条数、重排失败次数，以及深度研判的请求耗时、工具轮数和工具失败率，暴露在 `/actuator/prometheus`（容器内管理端口 `9090`）。
- **监控栈**：`docker compose -f docker-compose.yml -f docker-compose.monitoring.yml up -d`，Grafana 在 <http://localhost:3001>、Prometheus 在 <http://localhost:9091>，看板自动挂载。
- **离线评测**：`POST /api/eval/rag/run` 触发，报告写入 `target/eval-reports`；召回率、危险建议数等同步为 Prometheus Gauge。
- **定时评测**：设置 `EVAL_SCHEDULE_ENABLED=true` 后按 cron 自动执行（默认每天 03:00），可配置是否执行回答阶段与质量阈值。

Grafana 看板预览：

![Grafana 看板](docs/images/grafana.png)

详细部署、监控排障与评测操作见 [deployment.md](deployment.md)。

## 已知限制

- 演示环境为单机 Docker Compose 部署，低配机偶发不可用。
- 问答效果依赖阿里云百炼侧模型的开通状态与账户额度。
- 自动化测试以单元测试为主，尚未覆盖真实外部模型服务的端到端集成。

## 更多文档

- [系统架构与 RAG 流程](docs/系统架构.md)
- [RAG 检索与引用回归案例](docs/RAG评估集.md)
- [服务器部署与运维](deployment.md)
- [环境变量清单](.env.example)

## License

[MIT](LICENSE)
