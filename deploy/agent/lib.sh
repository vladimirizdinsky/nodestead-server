# shellcheck shell=bash
# Nodestead update agent – functions sourced by nodestead-agent and by the bats tests.
# Decisions are pure functions (decide_*). Docker and the registry are reached only through the
# wrappers in "Docker access", which the tests replace with stubs.

: "${NODESTEAD_AGENT_REPO:=ghcr.io/vladimirizdinsky/nodestead-home}"
: "${NODESTEAD_AGENT_STATE_DIR:=/var/lib/nodestead/agent}"
: "${NODESTEAD_ENV_FILE:=/etc/nodestead/.env}"
: "${NODESTEAD_COMPOSE_FILE:=/opt/nodestead/deploy/compose.yml}"
: "${NODESTEAD_AGENT_HEALTH_TIMEOUT:=300}"
: "${NODESTEAD_AGENT_HEALTH_POLL:=5}"

# Keys of the state file: digests (sha256:…), versions (display only), the image reference that was
# pinned before the last successful deploy (rollback target) and the results of the last runs.
STATE_KEYS=(DEPLOYED DEPLOYED_VERSION PREVIOUS_IMAGE PENDING PENDING_VERSION FAILED LAST_CHECK LAST_DEPLOY)
MAINTENANCE_BY_AGENT=0

log() { printf '%s\n' "$*"; }
err() { printf 'error: %s\n' "$*" >&2; }
now() { date '+%Y-%m-%d %H:%M:%S %Z'; }

# ---- Decisions -------------------------------------------------------------------------------

# decide_check <latest> <deployed> <pending> <failed> → up-to-date | pending | failed | pull
# A new image is detected by its digest only; versions are never compared.
decide_check() {
  local latest="$1" deployed="$2" pending="$3" failed="$4"
  if [[ "$latest" == "$deployed" ]]; then echo up-to-date
  elif [[ "$latest" == "$pending" ]]; then echo pending
  elif [[ "$latest" == "$failed" ]]; then echo failed
  else echo pull
  fi
}

# decide_deploy <pending> <deployed> <failed> → deploy | nothing
decide_deploy() {
  local pending="$1" deployed="$2" failed="$3"
  if [[ -n "$pending" && "$pending" != "$deployed" && "$pending" != "$failed" ]]; then echo deploy
  else echo nothing
  fi
}

# decide_health <container health> <elapsed seconds> <timeout seconds> → healthy | wait | rollback
decide_health() {
  local status="$1" elapsed="$2" timeout="$3"
  case "$status" in
    healthy) echo healthy ;;
    unhealthy | exited | dead) echo rollback ;;
    *) if ((elapsed >= timeout)); then echo rollback; else echo wait; fi ;;
  esac
}

# ---- State -----------------------------------------------------------------------------------

state_file() { echo "$NODESTEAD_AGENT_STATE_DIR/state"; }

state_load() {
  local key value
  for key in "${STATE_KEYS[@]}"; do printf -v "$key" '%s' ""; done
  [[ -f "$(state_file)" ]] || return 0
  while IFS='=' read -r key value; do
    if [[ " ${STATE_KEYS[*]} " == *" $key "* ]]; then printf -v "$key" '%s' "$value"; fi
  done <"$(state_file)"
}

state_save() {
  local key file
  file="$(state_file)"
  mkdir -p "$NODESTEAD_AGENT_STATE_DIR"
  for key in "${STATE_KEYS[@]}"; do printf '%s=%s\n' "$key" "${!key}"; done >"$file.tmp"
  mv "$file.tmp" "$file"
}

# ---- Compose environment file (/etc/nodestead/.env) ------------------------------------------

# env_get <key> → value (last occurrence, surrounding double quotes removed)
env_get() {
  local line value=""
  [[ -f "$NODESTEAD_ENV_FILE" ]] || return 0
  while IFS= read -r line || [[ -n "$line" ]]; do
    if [[ "$line" == "$1="* ]]; then value="${line#"$1="}"; fi
  done <"$NODESTEAD_ENV_FILE"
  value="${value%\"}"
  printf '%s' "${value#\"}"
}

# env_set <key> <value> – replaces the key in place (or appends it); an empty value removes it.
env_set() {
  local key="$1" value="$2" line done=0 tmp="$NODESTEAD_ENV_FILE.tmp"
  (umask 077 && touch "$NODESTEAD_ENV_FILE" && : >"$tmp")
  while IFS= read -r line || [[ -n "$line" ]]; do
    if [[ "$line" == "$key="* ]]; then
      if ((done == 0)) && [[ -n "$value" ]]; then printf '%s=%s\n' "$key" "$value"; fi
      done=1
    else
      printf '%s\n' "$line"
    fi
  done <"$NODESTEAD_ENV_FILE" >"$tmp"
  if ((done == 0)) && [[ -n "$value" ]]; then printf '%s=%s\n' "$key" "$value" >>"$tmp"; fi
  chmod --reference="$NODESTEAD_ENV_FILE" "$tmp"
  mv "$tmp" "$NODESTEAD_ENV_FILE"
}

# Digest of the deployed image: from the state, or from a digest pin in .env (first run).
deployed_digest() {
  local image
  if [[ -n "$DEPLOYED" ]]; then echo "$DEPLOYED"; return 0; fi
  image="$(env_get NODESTEAD_IMAGE)"
  if [[ "$image" == "$NODESTEAD_AGENT_REPO@sha256:"* ]]; then echo "${image#"$NODESTEAD_AGENT_REPO@"}"; fi
}

# ---- Maintenance (proxy answers 503 while the file exists, see deploy/README.md) -------------

maintenance_file() {
  local dir
  dir="$(env_get NODESTEAD_MAINTENANCE_DIR)"
  echo "${dir:-/var/lib/nodestead}/maintenance"
}

maintenance_on() {
  local file
  file="$(maintenance_file)"
  mkdir -p "$(dirname "$file")"
  printf '%s\n' "$1" >"$file"
  MAINTENANCE_BY_AGENT=1
}

maintenance_off() {
  rm -f "$(maintenance_file)"
  MAINTENANCE_BY_AGENT=0
}

# Turns maintenance off only if this run turned it on (a manual switch stays untouched).
maintenance_cleanup() {
  if ((MAINTENANCE_BY_AGENT)); then maintenance_off; fi
}

# ---- Docker access (stubbed in the tests) ----------------------------------------------------

compose() { docker compose -f "$NODESTEAD_COMPOSE_FILE" --env-file "$NODESTEAD_ENV_FILE" "$@"; }
# One manifest request (uses the credentials of `docker login ghcr.io`).
registry_digest() { docker buildx imagetools inspect --format '{{.Manifest.Digest}}' "$1"; }
image_pull() { docker pull --quiet "$1" >/dev/null; }
image_version() {
  docker image inspect --format '{{index .Config.Labels "org.opencontainers.image.version"}}' "$1" 2>/dev/null |
    grep -v '^<no value>$' || true
}
image_remove() { docker image rm "$1" >/dev/null 2>&1 || true; }
server_up() { compose up -d server; }
server_health() {
  local id
  id="$(compose ps -q server 2>/dev/null || true)"
  if [[ -z "$id" ]]; then echo missing; return 0; fi
  docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id" 2>/dev/null ||
    echo missing
}

# Waits for the compose healthcheck of the server container (not the proxy, which answers 503).
wait_healthy() {
  local start=$SECONDS status
  while true; do
    status="$(server_health)"
    case "$(decide_health "$status" $((SECONDS - start)) "$NODESTEAD_AGENT_HEALTH_TIMEOUT")" in
      healthy) return 0 ;;
      rollback) err "server is '$status' after $((SECONDS - start)) s"; return 1 ;;
    esac
    sleep "$NODESTEAD_AGENT_HEALTH_POLL"
  done
}

# Removes a pulled image of the repository unless it is deployed or the rollback target.
drop_image() {
  local ref="$NODESTEAD_AGENT_REPO@$1"
  if [[ -z "$1" || "$1" == "$(deployed_digest)" || "$ref" == "$PREVIOUS_IMAGE" ]]; then return 0; fi
  image_remove "$ref"
}

# ---- Commands --------------------------------------------------------------------------------

cmd_check() {
  local latest deployed decision version
  state_load
  deployed="$(deployed_digest)"
  latest="$(registry_digest "$NODESTEAD_AGENT_REPO:latest" || true)"
  if [[ "$latest" != sha256:* ]]; then
    err "cannot read the digest of $NODESTEAD_AGENT_REPO:latest"
    LAST_CHECK="$(now) error: registry not reachable"
    state_save
    return 1
  fi
  decision="$(decide_check "$latest" "$deployed" "$PENDING" "$FAILED")"
  case "$decision" in
    up-to-date | failed)
      # latest went back to an image that is deployed or failed: an older pending image is stale.
      if [[ -n "$PENDING" ]]; then
        log "latest is $latest again, dropping pending $PENDING"
        drop_image "$PENDING"
        PENDING="" PENDING_VERSION=""
      fi
      if [[ "$decision" == failed ]]; then
        log "latest $latest failed the health check before, not deploying it until latest changes"
      else
        log "up to date: $latest"
      fi ;;
    pending) log "already pulled, deploy pending: $latest (version $PENDING_VERSION)" ;;
    pull)
      log "new image $latest, pulling"
      if ! image_pull "$NODESTEAD_AGENT_REPO@$latest"; then
        err "pull of $NODESTEAD_AGENT_REPO@$latest failed"
        LAST_CHECK="$(now) error: pull failed"
        state_save
        return 1
      fi
      version="$(image_version "$NODESTEAD_AGENT_REPO@$latest")"
      drop_image "$PENDING"
      PENDING="$latest" PENDING_VERSION="${version:-unknown}"
      log "pulled $latest (version $PENDING_VERSION), deploy pending" ;;
  esac
  LAST_CHECK="$(now) $decision"
  state_save
}

cmd_deploy() {
  local deployed target old_image version dropped
  state_load
  deployed="$(deployed_digest)"
  if [[ "$(decide_deploy "$PENDING" "$deployed" "$FAILED")" != deploy ]]; then
    log "nothing to deploy"
    return 0
  fi
  target="$NODESTEAD_AGENT_REPO@$PENDING"
  version="$PENDING_VERSION"
  old_image="$(env_get NODESTEAD_IMAGE)"
  log "deploying $PENDING (version $version), current image ${old_image:-default}"
  maintenance_on "Updating Nodestead to version $version, back in a few minutes."
  env_set NODESTEAD_IMAGE "$target"
  if server_up && wait_healthy; then
    dropped="$PREVIOUS_IMAGE"
    PREVIOUS_IMAGE="$old_image" DEPLOYED="$PENDING" DEPLOYED_VERSION="$version" PENDING="" PENDING_VERSION=""
    LAST_DEPLOY="$(now) ok: $DEPLOYED (version $version)"
    state_save
    # Keep the new previous image for rollback; only older images of the repository are removed.
    if [[ "$dropped" == "$NODESTEAD_AGENT_REPO@"* && "$dropped" != "$old_image" && "$dropped" != "$target" ]]; then
      image_remove "$dropped"
    fi
    maintenance_off
    log "deployed $DEPLOYED (version $version)"
    return 0
  fi
  err "deploy of $PENDING failed, rolling back to ${old_image:-the default image}"
  env_set NODESTEAD_IMAGE "$old_image"
  FAILED="$PENDING" PENDING="" PENDING_VERSION=""
  if server_up && wait_healthy; then
    LAST_DEPLOY="$(now) rolled back: $FAILED (version $version) failed the health check"
  else
    LAST_DEPLOY="$(now) error: rollback to ${old_image:-the default image} is not healthy"
    err "rollback to ${old_image:-the default image} is not healthy"
  fi
  state_save
  image_remove "$target"
  maintenance_off
  return 1
}

describe() { if [[ -z "$1" ]]; then echo none; else echo "$1 (version ${2:-unknown})"; fi; }

cmd_status() {
  state_load
  printf 'repository:  %s\n' "$NODESTEAD_AGENT_REPO"
  printf 'deployed:    %s\n' "$(describe "$(deployed_digest)" "$DEPLOYED_VERSION")"
  printf 'pending:     %s\n' "$(describe "$PENDING" "$PENDING_VERSION")"
  printf 'previous:    %s\n' "${PREVIOUS_IMAGE:-none}"
  printf 'failed:      %s\n' "${FAILED:-none}"
  printf 'last check:  %s\n' "${LAST_CHECK:-never}"
  printf 'last deploy: %s\n' "${LAST_DEPLOY:-never}"
}
