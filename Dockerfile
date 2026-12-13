# 1) TypeScript klientas
FROM node:24-alpine AS client
WORKDIR /build/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
RUN npm run build

# 2) Spring Boot jar (Java 21)
FROM eclipse-temurin:21-jdk AS server
WORKDIR /build
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN sh mvnw -B -q dependency:go-offline
COPY src src
COPY --from=client /build/src/main/resources/static/app.js /build/src/main/resources/static/auth.js src/main/resources/static/
RUN sh mvnw -B -q package -DskipTests

# 3) Vykdymo aplinka: JRE + docker CLI. CLI per prijungtą socket'ą kalbasi su host Docker serveriu ir paleidžia
#    atskirą apribotą konteinerį kiekvienam vykdymui; naudotojo kodas šiame konteineryje niekada nevykdomas.
FROM eclipse-temurin:21-jre
COPY --from=docker:28-cli /usr/local/bin/docker /usr/local/bin/docker
COPY --from=server /build/target/realtime-devboard-0.0.1-SNAPSHOT.jar /app/app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
