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

Real device drivers live in a separate private repository and are picked up automatically when present on the classpath.
Without them the server runs with simulated devices.

## Run locally

```bash
./gradlew :server:run                                   # http://localhost:8080/api/status
# or with Docker
./gradlew :server:installDist && docker compose up --build
```

Configuration is read from environment variables (see `server/src/main/resources/application.yaml`).

Released versions are available as a public Docker image (simulated devices only, `linux/arm64` and `linux/amd64`):

```bash
docker run -p 8080:8080 ghcr.io/vladimirizdinsky/nodestead-server:latest
```

## Test

```bash
./gradlew build detekt
```

## How this project is developed

Development is issue-driven and done together with Claude (AI):
features are written down as GitHub issues, approved by the owner,
implemented in pull requests and merged only after the owner's review. See [docs/workflow.md](docs/workflow.md) and [CONTRIBUTING.md](CONTRIBUTING.md).
