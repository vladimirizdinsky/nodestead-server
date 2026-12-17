# Runtime image for the Nodestead server.
# Build the distribution first: ./gradlew :server:installDist
# Base image is multi-arch (linux/amd64 for development, linux/arm64 for the Raspberry Pi).
FROM eclipse-temurin:21-jre

RUN useradd --system --create-home --uid 10001 nodestead
WORKDIR /opt/nodestead
COPY server/build/install/nodestead-server/ ./
# Real drivers: mount a directory with driver JARs here (or add them in a derived image).
# Empty directory = simulated (fake) devices.
RUN mkdir -p /opt/nodestead/drivers
# Admin CLI, e.g. `docker compose exec server nodestead-admin invite --role admin`.
RUN ln -s /opt/nodestead/bin/nodestead-admin /usr/local/bin/nodestead-admin

USER nodestead
EXPOSE 8080
# Keep memory low – the Raspberry Pi 3 Model B+ has 1 GB RAM.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=25 -XX:+UseSerialGC"
ENTRYPOINT ["./bin/nodestead-server"]
