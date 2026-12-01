# syntax=docker/dockerfile:1.7
# Build context is the repository root (the service needs the parent pom and platform-common).
#   docker build -f services/odds-service/Dockerfile .

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY services services
# The cache mount keeps ~/.m2 between builds without baking it into a layer.
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -pl services/odds-service -am package -DskipTests

FROM eclipse-temurin:21-jre
# curl is only for the container health check.
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --system --uid 10001 app
COPY --from=build /src/services/odds-service/target/app.jar /app/app.jar
USER 10001
EXPOSE 8081
# Size the heap from the container memory limit, not the host's RAM.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:+ExitOnOutOfMemoryError", "-jar", "/app/app.jar"]
