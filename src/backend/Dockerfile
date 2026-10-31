# 后端镜像：Maven 构建 → JRE 运行
FROM eclipse-temurin:17-jdk AS build
WORKDIR /build

# 国内访问 Maven Central 慢，默认走阿里云镜像；需要直连时传 --build-arg MAVEN_MIRROR_URL=
ARG MAVEN_MIRROR_URL=https://maven.aliyun.com/repository/public
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN if [ -n "$MAVEN_MIRROR_URL" ]; then \
        mkdir -p /root/.m2 && \
        printf '<settings><mirrors><mirror><id>cn-mirror</id><mirrorOf>*</mirrorOf><url>%s</url></mirror></mirrors></settings>' "$MAVEN_MIRROR_URL" > /root/.m2/settings.xml; \
    fi \
    && chmod +x mvnw \
    && ./mvnw -B -DskipTests dependency:go-offline || true

COPY src src
RUN ./mvnw -B -DskipTests package

# JRE 运行（不用 alpine：onnxruntime 原生库在 glibc 上最稳）
FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /build/target/ragqa-*.jar /app/app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
