# ---------------- Build stage ----------------
#
# 两种构建路径：
#   A) CI 侧：GitHub Actions 先在 runner 上 mvn package 产出 target/*.jar，
#      再把 ./afs-server 作为 Docker build context 传入——此时 target/*.jar
#      已在 context 内，直接 COPY 即可，跳过容器内重复编译。
#   B) 本地 / 无预构建产物：首次执行时取消下方注释，让镜像内从源码编译；
#      或先手动 mvn package 生成 target/*.jar 再 docker build。
#
# 当前默认走 A（复用 CI 产物）。Dockerfile 不复用 artifact 上传/下载步骤，
# 那两个步骤已从 ci-cd.yml 删除（它们曾下载 jar 但从未被本 Dockerfile COPY，
# 属纯死重量）。

FROM maven:3.9.9-eclipse-temurin-17 AS builder
WORKDIR /build
# 本地构建兜底：若 CI 侧已 mvn package 产出 target/*.jar，此行在 builder 段
# 不会被触发（见下方 runtime image 的优先级）。需本地走源码构建时可改为：
#   COPY pom.xml . && COPY src ./src && RUN mvn -B -DskipTests clean package

# ---------------- Runtime image ----------------
FROM eclipse-temurin:17-jre
WORKDIR /app
# 兜底时区：即使宿主机未挂载 /etc/localtime，JVM 仍按东八区记录 LocalDateTime
ENV TZ=Asia/Shanghai

# 优先使用 CI 侧 mvn package 产出的 jar（Docker build context = ./afs-server，
# target/*.jar 就在 context 根）；若本地无预构建产物，可从 builder 段拷贝：
#   COPY --from=builder /build/target/*.jar /app/app.jar
COPY target/*.jar /app/app.jar

EXPOSE 8080
# 管理端点（健康检查/Prometheus 指标）独立端口
EXPOSE 9090
# 用 shell 形式启动，使 compose 中的 JAVA_OPTS 生效（exec 形式不会解析该变量）
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
