FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /workspace

COPY pom.xml mvnw mvnw.cmd ./
COPY .mvn .mvn
COPY src src

RUN chmod +x mvnw && ./mvnw -q -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app

COPY --from=build /workspace/target/ratelimiter-0.0.1-SNAPSHOT.jar app.jar

EXPOSE 7171

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
