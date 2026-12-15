#!/usr/bin/env bash
# Tests scripts/disable-auto-merge.sh with a fake `gh` (no network). Run: ./scripts/test-disable-auto-merge.sh
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/bin"

# Fake gh: records every call as one line in $WORK/calls.
cat > "$work/bin/gh" <<'FAKE'
#!/usr/bin/env bash
printf '%s\n' "$*" | tr '\n' ' ' >> "$WORK/calls"; echo >> "$WORK/calls"
FAKE
chmod +x "$work/bin/gh"

PATH="$work/bin:$PATH" WORK="$work" REPO=o/r NUMBER=7 PR_ID=PR_node GH_TOKEN=t "$here/disable-auto-merge.sh" > /dev/null

fail() { echo "FAIL: $1"; cat "$work/calls"; exit 1; }
[ "$(wc -l < "$work/calls")" -eq 2 ] || fail "expected 2 gh calls"
sed -n 1p "$work/calls" | grep -q 'graphql.*disablePullRequestAutoMerge.*id=PR_node' || fail "mutation with the PR id"
sed -n 2p "$work/calls" | grep -q 'repos/o/r/issues/7/comments.*Auto-merge was disabled because new commits were pushed' \
  || fail "comment on the PR"

# Missing input → fails before calling gh
rm -f "$work/calls"
if PATH="$work/bin:$PATH" WORK="$work" REPO=o/r NUMBER=7 "$here/disable-auto-merge.sh" > /dev/null 2>&1; then
  fail "must fail without PR_ID"
fi
[ ! -f "$work/calls" ] || fail "no gh call without PR_ID"

echo "OK"
