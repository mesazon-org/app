# User Sign up

Email-based sign up with OTP email verification. This feature owns the **start of the user lifecycle**: it is the only place a `UserDetails` row is created. That happens at a correct verify, at stage `EmailVerified`.

**Scope**: proving ownership of an email address and creating the user shell. It does *not* collect a password, name, or phone number — that is [User Onboarding](user-onboarding.md), which the client continues into using the access/refresh tokens issued at the end of email verification (token semantics in [User Token Management](user-token-management.md)). Both endpoints are unauthenticated by design; abuse is mitigated with the resend timer, a per-email daily limit, the wrong-try limit and identical answers for every email rather than auth.

## Status: built (issue 607)

Product source: [User Onboarding epic](../../pages/epics/01-user-onboarding.md) steps 1 and 2. Engineering decisions: user answers 1a, 2a, 3a, 7a, 8a, 12a, 12c and 13, plus the user corrections marked below (issue 607). Delivery order (user decision): sign up first, end to end, then [User Forgot Password](user-forgot-password.md), which reuses the stand-in id, the `429` error case, the best-effort pattern and the minimum response time.

Issue 607 changes that touch this flow but are owned elsewhere:

- passcodes come from a `SecureRandom`-backed `OtpGenerator` ([Scala](../standards/scala.md#code); unit check `unit/utils/OtpGeneratorSpec`);
- every passcode flow resets wrong tries only after the send ([Service: passcode flows](flow/05-service.md#passcode-otp-flows));
- the passcode never appears in a validation error or its log ([Validation](flow/02-validation.md));
- sign in's constant-work rejection ([User Sign in](user-signin.md#constant-work-rejection-issue-607-user-answers-16a-and-17b)).

## Endpoints (smithy, no auth)

| Method | Path | Purpose |
|---|---|---|
| POST | `/signup/email` | Ask for a code: email a new one or hand back the waiting one. Never creates or changes a user |
| POST | `/signup/verify/email` | Verify the code; create the user (or take the existing passwordless one) at `EmailVerified`; issue tokens |

Defined in `backend/gateway/core/src/main/smithy/UserSignupService.smithy`, shapes in `.../smithy/domain/UserSignUp.smithy`. Contract edits (user decision 2a, issue 607):

- `SignUpEmailPost` errors `[ValidationError, TooManyRequests, InternalServerError]` (`TooManyRequests` added). Doc comment `` /// **Required Onboard Stage:** [`N/A`] ``.
- `SignUpVerifyEmailPost` errors `[BadRequest, ValidationError, InternalServerError]` (`Forbidden` removed). Doc comment `` [`N/A`] ``.
- `SignUpEmailPostResponse { @required otpID: UUID, @required otpExpiresInSeconds: Long, @required otpResendInSeconds: Long }` (`otpResendInSeconds` added, the same name onboarding and User Management use).
- `OnboardStage.EmailVerification` is removed from `Gateway.smithy` and from the domain enum ([User Onboarding](user-onboarding.md#stage-machine)).

## Storage: the email stand-in id (user decision 1a, issue 607)

The code and both counters exist for every email, including one with no user, so they cannot be keyed by a real `UserID`. They use a **stand-in id derived from the email**:

- `userIDFromEmail(email: Email): UserID` in `service/service.scala` (package-level, next to `verifyOnboardStage`) returns `UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8))`. That is a name-based version-3 UUID of the already trimmed and lower-cased email, wrapped as `UserID` with the checked constructor (never `.assume`).
  - The same email always gives the same id.
  - Real user ids are version-7 UUIDs from `IDGenerator`, so a stand-in can never equal one.
  - Forgot password uses the same helper.
- This is an approved exception to [Iron](../standards/iron.md#use)'s "distinct concepts, distinct newtypes" rule: the stand-in is not a user. It appears only in these rows:
  - `user_otp` rows of `OtpType.EmailVerification`;
  - `user_action_attempt` rows of `ActionAttemptType.EmailVerificationRequest` and `EmailVerificationVerifyOTP`.
  - Nothing joins these rows to `user_details`. The user's real id is never stored in them.
- **The waiting code:**
  - One `user_otp` row per email, guaranteed by `unique (user_id, otp_type)` with `user_id` = stand-in.
  - `data = Some(UserOtpData.EmailVerification(email))`. This is a new `UserOtpData` case, stored by the existing `userOtpDataCodec` as `{"type": "EmailVerification", "email": "..."}`. Verify reads the email from it.
  - `upsertUserOtp` replaces the row with a new `otp_id`/`created_at`, so the earlier code stops working.
- **No schema change:** the existing repository methods are reused unchanged. `otp_type`/`action_attempt_type` are free `text`.
- **Naming:** the flow keeps its shipped term `EmailVerification` (`OtpType.EmailVerification`, `UserOtpData.EmailVerification`, `ActionAttemptType.EmailVerificationRequest`/`EmailVerificationVerifyOTP`, `otp-email-verification-…`, `EmailClient.sendEmailVerificationEmail`). `OnboardStage.EmailVerification` was a different, client-visible thing and is removed.
- **Tests compute the expected stand-in themselves:** `UUID.nameUUIDFromBytes(email.getBytes(UTF_8))`, written in the test, not by calling the production helper.

## Flow

### Timers

Same rules as onboarding's phone passcode ([User Onboarding](user-onboarding.md#passcode-timers)), with sign-up config, except that sign up has no nearly-expired margin:

- **Expiry timer:** `expiresAt = instantNow + otpEmailVerificationExpiresAtOffset` (5 minutes). Verify accepts the code up to and including `expiresAt` (`expiresAt.isBefore(instantNow)` is expired), with no margin.
- **Resend timer:** `createdAt + otpEmailVerificationResendAtOffset` (30 s), from the row's `created_at`. At exactly that instant the timer is over.
- **No nearly-expired margin** (user correction, issue 607 slice 3): the request step compares only the resend timer. The resend timer (30 s) is always far shorter than the expiry (5 minutes), so a code inside its resend timer always has plenty of time left.

### Minimum response time

`POST /signup/email` answers no sooner than `email-verification-request-min-response-time` (default `3 seconds`; user answers 12c and 13, issue 607), so an email we skip does not answer faster than one we send in the usual 0.2–2 s.

- **Where:** `UserSignUpService.observed` wraps the whole `signUpEmailPost` call, never the service logic, with the shared helper `withMinResponseTime(minResponseTime)(effect)` in `service/service.scala`. It runs the effect, measures the elapsed time on ZIO's `Clock`, sleeps for whatever is left of the minimum, then returns the original result. Every outcome is padded the same way: a new code, the hand-back, `400`, `429` and `500`. A call already slower than the minimum gets no extra sleep. Forgot password reuses the helper.
- **Not padded:** `POST /signup/verify/email`. A correct code that cannot be used answers exactly like a wrong one, and the remaining timing difference (one user read and an insert attempt) is visible only to someone who already holds the correct code.
- **Still leaks, accepted** (listed in the epic): a send slower than the minimum (a slow provider, or the retries), and the email-outage `500`, which only an email we really send can hit.
- **Tests:** the functional spec builds `.local`, so it never meets the padding; its config copy holds the field at `3.seconds`, equal to `application.conf`. `unit/service/ServiceSpec` proves the helper with `TestClock`: a fast success and a fast failure complete only once the minimum has passed (still running 1 ms before it), and an effect slower than the minimum gets no extra sleep. Over HTTP, `backend/gateway/it/compose.yaml` sets the minimum to `1 second`, and one `UserSignUpApiSpec` case asserts a lower bound of 1 s only, never an upper one, so it cannot flake on a slow machine.

### POST /signup/email

The checks run in the epic's order: form, resend timer, daily limit. Every email takes exactly the same path and writes exactly the same rows; the only difference is whether step 7 sends.

1. `userSignUpRequestValidator.validatedSignUpEmailPostRequest` → `400 ValidationError` before any read. The generic `EmailValidator` trims and lower-cases first (`validation/domain/EmailValidator.scala`), so case and whitespace variants share one stand-in, one code and one counter.
2. `userID = userIDFromEmail(email)`; `userOtpRepository.getUserOtpByUserID(userID, OtpType.EmailVerification)`; `timeProvider.instantNow`.
3. **Resend timer, handing back the waiting code** (user decision, the approved epic; an exception to the `429` rule in [Service](flow/05-service.md#passcode-otp-flows)):
   - Condition: a row exists and `instantNow.isBefore(createdAt + 30 s)`. Only the resend timer is compared (user correction, issue 607 slice 3).
   - Reply `SignUpEmailPostResponse(otpID = row.otpID, otpExpiresInSeconds = expiresAt.getEpochSecond − instantNow.getEpochSecond, otpResendInSeconds = max(0, (createdAt + 30 s).getEpochSecond − instantNow.getEpochSecond))`.
   - Nothing is counted, written or sent.
   - Once the resend timer has run out, the request carries on as a new one, whether the waiting code is still valid or expired.
4. **Daily limit:** at most `email-verification-request-max-attempts` (4) counted requests per `email-verification-request-attempts-window` (24 h), on `ActionAttemptType.EmailVerificationRequest` keyed by the stand-in. The mechanics copy [User Management](user-management.md) step 5 exactly:
   - `getAndIncreaseUserActionAttempt(userID, EmailVerificationRequest)` returns the counter as it was before this request.
   - If `instantNow` is not before `createdAt + window`, `resetUserActionAttempt(actionAttemptID, userID, EmailVerificationRequest)` with the counted row's `actionAttemptID` starts a new window, and this request is number 1. When another request already started the new window, the repository counts this request in it instead and returns that row; the service decides from the returned row either way ([Service: window reset](flow/05-service.md#window-reset)).
   - `attempts > 4` → `429 TOO_MANY_REQUESTS_ERROR` with `ServiceError.TooManyRequestsError.EmailOtpRequestLimitReachedError(email, OtpType.EmailVerification, 4, <createdAt + window>)`. This is a new case next to `OtpRequestLimitReachedError`, so the log names the email, not the stand-in. Its message mirrors the sibling: `OTP request limit of [<attemptsMax>] reached for email: [<email>] and otpType: [<otpType>] until [<otpRequestAllowedAt>]`. The client gets only the fixed `TooManyRequests` body. Nothing is written or sent; the refused request stays counted, which is unobservable because the window is fixed.
   - A request counts once it passes step 3, even if its email is skipped. A final send failure takes back only its own count (step 7) and keeps the window start: after 3 sent requests and 1 failed send, the next request is number 4 of 4. A correct verify does not reset the count. It is separate from forgot password's `ForgotPasswordRequest`.
   - Replaces `EmailVerificationOtpLifetime` and its 5-reuse ceiling, which are removed.
5. `otpGenerator.generateOtp`.
6. **Send decision** (user correction, issue 607 slice 3: one read, `getUserDetailsByEmail` only; the epic's "not set a password yet" = `OnboardStage.signUpEmailStages` = `[EmailVerified]`):
   - `userManagementRepository.getUserDetailsByEmail(email)` (hides archived users).
   - `Some(row)` → send only if `signUpEmailStages.contains(row.onboardStage)`; a user who has set a password is skipped.
   - `None` → send. This includes an archived user's email, which `getUserDetailsByEmail` does not return ([Archived users](#archived-users)).
7. Unless skipped: `emailClient.sendEmailVerificationEmail(email, otp)`, retried with `Schedule.recurs(sendEmailVerificationEmailMaxRetries) && Schedule.exponential(sendEmailVerificationEmailRetryDelay)`. Dev mode does not skip the email, as before. A final failure (user answer 8a, issue 607) takes back only this request's count with `userActionAttemptRepository.decreaseUserActionAttempt(userID, EmailVerificationRequest)` and then propagates `EmailClient`'s `500`:
   - the decrease is best-effort: a failure is logged with `Failed to decrease email verification request attempts after a failed send for email: [<email>]` and the send failure still surfaces;
   - steps 8 and 9 do not run, so the wrong-try counter is untouched and nothing is stored.
8. `deleteUserActionAttempt(userID, ActionAttemptType.EmailVerificationVerifyOTP)`: the wrong-try count restarts for the new code (user answer 7a, issue 607: after the send, so a failed send leaves an earlier code's tries as they were). A skipped send reaches this step too and resets it. Not best-effort: a failed reset fails the request with `500` after the email went out, and nothing is stored.
9. `userOtpRepository.upsertUserOtp(userID, OtpType.EmailVerification, otp, ExpiresAt(instantNow + 5 minutes), Some(UserOtpData.EmailVerification(email)))`.
10. Reply `SignUpEmailPostResponse(otpID, otpExpiresInSeconds = 300, otpResendInSeconds = 30)`, the full configured offsets.

**Send first, then reset and store** (user answer 7a, issue 607: count → generate → send decision → send → reset the wrong-try counter → store):

- A final send failure fails the request with nothing stored. Only this request's count is taken back (the window start is kept), the wrong-try counter is untouched, and any earlier code stays as it was, with its remaining tries (its resend timer had already run out).
- With no new code stored, the person can ask again at once.
- A store failure after a successful send is `500`, and the emailed code never works.
- A failed send never resets the wrong-try counter, so failed sends cannot give an earlier code fresh tries. Wrong-try resets happen only on requests that store a new code, at most 4 a day.

**Races (accepted as in the phone flows):**

- The resend timer is a read, not a lock. Simultaneous requests for one email can all pass it: each is counted, each may send, and the last upsert wins.
- Two upserts can collide on `unique (user_id, otp_type)`. The loser gets `500 RepositoryError` after its send.
- The daily count is atomic, so a burst inside one window sends at most 4 codes. The window reset is guarded too (user answer 2b, issue 607 end review; slice L1b, built): it takes effect only while the counter is still the one this request read (same `action_attempt_id`), and a request that loses is counted in the new window ([Service: window reset](flow/05-service.md#window-reset)). So a burst sends at most 4 codes per window, at the window's end too.
- The wrong-try reset (step 8) and the store (step 9) are separate calls. For the few milliseconds between them, an earlier code that is past its resend timer but not expired still works with a fresh try count; verifies in that gap count against the new code's tries once it is stored. Accepted (user approval of the issue 607 end review): the gap is milliseconds, and the earlier code is replaced at step 9.
- The wrong-try counter belongs to the email and the flow, not to one code. A correct verify's best-effort counter delete can therefore clear a counter that a simultaneous new request has just reset; the new code starts with fresh tries either way. Accepted (user approval of the issue 607 end review).

**Never touches `user_details` or `user_token`:** no insert, no stage change, no token delete.

### POST /signup/verify/email

1. Validate → `400 ValidationError`.
2. `userOtpRepository.getUserOtpByOtpID(otpID, OtpType.EmailVerification)`. None → `BadRequestError.OtpVerifyError` (`400 BAD_REQUEST_ERROR`), nothing deleted or counted.
   - This covers a made-up id, a replaced or used code, and the `otpID` of another type: the lookup is filtered by type, so another row is left untouched.
3. **Wrong-try limit:** `getAndIncreaseUserActionAttempt(row.userID, EmailVerificationVerifyOTP)` (the stand-in, from the row). Count over `otpVerifyAttemptsMaxRetries` (5, so from the 6th) → delete the code (best-effort) → `400`, **without checking the submitted code**. The log states the count reached and the max.
4. `instantNow`; expired → delete the code (best-effort) → `400`.
5. Wrong code (not `row.otp`, and not `123QWE` with `isDev`) → `400`, nothing deleted.
   - All four rejections give the same `400 BAD_REQUEST_ERROR`, and so does a correct code whose email cannot sign up (step 6.2).
6. **Correct code:**
   1. `email` from `row.data` (`UserOtpData.EmailVerification`). Absent or another kind → `500 UnexpectedError` `Email verification OTP has no email for otpID: [<otpID>]`, nothing written.
   2. `getUserDetailsByEmail(email)`:
      - `Some(row)` at a stage in `signUpEmailStages` (`EmailVerified`) → that user, unchanged (stays `EmailVerified`).
      - `Some(row)` at any other stage → the wrong-code answer: `BadRequestError.OtpVerifyError` (`400 BAD_REQUEST_ERROR`, the same body as a wrong code), logged by `HttpErrorHandler` with its own message `Email is registered for email verification otpID: [<otpID>]` (user correction, issue 607 slice 3).
      - `None` → `userManagementRepository.insertUserDetails(email, OnboardStage.EmailVerified)`. A `ConflictError.UniqueConstraintViolation` on `uq_user_details_email` (an archived user, or a lost race) is converted to the same wrong-code answer, `BadRequestError.OtpVerifyError` (`400`), with the message `Email is held by an archived user or was signed up by a concurrent verify for email verification otpID: [<otpID>]` (user corrections, issue 607 slice 3). Before failing, the service logs that message with the conflict as its cause (`ZIO.logWarningCause(message, Cause.fail(uniqueConstraintViolation))`), so support still sees the database error; `OtpVerifyError` itself carries only the message. It must not stay a `ConflictError`: `HttpErrorHandler` would answer `409`, which the operation does not declare.
   3. On every failure in steps 6.1 and 6.2 **nothing changes**, exactly as for a wrong code (EM decision, issue 607, reading the epic's "changes nothing"): the code and the wrong-try counter are kept, no user is written, no token is touched. The attempt from step 3 stays counted, as every submission is counted before the comparison. Repeating the correct code answers `400` each time, and from the 6th submission the over-limit `400` deletes the code.
   4. Cleanups, best-effort (user decision 3a, issue 607, as in the phone flows): `deleteUserOtp(row.otpID, row.userID, row.otpType)`, then `deleteUserActionAttempt(row.userID, EmailVerificationVerifyOTP)`, one after another.
      - Each failure is recovered with `.catchAllCause(cause => ZIO.logErrorCause("Failed to delete email verification OTP for otpID: [<otpID>]", cause))`, or `"Failed to delete email verification OTP attempts for otpID: [<otpID>]"` for the counter.
      - The same recovery applies to the deletes in steps 3 and 4, which still answer `400`.
      - A leftover code can only verify the same email again, with the same outcome. A leftover counter is reset by the next code.
      - The `EmailVerificationRequest` counter is never deleted.
   5. `userTokenRepository.deleteAllUserTokens(userID)` (the real user's id): a returning passwordless user's earlier sessions end. A new user has none.
   6. Access JWT + refresh JWT. The refresh token is persisted (`user_token`, `RefreshToken`). Reply `onboardStage = EmailVerified`.

**Removed by the rework:** the `signUpVerifyEmailStages` check and its `403`, and the "no user details for the OTP's user" `500`: the code no longer points at a user.

**Races at verify:**

- Two verifies of one new email at the same moment (a double click, or one code used twice) both pass the comparison. The first `insertUserDetails` wins and gets tokens. The outcome of the second depends on timing (found in slice 4; accepted by the user, answer 12a): if its `getUserDetailsByEmail` ran before the insert, it hits `uq_user_details_email` and gets the wrong-code `400`; if it ran after, it finds the new `EmailVerified` user and signs in with `200`, and its `deleteAllUserTokens` ends the first one's refresh token, as for an existing `EmailVerified` user. If it reads the code after the winner deleted it, it gets the unknown-code `400`.
- EM decision: the loser does not re-read and sign into the new user. That would call `deleteAllUserTokens` and end the session the same person just received.
- For an existing `EmailVerified` user both verifies sign in, and the later `deleteAllUserTokens` ends the earlier one's refresh token.
- The unique constraint is the only guard; there is no application lock.
- The steps are separate repository calls, not one transaction, as before.

**Dev mode:** `user-sign-up.is-dev` (`IS_DEV`) also accepts `123QWE` at verify for any stored code (`DevOtp`/`verifyOtpInDev` in `service/service.scala`). It must stay off in production.

### Archived users

`getUserDetailsByEmail` hides archived users. An archived email therefore follows the "no visible user" path:

- **Request:** the email is emailed a code, exactly as for an email with no user (user correction, issue 607 slice 3: the send decision reads only `getUserDetailsByEmail`). The code, counters and reply are as for every email.
- **Verify:** a correct code hits `uq_user_details_email` at the insert → the wrong-code `400` (`OtpVerifyError`, logged as `Email is held by an archived user or was signed up by a concurrent verify for email verification otpID: [<otpID>]`, with the database conflict as the cause). The code is kept, no user is written, no token is touched.
- This replaces the earlier insert-time look-alike catch ([User Management](user-management.md#archive-put-user-managementuserarchive)).

### Existing data

None is migrated:

- Deployed dev runs Flyway `clean migrate` on every deploy.
- A local stack that still holds a `user_details` row at the removed stage `EmailVerification` fails to decode it (`500 RepositoryError` for that email) until the stack is recreated.
- Old `user_otp`/`user_action_attempt` rows keyed by a real user id, or of type `EmailVerificationOtpLifetime`, are never read: every query filters by key and type.

## Key files

- **Domain:**
  - `backend/domain/src/main/scala/io/mesazon/domain/gateway/UserSignUp.scala` (request models);
  - `OnboardStage.scala` (`EmailVerification` removed; `signUpEmailStages = [EmailVerified]`; `signUpVerifyEmailStages` removed);
  - `UserOtpData.scala` (`+ EmailVerification(email: Email)`);
  - `ActionAttemptType.scala` (`+ EmailVerificationRequest`, `− EmailVerificationOtpLifetime`);
  - `ServiceError.scala` (`+ TooManyRequestsError.EmailOtpRequestLimitReachedError`).
- **Validator:** `validation/service/UserSignUpRequestValidator.scala`; the passcode uses `validateRequiredFieldSensitive` ([Validation](flow/02-validation.md)).
- **Arbitraries:**
  - `testkit/base/UserSignUpDomainArbitraries.scala`, `gateway/utils/UserSignUpSmithyArbitraries.scala`;
  - `gateway/utils/RepositoryArbitraries.arbUserOtpRow`: `Some(UserOtpData.EmailVerification(<email>))` for `EmailVerification`.
- **Service:** `backend/gateway/core/src/main/scala/io/mesazon/gateway/service/UserSignUpService.scala`; `service/service.scala` (`userIDFromEmail`).
- **Repositories:**
  - `UserOtpRepository` (`getUserOtpByUserID`, `getUserOtpByOtpID`, `upsertUserOtp` with `data`, `deleteUserOtp`);
  - `UserActionAttemptRepository` (`getAndIncreaseUserActionAttempt`, `resetUserActionAttempt(actionAttemptID, userID, actionAttemptType)`, a conditional `UPDATE` guarded by the counted row's id that recounts with `getAndIncreaseUserActionAttempt` when it loses ([Service: window reset](flow/05-service.md#window-reset)), **new** shared `decreaseUserActionAttempt`, `deleteUserActionAttempt`). `decreaseUserActionAttempt` is one `UPDATE … SET attempts = attempts - 1, updated_at = <now> WHERE user_id = … AND action_attempt_type = … AND attempts > 1` (`UserActionAttemptQueries.decrease`): atomic, the window start (`created_at`) kept, a missing row a no-op. The floor is a stored `1`, which under the one-ahead meaning holds no counted request; `Attempts` is a `Positive` newtype, so a stored `0` could not be read back;
  - `UserManagementRepository` (`getUserDetailsByEmail`, `insertUserDetails`);
  - `UserTokenRepository`.
- **Config:** `UserSignUpConfig`, block `user-sign-up` in `gateway/core/src/main/resources/application.conf`. Every override is optional. `terraform/dev/gateway/app.tf` sets `IS_DEV = "true"` ([Security: passcodes](../standards/security.md#passcodes)), and `backend/gateway/it/compose.yaml` sets the minimum response time to `1 second`; nothing else is overridden in `compose/`, `terraform/` or the acceptance compose.

| Key | Default | Env override |
|---|---|---|
| `is-dev` | `false` | `IS_DEV` |
| `otp-email-verification-expires-at-offset` | `5 minutes` | `USER_SIGNUP_OTP_EMAIL_VERIFICATION_EXPIRES_AT_OFFSET` |
| `otp-email-verification-resend-at-offset` | `30 seconds` | `USER_SIGNUP_OTP_EMAIL_VERIFICATION_RESEND_AT_OFFSET` |
| `email-verification-request-max-attempts` | `4` | `USER_SIGNUP_EMAIL_VERIFICATION_REQUEST_MAX_ATTEMPTS` |
| `email-verification-request-attempts-window` | `24 hours` | `USER_SIGNUP_EMAIL_VERIFICATION_REQUEST_ATTEMPTS_WINDOW` |
| `email-verification-request-min-response-time` | `3 seconds` (`1 second` in `backend/gateway/it/compose.yaml`) | `USER_SIGNUP_EMAIL_VERIFICATION_REQUEST_MIN_RESPONSE_TIME` |
| `send-email-verification-email-max-retries` | `5` | `USER_SIGNUP_SEND_EMAIL_VERIFICATION_EMAIL_MAX_RETRIES` |
| `send-email-verification-email-retry-delay` | `100 milliseconds` | `USER_SIGNUP_SEND_EMAIL_VERIFICATION_EMAIL_RETRY_DELAY` |
| `otp-verify-attempts-max-retries` | `5` | `USER_SIGNUP_OTP_VERIFY_ATTEMPTS_MAX_RETRIES` |

Removed: `otp-email-verification-resend-cooldown` and `otp-email-verification-resend-attempts-max-retries` (fields `otpEmailVerificationResendCooldown`, `otpEmailVerificationResendAttemptsMaxRetries`). There is no `otp-email-verification-expiry-margin` (user correction, issue 607 slice 3). The block keeps its shipped `USER_SIGNUP_` env prefix.

## Tests

Seeds and stored counts follow the one-ahead meaning in [User Sign in](user-signin.md) step 4: a stored `k` means the next request or attempt is number `k`. Every seeded or asserted sign-up row uses the stand-in computed in the test.

### Functional: `fun/UserSignUpServiceSpec.scala`

Strict mocks, `inSequence`, pinned clock ([Functional testing](../project/functional-testing.md)).

`signUpEmailPost`:
- The full call order of a first request for an email with no user (an archived user's email takes the same path, since `getUserDetailsByEmail` returns None): validate, stand-in code read, clock, request count, generate, `getUserDetailsByEmail`, send, verify-counter delete, store with `data`. Reply 300/30.
- Send decisions:
  - an `EmailVerified` user → sent;
  - a user at `PasswordProvided`/later → not sent, stored, same reply.
- Hand-back: inside the resend timer → the same `otpID` with the real time left on both timers, nothing after the clock.
- Resend boundary: exactly `createdAt + 30 s` issues a new code; 1 ms earlier hands back.
- Daily limit: 4th sent; 5th `429` with nothing after the count; a new window at exactly its end calls `resetUserActionAttempt` once.
- Window reset fix (slice L1b, built): the new-window case passes the counted row's `actionAttemptID` to `resetUserActionAttempt`. The lost-reset recount lives in the repository, so it has no service case here; `it/UserActionAttemptRepositorySpec` proves it.
- Sends: dev mode still sends; a send retried then succeeding; a final send failure → `500`, this request's count taken back with `decreaseUserActionAttempt`, the wrong-try counter not deleted, nothing stored; the same `500` when that decrease itself fails.
- A store failure after a successful send → the store's `500`, with the wrong-try counter already reset (EM finding, slice 4; pins the 7a order).
- Validation `400` touching nothing.

`signUpVerifyEmailPost`:
- New email: correct code inserts at `EmailVerified`, deletes the code then the counter, `deleteAllUserTokens`, issues tokens.
- An existing `EmailVerified` user: no insert, same cleanups and tokens.
- Registered (`PasswordProvided`) → the wrong-code `OtpVerifyError`, nothing after the read.
- Insert conflict → the wrong-code `OtpVerifyError`, nothing after the insert.
- Missing `data` → `500 UnexpectedError`.
- Best-effort deletes: a failing code delete or counter delete after success still returns tokens; a failing delete on the too-many-tries and expired paths still `400`.
- Rejections:
  - the last allowed attempt (seeded at max) succeeds;
  - the first over the limit deletes without comparing;
  - expired at `expiresAt == instantNow` still verifies, 1 ms later `400` with delete;
  - wrong code `400` with nothing deleted;
  - unknown id `400`;
  - dev `123QWE`.

### Acceptance: `backend/gateway/it/src/test/scala/io/mesazon/gateway/it/UserSignUpApiSpec.scala`

Registered in `GatewayAcceptanceSpec`.

`/signup/email`:
- First request for a new email: one email in MailHog, no `user_details` row, a code row under the stand-in with `data` = the email and `expiresAt = createdAt + 5 min`, the reply 300/30, the request counter stored.
- The same email differing in case and whitespace → the same stand-in.
- Hand-back inside the resend timer (same `otpID`, real timers, one email in total, counter unchanged).
- A new code after the resend timer (seeded old `createdAt`): new `otpID`, second email, verify counter reset.
- An `EmailVerified` user → emailed, user row unchanged.
- A `PasswordProvided` user → no email, code stored, same reply shape, user row unchanged.
- An archived user → emailed, code stored, same reply, the archived row unchanged and no new user.
- The 4th counted request `200`, the 5th `429` (nothing written, window start kept); a new window once 24 h have passed.
- `400 ValidationError`: no email, no rows.
- The minimum response time: a `400 ValidationError` request takes at least the configured 1 s of the acceptance stack (lower bound only).

`/signup/verify/email`:
- New email → user at `EmailVerified` (whole row), code and verify counter deleted, request counter kept, one refresh token matching the JWT.
- An existing `EmailVerified` user → no new user, earlier refresh and reset tokens replaced by one refresh token.
- The last allowed attempt.
- `400` for: wrong (code kept, counter 2), expired (deleted), over the limit (deleted even with the correct code), unknown id, a `ForgotPassword` row's `otpID` (untouched).
- `400 ValidationError`.
- The wrong-code `400 BAD_REQUEST_ERROR` for a correct code when the email belongs to a `PasswordProvided` user and to an archived user: no user written or changed, the code and wrong-try counter kept, no tokens.
- A correct code with 30 s or less left still verifies.
- Two parallel verifies of one new email's code → at least one `200`, any other answer the wrong-code `400`, exactly one user, the code deleted. Both can answer `200`: when the second verify reads `user_details` after the first one's insert, it finds an `EmailVerified` user and signs in (see the races note below); the test therefore does not require exactly one `400`.

Removed, because the agreed behavior changed:
- every case asserting a user created or reset at `EmailVerification` on request;
- the `EmailVerificationOtpLifetime` reuse and limit cases;
- the made-up `otpID` cases;
- verify `Forbidden`;
- verify missing-user `500`.

### Integration

- `it/UserManagementRepositorySpec.scala`: the existing `getUserDetailsByEmail` and `insertUserDetails` cases.
- `it/UserOtpRepositorySpec.scala`: an `EmailVerification` row round trip with `data`, asserting the stored JSON carries `"type": "EmailVerification"` and the email.
- `it/UserActionAttemptRepositorySpec.scala`: the window reset fix (slice L1b, built; [Service: window reset](flow/05-service.md#window-reset)): ten parallel resets of the same counter return attempts 1 to 10, each once, all in the one new window (one restart, nine recounts), and store attempts 11 (red against the old unconditional upsert, where all ten returned attempt 1); a reset whose counter id is no longer stored counts the request in the current window and keeps its window start; an existing counter that is still the one read restarts at attempt 1; a reset with no counter starts a new one at attempt 1 through the recount. `decreaseUserActionAttempt` (user answer 8a, issue 607) decreases the count by one, keeping the window start and moving `updated_at`; leaves a counter that holds no counted request (stored `1`) unchanged; changes nothing when there is no counter. Only its own table.

### Units

- `unit/validation/service/UserSignUpRequestValidatorSpec.scala`: an invalid passcode is recorded as `<redacted>` and never appears in the error message.
- `unit/service/ServiceSpec.scala`: `withMinResponseTime` ([Minimum response time](#minimum-response-time)).
