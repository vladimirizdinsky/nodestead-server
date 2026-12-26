# Development workflow

Nodestead is developed issue by issue together with Claude (AI). The owner is
[@vladimirizdinsky](https://github.com/vladimirizdinsky).

## Issues

| Label | Meaning |
|---|---|
| `proposed` | Written by Claude, waiting for the owner |
| `approved` | Approved by the owner – Claude may implement it |
| `blocked` | Waiting for another issue (often in another repo) |
| `epic` | Large feature split into sub-issues – never implemented itself |
| `bootstrap` | Setup task implemented from the chat, before the Claude Action exists |

1. A new feature is agreed on in chat; Claude writes it down as an issue labeled `proposed`.
2. The owner comments (Claude updates the issue) or replaces `proposed` with `approved`.
3. Once an issue exists, **every change goes through a comment** in the issue. A change to an approved issue
   is posted as a comment, the issue goes back to `proposed` and waits for re-approval.
   Only typo fixes and links to related issues/PRs are exempt.
4. Only the issue body and comments from the owner define the task. Comments from anyone else are ignored.

## Issue size and epics

No huge PRs: every PR implements **one small, reviewable issue**.

- **One issue = one PR.** An issue is small enough when its PR can be reviewed in one sitting: guideline
  **up to ~400 changed lines** (excluding generated files and lock files) and **one concern** (e.g. API change,
  implementation, UI screen – not all at once).
- **Large feature → epic:**
  - the parent issue is labeled **`epic`**: goal, overall design, ordered list of steps; it is never implemented itself
  - **GitHub sub-issues** under it, each with its own scope, acceptance criteria and PR; dependencies are written
    as `Blocked by …` (+ label `blocked`)
  - sub-issues may live in other repos (`nodestead-app`, `nodestead-server`, `nodestead-drivers`)
  - the owner approves sub-issues one by one (or all at once)
- **From the chat session:** a large feature agreed in chat is written down directly as an epic with sub-issues.
- **Claude on GitHub:** if an `approved` issue is too large or mixes several concerns, Claude **does not implement
  it**. Instead it creates `proposed` sub-issues under it, labels it `epic`, replaces `approved` with `proposed` and
  explains the split in a comment.
- The `reviewer` subagent flags a PR that is too large or goes beyond its issue.

## Breaking changes

- **When writing an issue** (from the chat session or on GitHub): if the change breaks compatibility (e.g. an older
  app no longer works with the server, stored data or configuration has to be migrated, a public API/class of a
  library changes incompatibly), the issue says so in a section **`Breaking change`** – what breaks, who is affected
  and the expected version impact (before 1.0.0 minor bump, after 1.0.0 major bump).
- **In the PR:** the title is marked with `!` (e.g. `feat!: …`, `fix(api)!: …`) and the description contains a line
  `BREAKING CHANGE: …`, so release-please bumps the version correctly.
- The `reviewer` subagent checks whether the change is breaking and, if so, whether it is marked correctly.

## Claude on GitHub (`.github/workflows/claude.yml`)

Only the owner can trigger Claude – events from anyone else are skipped.

| Owner does | Claude does |
|---|---|
| adds label `approved` to an issue | removes `proposed`, implements the issue on branch `claude/<issue>-<title words>`, runs the checks and opens a PR authored by `claude[bot]` |
| adds label `approved` to an issue that is too large or mixes several concerns | does not implement it: creates `proposed` sub-issues under it, labels it `epic`, replaces `approved` with `proposed` and explains the split in a comment |
| comments `@claude …` on a `proposed` issue | updates the issue (no code) or asks a question |
| comments `@claude …` on a PR | changes the PR branch accordingly |
| the issue needs a change in another repo | Claude creates a `proposed` issue there, writes `Blocked by …` here and adds `blocked` |

Models: the implementation runs on **Claude Opus**; it delegates smaller tasks to **Sonnet subagents** defined in
`.claude/agents/` – `explorer` (finds relevant code), `test-runner` (runs the checks), `reviewer` (reviews the diff
against the issue before the PR is opened). Usage counts against the owner's Claude subscription.

Tip for PR reviews: write all review comments without `@claude`, then one PR comment such as
`@claude please address the review comments` – Claude handles them in one run.
Two `@claude` comments in quick succession on the same issue/PR may cancel the earlier one (GitHub keeps only one
pending run per issue/PR), so put all review notes into one `@claude` comment.

**Changes to `.github/workflows/` are done from the chat session only.** GitHub does not allow the Claude GitHub App
to push workflow files (it has no `workflows` permission). If an issue needs such a change, Claude on GitHub says so
in a comment and stops.

- **Checks in Claude's own PRs:** `claude-code-action` cannot confirm the write access of `claude[bot]` and would deny
  every command that runs code from the checkout (`./gradlew`) when you write `@claude` in a PR it opened. The step
  *Trusted PR?* in `claude.yml` relaxes this (`restrict_untrusted_prs: false`) only for PRs whose branch is in this
  repository and whose author is `vladimirizdinsky` or `claude[bot]` – decided from GitHub API data, never from git
  author names. Forks, other authors and issues keep the default protection (a fork's code must never run with the
  repository secrets).

## Cross-repo issues and automatic unblocking

- The Claude Action's own token only reaches the repository it runs in. For issues in the other Nodestead
  repositories Claude uses `scripts/gh-cross-repo.sh`, which runs `gh` with the secret **`CROSS_REPO_TOKEN`**
  (owner's fine-grained token: Issues read & write on the three repositories) and allows issue operations only.
- A waiting issue always gets a comment **`Blocked by vladimirizdinsky/<repo>#<number>`** (this full form) and the
  label `blocked`.
- **`unblock.yml`**: when an issue is closed as completed, every open `blocked` issue in the three repositories that
  names it is checked. If nothing else blocks it, `blocked` is removed and:
  - the issue is **`approved`** → a comment `@claude … please continue` (posted with the owner's token) lets Claude
    continue automatically;
  - otherwise → only a note that it can be approved now, **without** `@claude`; approving it starts Claude via the
    label (mentioning `@claude` as well would start a second run and a duplicate PR).

  If other blocking issues are still open, only a note is added.
- **No duplicate PRs:** before implementing an approved issue, Claude checks for an open PR that already closes it;
  if there is one, it only comments with a link and stops.
- If `CROSS_REPO_TOKEN` is missing or expired, Claude starts its comment with **Action needed:** and posts the text of
  the needed issue, and `unblock.yml` fails visibly.

## Merge conflicts (`.github/workflows/conflicts.yml`)

- After every push to `main` and **every hour** (also catches a PR that is already in conflict when it is opened),
  open PRs by the owner or `claude[bot]` that have merge conflicts get **one**
  comment (per head commit), posted with `CROSS_REPO_TOKEN`:
  - `@claude Please resolve the merge conflicts …` → Claude merges `main` into the PR branch and pushes;
  - PRs that change `.github/workflows/` get a note instead: the conflict is resolved from the chat session
    (the Claude GitHub App cannot push workflow files).
- **Retry:** if the PR is still in conflict **6 hours** after the comment (same head commit – e.g. the Claude run
  failed without pushing), Claude is asked once more; 6 hours after the second attempt a note **without** `@claude`
  says that the conflict needs attention, and nothing more is posted for that commit. A new head commit starts again.
  PRs that change `.github/workflows/` get only the one note.
- release-please PRs are skipped (release-please updates them itself). Logic: `scripts/resolve-conflicts.sh`,
  tested by `scripts/test-resolve-conflicts.sh`.

## CI failures (`.github/workflows/ci-failure.yml`)

- When CI fails on a PR by the owner or `claude[bot]`, the failed jobs are **re-run once** and the handler waits for
  the result – transient failures (network, `429` from Maven Central, runner problems) end here without a comment.
- If the rerun fails too, the PR gets **one** comment per head commit, posted with `CROSS_REPO_TOKEN`:
  - `@claude CI failed – please look at the failing job (<link>) and fix it.` → Claude fixes it on the PR branch;
  - PRs that change `.github/workflows/` get a note instead: fix it from the chat session;
  - release-please PRs get a note that the problem is on `main`.
- Logic: `scripts/handle-ci-failure.sh`, tested by `scripts/test-handle-ci-failure.sh`.

## Auto-merge guard (`.github/workflows/auto-merge-guard.yml`)

- Enable auto-merge only after reviewing the **latest** commit of the PR.
- When new commits are pushed to a PR with auto-merge enabled (by `claude[bot]`, release-please or yourself),
  auto-merge is **disabled** and the PR gets a comment – review the new changes and enable it again.
  (GitHub itself keeps auto-merge enabled for pushes by anyone with write access.)
- Logic: `scripts/disable-auto-merge.sh`, tested by `scripts/test-disable-auto-merge.sh`.

## Epics

- An `epic` is only a plan and is **never labeled `approved`** – the plan is approved by approving its sub-issues.
  The Claude Action ignores `approved` on an epic; `@claude` comments on an epic still work (to discuss or update
  the plan).
- Issues labeled `blocked` may be **approved in advance**: the Claude Action ignores `approved` on a blocked
  issue and starts automatically once `unblock.yml` removes `blocked` and posts `@claude … please continue`.
- When the **last sub-issue** of an epic is closed as completed, `unblock.yml` **closes the epic** automatically
  (also when the sub-issues live in other repositories).
- Merging sub-issues does not release anything – it only updates the release PR. The owner merges the release PR
  when he decides, typically after an epic is done.

## Pull requests

- One PR per issue, small enough to review in one sitting (see *Issue size and epics*). Branches created by the
  Claude Action: `claude/<issue>-<title words>`; branches opened from the chat session:
  `feat/<issue>-<slug>`, `fix/<issue>-<slug>` or `chore/<issue>-<slug>`.
- PR title follows [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `chore:`, `ci:`,
  `docs:`, `test:`, `refactor:`, `perf:`, `build:`) – checked by CI. It becomes the squash commit message and drives
  automatic releases.
- The PR description contains `Closes #<issue>` (the issue closes on merge) and how it was tested.
- CI must be green: build, tests, OpenAPI validation, detekt + ktlint and the **API compatibility check**:
  a breaking change of `api-contract/openapi.yaml` without a major bump of `info.version` fails the PR.
  The API changes are shown in the summary of the CI run.
- **The owner's merge is the approval.** The owner reviews and merges (or enables auto-merge).
  Claude never merges. Bugs found after merge become a new issue.
- Changes needed in another repo (`nodestead-app`, `nodestead-drivers`) get their own linked issue there.

## Releases (`.github/workflows/release.yml`)

1. Every merge to `main` updates a **release PR** opened by release-please: new version in `version.txt` and
   `CHANGELOG.md`, computed from the Conventional Commit titles since the last release
   (`fix:` → patch, `feat:` → minor; before 1.0.0 a breaking change bumps the minor version).
   `version.txt` is changed only by release-please; the server logs this version on startup.
2. **Merging the release PR** (after CI is green) creates the tag `vX.Y.Z` and the GitHub Release.
3. The job *Docker image* pushes the **public** image `ghcr.io/vladimirizdinsky/nodestead-server:X.Y.Z` and `:latest`
   (`linux/arm64` + `linux/amd64`). It contains simulated devices only – never real drivers.
4. The job *Notify nodestead-drivers* sends `repository_dispatch` `server-released` (payload `version`) to the
   private `nodestead-drivers`, which builds the private image with real drivers on top of this one.

Secrets: `RELEASE_PLEASE_TOKEN` (fine-grained PAT for this repo: Contents + Pull requests read & write – CI does not
run on PRs created with the default token), `DRIVERS_DISPATCH_TOKEN` (fine-grained PAT for `nodestead-drivers` only:
Contents read & write). The image is pushed with the default `GITHUB_TOKEN`.

After the first release the owner makes the GHCR package `nodestead-server` **public** once
(package settings → Change visibility).

## Repository settings (applied by the owner)

**Settings → General → Pull Requests**
- Allow squash merging only, default commit message: *Pull request title*
- Allow auto-merge
- Automatically delete head branches

**Settings → Actions → General**
- Fork pull request workflows: require approval for all external contributors

**Settings → Rules → Rulesets → New branch ruleset** – target: default branch, enforcement: active
- Restrict deletions
- Block force pushes
- Require a pull request before merging – required approvals: **0**
  (PRs opened from the chat session are authored by the owner, who cannot approve his own PR)
- Require status checks to pass: `Build, test & analyze`, `PR title (Conventional Commits)`
