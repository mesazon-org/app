# Slice 5 — Service implementation

Combine the endpoint, validation, schema, and repository layers into the working service. Add orchestration, endpoint implementation/wiring, functional tests, and black-box acceptance tests. Read [Scala](../../standards/scala.md), [Chimney](../../standards/chimney.md), the feature doc, and the preceding applicable flow guides.

## Implementation boundary

- `service/<Feature>Service.scala` implements the generated Smithy service; a Tapir feature supplies its handler/security wiring through its endpoint module.
- Normal authenticated handler flow: `AuthState.get → validate → map domain request to repository input → repository/client calls → map Rows/domain values to Smithy response`.
- Resource-create handlers map repository domain IDs directly into [ID-only create responses](../../standards/smithy.md#resource-create-responses): one required ID for a single insert, a required ID list for a batch. Preserve the feature's batch ordering and empty-input policy. Retrieve full stored details and child IDs through detail GETs rather than extra reads inside the create handler.
- The service keeps the order the repository returns; it never re-sorts, groups into a new order or moves a row first (issue 607, user decision). When it joins two reads it follows the order of the one the response lists.
- An archived (flag-hidden) row is filtered out in the queries, and every caller then meets it exactly as a missing row. The existing missing-row error paths apply unchanged (user decision, issue 607).
  - Add no error handling of its own: no remapping to another status (no `401` for an archived user), no extra checks in other flows (refresh, forgot password, sign in), and no branch of its own.
  - Every missing-user error message whose cause may now be an archived account ends with ` or the user is archived` (for example `User details not found for userID: [<userID>] or the user is archived`). Only the text changes, never the error type, status or path. The sign-in answer for an unknown email keeps `AuthenticationEmailNotFound` ("Authentication email not found") unchanged, because it answers any unknown email (user decision, issue 607).
  - The only exceptions are behaviours the user explicitly asked for, each recorded in its feature doc (issue 607: sign up's look-alike answer when the insert hits `uq_user_details_email`; Organization Management leaving archived members out of its user list and treating them as outside the organization).
  - Archiving a user always ends their sessions by deleting all of their stored tokens (`deleteAllUserTokens`) in the same operation. Filtering alone hides the user but leaves sessions renewable: refresh never reads `user_details` (user security decision, issue 607: `UserManagementService` archive verify calls `UserTokenRepository.deleteAllUserTokens(userID)` before `archiveUserDetails`).
- Don't add defensive checks for states the product flow rules out beyond the ones the user agreed (issue 607: everyone in an organization has finished onboarding, so the organization read checks only the agreed missing-full-name case; a member whose details row does not come back is an archived account and is left out). When a type forces a branch the flow cannot reach (an `Option`, a `NonEmptyChunk`), fail it with `500 UnexpectedError` and list its message in the feature doc for the user to agree; never invent a fallback.
- Fail fast: refuse a malformed request (a missing required header, an invalid body) before any database read or external call.
- A request the frontend should never send (for example, issue 607: removing someone who is not a current member of the organization, whether an outsider, someone already removed or an archived account, which is refused with `403` with nothing applied, the same as a role change for them; or an admin naming another admin in the role list, even with the role that admin already has) is refused with `403`/`400`, never accepted as a no-op. Such a request comes from a wrong frontend version or is sent by hand, and both are prohibited. Agents decide this way without asking the user (user decision, issue 607).
- List positions (`index`, `zipWithIndex`) appear only in validator `400` errors (`InvalidFieldError` `index`), which the client sees. Service `403`/`500` messages are only logged; they name the entity (its ID), never its position in a request list (user decision, issue 607).
- Auth/role/onboard checks belong to middleware/security declarations and `AuthState`, not hand-written credential checks in handlers. For auth machinery changes read [Authentication](../../project/authentication.md).
- Use `.local` for the raw `ServiceTask` implementation. `.observed` translates/logs `ServiceError` as Smithy errors; `.live` is production wiring.
- Wire the service, validator, repository/queries, clients, and generated routes into the application graph. Preserve exact organization scoping and `OptUpdate` semantics.
- Every declared contract error must map to the intended HTTP status. Missing referenced rows follow existing feature policy; record non-obvious behavior in the feature doc.

## Passcode (OTP) flows

Applies to new and reworked passcode flows (issue 607, User Management is the reference). Sign up, forgot password and onboarding keep their documented behaviour until a slice reworks them.

- The steps are "request" and "verify", never "confirm", in paths, operation names, methods, docs and test titles ([Resource paths](../../standards/smithy.md#resource-paths); user decision, issue 607).
- **Resend window:** a request while a passcode of the same type is pending and `instantNow.isBefore(createdAt + resendAtOffset)` fails `429 TOO_MANY_REQUESTS_ERROR` (a `ServiceError.TooManyRequestsError`). It is never answered with the existing passcode, and never `400` or `405`: `429` is the HTTP meaning of "too soon" (user decision, issue 607). Compare only the resend instant, never the expiry; at exactly `createdAt + resendAtOffset` the window is open. Nothing is counted, sent or written on this refusal. Input validation and request-owned `400` checks run before it.
- **Daily cap:** count the request with one `userActionAttemptRepository.getAndIncreaseUserActionAttempt` call, one repository call made atomic by a row lock, before any side effect, and decide from the value it returns. Never read the counter and then increment it in a separate call (user decision, issue 607). The window is fixed from its first counted request (`createdAt` of the counter); once `instantNow` is not before `createdAt + window`, delete the counter and count again, so the request opens a new window. A refused request may stay counted when the fixed window makes that unobservable; the feature doc states which requests count.
- **Order of effects:** reset the wrong-try counter, then generate the passcode, then send it, then store it (reset → generate → send → store; user decision, issue 607). A failed reset fails the request before anything is sent; a failed send stores nothing.
- **Another user's data:** a request never reveals whether a value it carries (a phone number, an email) belongs to another user: its response is the same either way. The unique constraint decides at the write that follows a verified passcode, and that write's `409` is the only refusal. An advisory `isUnique…` read may still suppress a side effect without changing the response (user decision, issue 607: the phone-number change request skips the Twilio text for a number another non-archived user holds, and stores the pending change and answers `200` as usual; [Repository](04-repository.md#repository-boundary)).
- **Cleanups after a decided outcome** (passcode and counter deletes at verify) are best-effort as the feature doc lists them: logged with `catchAllCause`, never failing the decided result ([Scala](../../standards/scala.md#code)).

## Functional tests: one service, dependencies mocked

Follow [Functional testing](../../project/functional-testing.md), the single source of truth for functional-test boundary, harness/setup, structure/naming, expectation/sequencing rules, config/time pinning, coverage expectations (including which branches count as "service-owned" versus behavior that only lives inside a mocked dependency), review, and verification.

## Acceptance tests: real app over HTTP

Follow [Acceptance testing](../../project/acceptance-testing.md), the single source of truth for acceptance structure, endpoint matrices, middleware cases, naming/layout, harness wiring, clients/codecs, assertions, review, and verification.

The service slice is complete only when every endpoint's applicable acceptance matrix passes against the real gateway and dependencies. Update the feature doc with exact completed and remaining cases; never remove or falsely complete its status.

If the feature added an external dependency, credential, or required env var (a new bucket, third-party API key, etc.), also update terraform in this PR — see [Terraform](../../project/terraform.md).
