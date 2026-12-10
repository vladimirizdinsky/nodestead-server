# Raspberry Pi deployment

`compose.yml` runs the Nodestead server behind a small [Caddy](https://caddyserver.com/) reverse proxy.
Only the proxy publishes a port (default `8080`). Memory limits fit a Raspberry Pi 3 B+ (1 GB RAM):
server `384m` (JVM heap 50 % of it), proxy `64m`.

## Setup on the Pi

Requires Docker Compose 2.24 or newer (optional `env_file`).

```bash
sudo mkdir -p /etc/nodestead /var/lib/nodestead
sudo cp deploy/.env.example /etc/nodestead/.env                    # compose variables, e.g. NODESTEAD_IMAGE
sudo cp deploy/nodestead.env.example /etc/nodestead/nodestead.env  # server environment
docker compose -f deploy/compose.yml --env-file /etc/nodestead/.env up -d
```

- `NODESTEAD_IMAGE` selects the server image. The default public image
  `ghcr.io/vladimirizdinsky/nodestead-server:latest` runs simulated devices only.
- `/etc/nodestead/` holds the configuration and device keys. It exists only on the Pi and is mounted read-only into the
  server at `/etc/nodestead`. Never commit its content.
- Both services restart automatically (`restart: unless-stopped`); the server has a healthcheck on `/api/status`.

## Maintenance

While in maintenance, the proxy answers every request (incl. `GET /api/status`) with `503`, `Retry-After: 30` and a
`MaintenanceStatus` body (see `api-contract/openapi.yaml`):

```json
{"maintenance":{"active":true,"message":"The server is under maintenance, please try again shortly.","until":null}}
```

There are two triggers:

1. **Server not reachable** – restart, update or crash of the `server` container. The default message is used.
2. **Manual switch** – the file `/var/lib/nodestead/maintenance` exists (directory: `NODESTEAD_MAINTENANCE_DIR`).
   Its content (trimmed) is the `message`; an empty file gives the default message. The server keeps running.

   ```bash
   echo "Updating drivers, back in 5 minutes" | sudo tee /var/lib/nodestead/maintenance
   sudo rm /var/lib/nodestead/maintenance   # end maintenance
   ```

## Update agent

`agent/` contains `nodestead-agent`, which keeps the server up to date. The Pi pulls updates itself and GitHub never
connects to the Pi.

- **check** (every 15 minutes, `nodestead-agent-check.timer`): reads the digest of `nodestead-home:latest` in GHCR (one
  manifest request). If the digest differs from the deployed one, the agent pulls the image and marks it *pending*. A
  new image is detected by its **digest only**. The version (label `org.opencontainers.image.version`) is shown in logs
  and `status` only.
- **deploy** (at 03:00, `nodestead-agent-deploy.timer`, or `nodestead-agent deploy-now`) runs only when an image is
  pending:
  1. turns maintenance on
  2. pins the image by digest (`NODESTEAD_IMAGE=<repo>@sha256:…` in `/etc/nodestead/.env`) and runs
     `docker compose up -d server`
  3. waits for the server container's compose healthcheck (`/api/status`)
  4. turns maintenance off
- **rollback**: if the server isn't healthy within `NODESTEAD_AGENT_HEALTH_TIMEOUT` (default 300 s), the agent pins the
  previous image again and waits for it to become healthy. It remembers the failed digest and doesn't deploy it again
  until `latest` changes.
- The previous image is kept for rollback. Older images of the repository are removed.
- **check-app** (every 10 minutes, `nodestead-agent-app.timer`) keeps the newest `nodestead-app` APK that the running
  server supports in `/var/lib/nodestead/apk/` (`NODESTEAD_AGENT_APK_DIR`):
  1. reads `apiVersion` from `GET /api/status` of the server container itself (the proxy may answer 503). If the
     server is not reachable, the run is skipped.
  2. lists the releases of `vladimirizdinsky/nodestead-app` (`NODESTEAD_AGENT_APP_REPO`) via the public GitHub API, no
     token. The request is conditional (`ETag` in the agent state), so unchanged releases cost one `304` and no
     downloads. Drafts and pre-releases are skipped.
  3. newest first, downloads `release.json` of each release newer than the stored one (by `versionCode`) and stops at
     the first **compatible** one: same API major version and `requiredApiVersion` ≤ server `apiVersion`.
  4. downloads its APK (`apk`), verifies the SHA-256 (`sha256`) and moves `nodestead.apk` and the unchanged
     `release.json` into place. An APK with a wrong SHA-256 is discarded and the stored APK stays.
  5. if the server API version changed (e.g. after a rollback) and the stored APK is no longer compatible, it is
     replaced by the newest compatible release or removed.

  `nodestead-agent check-now` runs check and check-app.
- State (deployed / previous / pending / failed digest, last results) is kept in `/var/lib/nodestead/agent/state`.
  Logs go to the journal: `journalctl -u 'nodestead-agent-*'`.

### Setup on the Pi

Requires `docker buildx` (included in Docker CE as `docker-buildx-plugin`), `flock` (util-linux), `curl` and `jq`.

1. Create a GHCR read token: a **classic** personal access token with only the `read:packages` scope (GHCR does not
   accept fine-grained tokens). The agent runs as root, so log in as root:

   ```bash
   sudo docker login ghcr.io -u <github-user>   # paste the token as the password
   ```

2. Install the agent, its systemd units and `/etc/nodestead/agent.env` (from `agent/agent.env.example`; the compose file
   path is set to this checkout). Then enable the timers:

   ```bash
   sudo ./deploy/agent/install.sh
   ```

3. Check `/etc/nodestead/agent.env` and run a first check. `NODESTEAD_AGENT_REPO` is the watched repository (default
   `nodestead-home`, the image with drivers). The first deploy replaces any `NODESTEAD_IMAGE` in `.env`, e.g. the public
   default image.

   ```bash
   sudo nodestead-agent check-now
   sudo nodestead-agent status       # deployed and pending digest + version, stored app, last results
   sudo nodestead-agent deploy-now   # optional: deploy the pending image now instead of at 03:00
   ```

## Test

`test-maintenance.sh` (needs `docker`, `curl`, `jq`) starts the stack, checks both triggers and stops it again.
It uses temporary directories for the maintenance file and the configuration; set `NODESTEAD_PORT` if port 8080 is taken.

```bash
./deploy/test-maintenance.sh
NODESTEAD_IMAGE=nodestead-server:local ./deploy/test-maintenance.sh   # e.g. an image built from this repo
```

The decision logic of the update agent is tested with [bats](https://github.com/bats-core/bats-core) (docker, the
registry, the GitHub API, downloads and the server status are stubbed, no Pi needed):

```bash
bats deploy/agent/test
```
