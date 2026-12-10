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

## Test

`test-maintenance.sh` (needs `docker`, `curl`, `jq`) starts the stack, checks both triggers and stops it again.
It uses temporary directories for the maintenance file and the configuration; set `NODESTEAD_PORT` if port 8080 is taken.

```bash
./deploy/test-maintenance.sh
NODESTEAD_IMAGE=nodestead-server:local ./deploy/test-maintenance.sh   # e.g. an image built from this repo
```
