#!/usr/bin/env bash
# Disables auto-merge of a PR after new commits were pushed (run by .github/workflows/auto-merge-guard.yml).
# GitHub keeps auto-merge enabled for pushes by users with write access (claude[bot], release-please, the owner),
# so without this a change pushed after enabling auto-merge would be merged without review.
#
# Environment: REPO (owner/repo), NUMBER (PR number), PR_ID (PR node id), GH_TOKEN (GITHUB_TOKEN)
set -euo pipefail

: "${REPO:?}" "${NUMBER:?}" "${PR_ID:?}"

gh api graphql \
  -f query='mutation($id: ID!) { disablePullRequestAutoMerge(input: {pullRequestId: $id}) { clientMutationId } }' \
  -f id="$PR_ID" > /dev/null

gh api "repos/$REPO/issues/$NUMBER/comments" \
  -f body="Auto-merge was disabled because new commits were pushed after it was enabled. \
Review the changes and enable auto-merge again." > /dev/null

echo "#$NUMBER: auto-merge disabled"
