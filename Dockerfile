# The web UI, then the jar with the UI inside it, then a small layered runtime image.
FROM node:22-slim AS web
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY web/ ./
RUN npm run build

FROM eclipse-temurin:25-jdk AS build
WORKDIR /app
COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN sh mvnw -B -ntp -q dependency:go-offline
COPY src src
COPY --from=web /web/dist src/main/resources/static
RUN sh mvnw -B -ntp -q package -DskipTests \
    && java -Djarmode=tools -jar target/query-xray-*.jar extract --layers --destination layers --application-filename app.jar

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 app
WORKDIR /app
COPY --from=build /app/layers/dependencies/ ./
COPY --from=build /app/layers/spring-boot-loader/ ./
COPY --from=build /app/layers/snapshot-dependencies/ ./
COPY --from=build /app/layers/application/ ./
USER app
EXPOSE 8401
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-jar", "app.jar"]
