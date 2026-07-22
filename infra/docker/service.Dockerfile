# =============================================================================
# Shared runtime image for a prebuilt Jarvis Spring Boot module jar.
# -----------------------------------------------------------------------------
# Build context is a single module dir (apps/<svc>); build the jar first:
#   mvn -pl apps/<svc> -am -DskipTests package
# Then build the image (Dockerfile lives outside the context, referenced via -f):
#   docker build -f infra/docker/service.Dockerfile -t jarvis/<svc>:compose apps/<svc>
#
# Base matches the jib base (eclipse-temurin:21-jre-jammy) and java.version=21.
# =============================================================================
FROM eclipse-temurin:21-jre

WORKDIR /app

# Non-root runtime user + curl for the container healthcheck (actuator probes).
RUN groupadd -r jarvis && useradd -r -g jarvis -d /app jarvis \
    && apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

# Spring Boot repackage leaves exactly one executable *.jar (the plain jar is
# *.jar.original, which this glob does not match).
COPY target/*.jar /app/app.jar
RUN chown -R jarvis:jarvis /app

USER jarvis

ENV JAVA_OPTS="-XX:MaxRAMPercentage=75.0 -XX:+UseG1GC -XX:+ExitOnOutOfMemoryError"

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
