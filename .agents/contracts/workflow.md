# Shared workflow rules

Apply to all roles on both hosts. Paths are repository-relative. The main conversation is the orchestrator: it talks to the user, spawns and resumes PO, EM, and the Lead, runs the gates, and commits approved slices, but makes no product or technical judgement itself. The Engineering Manager (EM) is a spawned `engineering-manager` subagent kept for the whole feature.

Every issue, bug, and feature runs the same stages in order. A stage may not start before the gate in front of it is cleared by the user.

| # | Stage | Owner | Exit gate |
|---|---|---|---|
| 1 | Product clarification: use cases, stories, rules, acceptance | PO | **User approves** the `PRODUCT_BRIEF` and the `pages/` updates |
| 2 | Technical assessment: read the code, raise concerns, answer them | EM | **User answers** every raised concern |
| 3 | Plan, engineering docs, complexity classification, Lead selection | EM | **User agrees** the plan and tier |
| 4 | Skeleton: interfaces/signatures without implementations + failing tests | Lead | **User approves** the skeleton slice |
| 5 | Implementation in slices of at most 3 files, docs updated alongside | Lead | **User approves** each slice before the next starts |
| 6 | Technical completion review of the real diff, docs, and check evidence | EM | EM confirms every technical requirement is met or names what is not |
| 7 | Product completion review: do the tests and behavior cover every use case and business rule? | PO | PO returns `PRODUCT_ACCEPTANCE` — complete, or the gaps found |
| 8 | Close: report delivered behavior, evidence, and remaining gaps | EM | User accepts, or the loop reopens at the stage that owns the gap |

## New features and existing features run the same way

Most work changes something that already ships: a bug, a rule that must behave differently, a field added to an existing endpoint, a new operation inside a feature that exists. Those run every stage and every gate above — the difference is that each stage starts from what is already documented and built, and works as a **delta** against it.

| Stage | New feature | Change to an existing feature |
|---|---|---|
| 1 PO | Write the epic from the skeleton in `pages/epics/EPIC-STANDARDS.md`; add it to both indexes | Read the existing epic and its `agent-docs/features/` counterpart first, then state today's behavior and the wanted behavior side by side, and edit that epic in place — leaving untouched parts alone |
| 2–3 EM | Assess a green field; plan the layers to add | Assess the real code path and its callers, tests, data, and clients; the concerns are regression, compatibility, migration, and which existing tests encode the old behavior. Update the existing feature doc rather than creating one |
| 4 Lead | Skeleton: new interfaces and signatures, unimplemented, plus failing tests | Skeleton: the updated docs for the agreed behavior, the new signature added unimplemented or the existing one left as it is, plus the failing test that pins the **new** behavior against the code that exists |
| 5 Lead | Implement outward through the layers | Slice by kind of edit: update the docs it makes true, adapt or add the test, add the new function, change the existing function, migrate the data — each still at most 3 files, each still approved and committed |
| 6–8 | Reviews as above | Reviews as above, plus: what used to work still works, and every behavior change is intended and documented |

Two rules exist only for existing features, and they are not optional:

- **Never quietly change what already passes.** An existing test that asserts the old behavior is changed only because the user agreed that behavior changes, and the slice report says which assertions changed and why. Deleting, skipping, or weakening a test to make a slice go green is prohibited.
- **State the before and after.** Every stage describes the change as "today X, after this Y" for the behavior, the docs, and the data. A doc that still describes the old behavior after the slice that changed it is an unfinished slice.

Do not create a new epic or a new feature doc for work that belongs to an existing one; find and update it. If nothing fits, that is a question for the user before writing a new one.

## Questions before assumptions, at every level

This applies to every role and both tiers, with no exception for small work, obvious-looking work, or a role's own area of expertise.

Surface your assumptions and questions at the **start** of your stage, before you produce anything. List what you are unsure about, what you would otherwise assume, and what each answer would change. Batch them into one round, give a recommendation for each, and say what is blocked. Then wait. Ask again when the answers open new gaps, and keep going until nothing material is unresolved.

No role invents a requirement, a business rule, or a technical decision it could have asked about. A stage ends only when its owner has no material unanswered question left. "I assumed" is a defect, not a shortcut, and an assumption discovered mid-stage stops that work until it is answered — do not carry it silently to the end and mention it in a report.

Do not ask about facts already settled in this conversation, already recorded in `pages/`, `agent-docs/`, or AGENTS.md, or fixed by an established pattern in the code. Those are answers you already have, not initiative.

## Writing a question the user can answer

Every question that reaches the user — a `USER_QUESTION` from PO, EM, or a Lead, and every question the orchestrator asks — must make sense on its own to someone who has not read the code, the subagent's report, or earlier rounds. The user should never have to decode what is being asked. Write each one with these parts, in this order:

1. **Context.** One to three plain sentences: which feature or area this is about and what it does today, as a user of the product would notice it. Name the screen, request, file type, or behavior, not the class.
2. **Why we need a decision now.** What we found or what changed that makes this a question, and why it cannot be settled from the epic, the docs, or the code.
3. **The question.** One decision per question, asked in plain words. If two decisions are tangled, split them.
4. **The options.** Two to four real choices, lettered `a.`, `b.`, `c.`, `d.`. For each, say what happens in practice if it is chosen, with a concrete example ("a row with `Olive Oil` and `olive oil` would …"), and what it costs or risks later. Put the recommended option first as `a.`, mark it "(recommended)", and give the reason in one sentence.
5. **What it blocks.** What work waits on the answer, and what happens if the user wants to decide later.

Layout (user decision, issue 607), the same every time from every role and the orchestrator, including a single question:

- Number the questions `1.`, `2.`, `3.`, one decision each, and letter the options under each question `a.`, `b.`, `c.`. Nothing else: no `Q1`, `A/B/C`, `Option A`, or bold bullet headings in place of the numbers and letters.
- Each question is very clear and elaborate: it carries all five parts above in that order, so the user can decide from the question alone.
- When an answer refers back, it uses the same labels, such as `1a` or `2b`.

Every question, every time, uses all five parts (user decision, issue 607: "I want all questions to be in this format from now on"):

- There is no exception for follow-ups, recaps, "still open" lists, small or quick questions, or a question asked again. A question that already has an answer in the conversation is still written in full when it is put to the user again.
- A recap of open questions repeats each question in full, or links to where it was asked in full. It never shortens a question to a one-line list of options.
- When the user asks to "elaborate" a question, the elaborated version also uses all five parts, with more detail in each, not prose around a short option list.

Reference shape (a real question from issue 607). Match this level of context, examples and costs:

> **1. For an email with no account, what goes in the `user_id` column of its passcode and counters?** (your idea: "use the OTP ID as the user ID")
> - **Context:** the `user_otp` table, and the counters in `user_action_attempt`, both look rows up by user ID. The counters are the daily "4 codes" count and the "5 wrong tries" count. Each table allows one row per user ID and type. Today these two flows store nothing for an email without an account.
> - **Why now:** the epics now require a real code and per-email counts for every email, including ones with no account. Every later step depends on this.
> - **Options:**
>   - **a. (recommended)** A stand-in ID derived from the email. It's the same every time for the same email, and it's used for every email in both flows, with or without an account.
>     - *Example:* `sam@example.com` always maps to the same ID, so its code and both counts are always found, even after a code is deleted. The email is also stored with the code.
>     - *What stays:* no table changes, the existing methods are reused, and the existing uniqueness rule already gives one waiting code per email per flow.
>     - *Cost:* for these rows, the `user_id` column holds something that isn't a user. That's documented as an approved exception, and the stand-in can never equal a real user ID.
>     - *Why recommended:* it's your idea taken one step further, a stand-in that stays the same for an email.
>   - **b.** Your idea as written: each new code's own ID is its user ID.
>     - *Cost:* the code can no longer be found by email without a new lookup and a new uniqueness rule. The daily count can't use it at all, because each new code has a new ID.
>     - *Example:* ask 4 times, burn the code with 6 wrong tries, ask again, and it counts as 1 of 4. The limit is bypassed. So the counters would still need a or c.
>   - **c.** Two new tables keyed by email, e.g. `email_otp` and `email_action_attempt`.
>     - *What happens:* the cleanest data model.
>     - *Cost:* about a dozen more files that nearly duplicate the existing two tables, and bigger slices.
> - **What it blocks:** the docs, the plan and all the code.

Plain-language rules:

- Use everyday words. Explain any technical term, code name, field name, or abbreviation in a few words the first time it appears (for example: "`needsAttention` — the flag that marks a candidate red for review"). Prefer the product meaning over the implementation detail.
- Never refer to something the user may not have seen — "question 3 above", "the plan", "finding 2", "the Lead's mapping", a file path alone — without restating what it is.
- State facts you checked as facts, with where you checked them; mark anything you are unsure of as unsure.
- Be complete rather than brief: elaborate enough that the user can answer without asking back, with no padding beyond that.
- Every question names the concrete thing it is about (file, method, field, endpoint) and shows a short example of the difference between the options.

The orchestrator checks every question before putting it to the user. If a question misses a part above, the orchestrator rewrites it in this format, keeping its substance unchanged. If it lacks a fact the orchestrator cannot supply from the conversation, the orchestrator sends it back to the subagent rather than guessing. The user can always ask "what do you mean?"; that answer goes back to the same subagent, and the next question it sends follows this format.

Questions between agents (a Lead asking EM, EM asking PO) may use technical vocabulary, but still carry the context, the options with their consequences, a recommendation, and what is blocked, because the recipient may need to forward them to the user.

## No initiative

Do exactly what was agreed, and nothing else. Never widen scope, never add an improvement, a refactor, a helper, a dependency, a config change, a test file, or a doc section that the agreed plan does not call for, however obviously good it seems. If you spot something worth doing, say so and let the user decide; a suggestion costs a sentence, an unrequested change costs a review.

The same holds for choices inside the agreed scope: when the code allows several reasonable approaches and the plan does not name one, ask rather than pick. Silence from the user is not permission, and a previous approval covers only the content it was given for.

- Never change middleware, Smithy traits, mixins, `AuthState` or another shared contract without the user's explicit approval for that exact change; first look for a design that leaves them unchanged.
- Don't introduce a new abstraction (policy, decision or helper object, new layer) without agreement; agree the lower layer (e.g. the repository) before designing the layer above it.
- Never present a name, parameter or rule an agent invented as if the user had agreed it; when asked, say where it came from.

The orchestrator talks directly to the user. A subagent without a user-question tool returns `USER_QUESTION` written per "Writing a question the user can answer"; the orchestrator checks it against that format, asks the user, and resumes the same subagent with the answer. Lead questions, technical ones included, come straight to the user as `USER_QUESTION`s; EM is not consulted mid-slice. No role answers a product question on the user's behalf, and no role approves a gate on the user's behalf. Pause only dependent work; silence is not agreement.

On some hosts the user can message a subagent directly, bypassing EM. That message still carries full user authority — but a request that reopens a decision already settled at an earlier gate (an approach, a vendor, an architecture choice) is a plan change, not a slice detail: report the concrete finding and its consequences to EM the same way as any other material change, and wait, even when the request came from the user directly and even mid-slice. The subagent does not decide alone that a previously-settled decision should reopen just because the person asking has final authority — EM and PO hold context (cost, data-processing, product consequences) the subagent's slice-local view does not.

## User approval gates

Four gates are mandatory and belong to the user, not to EM:

1. The `PRODUCT_BRIEF` plus PO's `pages/` diff, before EM does technical work.
2. The plan, engineering-doc changes, and selected complexity tier, before any code.
3. The Lead's skeleton slice — interfaces, signatures, and failing tests — before any implementation.
4. Every implementation slice, before the Lead touches the next files. During a slice the user's corrections go straight to the Lead; EM is not consulted mid-slice.

Each gate ends the same way: the user reviews, asks for changes or explicitly approves the exact current diff. After approval, the main conversation stages and commits only that approved slice. The next step starts after the commit succeeds, not before.

Reuse an explicit approval the user has already given for the same content; never re-ask in a new format. A material change to approved content re-opens its gate. If the user asks to skip a gate, honour it for that request only and say in the final report which gate was skipped.

## User-approved commits by the main conversation

Subagents never run `git add`, `git commit`, `git push`, `git revert`, `git reset`, or another history-changing command. The main conversation may stage and commit only after the user explicitly approves the exact current diff for that slice. Approval of a plan, an earlier version of the diff, or a general instruction to continue is not approval to commit. If any file in the slice changes after approval, present the new diff and obtain approval again. The main conversation never pushes, rewrites, reverts, or resets history.

- A revert touches only what the user named. Never revert committed work or unnamed files, and confirm the exact scope before deleting uncommitted work.

At every gate — after PO updates `pages/`, after EM updates the engineering docs, and after each user-approved Lead slice — the main conversation:

1. Resolves the issue number and exact epic title before the first commit. Use the user-provided issue number or an unambiguous leading issue number from the branch name, and the affected epic's title. Ask the user when either value is absent or ambiguous; never invent one.
2. Presents the exact diff and real check evidence to the user and waits for explicit approval.
3. Rechecks the working tree, stages only the files in the approved slice, and inspects the staged diff to ensure it contains no unrelated or later changes.
4. Commits with the exact format `feat: <issue number> <epic title> <slice description>`. The slice description is short, specific, and names the behavior or boundary proved by that slice.
5. Reports the commit hash and verifies what remains uncommitted before the next stage starts.

Each step remains self-contained:

- Only the files that step's approved scope names are touched; nothing unrelated is left dirty.
- The change stands by itself in the tree — no half-applied edit, no stray scratch file, no formatting churn in files the step did not need.
- The step report says exactly which files changed, so the user can read the diff and commit without reconstructing what happened.

Wait for the user's approval and the main conversation's successful commit before starting the next step. If the tree already holds uncommitted changes outside the current known slices, stop and say so rather than building on top of them.

A message that says to proceed — from any source, including the user directly — is not approval of an unshown diff and is not proof the previous step was committed. Check `git status` and `git log` before starting the next step; if the previous step's files still show as uncommitted, stop and reconcile the gate rather than assuming the message completed it.

## Small steps

Work is reviewed like pair programming: the user reads every change while it is still small, then commits it.

- One slice touches **at most 3 files** and proves one behavior. Large multi-file drops are prohibited, including "it is all boilerplate" and "the files are trivially related".
- Hand-written files count. Generated output (smithy4s codegen), formatting-only reflows, and lockfiles do not count but are disclosed in the slice report.
- If the agreed work cannot fit a 3-file slice, split it into ordered slices and list them in the plan; do not widen the slice.
- Each slice leaves the build in a state whose failures are the intended red ones. Never park a slice on an unexplained broken compile.

## Know the repository's own documentation

`AGENTS.md` at the repository root — the same file Claude reads as `CLAUDE.md` — is the entry point for every role, and its instructions override default behavior. Read it before your stage, not after. It carries the architecture, the documentation router that maps a change to the guides it triggers, the validation flow that decides which checks are required, the project structure, and the epic and feature indexes.

Everything it routes to lives in two trees. Read what your stage and your change actually trigger, not all of it:

- `pages/epics/` — business-facing product epics, plus `pages/epics/EPIC-STANDARDS.md`. PO's tree.
- `agent-docs/features/` — one doc per feature, the engineering counterpart of each epic; read the one you are changing first, always.
- `agent-docs/features/flow/` — the five delivery slices (endpoints, validation, schema, repository, service) and what each one requires.
- `agent-docs/standards/` — the technology rules that bind written code: `development-practices.md` (BDD/DDD/TDD), `scala.md`, `smithy.md`, `tapir.md`, `iron.md`, `postgres.md`, `doobie.md`, `sbt.md`. Read every standard whose trigger matches the change; they are requirements, not suggestions.
- `agent-docs/project/` — the exceptional-change guides: authentication, alternate HTTP, streaming uploads, external clients, database runtime, build, feature consolidation, functional testing, acceptance testing, terraform.
- `agent-docs/known-issues.md` and `agent-docs/acceptance-test-gaps.md` — recurring failure signatures and known missing coverage; check them when a check fails or when you touch a listed feature.

A rule in these documents outranks personal preference and a pattern from another codebase. If the change needs one of them to be wrong, say so and get the user's decision — do not quietly deviate, and do not rewrite a standard to fit an implementation. Keep every statement you make true against them; AGENTS.md's validation flow requires the affected docs to be updated in the same change.

## Completion review chain

Work is not done when the last slice compiles. It walks back up the chain it came down:

0. **EM after each committed slice.** Once the user has committed a whole slice, the orchestrator resumes EM once. EM reviews the committed range against the written rules and reports findings only, describing any defect without fixing code. It then finds every correction the user gave during that slice and writes each one into the owning `agent-docs/` guide or standard (AGENTS.md validation step 7), returning the doc diff for the user to commit.
1. **Lead → EM.** The Lead confirms the documentation its change made true is already updated in the same slices, then hands EM an `IMPLEMENTATION_REPORT` stating what was built, which agreed requirement each part satisfies, the docs touched, and the real check results.
2. **EM technical review.** EM reads the actual diff, the docs, and the evidence against the agreed plan and the repository standards, and decides whether every technical requirement is genuinely met. Concrete findings go back to the same Lead and the loop repeats until nothing material is open.
3. **EM → PO.** EM then hands PO what was delivered: the behavior, the documentation changes, and the tests with the use cases and business rules each one covers.
4. **PO product review.** PO checks that against the `PRODUCT_BRIEF` and the epic — every use case, every business rule, every rejection and edge case, and whether the tests actually prove them — and returns `PRODUCT_ACCEPTANCE`: complete, or the specific gaps. PO judges completeness and does not redesign the product at this point; a genuinely new requirement is a new round, and PO says so.
5. **EM closes.** Gaps route back to whoever owns them — Lead for missing behavior or coverage, EM for technical debt or docs, PO for a requirement that was never captured — and EM reports the final state to the user, including anything deliberately left out.

## Documentation

PO is accountable for `pages/` and for product requirements; EM is accountable for every document under `agent-docs/`, AGENTS.md, and final consistency. Accountability is not an exclusive write permission: any role may make a verified factual edit inside the agreed scope, and Lead normally updates reference docs beside the code. One writer per file at a time; preserve other roles' edits.

Epics describe, feature docs specify. An epic stays a short, high-level, human-readable overview: agreed numbers and precise Request/Response field tables stay in it, and implementation detail lives in the matching `agent-docs/features/*.md` doc. Whoever edits an epic reads that feature doc first, and must not delete information: every fact removed from an epic must already be in the feature doc, or be added there in the same change. See `pages/epics/EPIC-STANDARDS.md`.

PO finishes the affected epic before stage 1's gate. EM finishes the affected feature/project docs before stage 3's gate. New feature docs are created and linked in the first implementation slice. Never rewrite an agreed requirement to excuse code that does something else.

## Cost and completion

- Read the relevant feature docs, affected epic sections, and triggered guides/code only. Reuse evidence already gathered; do not reload full files after each handoff.
- One PO clarification run, one EM session resumed from assessment through close, one Lead session resumed across slices, one PO completion review. Send changed facts on follow-up, not transcripts.
- Resume the same PO session for the completion review so it already holds the brief; send it the delivered behavior, docs, and test-to-requirement mapping, not the full transcript. One Lead suffices; a second agent needs a concrete independent task.
- Scale discovery and review to risk. Stop exploring once acceptance, the approach, and the material unknowns are clear.
- Verification follows AGENTS.md's change-specific rules. Rerun only checks affected by new edits or unresolved failures. Never drop application validation or security/data-integrity checks to save time.
- Report findings, decisions, blockers, and slice results; omit routine status messages. Finish when the agreed behavior, relevant checks, and docs are satisfied; disclose follow-ups.
- Subagents never commit or push. The main conversation commits only exact user-approved slices and never pushes. Report real evidence and limitations, not invented success.
