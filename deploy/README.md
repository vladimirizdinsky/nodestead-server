# Raspberry Pi deployment

Step-by-step setup of a fresh Pi: [docs/raspberry-pi.md](../docs/raspberry-pi.md). This file is the technical reference.

`compose.yml` runs the Nodestead server behind a small [Caddy](https://caddyserver.com/) reverse proxy.
Only the proxy publishes a port (default `8080`). Memory limits fit a Raspberry Pi 3 B+ (1 GB RAM):
server `384m` (JVM heap 50 % of it), proxy `64m`.

## Setup on the Pi

Requires Docker Compose 2.24 or newer (optional `env_file`).

```bash
sudo mkdir -p /etc/nodestead /var/lib/nodestead/proxy
sudo install -d -o 10001 -m 700 /var/lib/nodestead/data   # server data, owned by the server user (uid 10001)
sudo cp deploy/.env.example /etc/nodestead/.env                    # compose variables, e.g. NODESTEAD_IMAGE
sudo cp deploy/nodestead.env.example /etc/nodestead/nodestead.env  # server environment
docker compose -f deploy/compose.yml --env-file /etc/nodestead/.env up -d
```

- `NODESTEAD_IMAGE` selects the server image. The default public image
  `ghcr.io/vladimirizdinsky/nodestead-server:latest` runs simulated devices only.
- `/etc/nodestead/` holds the configuration and device keys. It exists only on the Pi and is mounted read-only into the
  server at `/etc/nodestead`. Never commit its content.
- `/var/lib/nodestead/data/` (`NODESTEAD_DATA_DIR`) holds the server's own state: `users.json` (users, hashed
  invitation codes and device tokens). It is mounted read-write into the **server only** at `/var/lib/nodestead/data`
  (server setting `nodestead.dataDir`, env `NODESTEAD_DATA_DIR`, default `/var/lib/nodestead/data`) and survives
  container updates. The server runs as uid `10001`, so the host directory must be owned by it (mode `700`) – created by
  the `install -d` line above or by `deploy/agent/install.sh`. If Docker created it first (owned by root), fix it with
  `sudo chown 10001 /var/lib/nodestead/data && sudo chmod 700 /var/lib/nodestead/data`.
- `NODESTEAD_SERVER_URL` (in `/etc/nodestead/.env`, passed to the server; server setting `nodestead.serverUrl`) is the
  server's address as seen by the app in the home network, e.g. `http://<pi>:8080`. Admins get invitation links
  `<server URL>/invite/<code>` (`POST /api/invitations`). If it is not set, the link uses the address the admin's
  request was sent to. It must be `http://` or `https://` with a host and no path, query or fragment – otherwise the
  server fails to start. Set it only on the Pi – never commit the real address.
- `/var/lib/nodestead/proxy/` (`NODESTEAD_MAINTENANCE_DIR`) holds only the maintenance switch and is the only host
  directory mounted into the proxy, so the proxy never sees the server data.
- **Upgrading an existing Pi:** older setups used `NODESTEAD_MAINTENANCE_DIR=/var/lib/nodestead`. Change it in
  `/etc/nodestead/.env` to `/var/lib/nodestead/proxy`, create the two directories as above and run
  `docker compose … up -d` again.
- Both services restart automatically (`restart: unless-stopped`); the server has a healthcheck on `/api/status`.

## Inviting the first admin

Nobody can log in to the app on a fresh server, so the first admin is invited on the Pi with `nodestead-admin` in
the server container. `NODESTEAD_SERVER_URL` must be set (the link must point to an address the app can reach):

```bash
docker compose -f deploy/compose.yml --env-file /etc/nodestead/.env exec server nodestead-admin invite --role admin
docker compose -f deploy/compose.yml --env-file /etc/nodestead/.env exec server nodestead-admin invite --role admin --valid 15m
docker compose -f deploy/compose.yml --env-file /etc/nodestead/.env exec server nodestead-admin invite --role admin --light
```

- It prints the invitation link `<server URL>/invite/<code>` and its QR code. Scan the QR code with the phone (or
  open the link) and redeem the invitation in the app. Later invitations are created by admins in the app.
- `--role` is `admin`, `user` or `visitor`; `--valid` is `15m`, `1h` (default), `3h`, `6h` or `12h`.
- The QR code is drawn for a dark terminal background by default. Add `--light` if your terminal has a light
  background (dark modules on the light background). If the phone still can't read it, open the link instead.
- The command asks the running server to create the invitation (`POST /internal/invitations`, not part of the API),
  so the server stays the only writer of `users.json`. The server accepts this request only from loopback, i.e. from
  inside its own container. The proxy never forwards `/internal/*` (it answers `404`), so these endpoints are not
  reachable from outside the container even if the server's check failed.
- Exit codes: `0` success, `1` the server is not running or refused the request (the reason is printed), `2` invalid
  arguments.

## App download

The server offers the Nodestead app (APK) to browsers in the home network at `http://<pi>:8080/downloads/app`.

- The update agent writes the app release to `/var/lib/nodestead/apk` (directory: `NODESTEAD_APK_DIR`), mounted
  read-only into the server: `release.json` (`versionName`, `versionCode`, `requiredApiVersion`, `apk`, `sha256`,
  `signed`) and `nodestead.apk`. Both are replaced atomically; either may be missing. The server reads the directory
  from `nodestead.app.downloadDir` (env `NODESTEAD_APP_DOWNLOAD_DIR`, default `/var/lib/nodestead/apk`).
- `/downloads/app` shows the version and a link to `/downloads/nodestead.apk` (downloaded as
  `nodestead-<versionName>.apk`). The app is offered only if `release.json` is readable, the APK exists and the app is
  compatible with the server (same API major version, `requiredApiVersion` ≤ the server's API version); otherwise the
  page says "No app available yet" and the APK answers `404`.
- `GET /api/status` reports this `versionName` as `latestAppVersion`; without a compatible release it falls back to
  `NODESTEAD_LATEST_APP_VERSION`.
- **Local network only:** `/downloads/*` answers `403` to clients outside the private ranges (`10.0.0.0/8`,
  `172.16.0.0/12`, `192.168.0.0/16`, `127.0.0.0/8`, `fd00::/8`, `::1`). Caddy checks the connecting address
  (`remote_ip private_ranges`); the server checks again and trusts the last `X-Forwarded-For` entry only when the direct
  peer (the proxy) is private.

## Maintenance

While in maintenance, the proxy answers every request (incl. `GET /api/status`) with `503`, `Retry-After: 30` and a
`MaintenanceStatus` body (see `api-contract/openapi.yaml`):

```json
{"maintenance":{"active":true,"message":"The server is under maintenance, please try again shortly.","until":null}}
```

There are two triggers:

1. **Server not reachable** – restart, update or crash of the `server` container. The default message is used.
2. **Manual switch** – the file `/var/lib/nodestead/proxy/maintenance` exists (directory: `NODESTEAD_MAINTENANCE_DIR`).
   Its content (trimmed) is the `message`; an empty file gives the default message. The server keeps running.

   ```bash
   echo "Updating drivers, back in 5 minutes" | sudo tee /var/lib/nodestead/proxy/maintenance
   sudo rm /var/lib/nodestead/proxy/maintenance   # end maintenance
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

`test-maintenance.sh` (needs `docker`, `curl`, `jq`) starts the stack, checks both maintenance triggers and the download
page through the proxy, and stops it again.
It uses temporary directories for the maintenance file, the configuration and the app release; set `NODESTEAD_PORT` if port 8080 is taken.

```bash
./deploy/test-maintenance.sh
NODESTEAD_IMAGE=nodestead-server:local ./deploy/test-maintenance.sh   # e.g. an image built from this repo
```

The decision logic of the update agent is tested with [bats](https://github.com/bats-core/bats-core) (docker, the
registry, the GitHub API, downloads and the server status are stubbed, no Pi needed):

```bash
bats deploy/agent/test
```
