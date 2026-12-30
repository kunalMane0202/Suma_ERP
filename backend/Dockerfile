# syntax=docker/dockerfile:1
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY src ./src
RUN --mount=type=cache,target=/root/.m2/repository mvn -B -ntp package -DskipTests

FROM eclipse-temurin:21-jre
RUN groupadd --system suma && useradd --system --gid suma --home /app suma
WORKDIR /app
COPY --from=build /src/target/suma-tracking-tool-*.jar app.jar
RUN mkdir -p /app/uploads && chown -R suma:suma /app
USER suma
EXPOSE 10000
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
