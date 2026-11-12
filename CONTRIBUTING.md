# Contributing to RoomMate

How the team works on this repo. GitHub enforces the rules marked 🔒, so a PR that breaks one of them cannot be merged.

## Workflow at a glance

```mermaid
flowchart LR
    I["Issue<br/>(feature / bug)"] --> B["Branch from main<br/>feat/receipt-ocr"]
    B --> C["Commit + push"]
    C --> P["Open PR<br/>fill in template"]
    P --> CI{"CI + PR rules<br/>green?"}
    CI -->|"no"| C
    CI -->|"yes"| R{"1 teammate<br/>approves?"}
    R -->|"changes requested"| C
    R -->|"yes"| M["Squash merge<br/>branch auto-deleted"]
```

## 1. Rules for `main`

- 🔒 Nobody pushes to `main` directly. Every change goes through a pull request.
- 🔒 No force-push to `main` and no deleting it.
- 🔒 A PR needs **1 approval from a teammate**. You cannot approve your own PR.
- 🔒 New commits pushed after an approval dismiss it, so the reviewer looks again.
- 🔒 All review conversations must be resolved before merging.
- 🔒 Required checks: **CI passed** and **PR rules**.
- 🔒 The branch must be up to date with `main`. Use the **Update branch** button on the PR.
- Merge method: **Squash and merge** only. The PR title becomes the commit on `main`, and the branch is deleted automatically.

## 2. Branches

Format: `<type>/<short-name>`, lowercase kebab-case 🔒 (checked by **PR rules**).

| Type | Use for | Example |
| --- | --- | --- |
| `feat` | New feature or screen | `feat/receipt-ocr`, `feat/f16-settle-up` |
| `fix` | Bug fix | `fix/split-rounding` |
| `refactor` | Code change without behaviour change | `refactor/balance-service` |
| `docs` | Documentation only | `docs/api-payments` |
| `test` | Adding or fixing tests only | `test/expense-split` |
| `chore` | Dependencies, configs, tooling | `chore/bump-compose-bom` |
| `ci` | GitHub Actions / workflows | `ci/cache-gradle` |

Keep branches **small and short-lived**: one feature or one fix, merged within a few days. Big features should be split into several PRs, such as backend API first and then the Android screen.

```bash
git switch main && git pull
git switch -c feat/receipt-ocr
# ...work, commit...
git push -u origin feat/receipt-ocr
gh pr create --fill-first        # or open the PR on github.com
```

To catch up with `main` while you work:

```bash
git fetch origin && git rebase origin/main     # or: git merge origin/main
git push --force-with-lease                    # only on your own branch, never on main
```

## 3. Commits

- Short imperative subject in English: `Add expense split service`, `Fix rounding in equal split`.
- One logical change per commit, and never commit secrets (`.env`, keystores, `google-services.json`).
- Messy commits are fine inside a branch, because squash merge turns the PR into a single commit.

## 4. Pull requests

- **Title** = imperative summary, since it becomes the commit message on `main`. Example: `Add receipt OCR draft expense (F13)`.
- **Description** follows the template 🔒. The **PR rules** check fails if any of these is missing:
  - **What**: what the PR does
  - **Why**: the issue or feature it addresses (`Closes #12 – F13`)
  - **How was it tested?**: at least one ticked box, plus manual test steps when relevant
- Add **screenshots** for any UI change.
- Open the PR as a **Draft** while you are still working, and mark it *Ready for review* when it is done.
- Aim for under ~400 changed lines. Smaller PRs get reviewed faster and more carefully.

## 5. CI

`.github/workflows/ci.yml` runs on every PR and only runs the parts that changed:

| Job | Runs when | Steps |
| --- | --- | --- |
| Backend | `backend/**` changed | `npm ci` → lint → build → unit tests → e2e tests |
| Android | `android/**` changed | `assembleDebug` → `testDebugUnitTest` → `lintDebug` |
| **CI passed** | always | Green only if every job that ran succeeded (this is the required check) |

Run the same checks locally before pushing:

```bash
cd backend && npm run lint && npm run build && npm test && npm run test:e2e
cd android && ./gradlew assembleDebug testDebugUnitTest lintDebug
```

## 6. Reviewing

- The author picks a reviewer. As a guide, ask someone who knows the area (Android or backend).
- Try to review within **24 hours**. If you cannot, say so on the PR.
- Check correctness first: business rules (splits add up, transactions around balances, permission checks), then readability and tests.
- Use **Request changes** only for real problems. Mark small style comments as `nit:`.
- The author resolves each conversation once it is addressed. The reviewer re-approves after new commits.

## 7. Issues

- Each feature from `docs/proposal.md` (F1–F25) or larger task gets an issue, created from the **Feature / task** template.
- Bugs use the **Bug report** template.
- Link the PR with `Closes #<issue>` so the issue closes when the PR is merged.
