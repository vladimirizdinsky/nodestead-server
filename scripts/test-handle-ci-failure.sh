#!/usr/bin/env bash
# Tests scripts/handle-ci-failure.sh with a fake `gh` (no network). Run: ./scripts/test-handle-ci-failure.sh
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/bin"

# Fake gh, configured per scenario with:
#   AUTHOR, PR_SHA (head of the PR), PR_SHA_AFTER (head after the rerun), RERUN (conclusion of attempt 2),
#   FILES (changed files), REPORTED (1 = marker comment exists)
# Records reruns in $WORK/reruns and comments as "<number>|<token>|<body>" lines in $WORK/posted.
cat > "$work/bin/gh" <<'FAKE'
#!/usr/bin/env bash
if [ "$1" = api ] && [ "$2" = -X ]; then
  echo rerun >> "$WORK/reruns"; exit 0
fi
endpoint="$2"
case "$endpoint" in
  repos/o/r/pulls\?*) echo "7 $AUTHOR $PR_SHA" ;;
  repos/o/r/actions/runs/99) echo "2 completed $RERUN" ;;
  repos/o/r/pulls/7) echo "${PR_SHA_AFTER:-$PR_SHA}" ;;
  repos/o/r/pulls/7/files\?*) printf '%s\n' $FILES ;;
  repos/o/r/issues/7/comments\?*)
    if [ "${REPORTED:-0}" = 1 ]; then echo "old <!-- nodestead-ci-failure:sha1 -->"; else echo "other"; fi ;;
  repos/o/r/issues/7/comments)
    printf '7|%s|%s\n' "$GH_TOKEN" "${4#body=}" | tr '\n' ' ' >> "$WORK/posted"; echo >> "$WORK/posted" ;;
  *) echo "unexpected gh call: $*" >&2; exit 1 ;;
esac
FAKE
chmod +x "$work/bin/gh"

failures=0
# run <name> <expected: none|claude|chat|release> [VAR=value …]
run() {
  local name="$1" expected="$2"
  shift 2
  rm -f "$work/posted" "$work/reruns"
  env PATH="$work/bin:$PATH" WORK="$work" REPO=o/r RUN_ID=99 RUN_ATTEMPT=1 HEAD_SHA=sha1 HEAD_BRANCH=feat/1-x \
    HEAD_REPO=o/r RUN_URL=https://example.test/run/99 GH_TOKEN=read-token COMMENT_TOKEN=owner-token \
    POLL_ATTEMPTS=2 POLL_DELAY=0 AUTHOR=vladimirizdinsky PR_SHA=sha1 RERUN=failure FILES=server/src/Main.kt \
    "$@" "$here/handle-ci-failure.sh" > "$work/out" 2>&1 || { echo "FAIL $name: script failed"; cat "$work/out"; failures=$((failures + 1)); return; }
  local posted=""
  [ -f "$work/posted" ] && posted="$(cat "$work/posted")"
  local ok=1
  case "$expected" in
    none) [ -z "$posted" ] || ok=0 ;;
    claude) [[ "$posted" == "7|owner-token|@claude CI failed"*"https://example.test/run/99"*"nodestead-ci-failure:sha1"* ]] || ok=0 ;;
    chat) [[ "$posted" == "7|owner-token|CI failed"*"chat session"*"nodestead-ci-failure:sha1"* && "$posted" != *@claude* ]] || ok=0 ;;
    release) [[ "$posted" == "7|owner-token|CI failed on this release PR"*"main"* && "$posted" != *@claude* ]] || ok=0 ;;
  esac
  if ((ok)); then echo "ok   $name"; else echo "FAIL $name: got '$posted'"; failures=$((failures + 1)); fi
}

run "rerun green → no comment" none RERUN=success
run "rerun fails → @claude" claude
run "claude[bot] PR → @claude" claude AUTHOR='claude[bot]'
run "later attempt fails → @claude without rerun" claude RUN_ATTEMPT=2
run "workflow PR → chat note" chat FILES='README.md .github/workflows/ci.yml'
run "release PR → note on main" release HEAD_BRANCH=release-please--branches--main
run "already reported → nothing" none REPORTED=1
run "other author → nothing" none AUTHOR=someone
run "fork → nothing" none HEAD_REPO=x/r
run "newer head before → nothing" none PR_SHA=sha2
run "new push during rerun → nothing" none PR_SHA_AFTER=sha2
run "rerun cancelled → nothing" none RERUN=cancelled

# The rerun is requested only on the first attempt.
rm -f "$work/reruns"
env PATH="$work/bin:$PATH" WORK="$work" REPO=o/r RUN_ID=99 RUN_ATTEMPT=2 HEAD_SHA=sha1 HEAD_BRANCH=feat/1-x \
  HEAD_REPO=o/r RUN_URL=u GH_TOKEN=t COMMENT_TOKEN=c AUTHOR=vladimirizdinsky PR_SHA=sha1 FILES=a REPORTED=1 \
  "$here/handle-ci-failure.sh" > /dev/null
if [ -f "$work/reruns" ]; then echo "FAIL attempt 2 must not rerun"; failures=$((failures + 1)); else echo "ok   attempt 2 does not rerun"; fi

if ((failures)); then
  echo "$failures test(s) failed"
  exit 1
fi
echo "OK"
