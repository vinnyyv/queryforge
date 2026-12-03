# ---- Frontend build stage: React + Vite, output goes to src/main/resources/static/app ----
FROM node:24-alpine AS web
WORKDIR /web
COPY frontend/package.json frontend/package-lock.json ./frontend/
RUN cd frontend && npm ci --no-audit --no-fund
COPY frontend ./frontend
RUN mkdir -p src/main/resources/static && cd frontend && npm run build

# ---- Build stage: Maven package ----
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build

# Copy only the pom first so the dependency layer is cached when the sources change
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
COPY --from=web /web/src/main/resources/static/app ./src/main/resources/static/app
RUN mvn -q -B package -DskipTests

# ---- Runtime stage: JRE only, for a small image and a small attack surface ----
FROM eclipse-temurin:21-jre
WORKDIR /app
ENV TZ=UTC
COPY --from=build /build/target/*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
