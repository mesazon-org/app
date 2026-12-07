# Security

Read for every change touching endpoints, authentication or authorization, stored user data, passcodes, tokens, logging or concurrency. Run the [review checklist](#review-checklist) on the change and report its result ([Reporting](#reporting)).

Two parts, kept apart on purpose (user answer 18 a+b, issue 607):

- **[Part 1, Our rules](#part-1-our-rules)**: rules this codebase follows, each with a pointer to the code or the decision behind it. They bind every change.
- **[Part 2, Baseline](#part-2-baseline)**: a general web-security baseline (OWASP-style). Each item has a status verified in this codebase: **in place** (with a pointer), **not applicable** (with why), or **open** (not done, or not verified). An open item is not a rule yet; raise it as a question when a change touches it.

This standard states principles and links to the doc that owns the mechanics; it does not repeat them.

## Part 1: Our rules

### Information leakage

1. **An unauthenticated endpoint answers every account class the same way.** New email, not yet onboarded, registered or archived get the same status, body, timers, limits and stored rows. Only a side effect the caller cannot observe, such as whether an email goes out, may differ. Pointers: [User Sign up](../features/user-signup.md#post-signupemail), [User Forgot Password](../features/user-forgot-password.md#post-forgotpassword), [Service: another user's data](../features/flow/05-service.md#passcode-otp-flows).
2. **After a correct passcode, an outcome that cannot be used answers exactly like a wrong passcode** (`400 BAD_REQUEST_ERROR`, same body). Only the log message differs. Pointer: [Service: another user's data](../features/flow/05-service.md#passcode-otp-flows) (user correction, issue 607).
3. **Data about an address that may have no account is keyed by the email stand-in id** (`userIDFromEmail`), never by a real user's id, so a row's existence never says whether an account exists. Pointers: [User Sign up storage](../features/user-signup.md#storage-the-email-stand-in-id-user-decision-1a-issue-607), [Iron exception](iron.md#use).
4. **Error bodies are fixed per status.** `HttpErrorHandler` sends only the shared Smithy error shapes. `ValidationError` carries field locations only, never values or reasons: `invalidFields`, one `InvalidField { path }` JSON Pointer per problem (issue 607) ([Validation: field paths](../features/flow/02-validation.md#field-paths-issue-607-built)). A `500` is the generic `INTERNAL_SERVER_ERROR`. The one body built from a message is `409 Conflict` (`smithy.Conflict(message = error.message)`), so every `ConflictError` message is a fixed, client-safe sentence with no ids, values or internals, like `uniqueConstraintViolationMessage` in `UserManagementRepository`.
   - **Exception (user decision 2a, issue 607):** a catalogue variant attribute is pointed at by its own name, `/variants/{i}/attributes/<name>`, whether the name or the value failed, so the path repeats the attribute name the caller sent, escaped per RFC 6901. It is the caller's own request text sent back to the same caller, never another user's data. Its length is bounded only by the request size limit (5 MiB on Smithy routes), so an overlong rejected name comes back whole. No other path carries request text: every other segment is a fixed property name or a list position.
5. **An archived row is met exactly like a missing row**, with no status or branch of its own. Pointer: [Service: implementation boundary](../features/flow/05-service.md#implementation-boundary).
6. **Accepted leaks, written down rather than hidden.** These are agreed known issues, listed in their epics:
   - sign in's `403` for a not-yet-onboarded account (Sign In gap 2);
   - the email-outage `500`, which only an address we really email can get;
   - sends slower than the minimum response time;
   - a hand-back that gives the waiting code's id to anyone who asks within 30 s, so it can be burned with wrong tries.

   A new leak is either fixed or accepted by the user and added to the epic.

### Timing

1. **A rejection path that skips the expensive step pays for it anyway.** Sign in runs one Argon2 check against a fixed startup hash for an unknown or archived email and for a locked account, so every credentials `401` costs about the same. The remaining few milliseconds (a known email's attempt-counter write and credentials read) are accepted. Pointer: [User Sign in: constant-work rejection](../features/user-signin.md#constant-work-rejection-issue-607-user-answers-16a-and-17b).
2. **Unauthenticated code requests answer no sooner than a minimum response time.** This covers `POST /signup/email` and `POST /forgot/password`. `withMinResponseTime` in `service/service.scala` is applied in the service's `observed` wrapper and pads every outcome. Verify and reset are not padded. Pointers: [User Sign up: minimum response time](../features/user-signup.md#minimum-response-time), [User Forgot Password: minimum response time](../features/user-forgot-password.md#minimum-response-time).

### Concurrency

1. **A counter that gates behavior changes in one atomic repository call, never read-then-write.**
   - `getAndIncreaseUserActionAttempt` takes a row lock.
   - `resetUserActionAttempt` is one conditional `UPDATE`, guarded by the counter's `action_attempt_id`; when it loses, the same repository call counts the request with `getAndIncreaseUserActionAttempt`.
   - `decreaseUserActionAttempt` is a single `UPDATE`.
   - The daily-limit window reset is decided from the row that `getAndIncreaseUserActionAttempt` returned, so it takes effect only while the counter is still that row (same `action_attempt_id`): exactly one request per window restarts it, and every other request counts in the new window. **In place** (user answer 2b, issue 607 end review; slice L1b, built), in all four daily-limited flows ([Service: window reset](../features/flow/05-service.md#window-reset)).

   Pointers: [Doobie](doobie.md#building-dynamic-queries), [Service: daily cap](../features/flow/05-service.md#passcode-otp-flows).
2. **Uniqueness is decided by a database constraint at the write**, never by an application check-then-act. Examples: `uq_user_details_email`, `uq_user_details_phone_number`. An advisory `isUnique…` read may only suppress a side effect. Pointer: [Repository boundary](../features/flow/04-repository.md#repository-boundary).
3. **A passcode is replaced, never edited.** `upsertUserOtp` deletes the waiting passcode of that key and type and inserts the new one in one transaction. Every other delete, the service's `deleteUserOtp(otpID, userID, otpType)`, is keyed by `otpID`, so it never removes a newer replacement.
4. **Every race loser has a defined answer**, written in the feature doc, and the race is either guarded or accepted there. Example: two parallel sign-up verifies give at least one `200` and exactly one user.
5. **Best-effort cleanups run only after the outcome is decided.** A leftover may only repeat the same outcome or be reset by the next passcode, and it never changes the answer. Pointer: [Scala](scala.md#code).

### Passcodes

1. **Generated from `SecureRandom`**, never from ZIO's default `Random`. Pointer: [Scala](scala.md#code) (user answer 4a).
2. **The numbers:**
   - 5-minute expiry and 30 s resend timer;
   - at most 4 new codes per address, per flow, in 24 hours;
   - 5 wrong tries per code, counted before the comparison; over the limit, the code is deleted without comparing;
   - single use, and one waiting code per key and type.

   Exception: User Management's user-archive passcode (an authenticated request) still expires after 45 seconds and has no daily limit, only the 30 s resend timer ([User Management epic](../../pages/epics/09-user-management.md), built for issue 607; [User Management: archive](../features/user-management.md#archive-put-user-managementuserarchive); [Service: order of effects](../features/flow/05-service.md#passcode-otp-flows)).

   Pointers: the feature docs, and [Service: passcode flows](../features/flow/05-service.md#passcode-otp-flows).
3. **Order of effects.** The wrong-try counter is reset only after a successful send. A failed email send takes back only its own count with `decreaseUserActionAttempt`, never deleting the counter. A failed text still counts. Pointer: [Service: order of effects](../features/flow/05-service.md#passcode-otp-flows).
4. **Dev mode accepts `123QWE` for any stored passcode** (`IS_DEV`, `verifyOtpInDev`). It must be off in production. `terraform/dev/gateway/app.tf:55` sets `IS_DEV = "true"` on the public dev environment. That is an **accepted risk** (user decision 1c, issue 607): the dev environment never holds real users, so anyone there can verify any passcode. Any environment that holds real users must not set `IS_DEV`.

### Rate limits and abuse

1. **Limits are per address or per user:**
   - sign-up and forgot-password requests: 4 a day per email;
   - phone passcodes: 4 a day per user;
   - the user-archive passcode: no daily limit, only its resend timer (authenticated; Passcodes 2);
   - wrong tries: 5 per code;
   - sign in: 10 attempts then a 15-minute block per account (`authentication` config);
   - password change while signed in (issue 607): 10 tries of the current password then a 15-minute block per account, on its own `PasswordChange` counter (`user-management` config). Only the holder of the account's access token can reach it, so it gives a stranger no lockout ([User Management](../features/user-management.md#sign-out-and-change-password-issue-607)).
2. **Accepted:** anyone who knows an address can use up its daily codes, burn its waiting code, or keep its sign-in blocked. These are listed in the epics (Sign In gaps 1 and 3, the issue 607 known issues).
3. **Open:** there is no per-IP or global rate limiting.

### Logging

1. **Never log a password, passcode, token, password hash or secret.**
   - Validation records `<redacted>` instead of the rejected value for password, passcode and token fields (`password`, `otp`, `resetPasswordToken`, `refreshToken`), through `validateRequiredFieldSensitive` ([Validation](../features/flow/02-validation.md); user answers 21a and 22a).
   - Handlers log ids, not request bodies that carry secrets. Example: forgot-password verify logs only `otpID`.
   - Error messages name ids, never the secret: `upsertUserOtp`'s `RepositoryError` names the user id, type and expiry, not the passcode (issue 607 end review).
   - The database log handler logs SQL text, label and timings, never the bound parameter values, which carry passcodes and password hashes ([Database runtime](../project/database-runtime.md); user answer 1a, issue 607 end review).
2. **A log or error message names every real cause of its branch**, and a converted error is logged with its original cause (`logWarningCause`). Pointer: [Scala](scala.md#code).
3. **Accepted or open today:**
   - **Emails appear in logs**, for example:
     - the whole-request debug logs in `UserSignUpService` (`Signing up user with email`) and `UserForgotPasswordService` (`Received forgot password request`);
     - `EmailValidator`'s error message, which includes the rejected email;
     - error messages that name the email, such as `EmailOtpRequestLimitReachedError` (`429`) and the failed take-back log after a failed send;
     - PostgreSQL error details logged as a cause, such as the key of an `uq_user_details_email` conflict.

     Personal data, accepted.
   - **`WahaService:19`** logs the whole WhatsApp webhook payload at `INFO`, message content included. Open.
   - **`OpenAIClient:61`** logs the AI response choices at `DEBUG`. Open.

### Tokens

1. **Every token type is accepted only by its own verify path.** Access, refresh and reset-password tokens share one key and issuer, and each carries its own audience (`auth:access`, `auth:refresh`, `auth:reset_password`). Each `verify…` method requires exactly its own audience, and tests pin all six cross-type refusals. The access audience was added in issue 607 ([User Token Management](../features/user-token-management.md#token-model-jwtservice)).
2. **Refresh and reset-password tokens are revocable and single use.** They must exist in `user_token`; refresh rotates and reset deletes its row. Access tokens are stateless and live 15 minutes.

### Secrets, transport, authorization

These are owned elsewhere; follow the linked docs.

- **Authentication and authorization:**
  - Basic auth only for sign in, Bearer access JWT elsewhere.
  - Onboard-stage and organization-role gates are enforced by middleware, never in handlers.
  - Tapir mirrors the policy by hand.
  - [Authentication](../project/authentication.md).
- **Tokens:**
  - The access token lasts 15 minutes and cannot be revoked.
  - Refresh (30 days) and reset-password (2 minutes) tokens are stored, revocable and audience-bound.
  - Sign in, a forgot-password verify and the archive verify end every other session. Since issue 607, sign-out and the signed-in password change end it too, with the same `deleteAllUserTokens`; the access token in hand still works until it expires (user decision 7a).
  - [User Token Management](../features/user-token-management.md).
- **Secrets:** deployed secrets come from Terraform `secret_vars` (`terraform/dev/gateway/app.tf`); see [Terraform](../project/terraform.md). See Part 2 for the placeholder defaults.

## Part 2: Baseline

Statuses were checked against the code on 2026-12-05 (issue 607). A status changes only with evidence.

| Item | Status | Evidence / note |
| --- | --- | --- |
| SQL injection | In place | Every value is bound through Doobie `fr"…${value}"` ([Doobie: fragment composition](doobie.md#fragment-composition)). `Fragment.const` holds only config schema/table names and code-defined column lists (`OrganizationManagementQueries`, `AuthorizationQueries`) and the test-only truncate in `PostgreSQLTestClient`. |
| CSRF | Not applicable | No cookies anywhere in the gateway. Credentials travel only in the `Authorization` header (Basic or Bearer), which a browser never adds by itself. |
| CORS | Open | No CORS middleware or config in the gateway. Whether browser clients from another origin need it, or the platform adds it, is not verified. |
| Security headers (HSTS, `X-Content-Type-Options`, frame options, CSP) | Open | None set in the gateway code. What DigitalOcean App Platform adds is not verified. |
| TLS | Partly | Deployed dev is served on an App Platform domain (`terraform/dev/gateway/app.tf`). Outbound Twilio and OpenAI use `https`, and SMTP has `EMAIL_ENABLE_TLS = "true"` in dev. Open: that plain HTTP is refused or redirected is not verified, and Basic sign-in depends on it ([User Sign in](../features/user-signin.md)). Local and compose stacks run plain HTTP. |
| Request size limits | In place, with a known gap | `EntityLimiter`: 5 MiB on Smithy routes and 20 MiB on Tapir routes (`HttpApp.scala`). It is not a hard cap ([Streaming uploads](../project/streaming-uploads.md)), and an oversized Tapir upload can hang ([Known issues](../known-issues.md#oversized-tapir-upload-can-hang-the-request-instead-of-failing-fast)). |
| File uploads | In place | Bytes go through `FileScanner` (`utils/FileScanner.scala`) before use ([Streaming uploads](../project/streaming-uploads.md)). |
| Password storage | In place | Argon2 through Spring's `Argon2PasswordEncoder` (`PasswordService`; `password` config: 64 MiB, 3 iterations, parallelism 1, 16-byte salt). Hash comparison happens inside the library; its constant-time behavior is not verified here. |
| Password policy | Partly | 8–72 characters with lowercase, uppercase, digit and special-character classes (`PasswordPredicate`). Open: no check against breached-password lists. |
| Session tokens | In place | HMAC-signed JWTs (`JwtService`, issuer checked). Access tokens carry and require `auth:access` (`generateAccessToken`/`verifyAccessToken`; issue 607 token-audience fix), so a refresh or reset-password token sent as Bearer gets `401`. Refresh tokens require `auth:refresh` and a `user_token` row, and are rotated on refresh; reset-password tokens require `auth:reset_password` and a row, and are single use. All six cross-type refusals are tested ([User Token Management](../features/user-token-management.md#token-model-jwtservice)). |
| Refresh-token reuse detection | Open (low) | Rotation deletes the old refresh row (`UserTokenService.scala:26-41`), so a replayed old token gets `401`, but nothing else happens. A replayed rotated token is the classic sign that a refresh token was stolen. Reuse detection, revoking all of that user's tokens when it happens, is not built. |
| Signing keys | Open, accepted: one key for all token types, told apart by audience (user decision 23a, issue 607) | One HMAC key signs access, refresh and reset-password tokens, which are told apart only by audience. Separate keys per type would add defence in depth and allow independent rotation. |
| Internal webhook | Open (low) | `POST /waha/webhook/message` has no authentication. It is served only on the internal port 8081, which `terraform/dev/gateway/app.tf:35` lists as `internal_ports` (not public on App Platform), and it logs the whole payload (Part 1, Logging). |
| Secrets in config | Partly | Deployed secrets come from Terraform `secret_vars`; the JWT key comes from the GitHub secret `JWT_SECRET_KEY` through `TF_VAR_jwt_secret_key`. **JWT key: in place.** `DeriveConfig[SecretKey]` builds it with `Keys.hmacShaKeyFor` (`config/config.scala:25-26`), which rejects any key shorter than 256 bits. So the `application.conf` placeholder `jwt.secret-key = "secret-key"` (80 bits) fails config loading, and the gateway does not start without a real key. This is jjwt's documented behavior, read in the code, not exercised by a test here. Open: `email.sender-password = ""` still defaults to empty, so a missing env var surfaces only when an email fails to send. |
| Dependency updates and scanning | Partly | Scala Steward runs every two days (`.github/workflows/pipeline-steward-ci.yml`). Open: no vulnerability scanner (no Dependabot, CodeQL or Trivy in `.github`). |
| Error details | In place | Fixed bodies per status, and defects become a generic `500` (`HttpErrorHandler`; Part 1, Information leakage 4). |
| API docs exposure | Partly | `server.enable-docs` defaults to `false`; dev Terraform sets `SERVER_ENABLE_DOCS = "true"`. Fine for dev; must stay off in production. |
| Authorization and object access (IDOR) | In place | Middleware gates plus organization scoping by the `X-Organization-ID` header and role traits; queries scope by organization id ([Authentication](../project/authentication.md#organization-scope), [Service](../features/flow/05-service.md#implementation-boundary)). |
| Mass assignment | Not applicable | Every request is an explicit Smithy or Tapir transport model mapped by its own validator into a domain request; there is no generic binding to stored rows. |
| SSRF | Not applicable (clients checked) | Outbound clients in `clients/` call configured hosts only (Twilio, OpenAI, S3, SMTP); S3 links are presigned locally. No client fetches a URL taken from a request. |
| Brute force and rate limiting | Partly | Per-account and per-address limits (Part 1, Rate limits). Open: per-IP and global limits. Open (low): sign-in lockout denial of service. Every attempt while blocked still increments the counter and moves `updated_at` (`AuthenticationService.auth`, `UserActionAttemptQueries.getAndIncrease`), so anyone who keeps trying keeps the owner locked out (Sign In gaps 1 and 3). |
| Sensitive data in logs | Partly | Part 1, Logging: the rules are in place, including validation redaction, no passcode in repository error messages and no SQL parameter values in the database log handler (issue 607 end review); the listed items are open or accepted. Open (low): a bearer value that fails `AccessToken` construction (empty after trimming, or padded) is put raw into a `500 UnexpectedError` message and logged (`AuthorizationService.scala:105-108`); it should be a `401` without the value. Open (low): jjwt's exception text, logged as the cause of `FailedToVerifyJwt`, is not checked for token content. |

## Review checklist

Answer each question with yes, no, or not applicable for the change.

1. Does every unauthenticated or pre-verification response (status, body, timers) stay identical across account classes?
2. After a correct passcode or credential, does every unusable outcome answer exactly like the plain rejection?
3. Do stored rows, and their presence, avoid revealing whether an account exists?
4. Do responses carry no secrets, other users' data, ids the caller should not see, or internal causes (including `ConflictError` messages)?
5. Does every rejection path that skips an expensive step either pay the same cost or sit behind the minimum response time?
6. Is every counter or limit changed in one atomic repository call, and is every uniqueness rule enforced by a database constraint at the write?
7. Does every race have a defined loser answer, written in the feature doc as guarded or accepted?
8. Are passcodes and secrets generated with `SecureRandom`, single use, expiring, and limited per code and per day?
9. Do logs and error messages leave out passwords, passcodes, tokens, hashes and secrets, and name every real cause?
10. Is authentication and authorization enforced by middleware or security logic, with Tapir in parity, and never by handler checks?
11. Does any new config secret have no usable default, and does any new external call use TLS?
12. Is every new leak or weakness either fixed or written down as a user-accepted known issue?
13. Does every token verify path accept only its own token type (audience, plus the `user_token` row for stored types), and is every new token type given its own audience and cross-type tests?

## Reporting

The checklist is reported, not a gate (user answer 19a, issue 607):

- The Lead's slice report and `IMPLEMENTATION_REPORT` include the checklist result.
- EM's post-commit slice review and `TECHNICAL_REVIEW` include it too.
- Every "no" is either fixed or accepted by the user and written down: in the epic's known issues, or as an open item in Part 2. No "no" is left unexplained.
