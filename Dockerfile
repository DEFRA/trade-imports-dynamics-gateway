################################################################################
# Base image for every stage. Keep its major in step with .java-version
# and <java.version> in pom.xml.
# Dependabot moves the tag here, the only image line it reads in this file.
################################################################################
FROM amazoncorretto:27.0.1-alpine3.24 AS corretto

################################################################################
# Stage 1: Build
# - Full JDK for compilation, Maven from the wrapper
# - Create executable JAR
################################################################################
FROM corretto AS build

WORKDIR /build

COPY mvnw pom.xml ./
COPY .mvn ./.mvn

RUN ./mvnw dependency:go-offline -B

COPY src ./src
COPY config ./config

RUN ./mvnw clean package -DskipTests -B

################################################################################
# Stage 2: Development (run pre-built JAR)
# - For local development with docker compose
################################################################################
FROM corretto AS development

WORKDIR /app

RUN apk add --no-cache curl bash

COPY --from=build /build/target/*.jar app.jar

USER nobody

EXPOSE 8088

HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
  CMD curl -f http://localhost:8088/health || exit 1

ENTRYPOINT ["java", "-jar", "app.jar"]

################################################################################
# Stage 3: Dev-run (Maven source mount)
# - Maven wrapper present; no pre-built JAR
# - Mount src/ from host for live recompile via `docker compose restart`
################################################################################
FROM corretto AS dev-run

WORKDIR /app

RUN apk add --no-cache curl bash

# The build stage's Maven cache holds every dependency and the wrapper's Maven
COPY --from=build /root/.m2 /root/.m2
COPY mvnw pom.xml ./
COPY .mvn ./.mvn

COPY src ./src
COPY config ./config

EXPOSE 8088

HEALTHCHECK --interval=30s --timeout=10s --start-period=60s --retries=5 \
  CMD curl -f http://localhost:8088/health || exit 1

CMD ["./mvnw", "spring-boot:run", "-Dspring-boot.run.profiles=local"]

################################################################################
# Stage 4: Production
# - Minimal runtime image
# - Meets all CDP platform requirements
################################################################################
FROM corretto AS production

WORKDIR /app

# CDP PLATFORM REQUIREMENTS:
# - curl: Required for ECS healthcheck
# - shell: Required for CMD-SHELL healthcheck
RUN apk add --no-cache curl

COPY --from=build /build/target/*.jar app.jar

USER nobody

EXPOSE 8088

HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
  CMD curl -f http://localhost:8088/health || exit 1

ENTRYPOINT ["java", "-jar", "app.jar"]
