#!/usr/bin/env bats
# Decision logic of the update agent; docker and the registry are stubbed. Run: bats deploy/agent/test

REPO=ghcr.io/example/nodestead-home
OLD=sha256:1111
NEW=sha256:2222
NEWER=sha256:3333

setup() {
  export NODESTEAD_AGENT_CONFIG="$BATS_TEST_TMPDIR/no-agent.env"
  export NODESTEAD_AGENT_REPO="$REPO"
  export NODESTEAD_AGENT_STATE_DIR="$BATS_TEST_TMPDIR/state"
  export NODESTEAD_ENV_FILE="$BATS_TEST_TMPDIR/.env"
  export NODESTEAD_AGENT_HEALTH_TIMEOUT=0 NODESTEAD_AGENT_HEALTH_POLL=0
  MAINTENANCE="$BATS_TEST_TMPDIR/maintenance-dir/maintenance"
  CALLS="$BATS_TEST_TMPDIR/calls"
  printf 'NODESTEAD_PORT=8080\nNODESTEAD_IMAGE=%s@%s\nNODESTEAD_MAINTENANCE_DIR=%s\n' \
    "$REPO" "$OLD" "$BATS_TEST_TMPDIR/maintenance-dir" >"$NODESTEAD_ENV_FILE"
  : >"$CALLS"
  LATEST="$NEW"
  BROKEN=""
  # shellcheck source=../lib.sh
  source "$BATS_TEST_DIRNAME/../lib.sh"

  # Stubs: the registry answers $LATEST, an image pinned to $BROKEN never gets healthy.
  registry_digest() { echo "$LATEST"; }
  image_pull() { echo "pull $1" >>"$CALLS"; }
  image_version() { echo "1.2.0-d0.3.0"; }
  image_remove() { echo "remove $1" >>"$CALLS"; }
  server_up() {
    local maintenance=off
    [[ -f "$MAINTENANCE" ]] && maintenance=on
    echo "up $(env_get NODESTEAD_IMAGE) maintenance=$maintenance" >>"$CALLS"
  }
  server_health() {
    if [[ -n "$BROKEN" && "$(env_get NODESTEAD_IMAGE)" == "$REPO@$BROKEN" ]]; then echo starting; else echo healthy; fi
  }
}

@test "decideCheckUsesTheDigestOnly" {
  [ "$(decide_check "$OLD" "$OLD" "" "")" = up-to-date ]
  [ "$(decide_check "$NEW" "$OLD" "$NEW" "")" = pending ]
  [ "$(decide_check "$NEW" "$OLD" "" "$NEW")" = failed ]
  [ "$(decide_check "$NEW" "$OLD" "" "")" = pull ]
  [ "$(decide_check "$NEWER" "$OLD" "$NEW" "$NEW")" = pull ]
}

@test "decideDeployNeedsANewPendingImage" {
  [ "$(decide_deploy "$NEW" "$OLD" "")" = deploy ]
  [ "$(decide_deploy "" "$OLD" "")" = nothing ]
  [ "$(decide_deploy "$OLD" "$OLD" "")" = nothing ]
  [ "$(decide_deploy "$NEW" "$OLD" "$NEW")" = nothing ]
}

@test "decideHealthRollsBackWhenUnhealthyOrTimedOut" {
  [ "$(decide_health healthy 10 300)" = healthy ]
  [ "$(decide_health starting 10 300)" = wait ]
  [ "$(decide_health starting 300 300)" = rollback ]
  [ "$(decide_health unhealthy 10 300)" = rollback ]
  [ "$(decide_health exited 10 300)" = rollback ]
}

@test "checkPullsAChangedDigestAndMarksItPending" {
  run cmd_check
  [ "$status" -eq 0 ]
  state_load
  [ "$PENDING" = "$NEW" ]
  [ "$PENDING_VERSION" = "1.2.0-d0.3.0" ]
  [[ "$LAST_CHECK" == *pull ]]
  grep -qx "pull $REPO@$NEW" "$CALLS"
}

@test "checkDoesNothingWhenLatestIsDeployedOrPending" {
  LATEST="$OLD"
  run cmd_check
  [ "$status" -eq 0 ]
  [ ! -s "$CALLS" ]
  LATEST="$NEW"
  cmd_check
  : >"$CALLS"
  run cmd_check
  [ "$status" -eq 0 ]
  [ ! -s "$CALLS" ]
}

@test "checkReplacesAnOlderPendingImage" {
  cmd_check
  LATEST="$NEWER"
  cmd_check
  state_load
  [ "$PENDING" = "$NEWER" ]
  grep -qx "remove $REPO@$NEW" "$CALLS"
}

@test "checkFailsWhenTheRegistryIsNotReachable" {
  LATEST=""
  run cmd_check
  [ "$status" -eq 1 ]
  state_load
  [[ "$LAST_CHECK" == *"error: registry not reachable" ]]
  [ -z "$PENDING" ]
}

@test "deployPinsTheDigestUnderMaintenance" {
  cmd_check
  run cmd_deploy
  [ "$status" -eq 0 ]
  grep -qx "up $REPO@$NEW maintenance=on" "$CALLS"
  [ ! -f "$MAINTENANCE" ]
  [ "$(env_get NODESTEAD_IMAGE)" = "$REPO@$NEW" ]
  [ "$(env_get NODESTEAD_PORT)" = 8080 ]
  state_load
  [ "$DEPLOYED" = "$NEW" ]
  [ "$DEPLOYED_VERSION" = "1.2.0-d0.3.0" ]
  [ "$PREVIOUS_IMAGE" = "$REPO@$OLD" ]
  [ -z "$PENDING" ]
  run grep -q "^remove $REPO@$OLD" "$CALLS"
  [ "$status" -ne 0 ]
}

@test "deployWithoutPendingImageDoesNothing" {
  run cmd_deploy
  [ "$status" -eq 0 ]
  [ "$output" = "nothing to deploy" ]
  [ ! -s "$CALLS" ]
}

@test "secondDeployKeepsOnlyThePreviousImage" {
  cmd_check
  cmd_deploy
  LATEST="$NEWER"
  cmd_check
  cmd_deploy
  state_load
  [ "$PREVIOUS_IMAGE" = "$REPO@$NEW" ]
  grep -qx "remove $REPO@$OLD" "$CALLS"
  run grep -q "^remove $REPO@$NEW" "$CALLS"
  [ "$status" -ne 0 ]
}

@test "brokenImageIsRolledBackAndNotRetriedUntilLatestChanges" {
  BROKEN="$NEW"
  cmd_check
  run cmd_deploy
  [ "$status" -eq 1 ]
  grep -qx "up $REPO@$NEW maintenance=on" "$CALLS"
  grep -qx "up $REPO@$OLD maintenance=on" "$CALLS"
  [ ! -f "$MAINTENANCE" ]
  [ "$(env_get NODESTEAD_IMAGE)" = "$REPO@$OLD" ]
  state_load
  [ "$FAILED" = "$NEW" ]
  [ -z "$PENDING" ]
  [ "$(deployed_digest)" = "$OLD" ]
  [[ "$LAST_DEPLOY" == *"rolled back"* ]]

  : >"$CALLS"
  cmd_check
  [ ! -s "$CALLS" ]
  run cmd_deploy
  [ "$output" = "nothing to deploy" ]

  LATEST="$NEWER"
  cmd_check
  grep -qx "pull $REPO@$NEWER" "$CALLS"
}

@test "stalePendingImageIsDroppedWhenLatestGoesBackToAFailedDigest" {
  BROKEN="$NEW"
  cmd_check
  run cmd_deploy
  LATEST="$NEWER"
  cmd_check
  LATEST="$NEW"
  cmd_check
  state_load
  [ -z "$PENDING" ]
  grep -qx "remove $REPO@$NEWER" "$CALLS"
  run cmd_deploy
  [ "$output" = "nothing to deploy" ]
}

@test "firstDeployWithoutPinRollsBackToTheDefaultImage" {
  env_set NODESTEAD_IMAGE ""
  BROKEN="$OLD"
  LATEST="$OLD"
  cmd_check
  run cmd_deploy
  [ "$status" -eq 1 ]
  grep -qx "up $REPO@$OLD maintenance=on" "$CALLS"
  grep -qx "up  maintenance=on" "$CALLS"
  run grep -q '^NODESTEAD_IMAGE=' "$NODESTEAD_ENV_FILE"
  [ "$status" -ne 0 ]
  [ "$(env_get NODESTEAD_PORT)" = 8080 ]
}

@test "envSetKeepsOtherLinesAndRemovesDuplicates" {
  printf '# comment\nNODESTEAD_IMAGE=a\nNODESTEAD_PORT=8080\nNODESTEAD_IMAGE=b' >"$NODESTEAD_ENV_FILE"
  env_set NODESTEAD_IMAGE c
  [ "$(cat "$NODESTEAD_ENV_FILE")" = "$(printf '# comment\nNODESTEAD_IMAGE=c\nNODESTEAD_PORT=8080')" ]
  env_set NEW_KEY "x y"
  [ "$(env_get NEW_KEY)" = "x y" ]
}

@test "statusShowsDeployedAndPendingDigestAndVersion" {
  cmd_check
  run "$BATS_TEST_DIRNAME/../nodestead-agent" status
  [ "$status" -eq 0 ]
  [[ "$output" == *"deployed:    $OLD (version unknown)"* ]]
  [[ "$output" == *"pending:     $NEW (version 1.2.0-d0.3.0)"* ]]
  [[ "$output" == *"last check:  "*pull* ]]
}

@test "unknownCommandPrintsUsage" {
  run "$BATS_TEST_DIRNAME/../nodestead-agent" nonsense
  [ "$status" -eq 2 ]
  [[ "$output" == usage:* ]]
}
