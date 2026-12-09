# syntax=docker/dockerfile:1
# One image, several roles: APP_MODE=api | scheduler | worker | all | cycle | migrate | seed-sources

FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN ./gradlew --no-daemon -q dependencies > /dev/null
COPY src/main src/main
RUN ./gradlew --no-daemon -q installDist

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 --home /app techpulse
COPY --from=build /src/build/install/techpulse /app
USER 10001
ENV APP_MODE=api \
    PORT=8080 \
    LOG_FORMAT=JSON \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
ENTRYPOINT ["/app/bin/techpulse"]
