FROM eclipse-temurin:17-jre-alpine

LABEL maintainer="devops@example.com"

RUN addgroup -S app && adduser -S app -G app

WORKDIR /app

# 由 spring-boot-maven-plugin 打包，finalName=api-gateway
COPY target/api-gateway.jar app.jar

RUN chown -R app:app /app

USER app

EXPOSE 8080

# JVM 参数：见设计文档 第12.1节
ENV JAVA_OPTS="-Xms512m -Xmx1024m -XX:+UseG1GC -XX:MaxGCPauseMillis=200 \
  -Djava.security.egd=file:/dev/./urandom \
  -Dfile.encoding=UTF-8"

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
