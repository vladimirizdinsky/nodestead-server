# Nodestead server

[![CI](https://github.com/vladimirizdinsky/nodestead-server/actions/workflows/ci.yml/badge.svg)](https://github.com/vladimirizdinsky/nodestead-server/actions/workflows/ci.yml)

Self-hosted smart home server written in **Kotlin** and **Ktor**, running on a Raspberry Pi.
It exposes the API used by the [Nodestead app](https://github.com/vladimirizdinsky/nodestead-app).

## Modules

| Module | Purpose |
|---|---|
| `api-contract` | OpenAPI specification of the app ↔ server API |
| `device-api` | Generic device abstraction (`Device`, `DeviceDriver`) |
| `fake-drivers` | Simulated devices for development and tests |
| `server` | Ktor application |

Real device drivers live in a separate private repository and are picked up automatically when present on the classpath (see [Real drivers](#real-drivers)).
Without them the server runs with simulated devices.

## Run locally

```bash
./gradlew :server:run                                   # http://localhost:8080/api/status
# or with Docker
./gradlew :server:installDist && docker compose up --build
```

Raspberry Pi deployment with maintenance mode: [`deploy/`](deploy/README.md), step-by-step setup guide:
[docs/raspberry-pi.md](docs/raspberry-pi.md).

Configuration is read from environment variables (see `server/src/main/resources/application.yaml`).

Released versions are available as a public Docker image (simulated devices only, `linux/arm64` and `linux/amd64`):

```bash
docker run -p 8080:8080 ghcr.io/vladimirizdinsky/nodestead-server:latest
```

### Real drivers

Real drivers are not a build dependency. The start script adds every JAR in `<app home>/drivers` to the classpath
(`/opt/nodestead/drivers` in the Docker image), and the drivers are found with `ServiceLoader`.
To use them, mount a local directory that holds the driver JARs:

```bash
docker run -p 8080:8080 -v /path/to/drivers:/opt/nodestead/drivers:ro <image>
```

The JARs must be readable by the container user (uid 10001).
If the directory is empty or no volume is mounted, the server runs with simulated devices.
The startup log names the drivers in use, e.g. `Drivers: fake (3 devices)`.
A private image can also add the JARs as one extra layer on top of the public image (`COPY *.jar /opt/nodestead/drivers/`).

## Test

```bash
./gradlew build detekt
```

## How this project is developed

Development is issue-driven and done together with Claude (AI):
features are written down as GitHub issues, approved by the owner,
implemented in pull requests and merged only after the owner's review. See [docs/workflow.md](docs/workflow.md) and [CONTRIBUTING.md](CONTRIBUTING.md).
