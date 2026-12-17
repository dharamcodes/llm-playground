# syntax=docker/dockerfile:1.7
# Build the Spring Boot fat JAR on the host first (`./gradlew bootJar -x test`, done automatically by ./deploy.sh)
# so Docker packaging reuses the warm host Gradle cache without downloading Gradle/Maven artifacts inside BuildKit.
FROM eclipse-temurin:27-jre
RUN groupadd --system --gid 10001 app && useradd --system --uid 10001 --gid app --no-create-home app
WORKDIR /app
COPY --chown=10001:10001 build/libs/*-SNAPSHOT.jar /app/app.jar
USER 10001:10001
EXPOSE 8080 8090
ENTRYPOINT ["java", "--enable-native-access=ALL-UNNAMED", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
