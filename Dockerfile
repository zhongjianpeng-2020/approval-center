# syntax=docker/dockerfile:1
# ---------- 构建阶段：用 Maven 编译并打可执行 jar（含零构建前端静态资源） ----------
FROM maven:3.8.6-openjdk-8 AS build
WORKDIR /build

# 先只拷 pom，利用 layer 缓存下载依赖（首次构建需要网络访问 Maven 仓库；离线环境可换成本地私服或预先挂载 ~/.m2）
COPY pom.xml ./
RUN mvn -B -q -DskipTests dependency:go-offline || true

COPY src ./src
RUN mvn -B -DskipTests clean package

# ---------- 运行阶段：只要 JRE + jar ----------
FROM eclipse-temurin:8-jre
WORKDIR /app

ENV TZ=Asia/Shanghai \
    JAVA_OPTS=""

COPY --from=build /build/target/approval-center-1.0.0.jar /app/app.jar
RUN mkdir -p /app/data
VOLUME ["/app/data"]

EXPOSE 8080

# 默认使用 H2 文件库（数据落在 /app/data，已声明 VOLUME）；切 MySQL：
#   docker run -e SPRING_PROFILES_ACTIVE=mysql -e SPRING_DATASOURCE_URL=... -e SPRING_DATASOURCE_USERNAME=... -e SPRING_DATASOURCE_PASSWORD=... -p 8080:8080 <image>
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -Duser.timezone=Asia/Shanghai -jar /app/app.jar"]
