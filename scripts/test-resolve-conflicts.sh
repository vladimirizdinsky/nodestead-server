#!/usr/bin/env bash
# Tests scripts/resolve-conflicts.sh with a fake `gh` (no network). Run: ./scripts/test-resolve-conflicts.sh
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

# Fake gh: answers by endpoint (already in the shape the real --jq filters produce) and records posted comments.
#   PR 1: conflict, normal files              → @claude comment
#   PR 2: no conflict                         → nothing
#   PR 3: conflict, changes a workflow        → chat-session note, no @claude
#   PR 4: conflict, already reported for sha4 → nothing
#   PR 5: mergeable unknown first, then conflict → @claude comment
mkdir -p "$work/bin"
cat > "$work/bin/gh" <<'FAKE'
#!/usr/bin/env bash
endpoint="$2"
case "$endpoint" in
  repos/o/r/pulls\?*) printf '1\n2\n3\n4\n5\n' ;;
  repos/o/r/pulls/1) echo "false sha1" ;;
  repos/o/r/pulls/2) echo "true sha2" ;;
  repos/o/r/pulls/3) echo "false sha3" ;;
  repos/o/r/pulls/4) echo "false sha4" ;;
  repos/o/r/pulls/5)
    if [ -f "$WORK/pr5-seen" ]; then echo "false sha5"; else touch "$WORK/pr5-seen"; echo "null sha5"; fi ;;
  repos/o/r/pulls/3/files\?*) printf 'README.md\n.github/workflows/ci.yml\n' ;;
  repos/o/r/pulls/*/files\?*) printf 'server/src/Main.kt\n' ;;
  repos/o/r/issues/4/comments\?*) echo "@claude old request <!-- nodestead-conflict:sha4 -->" ;;
  repos/o/r/issues/*/comments\?*) echo "unrelated comment" ;;
  repos/o/r/issues/*/comments)
    number="${endpoint#repos/o/r/issues/}"; number="${number%/comments}"
    body="${4#body=}"
    printf '%s|%s|%s\n' "$number" "$GH_TOKEN" "$body" | tr '\n' ' ' >> "$WORK/posted"; echo >> "$WORK/posted" ;;
  *) echo "unexpected gh call: $*" >&2; exit 1 ;;
esac
FAKE
chmod +x "$work/bin/gh"

PATH="$work/bin:$PATH" WORK="$work" REPO=o/r GH_TOKEN=read-token COMMENT_TOKEN=owner-token DELAY=0 \
  "$here/resolve-conflicts.sh" > "$work/out"

fail() { echo "FAIL: $1"; cat "$work/posted" 2>/dev/null; exit 1; }

[ "$(wc -l < "$work/posted")" -eq 3 ] || fail "expected 3 comments"
grep -q '^1|owner-token|@claude Please resolve.*nodestead-conflict:sha1' "$work/posted" || fail "PR 1"
grep -q '^2|' "$work/posted" && fail "PR 2 must not get a comment"
grep -q '^3|owner-token|This PR has merge conflicts.*chat session.*nodestead-conflict:sha3' "$work/posted" || fail "PR 3"
grep '^3|' "$work/posted" | grep -q '@claude' && fail "PR 3 must not mention @claude"
grep -q '^4|' "$work/posted" && fail "PR 4 already reported"
grep -q '^5|owner-token|@claude Please resolve.*nodestead-conflict:sha5' "$work/posted" || fail "PR 5"

echo "OK"
