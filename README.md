# 智能反诈系统

面向反诈知识问答的 RAG 系统。以知识库与诈骗案例为可信数据源，通过混合检索 + ReRank 精排为通义千问组装上下文，回答附带来源引用并支持流式多轮对话。

![Java 17](https://img.shields.io/badge/Java-17-007396?logo=openjdk&logoColor=white)
![Spring Boot 3.4](https://img.shields.io/badge/Spring%20Boot-3.4-6DB33F?logo=springboot&logoColor=white)
![Spring AI 1.1](https://img.shields.io/badge/Spring%20AI-1.1-6DB33F)
![Vue 3](https://img.shields.io/badge/Vue-3-4FC08D?logo=vuedotjs&logoColor=white)
[![CI/CD](https://img.shields.io/github/actions/workflow/status/wxcoding/llm-afs/ci-cd.yml?branch=master&label=CI%2FCD)](https://github.com/wxcoding/llm-afs/actions/workflows/ci-cd.yml)

## 在线体验

在线体验：[智能反诈系统](http://111.229.151.104:3000/)，默认账号 `admin`，密码 `admin123`。

> 演示环境为低配单机，内存紧张时可能短暂不可用；不影响评估，可看[界面预览](#界面预览)，或按[快速开始](#快速开始)在本地一键启动。

## 设计与取舍

- **混合检索而非纯向量**：短词和专有名词在向量空间区分度低，纯向量召回对精确关键词的命中不稳定；pgvector 与 PostgreSQL 全文并行召回，RRF 融合后可选 ReRank 精排；任一路超时或失败降级为单通道，不阻断主流程。
- **可溯源引用与一致性**：仅展示重排分数达标的片段，分数归一化到 0~1；模型降级时同步清空来源，保证历史回放与首次渲染一致。
- **全链路兜底**：向量检索超时 → 仅全文召回；检索整体失败 → 纯向量；RAG 失败 → 纯对话；AI 异常 → 差异化错误提示。
- **异步入库状态机**：`PENDING → PROCESSING → SUCCESS/FAILED` 全程可追溯，Embedding 接口并发限流下线程池使用 CallerRunsPolicy 背压，服务重启自动恢复中断任务。
- **长会话上下文压缩**：未摘要消息超过 14 条时，把较早对话压缩为不超过 600 字的滚动摘要，仅保留最近 10 条完整消息，避免提示词随会话无限膨胀。
- **深度研判 Agent**：独立的 agent 会话模式，模型自主选择知识检索、案例检索、风险评估、报告模板四类工具，最多 3 轮；工具或模型异常时降级为检索摘要，不影响快速问答链路。
- **安全与工程化**：JWT + Redis 黑名单可吊销令牌，登录失败计数锁定，会话逐条校验归属防止水平越权；50+ 测试类、400+ 单测，CI 每次 push 执行构建、测试与镜像推送。
- **可观测与回归**：首字/回答耗时、降级、检索与重排失败等指标经 Actuator 暴露；RAG 离线评测（召回率、危险建议数）可手动或定时执行，并同步到 Grafana 面板。

## 快速开始

环境要求：Docker Compose 2.0+、阿里云百炼 API Key。Compose 会一并启动前端、后端、PostgreSQL 与 Redis。

```bash
git clone https://github.com/wxcoding/llm-afs.git && cd llm-afs
cp .env.example .env        # 至少填写 POSTGRES_PASSWORD 和 AI_DASHSCOPE_API_KEY
docker compose up -d --build
```

访问 <http://localhost:3000>，默认管理员账号 `admin`，密码 `admin123`（Flyway 迁移脚本 V16 初始化）。

> 默认使用百炼官方兼容接口，Chat、Embedding、ReRank 模型需先在百炼控制台开通并配置正确名称。服务器部署与运维见 [deployment.md](deployment.md)。

## 本地开发

后端依赖：JDK 17+、Maven 3.8+；先 `docker compose up -d postgres redis` 启动数据库与缓存，再 `cd afs-server && mvn spring-boot:run`。

前端依赖：Node.js 22+、pnpm 11.1.3；`cd afs-web && pnpm install && pnpm dev`。

后端启动后接口文档位于 <http://localhost:8080/swagger-ui.html>（生产默认关闭）。

## 界面预览

<details>
<summary>展开查看全部页面（智能问答 / 登录 / 看板 / 知识库 / 案例）</summary>

| 智能问答（附引用来源） | 登录页 |
| :---: | :---: |
| ![智能问答](docs/images/chat-citations.png) | ![登录页](docs/images/login.png) |

| 首页看板 | 智能问答欢迎页 |
| :---: | :---: |
| ![首页看板](docs/images/dashboard.png) | ![智能问答欢迎](docs/images/chat-welcome.png) |

| 知识库管理 | 案例分析 |
| :---: | :---: |
| ![知识库管理](docs/images/knowledge.png) | ![案例分析](docs/images/cases.png) |

</details>

## 监控与评测

- **运行指标**：首字耗时、回答耗时、降级率、检索耗时/召回条数、重排失败次数，以及深度研判的请求耗时、工具轮数和工具失败率，暴露在 `/actuator/prometheus`（容器内管理端口 `9090`）。
- **监控栈**：`docker compose -f docker-compose.yml -f docker-compose.monitoring.yml up -d`，Grafana 在 <http://localhost:3001>、Prometheus 在 <http://localhost:9091>，看板自动挂载。
- **离线评测**：`POST /api/eval/rag/run` 触发，报告写入 `target/eval-reports`；召回率、危险建议数等同步为 Prometheus Gauge。
- **定时评测**：设置 `EVAL_SCHEDULE_ENABLED=true` 后按 cron 自动执行（默认每天 03:00），可配置是否执行回答阶段与质量阈值。

详细部署、监控排障与评测操作见 [deployment.md](deployment.md)。

## 已知限制

- 演示环境为单机 Docker Compose 部署，低配机偶发不可用。
- 问答效果依赖阿里云百炼侧模型的开通状态与账户额度。
- 测试以 Mockito 单元测试为主，未包含依赖真实外部服务的集成测试。

## 更多文档

- [系统架构与 RAG 流程](docs/系统架构.md)
- [RAG 检索与引用回归案例](docs/RAG评估集.md)
- [服务器部署与运维](deployment.md)
- [环境变量清单](.env.example)

## License

[MIT](LICENSE)
