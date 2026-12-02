# Authentication and authorization changes

Read only when changing auth traits, middleware, onboard gates, organization roles, `AuthState`, or Tapir security. **Never change the middleware, an auth/role trait, `AuthState` or another shared contract without the user's explicit approval for that exact change** (issue 607: an unapproved optional-organization trait member was reverted); propose it as a question instead, after first looking for a design that leaves them unchanged. Handlers do not check credentials: contracts declare policy; middleware/security logic enforces it; handlers read the caller from `AuthState`.

## Route hooks and dispatch

`ServerMiddleware.scala` is `ServerEndpointMiddleware.Simple[Task]`; `HttpApp.buildSmithyRoute` attaches it to every Smithy route. `prepareWithHints(serviceHints, endpointHints)` dispatches:

| Service traits | Before handler |
|---|---|
| `@httpBasicAuth` only | `AuthenticationService.auth(request)` |
| `@httpBearerAuth` only | `AuthorizationService.auth(request, requiresCompletedOnboardStage, roles)` |
| neither | public pass-through |
| both | `InternalServerError` (unsupported) |

Endpoint `@auth([])` overrides are unsupported and return 500; auth is service-level. Organization roles are operation-level.

Tapir is not covered by this middleware. Every Tapir endpoint explicitly mirrors policy through `securedEndpoint` and `zServerSecurityLogic(authorizationService.auth(...))`. A middleware policy change must update Tapir security manually.

Cross-transport results:

- missing bearer → 401;
- missing `X-Organization-ID` → 400;
- disallowed role/stage → 403;
- missing membership → 500;
- malformed organization UUID: Tapir 400, Smithy currently 500 (`UnexpectedError`).

## Rejected request bodies

When `AuthenticationService.auth` or `AuthorizationService.auth` fails, `ServerMiddleware` drains the unread request body before it re-raises the original error. Status codes and error bodies are unchanged; success paths never touch the body.

- **Why:** the middleware rejects before Smithy reads the body. Ember (http4s 0.23.38) then writes the response and closes a connection whose fixed-length body is still unread. The kernel answers that close with a TCP RST, which can destroy the response before the client reads it. The client sees `EOF reached while reading` instead of the 401/403/500. See [Known issues](../known-issues.md#catalogue-batch-rejection-closes-the-connection-before-an-http-response).
- **Bounds:** `EntityLimiter` caps the drain at 5 MiB (`SmithyMaxEntitySize` in `HttpApp`). `ServerMiddleware.DrainTimeout` (5 s) stops a stalled body. Drain failures and timeouts are ignored; the original auth error is returned either way.
- **Cost:** a rejected caller, including an unauthenticated one, can make the gateway read up to 5 MiB of body for at most 5 s per request. Any public endpoint already accepts a body that size. The tradeoff buys clients a real 401/403/500 instead of an EOF.
- **Gap:** Tapir `securedEndpoint` security logic also rejects before the body is decoded and does not drain; adding the drain is on hold by the user's decision (2026-11-12). Large uploads (up to 20 MiB) with a rejected token may see the same connection close.

## Basic auth

`AuthenticationService`, in order:

1. Read Basic credentials; missing header → 401; validate email/password format.
2. User by email; unknown → 401.
3. Require `OnboardStage.signInAllowedStages`.
4. Enforce `UserActionAttemptRepository` sign-in maximum/block duration.
5. Verify Argon2 password; success deletes attempt counter.
6. `AuthState.set(AuthedUser(userID))`.

## Bearer auth

`AuthorizationService`, in order:

1. Read bearer; absent → `AuthHeaderMissingError("Authorization")` (401).
2. `JwtService.verifyAccessToken` (signature, expiry, issuer, and the access audience `auth:access`; issue 607 token-audience fix, built). A refresh or reset-password token sent as Bearer, or an access token without that audience, gets `401` ([User Token Management](../features/user-token-management.md#token-model-jwtservice)). This one method serves both the Smithy middleware and Tapir's `securedEndpoint`, so the check covers both.
3. If `@organizationUserRolesAllowed` and the `X-Organization-ID` header is missing → `HeaderMissingError` (400) at once, before any database read and before the stage check (user decision, issue 607: the request is malformed; a user who has not finished onboarding and sends no header gets 400, not 403).
4. If `@completedOnboardStage`, require `OnboardStage.completedStages`; otherwise 403. The same stage policy applies to all `verifyOnboardStage` calls. Without a role trait the stage comes from `AuthorizationRepository.getUserAccess`; with one it comes from the single `getOrganizationAccess` read (step 7 below).
5. If `@organizationUserRolesAllowed`: organization archived → 403; no current membership → 500; role not allowed → 403.
6. Set `AuthState`.

**Archived users (issue 607; user decision: an archived account goes down exactly the error paths of an account that does not exist, with no error handling of its own).** The middleware is unchanged. `AuthorizationQueries.getUserAccessRow` and `getOrganizationAccessRow` filter `user_details.is_archived = false`, so for an archived user they return no row, exactly as for a missing user:

- routes with `@completedOnboardStage` or a role trait: no access row → `500 INTERNAL_SERVER_ERROR` (`UnexpectedError("User details not found for user ID: … or the user is archived")`), unchanged;
- routes without either trait (onboarding) read nothing in the middleware; the service's own `getUserDetails` skips archived rows, so they answer as for a missing user (`500`).

Archiving a user deletes all of their stored tokens with `UserTokenRepository.deleteAllUserTokens` (user decision, issue 607), so no session can be renewed: a refresh with an old token gets `401`. An access token that is still valid is not revoked; it is refused as above until it expires. Every bearer acceptance spec's middleware section has an archived-account gate next to its missing-user gate, asserting the same `500` ([User Management](../features/user-management.md#archive-put-user-managementuserarchive)).

`AuthState` is a request-scoped `FiberRef[Option[AuthedUser]]`. `get` defects when unset because reaching a protected handler without middleware is a wiring error.

## Organization scope

Every organization-scoped input mixes in `OrganizationScopedInput`, which provides required `X-Organization-ID`; never put organization scope in the body/URI. Roles:

- reads: `Owner`, `Admin`, `User`;
- mutations: `Owner`, `Admin`;
- delete organization: `Owner`.

Enforcement:

1. Middleware converts the Smithy endpoint hint to domain roles.
2. Request overload parses bearer and organization header.
3. Required header absent → 400, right after the token check and before any database read or stage check (issue 607).
4. Load the requesting user's access in one read (issue 607: `AuthorizationRepository.getOrganizationAccess(organizationID, userID)`; *Before 607* `getOrganizationUser(organizationID, userID)` after a separate user-details read): no user-details row → 500; stage not completed → 403; organization archived → 403; absent membership → 500; role not allowed → 403 with actual role.
5. No trait means no organization-role check.
6. Issue 607 ([Organization Management](../features/organization-management.md#status)): the membership read returns only a current membership (`is_archived = false`). An archived (removed) membership is treated exactly like no membership: `500` on the person's next request. Nothing else is revoked; the access token stays valid for other organizations and personal endpoints. See [Organization Management memberships](../features/organization-management.md#memberships-and-schema).
7. Issue 607 ([Organization Management](../features/organization-management.md#archived-organization-access)): for a role-scoped request with the organization header, the user-details and membership reads are one query, `AuthorizationRepository.getOrganizationAccess` (user details left-joined to the organization's archived flag and the requesting user's current membership); an archived organization → `403` (`ForbiddenError.OrganizationArchived`) after the stage check and before the membership/role checks. A missing header is answered `400` before that read (step 3).

Tapir logo upload uses the same header, completed-stage requirement, and admin roles; parsed organization ID is the handler principal.

The middleware role check runs before, and outside, any feature transaction. Organization Management (issue 607) keeps only its data invariants in the repository: the handover, leave and organization archive check locked rows inside the transaction, and the organization update guards the owner in SQL (`user_role <> 'Owner'`, current rows only) without locking (one current owner; the owner cannot be demoted, removed or leave; changes apply only to current users). It passes no acting-user parameter to the repository; its permission rules use the requesting user's role read by the service without a lock, accepting that a role changed while a request is in flight can apply once more. See [Organization Management membership rules](../features/organization-management.md#membership-rules).

## Authorization reads

Archived users are filtered in these reads (`user_details.is_archived = false`), and `UserAccessRow`/`OrganizationAccessRow` carry no flag for the user's archived state. An archived user has no access row and takes the missing-user path, with nothing archived-specific in `AuthorizationService` (user decision, issue 607; see [Archived users](#bearer-auth) above).

Authorization reads go through `AuthorizationRepository`/`AuthorizationQueries` (`repository/AuthorizationRepository.scala`, `repository/queries/AuthorizationQueries.scala`), never a feature's repository (user decision, issue 607). `AuthorizationService` depends only on `AuthorizationRepository` for its database reads: `getUserAccess` (the onboard stage) and `getOrganizationAccess` (onboard stage, the organization's archived flag and the requesting user's current role in one query). A feature's repository and queries never read another feature's or the user tables for authorization, and the middleware (`ServerMiddleware`, `AuthorizationService`, Tapir `securedEndpoint`) never calls a feature's repository. A malformed request, such as a missing required header, is refused before any database read (fail fast). Proof: `it/AuthorizationRepositorySpec.scala`.

## Proof

- Unit-test `AuthorizationService`: allowed role, missing/invalid header, missing membership, disallowed role, and token/stage paths changed.
- Functional-test auth orchestration and brute-force/retry behavior.
- Every affected endpoint is in each applicable middleware gate test ([Acceptance testing](acceptance-testing.md#organization-scoped-middleware-gates)); never rely on another route's test.
- Keep Smithy and Tapir contract descriptions/security inputs in parity.

`fun/ServerMiddlewareSpec` covers dispatch to the endpoint, drain-on-reject and the drain timeout; acceptance matrices exercise its route wiring.
