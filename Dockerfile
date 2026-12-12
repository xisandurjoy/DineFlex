FROM maven:3.9.13-eclipse-temurin-21-noble AS build
WORKDIR /build
COPY pom.xml .
COPY src/main ./src/main
RUN mvn -B -ntp -Dmaven.test.skip=true package

FROM eclipse-temurin:21-jre-jammy
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /build/target/DineFlex-*.jar /app/dineflex.jar
ENV SPRING_PROFILES_ACTIVE=production \
    SERVER_ADDRESS=0.0.0.0 \
    JAVA_TOOL_OPTIONS="-Xms32m -Xmx192m -XX:+UseSerialGC -XX:ActiveProcessorCount=1 -XX:ReservedCodeCacheSize=64m -XX:+ExitOnOutOfMemoryError" \
    SERVER_TOMCAT_THREADS_MAX=24 \
    SERVER_TOMCAT_THREADS_MIN_SPARE=2 \
    APP_LOCAL_DEMO_ACCESS=false \
    APP_DEMO_SEED=false
USER 10001:10001
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
    CMD curl --fail --silent --show-error --max-time 4 "http://127.0.0.1:${PORT:-${SERVER_PORT:-8080}}/health" || exit 1
ENTRYPOINT ["java", "-Djava.awt.headless=true", "-jar", "/app/dineflex.jar"]
