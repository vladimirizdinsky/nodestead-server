#!/usr/bin/env bats
# App check of the update agent; the GitHub API, downloads and the server status are stubbed.
# Run: bats deploy/agent/test

setup() {
  export NODESTEAD_AGENT_CONFIG="$BATS_TEST_TMPDIR/no-agent.env"
  export NODESTEAD_AGENT_STATE_DIR="$BATS_TEST_TMPDIR/state"
  export NODESTEAD_AGENT_APK_DIR="$BATS_TEST_TMPDIR/apk"
  export NODESTEAD_ENV_FILE="$BATS_TEST_TMPDIR/.env"
  ASSETS="$BATS_TEST_TMPDIR/assets"
  CALLS="$BATS_TEST_TMPDIR/calls"
  RELEASES="$BATS_TEST_TMPDIR/releases.json"
  mkdir -p "$ASSETS"
  echo '[]' >"$RELEASES"
  : >"$CALLS"
  API=1.1.0
  # shellcheck source=../lib.sh
  source "$BATS_TEST_DIRNAME/../lib.sh"

  # Stubs: the server reports $API (empty = not reachable); GitHub answers $RELEASES with an ETag derived from its
  # content and 304 when the ETag matches; downloads are served from $ASSETS.
  server_status() {
    [[ -n "$API" ]] || return 1
    printf '{"apiVersion":"%s","minAppVersion":"0.1.0","latestAppVersion":null}' "$API"
  }
  github_get() {
    local etag
    etag="\"$(sha256sum "$RELEASES" | cut -c1-16)\""
    echo "list etag=${2:-none}" >>"$CALLS"
    if [[ "$2" == "$etag" ]]; then : >"$3"; echo 304; return 0; fi
    cp "$RELEASES" "$3"
    printf 'HTTP/2 200\r\netag: %s\r\n\r\n' "$etag" >"$4"
    echo 200
  }
  download() {
    echo "download ${1#https://example.test/}" >>"$CALLS"
    cp "$ASSETS/${1#https://example.test/}" "$2"
  }
}

# release <tag> <versionCode> <requiredApiVersion> [sha256] – publishes a release with release.json and an APK.
release() {
  local tag="$1" code="$2" required="$3" apk="nodestead-$1.apk" sha draft="${5:-false}"
  mkdir -p "$ASSETS/$tag"
  echo "apk $tag" >"$ASSETS/$tag/$apk"
  sha="${4:-$(sha256sum "$ASSETS/$tag/$apk" | cut -d' ' -f1)}"
  printf '{"versionName":"%s","versionCode":%s,"requiredApiVersion":"%s","apk":"%s","sha256":"%s","signed":true}\n' \
    "$tag" "$code" "$required" "$apk" "$sha" >"$ASSETS/$tag/release.json"
  # published_at follows the order of the release() calls
  jq --arg t "$tag" --arg a "$apk" --argjson d "$draft" \
    '[{tag_name: $t, draft: $d, prerelease: false, published_at: "2026-01-01T00:00:\(10 + length)Z",
       assets: [{name: "release.json", browser_download_url: "https://example.test/\($t)/release.json"},
                {name: $a, browser_download_url: "https://example.test/\($t)/\($a)"}]}] + .' \
    "$RELEASES" >"$RELEASES.tmp"
  mv "$RELEASES.tmp" "$RELEASES"
}

stored_version() { jq -r .versionName "$NODESTEAD_AGENT_APK_DIR/release.json"; }

@test "appCompatibleNeedsSameMajorAndNotNewerVersion" {
  app_compatible 1.0.0 1.1.0
  app_compatible 1.1.0 1.1.0
  app_compatible 1.0.9 1.1.0
  app_compatible 1.1.0 1.1.3-SNAPSHOT
  run app_compatible 1.2.0 1.1.0
  [ "$status" -ne 0 ]
  run app_compatible 1.1.1 1.1.0
  [ "$status" -ne 0 ]
  run app_compatible 0.9.0 1.1.0
  [ "$status" -ne 0 ]
  run app_compatible 2.0.0 1.1.0
  [ "$status" -ne 0 ]
  run app_compatible "" 1.1.0
  [ "$status" -ne 0 ]
  app_compatible 1.10.0 1.10.0
  run app_compatible 1.10.0 1.9.0
  [ "$status" -ne 0 ]
}

@test "newCompatibleReleaseIsStored" {
  release 0.1.0 100 1.0.0
  release 0.1.1 101 1.1.0
  run cmd_check_app
  [ "$status" -eq 0 ]
  [ "$(stored_version)" = 0.1.1 ]
  cmp "$ASSETS/0.1.1/release.json" "$NODESTEAD_AGENT_APK_DIR/release.json"
  cmp "$ASSETS/0.1.1/nodestead-0.1.1.apk" "$NODESTEAD_AGENT_APK_DIR/nodestead.apk"
  [ -z "$(find "$NODESTEAD_AGENT_APK_DIR" -name '.*' -type f)" ]
  run grep -c '^download 0.1.0/' "$CALLS"
  [ "$output" = 0 ]
  state_load
  [[ "$LAST_APP_CHECK" == *"stored 0.1.1 (versionCode 101)" ]]
  [ "$APP_API_VERSION" = 1.1.0 ]
}

@test "nextReleaseReplacesTheStoredOneAndStopsAtIt" {
  release 0.1.0 100 1.0.0
  cmd_check_app
  release 0.1.1 101 1.0.0
  : >"$CALLS"
  cmd_check_app
  [ "$(stored_version)" = 0.1.1 ]
  [ "$(grep -c '^download' "$CALLS")" = 2 ]
  : >"$CALLS"
  release 0.1.2 102 1.0.0 "" true
  cmd_check_app
  [ "$(stored_version)" = 0.1.1 ]
  [ "$(grep -c '^download 0.1.1/release.json' "$CALLS")" = 1 ]
  run grep -q '0.1.2' "$CALLS"
  [ "$status" -ne 0 ]
}

@test "releaseNeedingANewerMinorOrOtherMajorIsNotStored" {
  release 0.1.0 100 1.0.0
  release 0.2.0 200 2.0.0
  release 0.1.5 150 1.2.0
  run cmd_check_app
  [ "$status" -eq 0 ]
  [ "$(stored_version)" = 0.1.0 ]
  run grep -q 'download 0.1.5/nodestead\|download 0.2.0/nodestead' "$CALLS"
  [ "$status" -ne 0 ]
}

@test "onlyIncompatibleReleasesStoreNothing" {
  release 0.2.0 200 1.2.0
  run cmd_check_app
  [ "$status" -eq 0 ]
  [ ! -e "$NODESTEAD_AGENT_APK_DIR/nodestead.apk" ]
  state_load
  [[ "$LAST_APP_CHECK" == *"no compatible release for API 1.1.0" ]]
}

@test "apkWithWrongSha256IsNeverStoredAndThePreviousOneStays" {
  release 0.1.0 100 1.0.0
  cmd_check_app
  release 0.1.1 101 1.0.0 0000000000000000000000000000000000000000000000000000000000000000
  run cmd_check_app
  [ "$status" -eq 1 ]
  [[ "$output" == *"SHA-256"* ]]
  [ "$(stored_version)" = 0.1.0 ]
  cmp "$ASSETS/0.1.0/nodestead-0.1.0.apk" "$NODESTEAD_AGENT_APK_DIR/nodestead.apk"
  [ "$(find "$NODESTEAD_AGENT_APK_DIR" -type f | wc -l)" = 2 ]
  state_load
  [[ "$LAST_APP_CHECK" == *"error:"* ]]
}

@test "unchangedReleasesCostOneConditionalRequest" {
  release 0.1.0 100 1.0.0
  cmd_check_app
  : >"$CALLS"
  run cmd_check_app
  [ "$status" -eq 0 ]
  [ "$(wc -l <"$CALLS")" = 1 ]
  grep -q '^list etag="' "$CALLS"
  state_load
  [[ "$LAST_APP_CHECK" == *unchanged ]]
  [ "$(stored_version)" = 0.1.0 ]
}

@test "serverNotReachableSkipsTheRun" {
  release 0.1.0 100 1.0.0
  API=""
  run cmd_check_app
  [ "$status" -eq 0 ]
  [ ! -s "$CALLS" ]
  [ ! -e "$NODESTEAD_AGENT_APK_DIR/release.json" ]
  state_load
  [[ "$LAST_APP_CHECK" == *"skipped: server not reachable" ]]
}

@test "storedApkBecomingIncompatibleIsReplacedByTheNewestCompatibleOne" {
  release 0.1.0 100 1.0.0
  release 0.1.1 101 1.1.0
  cmd_check_app
  [ "$(stored_version)" = 0.1.1 ]
  API=1.0.5
  : >"$CALLS"
  cmd_check_app
  grep -qx 'list etag=none' "$CALLS"
  [ "$(stored_version)" = 0.1.0 ]
}

@test "storedApkBecomingIncompatibleIsRemovedWithoutACompatibleRelease" {
  release 0.1.1 101 1.1.0
  cmd_check_app
  API=1.0.0
  cmd_check_app
  [ ! -e "$NODESTEAD_AGENT_APK_DIR/release.json" ]
  [ ! -e "$NODESTEAD_AGENT_APK_DIR/nodestead.apk" ]
  state_load
  [[ "$LAST_APP_CHECK" == *"removed 0.1.1"* ]]
}

@test "serverUpgradeMakesAnUnchangedNewerReleaseCompatible" {
  release 0.1.0 100 1.0.0
  release 0.2.0 200 1.2.0
  cmd_check_app
  [ "$(stored_version)" = 0.1.0 ]
  API=1.2.0
  cmd_check_app
  [ "$(stored_version)" = 0.2.0 ]
}

@test "statusShowsTheStoredAppAndTheLastAppCheck" {
  release 0.1.1 101 1.0.0
  cmd_check_app
  run "$BATS_TEST_DIRNAME/../nodestead-agent" status
  [ "$status" -eq 0 ]
  [[ "$output" == *"app:         0.1.1 (versionCode 101, requires API 1.0.0)"* ]]
  [[ "$output" == *"last app check: "*"stored 0.1.1"* ]]
}

@test "deletedApkIsRestoredAlthoughReleasesAreUnchanged" {
  release 0.1.0 100 1.0.0
  cmd_check_app
  rm "$NODESTEAD_AGENT_APK_DIR/nodestead.apk" "$NODESTEAD_AGENT_APK_DIR/release.json"
  : >"$CALLS"
  cmd_check_app
  grep -qx 'list etag=none' "$CALLS"
  [ "$(stored_version)" = 0.1.0 ]
}

@test "onlyIncompatibleReleasesCostOneConditionalRequestWhenUnchanged" {
  release 0.2.0 200 1.2.0
  cmd_check_app
  : >"$CALLS"
  cmd_check_app
  [ "$(wc -l <"$CALLS")" = 1 ]
  run grep -q 'etag=none' "$CALLS"
  [ "$status" -ne 0 ]
}
