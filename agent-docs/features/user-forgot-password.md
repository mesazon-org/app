# User Forgot Password

Three-step password recovery for users who already set a password: request an OTP by email → verify the OTP to get a short-lived reset token → reset the password with that token.

**Scope**: replacing a lost password without being signed in, plus the abuse defenses that make that safe on unauthenticated endpoints:

- identical answers for every email until a correct code;
- the resend timer and a per-email daily limit on code requests;
- the wrong-try limit on verifications;
- a single-use DB-backed reset token.

It reuses the shared OTP machinery (`UserOtpRepository`, type `ForgotPassword`), the email stand-in id from [User Sign up](user-signup.md#storage-the-email-stand-in-id-user-decision-1a-issue-607), and the token model ([User Token Management](user-token-management.md)). Changing a password while signed in is agreed for issue 607 in [User Management](user-management.md#sign-out-and-change-password-issue-607-agreed-not-built-yet) (`PUT /user-management/user/password`) and not built yet; it uses the same password rules (`Password`) and the same `sendPasswordChangeConfirmationEmail`, with its own retry keys in the `user-management` block. Whether an email can recover is checked only after a correct code.

## Status: built (issue 607)

Product source: [Forgot Password epic](../../pages/epics/02-forgot-password.md) steps 1 and 2. Engineering decisions: user answers 1a, 2a, 3a, 7a, 8a, 10a, 12c and 13 (issue 607). Built after the [User Sign up](user-signup.md) rework, reusing its stand-in id, `429` error case, best-effort pattern and minimum response time. The reset step was not reworked.

## Endpoints (smithy, no auth — identity is proven by OTP / reset token)

| Method | Path | Purpose |
|---|---|---|
| POST | `/forgot/password` | Ask for a recovery code: email a new one or hand back the waiting one |
| POST | `/forgot/password/verify-otp` | Exchange the code for a reset-password token |
| POST | `/forgot/password/reset` (204) | Set the new password using the reset token |

Defined in `backend/gateway/core/src/main/smithy/UserForgotPasswordService.smithy`, shapes in `.../smithy/domain/UserForgotPassword.smithy`. Contract edits (user decision 2a, issue 607):

- `ForgotPasswordPost` errors `[ValidationError, TooManyRequests, InternalServerError]` (`Forbidden` removed, `TooManyRequests` added). Doc comment `` [`N/A`] ``.
- `ForgotPasswordVerifyOTPPost` errors `[BadRequest, ValidationError, InternalServerError]` (`Forbidden` removed). Doc comment `` [`N/A`] ``.
- `ForgotPasswordResetPost` is unchanged: `[ValidationError, Unauthorized, Forbidden, InternalServerError]`, stage note `PasswordProvided`, `PhoneVerification`, `PhoneVerified`.
- `ForgotPasswordPostResponse { @required otpID: UUID, @required otpExpiresInSeconds: Long, @required otpResendInSeconds: Long }` (`otpResendInSeconds` added).

**Can recover** = `getUserDetailsByEmail(email)` (archived users hidden) returns a row with a stage in `OnboardStage.forgotPasswordAllowedStages` (= `signInAllowedStages`: `PasswordProvided`, `PhoneVerification`, `PhoneVerified`).

## Storage

Exactly as sign up, with this flow's names:

- **Key:** the stand-in `userIDFromEmail(email)`.
- **The waiting code:** one `user_otp` row of `OtpType.ForgotPassword` per email, `data = Some(UserOtpData.ForgotPassword(email))`. This is a new case, stored as `{"type": "ForgotPassword", "email": "..."}`.
- **Counters:** `ActionAttemptType.ForgotPasswordRequest` (the daily count; renamed from `ForgotPassword` under the flow-naming rule in [Scala](../standards/scala.md#naming), stored as text, nothing migrated) and `ForgotPasswordVerifyOTP` (wrong tries).
- No schema change.

## Flow

### Timers

The same rules as sign up ([User Sign up](user-signup.md#timers)), with this flow's config:

- expiry `otpForgotPasswordExpiresAtOffset` (5 minutes);
- resend timer `otpForgotPasswordResendAtOffset` (30 s from `createdAt`).

There is no nearly-expired margin (user decision, issue 607, the same correction as sign up): with a 5-minute expiry and a 30 s resend timer, a waiting code always has at least 4.5 minutes left while its resend timer runs, so a margin check could never change the outcome. The phone flows keep theirs.

Verify accepts the code until `expiresAt` inclusive.

### Minimum response time

`POST /forgot/password` answers no sooner than `forgot-password-request-min-response-time` (default `3 seconds`; user answers 12c and 13), exactly as sign up's request ([User Sign up: minimum response time](user-signup.md#minimum-response-time)): `UserForgotPasswordService.observed` wraps the call in `withMinResponseTime`, padding every outcome. `POST /forgot/password/verify-otp` and `/reset` are not padded. The functional spec's config copy holds the field at `3.seconds`; `backend/gateway/it/compose.yaml` sets the override to `1 second`, and one `UserForgotPasswordApiSpec` case asserts a lower bound of 1 s. What still leaks is the same as for sign up: a send slower than the minimum, and the outage `500`.

### POST /forgot/password

Order: form, resend timer, daily limit. Every email takes the same path and writes the same rows; only whether step 7 sends differs (step 6).

1. `validatedForgotPasswordPostRequest` → `400 ValidationError` before any read.
2. `userID = userIDFromEmail(email)`; `getUserOtpByUserID(userID, OtpType.ForgotPassword)`; `instantNow`.
3. **Resend timer, handing back the waiting code** (approved epic; exception in [Service](flow/05-service.md#passcode-otp-flows)):
   - Condition: a row exists and `instantNow.isBefore(createdAt + 30 s)`. Only the resend timer is compared, never the expiry. At exactly `createdAt + 30 s` a new code is issued.
   - Reply the same `otpID`, `otpExpiresInSeconds = expiresAt.getEpochSecond − instantNow.getEpochSecond`, `otpResendInSeconds = max(0, (createdAt + 30 s).getEpochSecond − instantNow.getEpochSecond)`.
   - Nothing is counted, written or sent.
4. **Daily limit:** at most `forgot-password-request-max-attempts` (4) per `forgot-password-request-attempts-window` (24 h) on `ForgotPasswordRequest`, with the same mechanics as sign up:
   - `getAndIncreaseUserActionAttempt`, and `resetUserActionAttempt(actionAttemptID, userID, ForgotPasswordRequest)` with the counted row's id once the window is over (conditional on that id; a losing request is counted in the new window by the repository; [Service: window reset](flow/05-service.md#window-reset));
   - `attempts > 4` → `429` with `EmailOtpRequestLimitReachedError(email, OtpType.ForgotPassword, 4, <window end>)`.
   - A request counts once past step 3, even if its email is skipped. A final send failure takes back only that request's count (step 7). A correct verify does not reset it. It is separate from sign up's count.
5. `otpGenerator.generateOtp`.
6. **Send decision:** send only if the email can recover. No user, an archived user, and a user still at `EmailVerified` all skip the send and nothing else.
7. Unless skipped: `emailClient.sendForgotPasswordEmail(email, otp)`, retried `sendForgotPasswordEmailMaxRetries` times with exponential backoff from `sendForgotPasswordEmailRetryDelay`. Dev mode does not skip it. **A final failure** (user answer 8a, issue 607, the same as sign up):
   - `userActionAttemptRepository.decreaseUserActionAttempt(userID, ForgotPasswordRequest)`, the shared method (one `UPDATE`: `attempts − 1`, never below a stored 1, that is never below zero counted requests, the window start untouched; user answer 10a), best-effort: a failure is logged with `.catchAllCause(cause => ZIO.logErrorCause("Failed to decrease forgot password request attempts for email: [<email>]", cause))`;
   - then the email client's `500`. Nothing else runs: the wrong-try counter is not reset and nothing is stored, so the earlier code, if any, keeps its remaining tries and stays usable.
   - Only this request's count is taken back; earlier counts and the window start stay, so the daily cap still holds during an email-server outage.
8. `deleteUserActionAttempt(userID, ForgotPasswordVerifyOTP)`: the wrong-try count restarts for the new code. It runs only after a successful send, or a skipped one (user answer 7a, issue 607, asked for the passcode request order and applied to both email flows).
9. `upsertUserOtp(userID, OtpType.ForgotPassword, otp, ExpiresAt(instantNow + 5 minutes), Some(UserOtpData.ForgotPassword(email)))`.
10. Reply `(otpID, 300, 30)`.

Removed by the rework:
- the request-step stage check and its `403`;
- the made-up `otpID` for an unknown email;
- the `updateUserOtp` expiry extension;
- `otp-resend-cooldown`/`otp-reset-attempts-max-retries` with the 3-repeat counter.

`UserOtpRepository.updateUserOtp` and `UserOtpQueries.updateUserOtp` lost their only caller and were removed, with their `UserOtpRepositorySpec` cases.

Order of effects: count → generate → send decision → send → reset the wrong-try counter → store (user answer 7a). Send first, then store, and the races, including the burst after a window has ended (guarded, slice L1b, built), the accepted gap between the wrong-try reset and the store and the counter shared by every code for the email, are exactly as in [sign up](user-signup.md#post-signupemail). A store failure after a successful send is `500`; the request stays counted and the wrong-try counter is already reset.

No user, credentials or token is touched by this step.

### POST /forgot/password/verify-otp

1. Validate → `400 ValidationError`.
2. `getUserOtpByOtpID(otpID, OtpType.ForgotPassword)`. None → `BadRequestError.OtpVerifyError` (`400 BAD_REQUEST_ERROR`), nothing deleted or counted.
3. `getAndIncreaseUserActionAttempt(row.userID, ForgotPasswordVerifyOTP)` on every submission, before comparing. Over `otpVerifyAttemptsMaxRetries` (5) → delete the code (best-effort) → `400`, even if the code is right.
4. Expired → delete (best-effort) → `400`.
5. Wrong (not `row.otp`, not `123QWE` with `isDev`) → `400`, code kept.
   - All four rejections give the same `400 BAD_REQUEST_ERROR`.
6. **Correct code:**
   1. `email` from `row.data` (`UserOtpData.ForgotPassword`). Absent or another kind → `500 UnexpectedError` `Forgot password OTP has no email for otpID: [<otpID>]`, nothing written.
   2. `getUserDetailsByEmail(email)` not able to recover (None, or a stage outside `forgotPasswordAllowedStages`) → the wrong-code answer: `BadRequestError.OtpVerifyError` (`400 BAD_REQUEST_ERROR`, the same body as a wrong code), logged by `HttpErrorHandler` with its own message `Email cannot recover a password for forgot password otpID: [<otpID>] or the user is archived` (user decision, issue 607, the same as sign up's correction).
      - **Nothing changes,** exactly as for a wrong code: the code and the wrong-try counter are kept, no token is issued, no session ends.
      - The attempt stays counted, as in [sign up](user-signup.md#post-signupverifyemail) step 6.3: repeating the correct code answers `400` each time, and from the 6th submission the over-limit `400` deletes the code.
      - There is no "contact support" answer: a correct code never reveals whether the email can recover. Such an email is never sent a code, so only a guesser, or someone whose user changed after asking (archived, for example), reaches this.
      - Replaces the earlier verify `403` and the missing-user `500`.
   3. Cleanups, best-effort (user decision 3a): `deleteUserOtp(row.otpID, row.userID, row.otpType)`, then `deleteUserActionAttempt(row.userID, ForgotPasswordVerifyOTP)`.
      - Each is logged with `catchAllCause`: `"Failed to delete forgot password OTP for otpID: [<otpID>]"` / `"Failed to delete forgot password OTP attempts for otpID: [<otpID>]"`.
      - The same recovery applies to the deletes in steps 3 and 4.
      - `ForgotPasswordRequest` is **no longer** deleted: the daily count survives a correct code.
   4. `userTokenRepository.deleteAllUserTokens(user.userID)` **before** issuing the new token, so a token from a session in flight can't survive the wipe. This ends every other session immediately; an access token already held keeps working until it expires but cannot be renewed.
   5. `JwtService.generateResetPasswordToken(user.userID)` (audience `auth:reset_password`), persisted in `user_token` (type `ResetPasswordToken`). Reply: token + expiry.

**Dev mode:** `user-forgot-password.is-dev` (`IS_DEV`) also accepts `123QWE` at verify. It must stay off in production.

### POST /forgot/password/reset

Request validation (password rules) runs before any token check, so an invalid password leaves the reset token usable.

1. Verify the reset JWT signature/issuer/audience (`auth:reset_password`). An invalid or expired JWT, or a JWT with another audience such as a refresh token → `UnauthorizedError.FailedToVerifyJwt` (`401 UNAUTHORIZED_ERROR`); nothing is read or changed.
   - Load user details for the JWT's `userID`. Missing → `InternalServerError.UnexpectedError` (`500 INTERNAL_SERVER_ERROR`).
   - Check the stage against `forgotPasswordAllowedStages`. Outside it → `ForbiddenError.InvalidOnboardStage` (`403 FORBIDDEN_ERROR`).
   - Require the token row to exist in `user_token` (type `ResetPasswordToken`; revocable, single-use). A valid JWT with no row (already used, or wiped by a later `deleteAllUserTokens`) → `InternalServerError.UnexpectedError` (`500 INTERNAL_SERVER_ERROR`). This status was not a product choice (open product gap in the epic).
2. Hash the new password (Argon2) and update `user_credentials`; delete the reset token row (one use only).
3. Send a password-change confirmation email. It is best-effort: retried, a final failure is only logged, and the request still succeeds (204).

All other sessions are already gone by this point: they were deleted at verify-otp step 6.4.

**Ended by a later session change.** Sign in, and, once built (issue 607), User Management's sign-out and password change, delete all of the user's stored tokens, the reset-password token included. A reset token issued before any of them then has no row and gets the missing-row `500` above. A code that was emailed but not yet verified is stored under the email stand-in id, so none of them deletes it: verifying it within its 5 minutes still issues a reset token and ends whatever session exists ([User Management](user-management.md#sign-out-and-change-password-issue-607-agreed-not-built-yet), product note A).

### Archived users

`getUserDetailsByEmail` and `getUserDetails` hide archived users:

- **Request:** an archived email cannot recover, so nothing is emailed. The code, counters and reply are the same as for every email.
- **Verify:** a correct code for it → the wrong-code `400`, nothing changes.
- **Reset:** a reset token issued before the archive reaches the missing-user path: `500 UnexpectedError`, nothing changes.

### Existing data

None is migrated, as in [sign up](user-signup.md#existing-data). Old `ForgotPassword` codes keyed by a real user id, with `data = None`, are never read by the new request step. One sent to verify fails `500` (no email in `data`). Deployed dev is wiped on every deploy.

## Key files

- **Domain:**
  - `backend/domain/src/main/scala/io/mesazon/domain/gateway/UserForgotPassword.scala` (request models);
  - `UserOtpData.scala` (`+ ForgotPassword(email: Email)`);
  - `ActionAttemptType.scala` (`ForgotPassword` → `ForgotPasswordRequest`).
- **Validator:** `validation/service/UserForgotPasswordRequestValidator.scala`; the passcode, the reset-password token and the password use `validateRequiredFieldSensitive` ([Validation](flow/02-validation.md)).
- **Arbitraries:**
  - `testkit/base/UserForgotPasswordDomainArbitraries.scala`, `gateway/utils/UserForgotPasswordSmithyArbitraries.scala`;
  - `RepositoryArbitraries.arbUserOtpRow`: `Some(UserOtpData.ForgotPassword(<email>))` for `ForgotPassword`.
- **Service:** `backend/gateway/core/src/main/scala/io/mesazon/gateway/service/UserForgotPasswordService.scala`; `service/service.scala` (`userIDFromEmail`).
- **Tokens:** `service/JwtService.scala`. **Hashing:** `service/PasswordService.scala`.
- **Repositories:** `UserOtpRepository` (`updateUserOtp` removed), `UserActionAttemptRepository` (`getAndIncreaseUserActionAttempt`, `resetUserActionAttempt`, `deleteUserActionAttempt`, and `decreaseUserActionAttempt`, added and tested in the sign-up slices), `UserCredentialsRepository`, `UserTokenRepository`, `UserManagementRepository`.
- **Config:** `UserForgotPasswordConfig`, block `user-forgot-password` in `backend/gateway/core/src/main/resources/application.conf`. Every override is optional. `terraform/dev/gateway/app.tf` sets `IS_DEV = "true"` ([Security: passcodes](../standards/security.md#passcodes)), and `backend/gateway/it/compose.yaml` sets the minimum response time to `1 second`; nothing else is overridden in `compose/`, `terraform/` or the acceptance compose.

| Key | Default | Env override |
|---|---|---|
| `is-dev` | `false` | `IS_DEV` |
| `otp-forgot-password-expires-at-offset` | `5 minutes` | `USER_FORGOT_PASSWORD_OTP_FORGOT_PASSWORD_EXPIRES_AT_OFFSET` |
| `otp-forgot-password-resend-at-offset` | `30 seconds` | `USER_FORGOT_PASSWORD_OTP_FORGOT_PASSWORD_RESEND_AT_OFFSET` |
| `forgot-password-request-max-attempts` | `4` | `USER_FORGOT_PASSWORD_FORGOT_PASSWORD_REQUEST_MAX_ATTEMPTS` |
| `forgot-password-request-attempts-window` | `24 hours` | `USER_FORGOT_PASSWORD_FORGOT_PASSWORD_REQUEST_ATTEMPTS_WINDOW` |
| `forgot-password-request-min-response-time` | `3 seconds` (`1 second` in `backend/gateway/it/compose.yaml`) | `USER_FORGOT_PASSWORD_FORGOT_PASSWORD_REQUEST_MIN_RESPONSE_TIME` |
| `send-forgot-password-email-max-retries` | `5` | `USER_FORGOT_PASSWORD_SEND_FORGOT_PASSWORD_EMAIL_MAX_RETRIES` |
| `send-forgot-password-email-retry-delay` | `100 milliseconds` | `USER_FORGOT_PASSWORD_SEND_FORGOT_PASSWORD_EMAIL_RETRY_DELAY` |
| `otp-verify-attempts-max-retries` | `5` | `USER_FORGOT_PASSWORD_OTP_VERIFY_ATTEMPTS_MAX_RETRIES` |
| `send-password-change-confirmation-email-max-retries` | `5` | `USER_FORGOT_PASSWORD_SEND_PASSWORD_CHANGE_CONFIRMATION_EMAIL_MAX_RETRIES` |
| `send-password-change-confirmation-email-retry-delay` | `100 milliseconds` | `USER_FORGOT_PASSWORD_SEND_PASSWORD_CHANGE_CONFIRMATION_EMAIL_RETRY_DELAY` |

Removed: `otp-resend-cooldown`, `otp-reset-attempts-max-retries` (fields `otpResendCooldown`, `otpResetAttemptsMaxRetries`); field `otpExpiresAtOffset` → `otpForgotPasswordExpiresAtOffset`.

## Tests

Seeds and stored counts follow the one-ahead meaning in [User Sign in](user-signin.md) step 4. Every seeded or asserted row uses the stand-in computed in the test (`UUID.nameUUIDFromBytes`).

### Functional: `fun/UserForgotPasswordServiceSpec.scala`

`forgotPasswordPost`:
- The full call order for an email that can recover: validate, code read, clock, request count, generate, `getUserDetailsByEmail`, send, verify-counter reset, store with `data`. Reply 300/30.
- Skipped sends (stored, same reply) for: no visible user, unknown or archived (one case: both are `getUserDetailsByEmail` → None to the mock), and an `EmailVerified` user.
- Hand-back with real timers.
- The resend boundary: exactly `createdAt + 30 s` issues a new code; 1 ms earlier hands back.
- Daily limit 4th/5th/new window.
- Window reset fix (slice L1b, built): the new-window case passes the counted row's `actionAttemptID` to `resetUserActionAttempt`; the lost-reset recount is inside the repository and proven by `it/UserActionAttemptRepositorySpec` ([User Sign up](user-signup.md#integration)).
- A final send failure → `500`: `decreaseUserActionAttempt(ForgotPasswordRequest)` called once, the verify counter not reset, nothing stored; the same `500` when that decrease itself fails.
- A send retried then succeeding.
- A store failure after a successful send → `500`, with the verify counter already reset.
- Validation `400`.

`forgotPasswordVerifyOTPPost`:
- Correct code: deletes the code then the verify counter (not the request counter), `deleteAllUserTokens`, reset token.
- The wrong-code `400` (`OtpVerifyError` with its own message) with nothing after the read for: no visible user, unknown or archived (one case, as above), and an `EmailVerified` user; `500` with nothing written for missing `data`.
- Best-effort delete failures keep the success or the `400`.
- The existing `400` branches and boundaries.

`forgotPasswordResetPost`: unchanged.

### Acceptance: `backend/gateway/it/src/test/scala/io/mesazon/gateway/it/UserForgotPasswordApiSpec.scala`

`POST /forgot/password`:
- New code emailed for a recoverable email (row under the stand-in with `data`, counter stored, timers 300/30).
- Hand-back inside the resend timer.
- A new code after it (verify counter reset).
- No email, code stored, same reply for: an unknown email, an archived user, an `EmailVerified` user.
- 4th `200`, 5th `429`, a new window after 24 h.
- `400 ValidationError`.
- The minimum response time: a `400 ValidationError` request takes at least the configured 1 s of the acceptance stack (lower bound only).

`POST /forgot/password/verify-otp`:
- Success on the last allowed attempt (code and verify counter deleted, request counter kept, existing tokens deleted, reset token stored).
- `400` for: wrong, expired, over the limit, unknown id.
- `400 ValidationError`.
- `400 BadRequest`, the same as a wrong code, for a correct code whose email has no user, an archived user, or an `EmailVerified` user: code and verify counter kept (the attempt counted), no token, existing tokens kept.

`POST /forgot/password/reset`: the reset cases, including an access token sent as the reset-password token (`401`, [User Token Management](user-token-management.md#tests)).

`middleware`: the disallowed-stage `403` now applies only to reset (one user seeded outside `forgotPasswordAllowedStages`, plus a credentials row). The missing-user `500` now applies only to reset (a reset token for a missing user ID). The verify-otp parts of both tests move to the verify-otp wrong-code `400` cases above.

Not covered yet: either email failing to send ([Acceptance test gaps](../acceptance-test-gaps.md)). A failed code email is covered by the functional spec.

### Integration

`it/UserOtpRepositorySpec.scala`: a `ForgotPassword` row round trip with `data`; the `updateUserOtp` cases are removed. `it/UserActionAttemptRepositorySpec.scala` holds the shared `decreaseUserActionAttempt` cases ([User Sign up](user-signup.md#integration)); `it/EmailClientSpec.scala` covers the emails.

### Units

`unit/validation/service/UserForgotPasswordRequestValidatorSpec.scala`: invalid passcode, reset-password token and password values are recorded as `<redacted>`.
