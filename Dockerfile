# syntax=docker/dockerfile:1

# Build stage: package the application with the project's Maven Wrapper.
FROM eclipse-temurin:21-jdk-noble AS build

# unzip lets the wrapper use the .zip distribution whose SHA-256 is pinned.
RUN apt-get update \
 && apt-get install -y --no-install-recommends unzip \
 && rm -rf /var/lib/apt/lists/*

WORKDIR /workspace
COPY --chmod=0755 mvnw ./
COPY .mvn/wrapper/maven-wrapper.properties .mvn/wrapper/
COPY pom.xml ./
COPY src/main/ src/main/

# Only the dependency repository is cached. The wrapper downloads the Maven
# distribution, and checks its SHA-256, whenever this instruction runs.
# Tests are not run here because Testcontainers needs Docker; they run in CI
# and with ./mvnw verify.
RUN --mount=type=cache,target=/root/.m2/repository \
    ./mvnw --batch-mode --no-transfer-progress --strict-checksums \
      -Dmaven.test.skip=true clean package \
 && mv target/*.jar /workspace/app.jar

# Runtime stage: JRE only, non-root user.
FROM eclipse-temurin:21-jre-noble

RUN groupadd --system --gid 10001 taskpilot \
 && useradd --system --uid 10001 --gid taskpilot --no-create-home \
      --home-dir /nonexistent --shell /usr/sbin/nologin taskpilot

WORKDIR /app
COPY --from=build /workspace/app.jar app.jar

USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
