# User Token Management

The session/token backbone of the gateway: JWT issuing, verification, refresh-token rotation, and revocation via the `user_token` table.

**Scope**: two halves. (1) The `/token/refresh` endpoint (`UserTokenService`) that keeps a session alive by rotating refresh tokens. (2) The shared infrastructure every other feature leans on: `JwtService` (used by sign-up verify, sign-in, and forgot-password to mint tokens) and `AuthorizationService` + `ServerMiddleware` (which turn a bearer token into an `AuthedUser` in `AuthState` for every protected endpoint, smithy and Tapir alike). *Obtaining* a session belongs to [User Sign in](user-signin.md) / [User Sign up](user-signup.md); this feature governs what a token means once it exists.

## Token model (`JwtService`)

All tokens are signed JWTs (jjwt, HMAC via `JwtConfig.secretKey`, issuer claim required). Time comes from `TimeProvider` — never `Instant.now` directly.

| Token | Audience claim | `jti` (tokenID) | Persisted in DB | Lifetime config |
|---|---|---|---|---|
| Access | `auth:access` (issue 607 token-audience fix; built) | no | no (stateless) | `accessTokenExpiresAtOffset` |
| Refresh | `auth:refresh` | yes | yes (`user_token`, type `RefreshToken`) | `refreshTokenExpiresAtOffset` |
| Reset password | `auth:reset_password` | yes | yes (`user_token`, type `ResetPasswordToken`) | `resetPasswordTokenExpiresAtOffset` |

- Access tokens carry only `sub = userID` and the audience `auth:access`, and are verified purely cryptographically (`verifyAccessToken` → `AuthedUserAccess`). They cannot be revoked individually — hence the short lifetime.
- **Each token type is accepted only where it belongs (issue 607 token-audience fix; built).** All three types share one key and one issuer, so the audience is what tells them apart, and every verify method requires exactly its own audience.
  - **The bug (fixed):** before the fix, `verifyAccessToken` (`JwtService.scala`) checked signature, expiry and issuer but no audience, and access tokens were minted without one (`generateAccessToken`). So a refresh token (30 days) or a reset-password token (2 minutes) was accepted as `Authorization: Bearer` on every protected Smithy and Tapir endpoint.
  - **Why it mattered:** access verification never reads `user_token`. A refresh token kept by an intruder therefore kept working as an access token for up to 30 days, even after `deleteAllUserTokens` at sign in, at the forgot-password verify that should lock the intruder out, or after a password reset. Only an archived user was still stopped, by the middleware's access-row read.
  - **The fix:**
    - `generateAccessToken` adds the audience `auth:access` (constant `audienceAccess`, beside `audienceRefresh` and `audienceResetPassword`).
    - `verifyAccessToken` adds `.requireAudience(audienceAccess)`.
    - A refresh or reset-password token sent as Bearer, or an access token without that audience (including every token minted before the deploy), gets `401 UNAUTHORIZED_ERROR` (`FailedToVerifyJwt`).
    - Existing access tokens die at deploy. Clients recover with one `/token/refresh`, since refresh tokens are unchanged, and those tokens would expire within 15 minutes anyway.
  - **Unchanged and already correct:** `verifyRefreshToken` requires `auth:refresh`, and `verifyResetPasswordToken` requires `auth:reset_password`. So an access token is refused at `/token/refresh` and at `/forgot/password/reset`, and so is the other stored type at each. The refresh and reset rows must also exist in `user_token`.
  - **Cross-type proof:** six cases, each type used at the other two kinds of endpoint, are pinned in `unit/service/JwtServiceSpec` and over HTTP ([Tests](#tests)).
- Refresh and reset tokens carry a generated `tokenID` in `jti` and **must also exist in the `user_token` table** to be accepted, which makes them revocable and single-use. Deleting the row kills the token.
- Verification failures from bad/expired JWTs map to `UnauthorizedError.FailedToVerifyJwt`; anything unexpected maps to `InternalServerError.JwtServiceError`.

`user_token` rows are per (`tokenID`, `userID`, `tokenType`); sign-in and sign-up-verify call `deleteAllUserTokens(userID)` first, so a user has a single active refresh token. The forgot-password verify and the archive verify also call it. Issue 607 agreed two more callers, not built yet: User Management's sign-out (`PUT /user-management/user/sign-out`) deletes all stored tokens and issues none, and its password change (`PUT /user-management/user/password`) deletes them before issuing a new access and refresh pair ([User Management](user-management.md#sign-out-and-change-password-issue-607-agreed-not-built-yet)). Neither touches access tokens, which stay valid until they expire (user decision 7a).

## Endpoint (smithy, no header auth — the refresh token is the credential, in the body)

| Method | Path | Purpose |
|---|---|---|
| POST | `/token/refresh` | Rotate refresh token, issue a new access token |

Defined in `backend/gateway/core/src/main/smithy/UserTokenService.smithy`.

### Flow (`UserTokenService.tokenRefreshPost`)
1. Validate request (`UserTokenRequestValidator.validatedTokenRefreshPostRequest`).
2. `jwtService.verifyRefreshToken` — checks signature, expiry, issuer, and `auth:refresh` audience; yields (`tokenID`, `userID`).
3. The token row must exist in `user_token` → otherwise `UnauthorizedError.TokenFailedAuthorization` ("Refresh token not found in database"). This is how revocation by sign-in, the forgot-password verify, the archive and, once built, sign-out and the password change takes effect.
4. **Rotation**: generate a new access + refresh JWT, then `upsertUserToken(..., tokenIDOptOld = Some(old))` — atomically replaces the old refresh row with the new one, so the old refresh token can never be used again.
5. Response: new `refreshToken`, `accessToken`, `accessTokenExpiresInSeconds`.

## How access tokens gate other endpoints

`AuthorizationService` (wired by `ServerMiddleware` for `@httpBearerAuth` smithy services, and by Tapir endpoints via `AuthorizationService.tapir`) extracts the `Bearer` token, verifies it, optionally enforces `OnboardStage.completedStages` when the service is annotated `@completedOnboardStage`, and sets `AuthedUser` in `AuthState`.

### Archived accounts (issue 607)

The refresh flow is unchanged and never reads `user_details`. The archive verify deletes all of the user's stored tokens, refresh and reset-password, with the existing `UserTokenRepository.deleteAllUserTokens(userID)` (user decision, issue 607: an archived user's sessions end), so a refresh with an old token gets the existing `401` "Refresh token not found in database" (proven in two parts: `UserManagementApiSpec` archive verify deletes the tokens, and this feature's revocation case answers `401`). An access token that is still valid is refused by the middleware with `500`, as for a missing user, until it expires (15 minutes) ([Authentication](../project/authentication.md#bearer-auth)). A reset-password token issued before the archive is gone too; its JWT still reaches the reset handler, which answers `500` because `getUserDetails` runs first ([User Forgot Password](user-forgot-password.md#archived-users)). A refresh that commits between the token delete and the archive can leave one renewable refresh token; every access token it yields still gets `500` ([User Management](user-management.md#archive-put-user-managementuserarchive)).

## Key files

- Domain: `backend/domain/src/main/scala/io/mesazon/domain/gateway/UserToken.scala` (the `TokenRefreshPostRequest` model)
- Validator: `validation/service/UserTokenRequestValidator.scala` (`validatedTokenRefreshPostRequest`)
- Arbitraries: `testkit/base/UserTokenDomainArbitraries.scala`, `gateway/utils/UserTokenSmithyArbitraries.scala`
- Endpoint: `backend/gateway/core/src/main/scala/io/mesazon/gateway/service/UserTokenService.scala`
- JWTs: `service/JwtService.scala` (+ `JwtConfig`)
- Bearer auth: `service/AuthorizationService.scala`, `middleware/ServerMiddleware.scala`
- Persistence: `repository/UserTokenRepository.scala`, row `repository/domain/UserTokenRow.scala`

## Tests

- Acceptance (see [service completion](flow/05-service.md#acceptance-tests-real-app-over-http)): `backend/gateway/it/src/test/scala/io/mesazon/gateway/it/UserTokenRefreshApiSpec.scala` — successful rotation (only the new refresh-token row remains, and sending the old refresh token again afterwards is `401` with the table unchanged), missing token (validation), invalid token, the revocation case (a cryptographically valid refresh token not present in `user_token` is rejected), and a valid reset-password token stored as `ResetPasswordToken` sent as the refresh token (`401`, row unchanged). The row is seeded as it is really stored (type `ResetPasswordToken`), so the `auth:refresh` audience check rejects it first and the `RefreshToken`-typed lookup would reject it too; the audience check on its own is proven by `JwtServiceSpec`. An archived user's old refresh token is not tested here: the archive's token delete is proven in `UserManagementApiSpec`, the `401` for a missing token by the revocation case above, and the end-to-end story is a QA gap ([Acceptance test gaps](../acceptance-test-gaps.md) entry 20; issue 607).
- Functional: `fun/UserTokenServiceSpec.scala`
- Units: `unit/validation/service/UserTokenRequestValidatorSpec.scala`, `unit/service/JwtServiceSpec.scala`, `unit/service/AuthorizationServiceSpec.scala`
- Token-audience fix (issue 607, built). The type-confusion matrix:
  - **`unit/service/JwtServiceSpec`:**
    - `generateAccessToken` sets audience `auth:access`.
    - `verifyAccessToken` accepts a token with `auth:access` and refuses with `FailedToVerifyJwt` a token with no audience, a refresh token and a reset-password token, each minted by the service itself.
    - `verifyRefreshToken` refuses an access token and a reset-password token.
    - `verifyResetPasswordToken` refuses an access token and a refresh token.
    - The existing access cases (expired, issuer, signature) build their tokens with `auth:access`, so each still fails for its own reason. The existing success case now builds its token with `auth:access`; the no-audience token it used to accept is refused by the new "audience is missing" case (`FailedToVerifyJwt`): an agreed behavior change.
  - **Acceptance:**
    - `UserManagementApiSpec`, `"middleware"` section: a stored refresh token sent as Bearer, and a stored reset-password token sent as Bearer, each get `401 Unauthorized` on every endpoint, with nothing changed.
    - `UserTokenRefreshApiSpec`: an access token sent as the refresh token gets `401`.
    - `UserForgotPasswordApiSpec`, `"POST /forgot/password/reset"`: an access token sent as the reset-password token gets `401`.
    - The existing "reset-password token as refresh token" and "refresh token as reset-password token" cases stay as they are.

- Integration: `it/UserTokenRepositorySpec.scala`
