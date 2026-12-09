#!/usr/bin/env bash
# gh for issue operations in the other Nodestead repositories, authenticated with CROSS_REPO_TOKEN
# (fine-grained token of the owner: Issues read & write on nodestead-app, nodestead-server, nodestead-drivers).
# The default token of the Claude Action only reaches the current repository.
#
# Usage: scripts/gh-cross-repo.sh issue create -R vladimirizdinsky/<repo> --title ... --body ... --label proposed
#        scripts/gh-cross-repo.sh issue view|edit|comment|list ... -R vladimirizdinsky/<repo>
#        scripts/gh-cross-repo.sh api repos/vladimirizdinsky/<repo>/issues/...
set -euo pipefail

if [[ -z "${CROSS_REPO_TOKEN:-}" ]]; then
  echo "CROSS_REPO_TOKEN is not available (missing or expired secret) - cross-repo issue operations are not possible." >&2
  exit 2
fi

command="${1:-}"
subcommand="${2:-}"

if [[ "$command" == "issue" ]]; then
  case "$subcommand" in
    create | view | edit | comment | list) ;;
    *)
      echo "Only issue create|view|edit|comment|list are allowed." >&2
      exit 2
      ;;
  esac
elif [[ "$command" == "api" ]]; then
  if [[ "$subcommand" != repos/vladimirizdinsky/nodestead-*/issues* || "$subcommand" == *".."* ]]; then
    echo "Only issue endpoints of the Nodestead repositories are allowed." >&2
    exit 2
  fi
else
  echo "Only issue operations are allowed." >&2
  exit 2
fi

GH_TOKEN="$CROSS_REPO_TOKEN" exec gh "$@"
