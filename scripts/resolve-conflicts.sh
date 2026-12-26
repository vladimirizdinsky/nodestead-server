#!/usr/bin/env bash
# Asks Claude to resolve merge conflicts of open PRs (run by .github/workflows/conflicts.yml after a push to main
# and on a schedule).
#
# For every open PR to main from this repository, authored by the owner or claude[bot] (release-please PRs skipped):
#   - waits until GitHub has computed `mergeable` (it is computed lazily)
#   - on conflict comments per head commit (hidden marker `<!-- nodestead-conflict:<sha>:<n> -->`):
#       normal PR                       → "@claude Please resolve the merge conflicts …" (attempt 1)
#                                          still in conflict RETRY_AFTER later → the same request again (attempt 2)
#                                          still in conflict RETRY_AFTER after the last attempt → one note without
#                                          @claude that it needs attention (marker `…:gave-up`), then nothing more
#       PR changing .github/workflows/  → one note that it must be resolved from the chat session (Claude can't push it)
#   - a new head commit starts again with attempt 1
#
# Environment:
#   REPO           owner/repo
#   GH_TOKEN       token for reading PRs (the workflow's GITHUB_TOKEN)
#   COMMENT_TOKEN  token for posting the comment (CROSS_REPO_TOKEN – the owner's token, so claude.yml's guard passes)
#   ATTEMPTS, DELAY  retries while `mergeable` is unknown (default 6 × 10 s)
#   RETRY_AFTER    seconds before the request is repeated / given up (default 6 h)
#   NOW            current time as Unix seconds (tests only; default: now)
set -euo pipefail

: "${REPO:?REPO is required}"
: "${COMMENT_TOKEN:?COMMENT_TOKEN is required}"
OWNER="vladimirizdinsky"
ATTEMPTS="${ATTEMPTS:-6}"
DELAY="${DELAY:-10}"
RETRY_AFTER="${RETRY_AFTER:-21600}"
MAX_CLAUDE_ATTEMPTS=2
NOW="${NOW:-$(date +%s)}"

post() { # <number> <text> <marker tag>
  GH_TOKEN="$COMMENT_TOKEN" gh api "repos/$REPO/issues/$1/comments" -f body="$2

<!-- nodestead-conflict:$sha:$3 -->" > /dev/null
}

prs=$(gh api "repos/$REPO/pulls?state=open&base=main&per_page=100" --paginate --jq \
  ".[] | select(.head.repo.full_name == \"$REPO\")
       | select(.user.login == \"$OWNER\" or .user.login == \"claude[bot]\")
       | select(.head.ref | startswith(\"release-please--\") | not)
       | .number")

for number in $prs; do
  mergeable="null"
  sha=""
  for _ in $(seq "$ATTEMPTS"); do
    read -r mergeable sha < <(gh api "repos/$REPO/pulls/$number" --jq '"\(.mergeable) \(.head.sha)"')
    [ "$mergeable" != "null" ] && break
    sleep "$DELAY"
  done

  if [ "$mergeable" != "false" ]; then
    echo "#$number: mergeable=$mergeable – nothing to do"
    continue
  fi

  # Earlier conflict comments for this head commit: one line "<created_at> <tag>" each; the tag is empty for the
  # older single-marker format (counts as attempt 1).
  history=$(gh api "repos/$REPO/issues/$number/comments?per_page=100" --paginate --jq \
    ".[] | .created_at as \$t
         | (.body | [scan(\"<!-- nodestead-conflict:$sha(?::([a-z0-9-]+))? -->\")] | .[] | (.[0] // \"\"))
         | \"\(\$t) \(.)\"")
  attempts=$(grep -cv ' gave-up$' <<<"$history" || true)
  [ -z "$history" ] && attempts=0

  if grep -q ' gave-up$' <<<"$history"; then
    echo "#$number: gave up for $sha – waiting for a new commit"
    continue
  fi

  workflows=false
  if gh api "repos/$REPO/pulls/$number/files?per_page=100" --paginate --jq '.[].filename' \
    | grep -q '^\.github/workflows/'; then
    workflows=true
  fi

  if [ "$attempts" -eq 0 ]; then
    if [ "$workflows" = true ]; then
      post "$number" "This PR has merge conflicts with \`main\` and changes \`.github/workflows/\`, which the Claude \
GitHub App cannot push. Please resolve the conflict from the chat session." 1
    else
      post "$number" "@claude Please resolve the merge conflicts with \`main\` (keep the changes of both sides) and \
push." 1
    fi
    echo "#$number: conflict reported for $sha"
    continue
  fi

  if [ "$workflows" = true ]; then
    echo "#$number: workflow PR, already reported for $sha"
    continue
  fi

  last=$(cut -d' ' -f1 <<<"$history" | sort | tail -n1)
  age=$((NOW - $(date -d "$last" +%s)))
  if [ "$age" -lt "$RETRY_AFTER" ]; then
    echo "#$number: attempt $attempts for $sha is ${age}s old – waiting"
    continue
  fi

  if [ "$attempts" -lt "$MAX_CLAUDE_ATTEMPTS" ]; then
    next=$((attempts + 1))
    post "$number" "@claude The merge conflicts with \`main\` are still there (attempt $next) – please resolve them \
(keep the changes of both sides), run the checks and push." "$next"
    echo "#$number: conflict reported again for $sha (attempt $next)"
  else
    post "$number" "The merge conflict is still unresolved after $attempts attempts – it needs attention." gave-up
    echo "#$number: gave up for $sha"
  fi
done
