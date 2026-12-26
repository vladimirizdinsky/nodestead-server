#!/usr/bin/env bash
# Tests scripts/resolve-conflicts.sh with a fake `gh` (no network). Run: ./scripts/test-resolve-conflicts.sh
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

# NOW = 2026-12-21T12:00:00Z; "old" comments are 7 h before, "recent" ones 1 h before (RETRY_AFTER = 6 h).
NOW=$(date -d 2026-12-21T12:00:00Z +%s)
OLD=2026-12-21T05:00:00Z
RECENT=2026-12-21T11:00:00Z

# Fake gh: answers by endpoint (already in the shape the real --jq filters produce) and records posted comments.
#   PR  1: conflict, normal files, no comment yet           → @claude (attempt 1)
#   PR  2: no conflict                                      → nothing
#   PR  3: conflict, changes a workflow, no comment yet     → chat-session note, no @claude
#   PR  4: conflict, attempt 1 only 1 h old                 → nothing (waiting)
#   PR  5: mergeable unknown first, then conflict           → @claude (attempt 1)
#   PR  6: conflict, attempt 1 is 7 h old                   → @claude again (attempt 2)
#   PR  7: conflict, legacy marker (no tag) 7 h old         → @claude again (attempt 2)
#   PR  8: conflict, attempts 1 + 2, the last 7 h old       → note without @claude (gave-up)
#   PR  9: conflict, attempts 1 + 2, the last 1 h old       → nothing (waiting)
#   PR 10: conflict, gave-up note exists                    → nothing
#   PR 11: conflict, workflow PR already reported 7 h ago   → nothing (no retry for workflow PRs)
#   PR 12: conflict on a new head commit (old one reported) → @claude (attempt 1) – history is per head commit
mkdir -p "$work/bin"
cat > "$work/bin/gh" <<'FAKE'
#!/usr/bin/env bash
endpoint="$2"
case "$endpoint" in
  repos/o/r/pulls\?*) seq 1 12 ;;
  repos/o/r/pulls/2) echo "true sha2" ;;
  repos/o/r/pulls/5)
    if [ -f "$WORK/pr5-seen" ]; then echo "false sha5"; else touch "$WORK/pr5-seen"; echo "null sha5"; fi ;;
  repos/o/r/pulls/[0-9]*/files\?*)
    n="${endpoint#repos/o/r/pulls/}"; n="${n%%/*}"
    if [ "$n" = 3 ] || [ "$n" = 11 ]; then printf 'README.md\n.github/workflows/ci.yml\n'; else printf 'src/Main.kt\n'; fi ;;
  repos/o/r/pulls/[0-9]*) n="${endpoint#repos/o/r/pulls/}"; echo "false sha$n" ;;
  repos/o/r/issues/4/comments\?*) echo "$RECENT 1" ;;
  repos/o/r/issues/6/comments\?*) echo "$OLD 1" ;;
  repos/o/r/issues/7/comments\?*) echo "$OLD " ;;
  repos/o/r/issues/8/comments\?*) printf '%s 1\n%s 2\n' 2026-12-20T20:00:00Z "$OLD" ;;
  repos/o/r/issues/9/comments\?*) printf '%s 1\n%s 2\n' "$OLD" "$RECENT" ;;
  repos/o/r/issues/10/comments\?*) printf '%s 1\n%s 2\n%s gave-up\n' 2026-12-20T10:00:00Z 2026-12-20T16:00:00Z "$OLD" ;;
  repos/o/r/issues/11/comments\?*) echo "$OLD 1" ;;
  repos/o/r/issues/*/comments\?*) : ;;   # no conflict comment for the current head commit (PR 12: only older ones)
  repos/o/r/issues/*/comments)
    number="${endpoint#repos/o/r/issues/}"; number="${number%/comments}"
    printf '%s|%s|%s\n' "$number" "$GH_TOKEN" "${4#body=}" | tr '\n' ' ' >> "$WORK/posted"; echo >> "$WORK/posted" ;;
  *) echo "unexpected gh call: $*" >&2; exit 1 ;;
esac
FAKE
chmod +x "$work/bin/gh"

PATH="$work/bin:$PATH" WORK="$work" REPO=o/r GH_TOKEN=read-token COMMENT_TOKEN=owner-token DELAY=0 \
  NOW="$NOW" OLD="$OLD" RECENT="$RECENT" "$here/resolve-conflicts.sh" > "$work/out"

fail() { echo "FAIL: $1"; cat "$work/posted" 2>/dev/null; exit 1; }
has() { grep -q "^$1|owner-token|$2" "$work/posted"; }
none() { ! grep -q "^$1|" "$work/posted"; }

[ "$(wc -l < "$work/posted")" -eq 7 ] || fail "expected 7 comments"
has 1 '@claude Please resolve.*nodestead-conflict:sha1:1 -->' || fail "PR 1: first request"
none 2 || fail "PR 2: no conflict"
has 3 'This PR has merge conflicts.*chat session.*nodestead-conflict:sha3:1 -->' || fail "PR 3: workflow note"
grep '^3|' "$work/posted" | grep -q '@claude' && fail "PR 3 must not mention @claude"
none 4 || fail "PR 4: attempt 1 is recent"
has 5 '@claude Please resolve.*nodestead-conflict:sha5:1 -->' || fail "PR 5: after mergeable was unknown"
has 6 '@claude The merge conflicts.*attempt 2.*nodestead-conflict:sha6:2 -->' || fail "PR 6: retry"
has 7 '@claude The merge conflicts.*attempt 2.*nodestead-conflict:sha7:2 -->' || fail "PR 7: retry after legacy marker"
has 8 'The merge conflict is still unresolved after 2 attempts.*nodestead-conflict:sha8:gave-up -->' || fail "PR 8: give up"
grep '^8|' "$work/posted" | grep -q '@claude' && fail "PR 8 must not mention @claude"
none 9 || fail "PR 9: attempt 2 is recent"
none 10 || fail "PR 10: already gave up"
none 11 || fail "PR 11: no retry for workflow PRs"
has 12 '@claude Please resolve.*nodestead-conflict:sha12:1 -->' || fail "PR 12: new head commit starts at attempt 1"

# The real jq filter extracts "<created_at> <tag>" from comment bodies (only for the given head commit).
command -v jq > /dev/null && {
  sha=abc
  filter=".[] | .created_at as \$t
         | (.body | [scan(\"<!-- nodestead-conflict:$sha(?::([a-z0-9-]+))? -->\")] | .[] | (.[0] // \"\"))
         | \"\(\$t) \(.)\""
  out=$(jq -r "$filter" <<'JSON'
[{"created_at":"T1","body":"@claude x\n\n<!-- nodestead-conflict:abc -->"},
 {"created_at":"T2","body":"@claude y\n\n<!-- nodestead-conflict:abc:2 -->"},
 {"created_at":"T3","body":"note\n\n<!-- nodestead-conflict:abc:gave-up -->"},
 {"created_at":"T4","body":"other commit <!-- nodestead-conflict:def:1 -->"},
 {"created_at":"T5","body":"unrelated"}]
JSON
)
  [ "$out" = $'T1 \nT2 2\nT3 gave-up' ] || fail "jq filter: got '$out'"
  grep -qF '(?::([a-z0-9-]+))? -->' "$here/resolve-conflicts.sh" || fail "jq filter in the script differs from the tested one"
}

echo "OK"
