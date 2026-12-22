FROM eclipse-temurin:21-jdk AS build

WORKDIR /app

COPY gradlew ./
COPY gradle/ gradle/
COPY build.gradle settings.gradle ./
COPY devine-core/build.gradle devine-core/
COPY devine-api/build.gradle devine-api/
COPY devine-realtime/build.gradle devine-realtime/
RUN ./gradlew dependencies --no-daemon

COPY devine-core/src/ devine-core/src/
COPY devine-api/src/ devine-api/src/
RUN ./gradlew :devine-api:bootJar --no-daemon -x test

FROM eclipse-temurin:21-jre-alpine

ENV TZ=Asia/Seoul

WORKDIR /app

RUN apk add --no-cache curl wget
COPY --from=build /app/devine-api/build/libs/*.jar app.jar

RUN addgroup -S spring && adduser -S spring -G spring
USER spring:spring

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "-Dspring.profiles.active=prod", "app.jar"]
