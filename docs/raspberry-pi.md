# Raspberry Pi setup guide

Step by step from a fresh Raspberry Pi to a Nodestead server that updates itself and offers the matching app (APK) in
the home network. Every command is run on the Pi over SSH unless the step says otherwise.

The technical details (how the update agent decides, maintenance responses, download rules) are in
[`deploy/README.md`](../deploy/README.md). This guide only lists what to do.

All names below are examples: the Pi is called `nodestead` (reachable as `nodestead.local`), the GitHub user is
`<github-user>`. Replace them with your own values. Never commit any of the files from `/etc/nodestead/`.

## 1. Install Raspberry Pi OS

On your computer, with [Raspberry Pi Imager](https://www.raspberrypi.com/software/):

1. Device: your Raspberry Pi model. Operating system: **Raspberry Pi OS (other) → Raspberry Pi OS Lite (64-bit)**.
2. In the OS customisation settings set the hostname (`nodestead`), a user name and password, your Wi-Fi (or use a
   network cable) and on the *Services* tab **enable SSH**.
3. Write the SD card, put it into the Pi and power it on. Wait about two minutes, then connect:

   ```bash
   ssh <user>@nodestead.local
   ```

Update the system and install the tools needed later:

```bash
sudo apt update
sudo apt full-upgrade -y
sudo apt install -y git curl jq
sudo reboot
```

Reconnect with `ssh` after the reboot.

## 2. Install Docker and Docker Compose

Use Docker's official install script. It installs Docker Engine together with the `docker compose` and `docker buildx`
plugins that the stack and the agent need.

```bash
curl -fsSL https://get.docker.com -o /tmp/get-docker.sh
sudo sh /tmp/get-docker.sh
```

Check the versions – Docker Compose must be **2.24 or newer**:

```bash
sudo docker version
sudo docker compose version
sudo docker buildx version
```

Docker starts automatically at boot. All `docker` commands in this guide use `sudo`, because the update agent also runs
as root and uses root's GHCR login.

### Enable memory limits

`deploy/compose.yml` limits the memory of the containers (server 384 MB, proxy 64 MB), and the server's JVM heap is a
share of that limit. Raspberry Pi OS disables the memory cgroup by default; Docker then ignores the limits,
`docker compose up -d` prints a warning like `Your kernel does not support memory limit capabilities …` for both
services and the JVM sizes its heap from the whole RAM of the Pi. Enable the memory cgroup before the first start of the stack.

The kernel command line is `/boot/firmware/cmdline.txt`. It is a **single line** – the options must be appended to it,
never put on a new line. Back it up, append the options and reboot:

```bash
sudo cp -n /boot/firmware/cmdline.txt /boot/firmware/cmdline.txt.bak   # -n: keep the first (original) backup
grep -q 'cgroup_memory=1' /boot/firmware/cmdline.txt \
  || sudo sed -i '1 s/$/ cgroup_enable=memory cgroup_memory=1/' /boot/firmware/cmdline.txt
cat /boot/firmware/cmdline.txt   # still one line, ending with "cgroup_enable=memory cgroup_memory=1"
sudo reboot
```

The `grep` guard makes sure the options are appended only once and `cp -n` keeps the original backup, even if the
commands are run again. If the Pi doesn't boot afterwards, put the SD card into your computer and restore
`cmdline.txt` from `cmdline.txt.bak` (the `bootfs` partition).

Reconnect with `ssh` after the reboot and check that Docker supports memory limits now:

```bash
sudo docker info 2>&1 | grep -i 'memory limit'
```

The command prints nothing when the limits are supported. A `WARNING: No memory limit support` means the options are
not active – check `cat /proc/cmdline`.

If the stack is **already running** (you enable the limits later), recreate the containers so that the limits apply:

```bash
sudo docker compose -f /opt/nodestead/deploy/compose.yml --env-file /etc/nodestead/.env up -d --force-recreate
```

## 3. Log in to GHCR with the read token

The agent pulls images from the GitHub Container Registry (GHCR). It needs a read-only token.

1. On GitHub: **Settings → Developer settings → Personal access tokens → Tokens (classic) → Generate new token
   (classic)**. Name it e.g. `nodestead-pi`, choose an expiration and select **only** the `read:packages` scope.
   GHCR does not accept fine-grained tokens. Copy the token.
2. On the Pi, log in **as root** and paste the token as the password:

   ```bash
   sudo docker login ghcr.io -u <github-user>
   ```

   Docker stores the login in `/root/.docker/config.json`. It prints `Login Succeeded`.

When the token expires, create a new one and run `sudo docker login ghcr.io -u <github-user>` again.

## 4. Get the deployment files

The compose file, the Caddy configuration and the agent come from this repository. Check it out to `/opt/nodestead`:

```bash
sudo git clone https://github.com/vladimirizdinsky/nodestead-server.git /opt/nodestead
```

## 5. Create the configuration in `/etc/nodestead/`

```bash
sudo mkdir -p /etc/nodestead /var/lib/nodestead/proxy
sudo install -d -o 10001 -m 700 /var/lib/nodestead/data   # server data, owned by the server user (uid 10001)
sudo cp /opt/nodestead/deploy/.env.example /etc/nodestead/.env
sudo cp /opt/nodestead/deploy/nodestead.env.example /etc/nodestead/nodestead.env
sudo chmod 600 /etc/nodestead/.env /etc/nodestead/nodestead.env
```

- `/etc/nodestead/.env` – variables of the compose stack. The defaults are fine to start with:

  ```ini
  NODESTEAD_IMAGE=ghcr.io/vladimirizdinsky/nodestead-server:latest
  NODESTEAD_PORT=8080
  NODESTEAD_MAINTENANCE_DIR=/var/lib/nodestead/proxy
  NODESTEAD_CONFIG_DIR=/etc/nodestead
  NODESTEAD_APK_DIR=/var/lib/nodestead/apk
  NODESTEAD_DATA_DIR=/var/lib/nodestead/data
  NODESTEAD_SERVER_URL=http://<pi>:8080
  ```

  `NODESTEAD_IMAGE` is managed by the update agent after the first deploy – don't edit it by hand except for a manual
  rollback (step 11). `NODESTEAD_SERVER_URL` is the Pi's address in the home network, used in invitation links.
- `/etc/nodestead/nodestead.env` – environment of the server, e.g.:

  ```ini
  NODESTEAD_MIN_APP_VERSION=0.1.0
  NODESTEAD_LATEST_APP_VERSION=0.1.0
  NODESTEAD_MAINTENANCE=false
  ```

  All server variables are listed in `server/src/main/resources/application.yaml`.

Edit a file with `sudo nano /etc/nodestead/<file>` if you want to change a value. Device configuration and keys also
belong in `/etc/nodestead/`; they exist only on the Pi.

## 6. Start the server for the first time

```bash
sudo docker compose -f /opt/nodestead/deploy/compose.yml --env-file /etc/nodestead/.env up -d
sudo docker compose -f /opt/nodestead/deploy/compose.yml --env-file /etc/nodestead/.env ps
```

This starts the public image (simulated devices only) and the proxy. After about a minute the `server` service is
`healthy`. Check it:

```bash
curl -s http://localhost:8080/api/status | jq
```

The response contains `apiVersion`, `minAppVersion`, `latestAppVersion` and `maintenance`. A `503` with a `maintenance` body means the server is still
starting – wait a moment and try again.

## 7. Install the update agent

```bash
sudo /opt/nodestead/deploy/agent/install.sh
```

The script installs `nodestead-agent` to `/usr/local/bin`, the systemd units, and creates `/etc/nodestead/agent.env`
(from `deploy/agent/agent.env.example`, compose file `/opt/nodestead/deploy/compose.yml`). It enables and starts the
three timers and lists them:

| Timer | What it does |
|---|---|
| `nodestead-agent-check.timer` | every 15 minutes: pulls a new server image when `latest` changed |
| `nodestead-agent-deploy.timer` | at 03:00: deploys a pulled image (with health check and rollback) |
| `nodestead-agent-app.timer` | every 10 minutes: downloads the newest app APK the running server supports |

Check `/etc/nodestead/agent.env` (`sudo cat /etc/nodestead/agent.env`). The example values work as they are:

```ini
NODESTEAD_AGENT_REPO=ghcr.io/vladimirizdinsky/nodestead-home
NODESTEAD_COMPOSE_FILE=/opt/nodestead/deploy/compose.yml
NODESTEAD_ENV_FILE=/etc/nodestead/.env
NODESTEAD_AGENT_STATE_DIR=/var/lib/nodestead/agent
NODESTEAD_AGENT_HEALTH_TIMEOUT=300
NODESTEAD_AGENT_APP_REPO=vladimirizdinsky/nodestead-app
NODESTEAD_AGENT_APK_DIR=/var/lib/nodestead/apk
```

`NODESTEAD_AGENT_REPO` is the image the agent watches and deploys. The default `nodestead-home` is the image with real
drivers: the first deploy replaces the public image from step 6 with it, and the GHCR token must be able to read it. To
stay on the public image with simulated devices, set it to `ghcr.io/vladimirizdinsky/nodestead-server`
(`sudo nano /etc/nodestead/agent.env`).

## 8. First deployment

Run a check now instead of waiting for the timer, then deploy the pulled image right away instead of at 03:00:

```bash
sudo nodestead-agent check-now
sudo nodestead-agent status
sudo nodestead-agent deploy-now
```

- `check-now` prints `new image sha256:… pulling` and `pulled … deploy pending`. An `error: cannot read the digest`
  means the GHCR login (step 3) is missing or the token has expired.
- `deploy-now` switches maintenance on, starts the new image, waits until it is healthy and switches maintenance off.
  It replaces `NODESTEAD_IMAGE` in `/etc/nodestead/.env` with the deployed image pinned by digest.

Finally, fetch the app for the new server and check the result:

```bash
sudo nodestead-agent check-now
sudo nodestead-agent status
```

From now on everything runs on its own: new images are pulled within 15 minutes and deployed at 03:00, new app
releases are downloaded within 10 minutes.

## 9. Check the status and the logs

```bash
sudo nodestead-agent status
```

```text
repository:  ghcr.io/vladimirizdinsky/nodestead-home
deployed:    sha256:… (version 0.4.0)
pending:     none
previous:    ghcr.io/vladimirizdinsky/nodestead-server:latest
failed:      none
last check:  2026-01-01 10:15:00 CET up-to-date
last deploy: 2026-01-01 10:05:00 CET ok: sha256:… (version 0.4.0)
app:         0.3.0 (versionCode 3, requires API 1.1.0)
last app check: 2026-01-01 10:10:00 CET stored 0.3.0 (versionCode 3)
```

- `pending` – an image pulled but not deployed yet (it is deployed at 03:00).
- `failed` – an image that did not become healthy and was rolled back; it is not deployed again until `latest` changes.
- `app: none` – no compatible app release yet; the download page says "No app available yet".

Logs:

```bash
sudo journalctl -u 'nodestead-agent-*' --since today          # update agent
sudo journalctl -u 'nodestead-agent-*' -f                     # follow live
systemctl list-timers 'nodestead-agent-*'                     # next runs of the timers
sudo docker compose -f /opt/nodestead/deploy/compose.yml --env-file /etc/nodestead/.env logs --tail 100 server
sudo docker compose -f /opt/nodestead/deploy/compose.yml --env-file /etc/nodestead/.env logs --tail 100 proxy
```

## 10. Check the app download page

On a phone or computer **in the home network**, open:

```text
http://nodestead.local:8080/downloads/app
```

If `nodestead.local` doesn't resolve (some Android phones don't support `.local` names), use the Pi's address in the
home network instead – show it on the Pi with `hostname -I`.

The page shows the app version and a download link. On Android, open the downloaded `nodestead-<version>.apk` and allow
the installation from the browser when asked. "No app available yet" means the agent has not downloaded a compatible
release yet (see `app:` in `nodestead-agent status`). The page is not available from outside the home network (`403`).

## 11. Maintenance

### Maintenance on and off

While maintenance is on, the app shows the message and the server keeps running.

```bash
echo "Changing the configuration, back in 10 minutes" | sudo tee /var/lib/nodestead/proxy/maintenance   # on
sudo rm /var/lib/nodestead/proxy/maintenance                                                            # off
```

An automatic deploy also switches maintenance off when it finishes, so don't leave maintenance on over 03:00 if a deploy
is pending.

### Manual deploy

To deploy a pulled image now instead of at 03:00:

```bash
sudo nodestead-agent check-now    # pull the newest image if there is one
sudo nodestead-agent deploy-now   # prints "nothing to deploy" if nothing is pending
```

### Rollback

A deploy whose server doesn't become healthy within 5 minutes is **rolled back automatically**. `nodestead-agent status`
then shows it under `failed` and `last deploy: … rolled back`.

To go back by hand to the previous image (e.g. the new version is healthy but misbehaves):

```bash
sudo nodestead-agent status                      # note the "previous:" image
echo "Rolling back, back in a few minutes" | sudo tee /var/lib/nodestead/proxy/maintenance
sudo nano /etc/nodestead/.env                    # set NODESTEAD_IMAGE=<the previous image>
sudo docker compose -f /opt/nodestead/deploy/compose.yml --env-file /etc/nodestead/.env up -d server
sudo docker compose -f /opt/nodestead/deploy/compose.yml --env-file /etc/nodestead/.env ps   # wait for "healthy"
sudo rm /var/lib/nodestead/proxy/maintenance
sudo nodestead-agent check-now                   # keep the app compatible with the restored server
```

If `previous:` is `none`, delete the `NODESTEAD_IMAGE` line instead – the stack then uses the public default image.

The agent still remembers the newer image as deployed (`deployed:` in `status`), so it doesn't deploy that image again.
The next new image in GHCR is deployed as usual.

### Update the deployment files

The agent updates only the server image. When `deploy/compose.yml`, the Caddy configuration or the agent change in this
repository, update the checkout, re-run the installer (it keeps the existing `/etc/nodestead/agent.env`) and restart the
stack:

```bash
sudo git -C /opt/nodestead pull
sudo /opt/nodestead/deploy/agent/install.sh
sudo docker compose -f /opt/nodestead/deploy/compose.yml --env-file /etc/nodestead/.env up -d
```
