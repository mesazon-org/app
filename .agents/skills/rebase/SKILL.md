---
name: rebase
description: Squash every commit on the current branch into one, give it a Conventional Commits message with the issue number and a high-level title of the feature, then rebase it onto the latest main and resolve conflicts, keeping main as the baseline and asking the user, in the shared five-part question format, about any conflict that needs a decision. Use when the user asks to "rebase", "squash and rebase", "update the branch with main", or "leave one commit" before a push or PR.
---

# Rebase

Turns the current branch into one commit on top of the latest `origin/main`. The main conversation runs this skill itself. It rewrites history, so it confirms the plan once before touching the branch, and it never pushes.

Read `AGENTS.md` first. Every question to the user follows `.agents/contracts/workflow.md` § "Writing a question the user can answer". Questions are numbered `1.`, `2.`, and each has the five parts: Context, Why now, the question, options `a.`/`b.` with a concrete example and cost each, recommended first, and What it blocks.

## 1. Check the starting point

- The working tree must be clean (`git status --short` empty). If it isn't, stop and ask whether to commit, stash or drop the changes. Never discard them yourself.
- The current branch must not be `main`.
- If a rebase or merge is already in progress, stop and ask.
- Run `git fetch origin main`.
- List what will be squashed: `git log --oneline origin/main..HEAD` and `git diff --stat $(git merge-base HEAD origin/main) HEAD`.
- If main has moved, note the new commits (`git log --oneline <merge-base>..origin/main`) and the files both sides touched, because those are where conflicts will be.

## 2. Write the commit message

The message is one Conventional Commits subject: `<type>: <issue number> <high-level feature title>`. It describes the whole feature, not a slice and not the last commit. Example: `feat: 607 Validation field segment paths`.

- **Type:**
  - `feat` for new or changed product behaviour;
  - `fix` for a bug fix;
  - `refactor`, `docs`, `test` or `chore` when nothing observable changes;
  - `chore(deps)` for a dependency bump.
- **Issue number:** take it from the branch name (e.g. `607-validation-fields-…`) and the branch's commit messages.
- **Title:** a short, high-level name of what the branch delivers. Take it from the branch's commits, the epic or feature doc it changed, and the diff. Use the product's words, not class names.
- **If either is ambiguous, ask.** For example, several issue numbers, or commits that disagree on what was built. Don't guess.
- **Body and trailers:** no body unless the user asks. Add any commit trailer the host's attribution rules require.

## 3. Confirm once, then back up and squash

Present the plan together with the proposed message, and wait for the user's go-ahead:
- the commits to squash;
- the base;
- the new main commits;
- the files likely to conflict.

Once approved:

```sh
branch=$(git branch --show-current)
git branch "backup/${branch}-pre-rebase" HEAD          # add a date suffix if the name exists
git reset --soft "$(git merge-base HEAD origin/main)"
git commit -m "<message>"
test "$(git rev-parse HEAD^{tree})" = "$(git rev-parse "backup/${branch}-pre-rebase^{tree}")"  # content unchanged
```

Squashing on the old base first means conflicts are resolved once, not once per commit.

## 4. Rebase and resolve conflicts

Run `git rebase origin/main`. If it stops, list every conflicted file and its hunk count (`git diff --name-only --diff-filter=U`, then count `^<<<<<<<` per file).

**Main is the baseline (user rule).** For every hunk, keep main's version as it is and re-apply only what this branch changes on top. Don't drop, reword or restructure anything main added beyond what this branch's change requires. The same applies to lines main added outside the conflict hunks that still use something this branch renamed or removed. Find them by grepping for the old names and convert them too.

**Resolve these yourself, and list them in the report:**
- Both sides edited nearby lines for unrelated reasons.
- Main added code, tests or docs that only need this branch's rename, new type or new helper applied.
- Imports, formatting, or test-count lines in docs that main changed.

**Ask the user (five-part format) before resolving any of these:**
- Main and this branch change the same behaviour in different ways. For example, main replaced a rule that this branch's tests or docs still assert.
- Keeping main's version would make this branch's docs, page examples or tests untrue, and the fix means choosing new wording or a new expected value.
- Product text in `pages/` where the two sides say different things.
- Any hunk where you can't tell which side is right, or where resolving it means deleting someone's work.

Each question shows:
- both versions side by side, short excerpts with file and line;
- what each side was for, taken from the commit or epic that introduced it;
- what each option leaves in the code and what it breaks.

Collect all the decision questions into one round where you can, rather than asking one at a time. While waiting, don't continue the rebase.

When the changes are large, for example many application files or tests to adapt, spawn a `lead-engineer-medium` or `lead-engineer-high` with this section as its brief. Tell it not to run `git add`, `git rebase --continue`, commit or push. You do the git steps.

## 5. Verify before continuing

- No conflict markers: `git grep -n -e '^<<<<<<<' -e '^>>>>>>>'` finds nothing, and `git diff --check` is clean.
- No leftovers of anything this branch renamed or removed (grep the old names).
- Run the checks `AGENTS.md` § Validation flow requires for what the resolution touched, and report their real results:
  - for Scala, Smithy or build changes: `sbt "runLint"`, `sbt "clean; gateway-core/testFull"` and `sbt "gateway-it/testFull"` (needs Docker);
  - for docs only: diff and link checks.

  If a check fails, fix it or ask. Never continue with red checks.
- Report to the user:
  - each conflict and how it was resolved;
  - every file changed outside a conflict and why;
  - every decision taken from their answers;
  - the check results.

  Then wait for approval.

## 6. Finish

After the user approves:

```sh
git add -A
GIT_EDITOR=true git rebase --continue
git log --oneline origin/main..HEAD        # exactly one commit, with the agreed message
git status --short                         # clean
```

Tell the user:
- the new commit hash and its base;
- that nothing was pushed, and that the rewritten branch needs `git push --force-with-lease` if it already exists on the remote;
- the backup branch name, and that `git branch -D <backup>` removes it.

## Getting out

- **During the rebase:** `git rebase --abort`.
- **After it:** `git reset --hard backup/<branch>-pre-rebase`. Offer this whenever the user wants to start over. Never run it without their go-ahead.
