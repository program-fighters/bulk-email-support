
FROM eclipse-temurin:21-jre

WORKDIR /app

RUN useradd --system --uid 10001 --create-home appuser \
    && mkdir -p /app/logs \
    && chown -R 10001 /app/logs

COPY target/bulk*.jar /app/app.jar

ENV LOG_DIR=/app/logs

USER 10001

VOLUME ["/app/logs"]

EXPOSE 8080

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
