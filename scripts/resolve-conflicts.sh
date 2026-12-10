#!/usr/bin/env bash
# Asks Claude to resolve merge conflicts of open PRs (run by .github/workflows/conflicts.yml after a push to main).
#
# For every open PR to main from this repository, authored by the owner or claude[bot] (release-please PRs skipped):
#   - waits until GitHub has computed `mergeable` (it is computed lazily)
#   - on conflict posts ONE comment per head commit (hidden marker with the head SHA):
#       normal PR                       → "@claude Please resolve the merge conflicts …"
#       PR changing .github/workflows/  → note that it must be resolved from the chat session (Claude can't push it)
#
# Environment:
#   REPO           owner/repo
#   GH_TOKEN       token for reading PRs (the workflow's GITHUB_TOKEN)
#   COMMENT_TOKEN  token for posting the comment (CROSS_REPO_TOKEN – the owner's token, so claude.yml's guard passes)
#   ATTEMPTS, DELAY  retries while `mergeable` is unknown (default 6 × 10 s)
set -euo pipefail

: "${REPO:?REPO is required}"
: "${COMMENT_TOKEN:?COMMENT_TOKEN is required}"
OWNER="vladimirizdinsky"
ATTEMPTS="${ATTEMPTS:-6}"
DELAY="${DELAY:-10}"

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

  marker="<!-- nodestead-conflict:$sha -->"
  if gh api "repos/$REPO/issues/$number/comments?per_page=100" --paginate --jq '.[].body' | grep -qF "$marker"; then
    echo "#$number: conflict already reported for $sha"
    continue
  fi

  if gh api "repos/$REPO/pulls/$number/files?per_page=100" --paginate --jq '.[].filename' \
    | grep -q '^\.github/workflows/'; then
    text="This PR has merge conflicts with \`main\` and changes \`.github/workflows/\`, which the Claude GitHub App \
cannot push. Please resolve the conflict from the chat session."
  else
    text="@claude Please resolve the merge conflicts with \`main\` (keep the changes of both sides) and push."
  fi

  GH_TOKEN="$COMMENT_TOKEN" gh api "repos/$REPO/issues/$number/comments" -f body="$text

$marker" > /dev/null
  echo "#$number: conflict reported for $sha"
done
