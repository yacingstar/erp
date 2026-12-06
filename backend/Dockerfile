# syntax=docker/dockerfile:1
# ============ ERP BACKEND IMAGE ============
# Build (from deploy/):  docker compose -f compose.prod.yaml build backend
# The same image runs the web application (default) and the platform CLIs:
#   docker compose -f compose.prod.yaml run --rm backend onboard-tenant --name "..." ...
#   docker compose -f compose.prod.yaml run --rm backend update-tenant --tenant-id 10 --status SUSPENDED
#   docker compose -f compose.prod.yaml run --rm backend list-tenants
# Exact image tags: Temurin 25.0.5+8 (Java 25 LTS) on Ubuntu 24.04 "noble".

# ---------- 1. build: the Maven wrapper (same Maven version as dev), tests skipped (CI runs them) ----------
FROM eclipse-temurin:26.0.2.1_1-jdk-noble AS build
WORKDIR /build
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
# Windows checkouts may have CRLF line endings: the shell script must have LF to run here.
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw
# Dependencies first, in their own layer: a code change does not download them again. Tried 3 times: one broken
# download (seen once: "Premature EOF" while the wrapper fetched Maven) must not fail the whole deployment.
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q dependency:go-offline \
    || (sleep 5 && ./mvnw -B -q dependency:go-offline) || (sleep 15 && ./mvnw -B -q dependency:go-offline)
COPY src/ src/
# Then the jar, split in Spring Boot "layers" (dependencies / loader / application in separate folders: an update of the
# code only changes the small "application" layer of the image). mkdir: a layer without any file is not created.
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q package -DskipTests \
    && cp target/backend-*.jar app.jar \
    && java -Djarmode=tools -jar app.jar extract --layers --launcher --destination extracted \
    && mkdir -p extracted/dependencies extracted/spring-boot-loader extracted/snapshot-dependencies \
                extracted/application

# ---------- 2. runtime: JRE only, non-root ----------
FROM eclipse-temurin:26.0.2.1_1-jre-noble
# a fixed non-root user (no package is installed: nothing to download from the Ubuntu mirrors at build time)
RUN groupadd --system --gid 10001 erp \
    && useradd --system --uid 10001 --gid erp --no-create-home --home-dir /app --shell /usr/sbin/nologin erp
WORKDIR /app
COPY --from=build /build/extracted/dependencies/ ./
COPY --from=build /build/extracted/spring-boot-loader/ ./
COPY --from=build /build/extracted/snapshot-dependencies/ ./
COPY --from=build /build/extracted/application/ ./
# JAVA_OPTS: overridden by compose.prod.yaml (memory sized from the container limit); kept so "docker run" works too.
ENV TZ=Africa/Algiers \
    JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:+ExitOnOutOfMemoryError -Duser.timezone=Africa/Algiers"
USER erp:erp
EXPOSE 8080
# Docker (not Caddy) asks the app whether it is ready: Actuator readiness (application started + database reachable).
# No curl in the JRE image: bash's own /dev/tcp sends the HTTP request; healthy = the status line says 200.
HEALTHCHECK --interval=15s --timeout=5s --start-period=120s --retries=5 \
    CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/8080 && printf 'GET /actuator/health/readiness HTTP/1.0\\r\\nHost: localhost\\r\\n\\r\\n' >&3 && head -n 1 <&3 | grep -q ' 200 '"]
# "exec" = java becomes PID 1 (receives docker stop's SIGTERM: graceful shutdown); "$@" = the CLI arguments, if any.
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher \"$@\"", "--"]
