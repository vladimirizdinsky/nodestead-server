#!/usr/bin/env bash
# Handles a failed CI run of a PR (run by .github/workflows/ci-failure.yml).
#
# Only PRs from this repository authored by the owner or claude[bot], and only while the run's commit is the PR head.
#   - first attempt failed → re-run the failed jobs once and wait for the result (transient failures: network, 429, …)
#       rerun green → done
#   - failed again (or a later attempt failed) → ONE comment per head commit (hidden marker with the head SHA):
#       normal PR                       → "@claude CI failed – please look at the failing job … and fix it."
#       PR changing .github/workflows/  → note: fix it from the chat session (the Claude App can't push workflows)
#       release-please PR               → note: the problem is on main
#
# Environment:
#   REPO, RUN_ID, RUN_ATTEMPT, HEAD_SHA, HEAD_BRANCH, HEAD_REPO, RUN_URL – from the workflow_run event
#   GH_TOKEN       token for reading and re-running (the workflow's GITHUB_TOKEN)
#   COMMENT_TOKEN  token for posting the comment (CROSS_REPO_TOKEN – the owner's token, so claude.yml's guard passes)
#   POLL_ATTEMPTS, POLL_DELAY  waiting for the rerun (default 60 × 30 s)
set -euo pipefail

: "${REPO:?}" "${RUN_ID:?}" "${RUN_ATTEMPT:?}" "${HEAD_SHA:?}" "${HEAD_BRANCH:?}" "${HEAD_REPO:?}" "${RUN_URL:?}"
: "${COMMENT_TOKEN:?COMMENT_TOKEN is required}"
OWNER="vladimirizdinsky"
POLL_ATTEMPTS="${POLL_ATTEMPTS:-60}"
POLL_DELAY="${POLL_DELAY:-30}"

if [ "$HEAD_REPO" != "$REPO" ]; then
  echo "PR from a fork ($HEAD_REPO) – ignored"
  exit 0
fi

# The open PR whose head is this branch.
read -r number author pr_sha < <(gh api "repos/$REPO/pulls?state=open&head=$OWNER:$HEAD_BRANCH&per_page=1" \
  --jq '.[0] | "\(.number // "") \(.user.login // "") \(.head.sha // "")"') || true
if [ -z "${number:-}" ]; then
  echo "No open PR for $HEAD_BRANCH – ignored"
  exit 0
fi
if [ "$author" != "$OWNER" ] && [ "$author" != "claude[bot]" ]; then
  echo "#$number by $author – ignored"
  exit 0
fi
if [ "$pr_sha" != "$HEAD_SHA" ]; then
  echo "#$number has a newer head ($pr_sha) – ignored"
  exit 0
fi

if [ "$RUN_ATTEMPT" = "1" ]; then
  echo "#$number: CI failed on the first attempt – re-running the failed jobs"
  gh api -X POST "repos/$REPO/actions/runs/$RUN_ID/rerun-failed-jobs" > /dev/null

  conclusion=""
  for _ in $(seq "$POLL_ATTEMPTS"); do
    sleep "$POLL_DELAY"
    read -r attempt status result < <(gh api "repos/$REPO/actions/runs/$RUN_ID" \
      --jq '"\(.run_attempt) \(.status) \(.conclusion // "none")"')
    if [ "$attempt" -gt 1 ] && [ "$status" = "completed" ]; then
      conclusion="$result"
      break
    fi
  done

  case "$conclusion" in
    success)
      echo "#$number: green after the rerun"
      exit 0 ;;
    failure) echo "#$number: failed again after the rerun" ;;
    "")
      echo "#$number: rerun did not finish in time – no comment"
      exit 0 ;;
    *)
      echo "#$number: rerun ended with '$conclusion' – no comment"
      exit 0 ;;
  esac

  # A new push during the rerun makes this failure irrelevant.
  pr_sha="$(gh api "repos/$REPO/pulls/$number" --jq .head.sha)"
  if [ "$pr_sha" != "$HEAD_SHA" ]; then
    echo "#$number has a newer head ($pr_sha) – no comment"
    exit 0
  fi
fi

marker="<!-- nodestead-ci-failure:$HEAD_SHA -->"
if gh api "repos/$REPO/issues/$number/comments?per_page=100" --paginate --jq '.[].body' | grep -qF "$marker"; then
  echo "#$number: failure already reported for $HEAD_SHA"
  exit 0
fi

if [[ "$HEAD_BRANCH" == release-please--* ]]; then
  text="CI failed on this release PR (also after a rerun: $RUN_URL). The problem is on \`main\` – fix it there; \
release-please updates this PR."
elif gh api "repos/$REPO/pulls/$number/files?per_page=100" --paginate --jq '.[].filename' \
  | grep -q '^\.github/workflows/'; then
  text="CI failed (also after a rerun: $RUN_URL). This PR changes \`.github/workflows/\`, which the Claude GitHub App \
cannot push – please fix it from the chat session."
else
  text="@claude CI failed – please look at the failing job ($RUN_URL) and fix it."
fi

GH_TOKEN="$COMMENT_TOKEN" gh api "repos/$REPO/issues/$number/comments" -f body="$text

$marker" > /dev/null
echo "#$number: failure reported for $HEAD_SHA"
