# Stage 1: Build the Spring Boot executable JAR
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app

# Copy pom.xml first to leverage Docker layer caching for dependencies
COPY pom.xml .
RUN mvn -B -q dependency:go-offline || true

# Copy application source and build the JAR (tests run in CI / locally)
COPY src ./src
RUN mvn -B clean package -DskipTests

# Stage 2: Minimal Java 21 runtime image
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# Run as a non-root user
RUN addgroup -S tomato && adduser -S tomato -G tomato
USER tomato

# Copy only the packaged Spring Boot executable JAR
COPY --from=build /app/target/tomato-live-backend-*.jar app.jar

EXPOSE 8080

# Render injects PORT at runtime; default to 8080 locally
ENV PORT=8080
ENTRYPOINT ["sh", "-c", "exec java -Dserver.port=${PORT:-8080} -jar /app/app.jar"]
