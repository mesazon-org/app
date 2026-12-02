# User Sign in

Password sign-in over HTTP Basic auth: verifies email + password, defends against brute force, and starts a fresh session by rotating out all previously issued tokens.

**Scope**: authenticating a user who already has a password and issuing the session tokens. Credential *verification* happens in middleware (`AuthenticationService`), not in the endpoint handler — the handler only runs for an already-authenticated user and its job is to issue tokens. Adjacent concerns live elsewhere: recovering a lost password is [User Forgot Password](user-forgot-password.md); keeping the session alive afterwards is [User Token Management](user-token-management.md); users who never set a password must finish [User Sign up](user-signup.md) first.

## Endpoint (smithy, `@httpBasicAuth`)

| Method | Path | Required stage | Purpose |
|---|---|---|---|
| POST | `/signin` | `PasswordProvided`, `PhoneVerification`, `PhoneVerified` | Authenticate and issue access + refresh tokens |

Defined in `backend/gateway/core/src/main/smithy/UserSignInService.smithy`. No request body — email/password travel in the `Authorization: Basic` header. Basic credentials are only base64-encoded, so the endpoint depends on an encrypted (TLS) connection.

**Error surface**: `HttpErrorHandler` maps every `UnauthorizedError` to a bare `smithy.Unauthorized()` (`401 UNAUTHORIZED_ERROR`), so missing header, unknown email, wrong password and lockout are indistinguishable on the wire (anti-enumeration). There is no credentials-specific error code: sign-in reuses the same `UNAUTHORIZED_ERROR` that bearer-token failures (missing/invalid/expired access token) return on every other endpoint. The disallowed-stage refusal is the exception — `ForbiddenError.InvalidOnboardStage` → `403 FORBIDDEN_ERROR`.

## Flow

### 1. Middleware authentication (`AuthenticationService.auth`)
Wired by `ServerMiddleware` for any smithy service annotated `@httpBasicAuth`:

1. Extract Basic credentials from the `Authorization` header → `UnauthorizedError.AuthHeaderMissingError` (`401`) if absent (a non-Basic scheme counts as absent); validate format (`UserSignInRequestValidator.validatedBasicCredentialsRequest`, which turns the raw `AuthenticationService.BasicCredentialsRequest` into the `BasicCredentials` domain model; invalid email → `400 VALIDATION_ERROR`).
2. Look up user by email → `UnauthorizedError.AuthenticationEmailNotFound` if unknown. No attempt row is written for an unknown email.
3. Stage must be in `OnboardStage.signInAllowedStages` — a user can sign in as soon as they have a password, even before phone verification (so they can resume onboarding). This runs before the attempt counter and the password check, so a disallowed stage returns `403` without a password being checked and without counting an attempt — which is how the endpoint reveals that an address is registered but not yet past password setup.
4. **Brute-force protection**: count this attempt (`UserActionAttemptRepository.getAndIncreaseUserActionAttempt(userID, ActionAttemptType.SignIn)`), which returns this attempt's number and the previous attempt's time. Block with `UnauthorizedError.AuthenticationTooManySignInAttempts` when this attempt's number exceeds `AuthenticationConfig.signInAttemptsMax` (10) **and** the previous attempt's `updated_at` + `signInAttemptsBlockDuration` (15 minutes) is after now. With the defaults, attempts 1–10 reach the password check and the 11th is refused while the 10th is under 15 minutes old. Attempt counter is deleted on successful password verification.
   - Mechanics (`UserActionAttemptQueries.getAndIncrease`, one repository call, made atomic by a row lock in one transaction; issue 607): `INSERT … (attempts = 1, created_at = now, updated_at = now) ON CONFLICT (user_id, action_attempt_type) DO UPDATE SET attempts = t.attempts RETURNING …` locks and returns the current row unchanged, or inserts it when there is none (also when it was deleted in the meantime); then `UPDATE … SET attempts = attempts + 1, updated_at = now` increments it. The query returns the row as it was before the increment: on a first attempt the row just inserted (`attempts = 1`, `updated_at = now`), so `attempts = 2` is stored. The stored `attempts` is therefore one ahead: it holds the number the next attempt will get (attempts made + 1). Because the returned row is the previous one, its `updated_at` is the previous attempt's time, which is the window the block checks. This mechanism is shared by every `ActionAttemptType`, including the OTP counters in [User Sign up](user-signup.md) and [User Forgot Password](user-forgot-password.md).
   - Rows stored before this change hold the true count (attempts made), so each gets one extra attempt until it is deleted.
   - Concurrency (fixed in issue 607): a simultaneous attempt waits on the first one's row lock (or uncommitted insert), so every attempt gets a distinct number and a parallel burst cannot push more than `max` attempts through the check. A single `INSERT … ON CONFLICT DO UPDATE … RETURNING` was not used because it returns only the incremented row, not the previous `updated_at` the block checks; `RETURNING OLD` needs PostgreSQL 18, and every stack runs 17.5. A counter deleted by a simultaneous request (a successful sign-in) is recreated by the upsert, so counting never fails for that reason.
   - Every attempt that reaches this step increments and restarts the window — wrong passwords and attempts made while already blocked alike. The row is deleted only after a verified password, which the block prevents, so a block lapses only after a full `signInAttemptsBlockDuration` with no attempts at all.
   - The row is keyed by (`user_id`, `action_attempt_type`) only — per account, not per source IP or device — so anyone's failures count towards the owner's block.
5. Load the stored credentials → `InternalServerError.AuthenticationError` (`500`) if the user details exist without a `user_credentials` row. This internal-integrity failure happens after step 4, so the attempt is still counted.
6. Verify password against the stored Argon2 hash (`PasswordService.verifyPassword`) → `UnauthorizedError.AuthenticationInvalidCredentials` on mismatch.
7. On success, store `AuthedUser(userID)` in `AuthState` (request-scoped) for the handler.

### 2. Handler (`UserSignInService.signInPost`)

1. Read `AuthedUser` from `AuthState`, load user details.
2. **Load the user's organizations** — `OrganizationManagementRepository.getUserOrganizations(userID)`, one query (issue 607; *Before 607* two queries, `OrganizationUserQueries.getAllByUserID` then `OrganizationDetailsQueries.getAllByIDs`):
   - `OrganizationManagementQueries.getUserOrganizationRows(userID)`: `organization_user ou JOIN organization_details d ON d.organization_id = ou.organization_id WHERE ou.user_id = ? AND ou.is_archived = false AND d.is_archived = false ORDER BY ou.created_at DESC, ou.organization_id ASC` (newest current membership first, stable tie-break), selecting the `OrganizationAndUserDetailsRow` projection directly (`organization_id`, `name`, `slug`, `user_role`, `image_normalized_s3_bucket_key`), like Customer Book's `CustomerSummaryRow`. Served by `idx_organization_user_user_id_created_at` and the `organization_details` primary key. Removed (archived) memberships are not listed; no memberships → `Nil`.
   - The foreign key `fk_organization_user_organization_details` guarantees every membership has its organization row (issue 607), so the inner join drops nothing and the former "membership without organization details → 500" check is gone.
   - No filter on `organizationStage`: organizations mid-onboarding (`DetailsProvided`) are included.
3. **Sign each logo link** — for an organization with a `logoImageAsset`, `S3ClientOrganizationMedia.genMediaUrl(imageNormalizedS3BucketKey)` produces a presigned GET URL (local signing, no network call), mirroring `CatalogueService`'s `imageNormalizedUrl`. No logo → `logoUrl` absent.
   - Steps 2–3 run **before** any token is touched, so a failure there returns 500 and leaves every existing session intact.
4. **Delete all existing user tokens** — signing in invalidates every previously issued refresh/reset token (single active session policy). Nothing notifies the user or the other device that its session was revoked.
5. Generate access JWT + refresh JWT (`JwtService`), persist the refresh token (`user_token` table, type `RefreshToken`).
6. Respond with `accessToken`, `refreshToken`, `accessTokenExpiresInSeconds`, the current `onboardStage` (client uses it to resume onboarding if incomplete), and `organizations`: a `@required` list of `SignInOrganization { organizationID, name, slug, userRole, logoUrl? }` in the order from step 2. The matching `OrganizationUserRole` domain and Smithy enums have identical cases and follow the [Chimney enum standard](../standards/chimney.md#enums). The list is empty for a user with no memberships, which is the common case at sign-in.

### Archived accounts (issue 607)

`getUserDetailsByEmail` skips archived users, so signing in as one fails exactly like an unknown email (`401`, `AuthenticationEmailNotFound`), with no attempt counted. The archive verify deleted all of the user's stored tokens, so refresh gets `401`; an access token that is still valid gets `500` at the middleware until it expires (15 minutes), as for a missing user ([Authentication](../project/authentication.md#bearer-auth)).

## Key files

The feature follows the [current consolidated layout](../project/feature-consolidation.md), with one deviation: `SignInPost` has **no request body** (credentials travel in the Basic-auth header), so there is no smithy request shape and therefore no smithy-arbitraries trait — just the domain model, the validator, and a domain-arbitraries trait.

- Domain: `backend/domain/src/main/scala/io/mesazon/domain/gateway/UserSignIn.scala` (the `BasicCredentials` model)
- Validator: `validation/service/UserSignInRequestValidator.scala` (`validatedBasicCredentialsRequest`; email goes through the generic `EmailValidator`). Its input, the raw `BasicCredentialsRequest` (email/password strings), is defined in `AuthenticationService` where the Basic header is parsed.
- Arbitraries: `testkit/base/UserSignInDomainArbitraries.scala`
- Handler: `backend/gateway/core/src/main/scala/io/mesazon/gateway/service/UserSignInService.scala`
- Credential auth: `service/AuthenticationService.scala`; middleware wiring: `middleware/ServerMiddleware.scala`
- Request-scoped auth state: `state/AuthState.scala` (`io.mesazon.gateway.state`)
- Attempt tracking: `repository/UserActionAttemptRepository.scala`
- Organizations: `repository/OrganizationManagementRepository.scala` (`getUserOrganizations`), `repository/queries/OrganizationManagementQueries.scala` (issue 607 merged the former `OrganizationUserQueries` and `OrganizationDetailsQueries`); logo links: `clients/S3ClientOrganizationMedia.scala`; index `idx_organization_user_user_id_created_at` in `backend/schemas/migrations/V2025.05.27__init.sql`
- Config: `AuthenticationConfig` (`signInAttemptsMax`, `signInAttemptsBlockDuration`)

## Tests

- Acceptance (see [service completion](flow/05-service.md#acceptance-tests-real-app-over-http)): `backend/gateway/it/src/test/scala/io/mesazon/gateway/it/UserSignInApiSpec.scala` — happy path for a user with no memberships (exactly one refresh-token row, attempt counter cleared, empty `organizations`), token rotation on re-sign-in (the existing refresh-token row is replaced by a new one with a different `tokenID`), success on the last allowed attempt after `signInAttemptsMax - 1` wrong passwords (attempt counter cleared), lockout lifts once the block duration has passed (seeded attempt row at `signInAttemptsMax + 1` with an expired `updated_at`; the stored count is the next attempt's number, so this is the first attempt past the limit; `200`, one refresh-token row, attempt counter cleared), an outstanding password-reset token deleted on sign-in (only the new refresh token remains), and `organizations` for a user with two memberships (newest membership first, by controlled `created_at`; `organizationID`, `name`, `slug`, `userRole` match; the organization with a logo gets a `logoUrl` containing its normalized bucket key, the one without gets none — the signature is not pinned, URL correctness is proven in `S3ClientOrganizationMediaSpec`); plus invalid email (`400`) / missing credentials / wrong password (stored counter at 2) / lockout on the first attempt past the limit (`signInAttemptsMax` wrong passwords, then the correct one is rejected; stored counter at `signInAttemptsMax + 2`) / unknown email (same `401`, no attempt row) / a valid bearer access token instead of Basic credentials (`401`, no attempt row) / disallowed stage (`403`) / user details without a credentials row (`500`, attempt counted, stored counter at 2)
- Functional: `fun/UserSignInServiceSpec.scala`, `fun/AuthenticationServiceSpec.scala` (last allowed attempt at the limit inside the window; first attempt past the limit allowed once the previous attempt is older than the block duration, refused while it is inside it)
- Integration: `it/UserActionAttemptRepositorySpec.scala` (`getAndIncreaseUserActionAttempt` returns attempts 1 and stores 2 on a first attempt, returns the previous row unchanged and stores it + 1 afterwards, returns 1, 2, 3 from empty with 4 stored, starts again at attempt 1 with a new row when the counter was deleted since the previous attempt, and returns attempts 1 to 10, each once, for ten parallel attempts from empty with 11 stored), `it/UserCredentialsRepositorySpec.scala`, `it/UserTokenRepositorySpec.scala`, `it/OrganizationManagementRepositorySpec.scala` (`getUserOrganizations`: ordering and tie-break, empty, orphan membership → 500)
