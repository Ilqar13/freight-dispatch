# syntax=docker/dockerfile:1
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src src
RUN mvn -q -B package -DskipTests

FROM eclipse-temurin:21-jre
# curl yalnız HEALTHCHECK üçün
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system app && useradd --system --gid app --home /app app
WORKDIR /app
COPY --from=build --chown=app:app /src/target/*.jar /app/app.jar
# Yüklənən fayllar (çat şəkilləri, səslər, təhvil şəkilləri): docker-compose-da "media" volume-u bura qoşulur
RUN mkdir -p /app/uploads/media && chown -R app:app /app/uploads
USER app
EXPOSE 8080
# Konteynerin yaddaş limitinə görə heap (sabit -Xmx əvəzinə); JAVA_OPTS ilə dəyişmək olar
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError" \
    SPRING_PROFILES_ACTIVE=prod
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
    CMD curl -fsS http://localhost:8080/actuator/health || exit 1
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
