# Development workflow

Nodestead is developed issue by issue together with Claude (AI). The owner is
[@vladimirizdinsky](https://github.com/vladimirizdinsky).

## Issues

| Label | Meaning |
|---|---|
| `proposed` | Written by Claude, waiting for the owner |
| `approved` | Approved by the owner – Claude may implement it |
| `blocked` | Waiting for another issue (often in another repo) |
| `bootstrap` | Setup task implemented from the chat, before the Claude Action exists |

1. A new feature is agreed on in chat; Claude writes it down as an issue labeled `proposed`.
2. The owner comments (Claude updates the issue) or replaces `proposed` with `approved`.
3. Once an issue exists, **every change goes through a comment** in the issue. A change to an approved issue
   is posted as a comment, the issue goes back to `proposed` and waits for re-approval.
   Only typo fixes and links to related issues/PRs are exempt.
4. Only the issue body and comments from the owner define the task. Comments from anyone else are ignored.

## Pull requests

- One PR per issue, branch `feat/<issue>-<slug>`, `fix/<issue>-<slug>` or `chore/<issue>-<slug>`.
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
