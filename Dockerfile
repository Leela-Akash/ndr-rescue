# ---- build stage -------------------------------------------------------
FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B -DskipTests package \
 && java -Djarmode=tools -jar target/app.jar extract --destination /extracted

# ---- runtime stage -----------------------------------------------------
FROM eclipse-temurin:21-jre-alpine
RUN addgroup -g 1001 -S app && adduser -S app -u 1001 -G app
WORKDIR /app
RUN chown app:app /app
COPY --from=build --chown=app:app /extracted/ ./
USER app

# Tuned for Render free (512 MB RAM, 0.1 CPU). Override with the JAVA_OPTS env var to experiment.
# AppCDS, lazy init and a single JIT thread were measured on 22 Dec and gave no gain beyond noise
# (see docs/PERF.md), so they are not used.
ENV JAVA_OPTS="-XX:+UseSerialGC -Xms64m -Xmx200m -XX:MaxMetaspaceSize=96m \
 -XX:ReservedCodeCacheSize=40m -Xss512k -XX:TieredStopAtLevel=1 \
 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"

EXPOSE 10000
# exec so the JVM is PID 1 and receives SIGTERM for a graceful shutdown
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
