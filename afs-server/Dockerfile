FROM maven:3.9.9-eclipse-temurin-17 AS builder
WORKDIR /build
COPY pom.xml .
COPY src ./src
RUN mvn -B -DskipTests clean package

FROM eclipse-temurin:17-jre
WORKDIR /app
# 兜底时区：即使宿主机未挂载 /etc/localtime，JVM 仍按东八区记录 LocalDateTime
ENV TZ=Asia/Shanghai
COPY --from=builder /build/target/*.jar /app/app.jar
EXPOSE 8080
# 管理端点（健康检查/Prometheus 指标）独立端口
EXPOSE 9090
# 用 shell 形式启动，使 compose 中的 JAVA_OPTS 生效（exec 形式不会解析该变量）
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
