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
: "${NODESTEAD_AGENT_APP_REPO:=vladimirizdinsky/nodestead-app}"
: "${NODESTEAD_AGENT_APK_DIR:=/var/lib/nodestead/apk}"
: "${NODESTEAD_AGENT_GITHUB_API:=https://api.github.com}"

# Keys of the state file: digests (sha256:…), versions (display only), the image reference that was
# pinned before the last successful deploy (rollback target) and the results of the last runs.
# App check: ETag of the last release list, the server API version and the stored versionCode it was evaluated with.
STATE_KEYS=(DEPLOYED DEPLOYED_VERSION PREVIOUS_IMAGE PENDING PENDING_VERSION FAILED LAST_CHECK LAST_DEPLOY
  APP_ETAG APP_API_VERSION APP_STORED_CODE LAST_APP_CHECK)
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

# is_semver <version> – MAJOR.MINOR.PATCH, optionally followed by a pre-release / build suffix.
is_semver() { [[ "$1" =~ ^[0-9]+\.[0-9]+\.[0-9]+([-+].*)?$ ]]; }

# app_compatible <requiredApiVersion> <server apiVersion> – same major and required <= server
# (MAJOR.MINOR.PATCH compared numerically, a suffix is ignored).
app_compatible() {
  is_semver "$1" && is_semver "$2" || return 1
  local -a req api
  IFS=. read -r -a req <<<"${1%%[-+]*}"
  IFS=. read -r -a api <<<"${2%%[-+]*}"
  ((10#${req[0]} == 10#${api[0]})) || return 1
  ((10#${req[1]} < 10#${api[1]})) && return 0
  ((10#${req[1]} == 10#${api[1]} && 10#${req[2]} <= 10#${api[2]}))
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
  echo "${dir:-/var/lib/nodestead/proxy}/maintenance"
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

# GET /api/status of the server container itself (the proxy may answer 503 during maintenance).
server_status() { compose exec -T server curl -fsS --max-time 10 http://localhost:8080/api/status 2>/dev/null; }

# ---- GitHub access (public, no token; stubbed in the tests) ----------------------------------

# github_get <url> <etag> <body file> <header file> → HTTP status code (000 when not reachable)
github_get() {
  local -a args=(-sS --max-time 30 -o "$3" -D "$4" -w '%{http_code}' -H 'Accept: application/vnd.github+json')
  if [[ -n "$2" ]]; then args+=(-H "If-None-Match: $2"); fi
  curl "${args[@]}" "$1" 2>/dev/null || true
}
# download <url> <file> – follows the redirect of release assets
download() { curl -fsSL --max-time 600 --retry 2 -o "$2" "$1"; }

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

# ---- App releases (APK served by the server, see deploy/README.md) -------------------------

# app_field <release.json> <field> → value, empty when missing
app_field() { jq -r --arg f "$2" '.[$f] // empty | tostring' "$1" 2>/dev/null || true; }

# Installs a downloaded release (release.json + APK) in the APK directory after checking the SHA-256.
app_install() {
  local release="$1" url="$2" apk_tmp json_tmp sha
  apk_tmp="$(mktemp "$NODESTEAD_AGENT_APK_DIR/.nodestead.apk.XXXXXX")"
  if ! download "$url" "$apk_tmp"; then
    rm -f "$apk_tmp"
    err "download of $url failed"
    return 1
  fi
  sha="$(sha256sum "$apk_tmp" | cut -d' ' -f1)"
  if [[ "$sha" != "$(app_field "$release" sha256 | tr '[:upper:]' '[:lower:]')" ]]; then
    rm -f "$apk_tmp"
    err "SHA-256 of $url does not match release.json, discarded"
    return 2
  fi
  json_tmp="$(mktemp "$NODESTEAD_AGENT_APK_DIR/.release.json.XXXXXX")"
  cp "$release" "$json_tmp"
  chmod 644 "$apk_tmp" "$json_tmp"
  mv "$apk_tmp" "$NODESTEAD_AGENT_APK_DIR/nodestead.apk"
  mv "$json_tmp" "$NODESTEAD_AGENT_APK_DIR/release.json"
}

cmd_check_app() {
  local work rc=0
  work="$(mktemp -d)"
  check_app_in "$work" || rc=$?
  rm -rf "$work"
  return "$rc"
}

# check_app_in <work dir> – the app check; downloads go to the work dir and then into the APK directory.
check_app_in() {
  local work="$1" api stored stored_code stored_ok=0 etag code new_etag i count name json_url apk_url apk
  local release code_i required result=""
  state_load
  api="$(server_status | jq -r '.apiVersion // empty' 2>/dev/null || true)"
  if ! is_semver "$api"; then
    log "server not reachable, app check skipped"
    LAST_APP_CHECK="$(now) skipped: server not reachable"
    state_save
    return 0
  fi
  mkdir -p "$NODESTEAD_AGENT_APK_DIR"
  stored="$NODESTEAD_AGENT_APK_DIR/release.json"
  stored_code=""
  if [[ -f "$stored" && -f "$NODESTEAD_AGENT_APK_DIR/nodestead.apk" ]]; then
    stored_code="$(app_field "$stored" versionCode)"
    [[ "$stored_code" =~ ^[0-9]+$ ]] || stored_code=0
    if app_compatible "$(app_field "$stored" requiredApiVersion)" "$api"; then stored_ok=1; fi
  fi
  # The ETag is only valid for the API version and the stored APK the list was evaluated with.
  etag=""
  if [[ "$APP_API_VERSION" == "$api" && "$APP_STORED_CODE" == "$stored_code" ]] && { ((stored_ok)) || [[ -z "$stored_code" ]]; }; then
    etag="$APP_ETAG"
  fi

  code="$(github_get "$NODESTEAD_AGENT_GITHUB_API/repos/$NODESTEAD_AGENT_APP_REPO/releases?per_page=30" \
    "$etag" "$work/releases" "$work/headers")"
  case "$code" in
    304)
      log "app releases unchanged"
      LAST_APP_CHECK="$(now) unchanged"
      state_save
      return 0 ;;
    200) ;;
    *)
      err "cannot list the releases of $NODESTEAD_AGENT_APP_REPO (HTTP $code)"
      LAST_APP_CHECK="$(now) error: GitHub not reachable (HTTP $code)"
      state_save
      return 1 ;;
  esac
  new_etag="$(sed -n 's/^[Ee][Tt][Aa][Gg]:[[:space:]]*//p' "$work/headers" | tr -d '\r' | tail -n 1)"

  # Published releases with a release.json, newest first.
  if ! jq -c '[.[] | select((.draft | not) and (.prerelease | not))
          | select(any(.assets[]; .name == "release.json"))] | sort_by(.published_at) | reverse | .[]' \
    "$work/releases" >"$work/list" 2>/dev/null; then
    err "invalid release list of $NODESTEAD_AGENT_APP_REPO"
    LAST_APP_CHECK="$(now) error: invalid release list"
    state_save
    return 1
  fi
  count="$(wc -l <"$work/list")"
  for ((i = 1; i <= count; i++)); do
    name="$(sed -n "${i}p" "$work/list" | jq -r '.tag_name')"
    json_url="$(sed -n "${i}p" "$work/list" | jq -r '.assets[] | select(.name == "release.json") | .browser_download_url')"
    release="$work/release-$i.json"
    if ! download "$json_url" "$release"; then
      err "download of release.json of $name failed"
      LAST_APP_CHECK="$(now) error: download of release.json of $name failed"
      state_save
      return 1
    fi
    code_i="$(app_field "$release" versionCode)"
    required="$(app_field "$release" requiredApiVersion)"
    apk="$(app_field "$release" apk)"
    if [[ ! "$code_i" =~ ^[0-9]+$ || -z "$apk" || -z "$(app_field "$release" sha256)" ]]; then
      log "release $name: invalid release.json, skipped"
      continue
    fi
    # Releases up to the stored one are known already (only while the stored APK is still compatible).
    if ((stored_ok && code_i <= stored_code)); then break; fi
    if ! app_compatible "$required" "$api"; then
      log "release $name (versionCode $code_i) requires API $required, server has $api: skipped"
      continue
    fi
    apk_url="$(sed -n "${i}p" "$work/list" | jq -r --arg a "$apk" '.assets[] | select(.name == $a) | .browser_download_url')"
    if [[ -z "$apk_url" ]]; then
      log "release $name has no asset $apk, skipped"
      continue
    fi
    log "release $name (versionCode $code_i) is compatible with API $api, downloading $apk"
    if ! app_install "$release" "$apk_url"; then
      LAST_APP_CHECK="$(now) error: $apk of $name not stored (download or SHA-256 check failed)"
      state_save
      return 1
    fi
    result="stored $(app_field "$release" versionName) (versionCode $code_i)"
    stored_code="$code_i"
    break
  done

  if [[ -z "$result" ]]; then
    if [[ -n "$stored_code" ]] && ((!stored_ok)); then
      result="removed $(app_field "$stored" versionName) (no compatible release for API $api)"
      rm -f "$NODESTEAD_AGENT_APK_DIR/nodestead.apk" "$stored"
      stored_code=""
    elif [[ -n "$stored_code" ]]; then
      result="up to date"
    else
      stored_code=""
      result="no compatible release for API $api"
    fi
  fi
  log "app check: $result"
  APP_ETAG="$new_etag" APP_API_VERSION="$api" APP_STORED_CODE="$stored_code" LAST_APP_CHECK="$(now) $result"
  state_save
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
  printf 'app:         %s\n' "$(app_describe)"
  printf 'last app check: %s\n' "${LAST_APP_CHECK:-never}"
}

app_describe() {
  local json="$NODESTEAD_AGENT_APK_DIR/release.json"
  if [[ ! -f "$json" ]]; then echo none; return 0; fi
  printf '%s (versionCode %s, requires API %s)\n' "$(app_field "$json" versionName)" \
    "$(app_field "$json" versionCode)" "$(app_field "$json" requiredApiVersion)"
}
