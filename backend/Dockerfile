FROM maven:3.9-eclipse-temurin-21 AS base
WORKDIR /api
COPY pom.xml settings.xml ./
COPY src src
FROM base AS checks
CMD ["mvn","-B","-ntp","-s","settings.xml","clean","verify"]
FROM base AS build
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -s settings.xml -DskipTests package
FROM eclipse-temurin:21-jre-jammy
WORKDIR /app
RUN mkdir -p /data/materialcraft && chown 10001:10001 /data/materialcraft
COPY --from=build /api/target/materialcraft.jar app.jar
USER 10001:10001
ENV TZ=UTC
ENTRYPOINT ["java","-Djava.awt.headless=true","-jar","app.jar"]
