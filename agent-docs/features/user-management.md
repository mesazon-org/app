# User Management

Lets a signed-in person who has finished onboarding (`PhoneVerified`) read their own profile, change their full name, and move to a new phone number after proving they own it with a texted one-time passcode (OTP). Product contract: [User Management epic](../../pages/epics/09-user-management.md) (issue 607).

## Status

Issue 607. The plan below is agreed engineering design; nothing is built yet.

| Slice | Done | Remaining |
|---|---|---|
| Endpoints | — | `UserManagementService.smithy`, `domain/UserManagement.smithy` |
| Validation | — | `UserManagementRequestValidator`, the three request models, arbitraries, validator spec |
| Schema | — | `user_phone_number_change` in `V2025.05.27__init.sql`, table config |
| Repository | — | `UserManagementRepository`/`UserManagementQueries`, `UserDetailsRepository.getUserDetailsByPhoneNumber`, repository specs |
| Service | — | `UserManagementService`, wiring, functional and acceptance specs |

## Scope

- **Owns:** reading the person's own profile, changing their full name, the pending phone-number change with its passcode, and switching the account's phone number once that passcode is confirmed.
- **Does not own:** account creation and the first name/phone ([User Onboarding](user-onboarding.md), which also owns `OnboardStage`), the email address (cannot be changed anywhere), passwords ([User Forgot Password](user-forgot-password.md)).
- **Never changes:** the onboard stage, organizations, or roles. The account's `user_details` row stays at `PhoneVerified`.
- Every request is about the person behind the access token. No endpoint takes a user ID, so nobody can address another account.

## Endpoints

Service `UserManagementService` (`@simpleRestJson`, `@completedOnboardStage`, `@httpBearerAuth`; service doc `/// **Required Onboard Stage:** COMPLETED`). No organization header, no role trait, no middleware change. The person is the addressed resource and is identified by the token, so the paths carry no label. Operation names follow the [Smithy naming rule](../standards/smithy.md#names).

| Method | Path | Operation | Success | Errors |
|---|---|---|---|---|
| GET | `/user-management/user` | `UserManagementUserGet` | 200 `{fullName, email, phoneNumber}` | Unauthorized, Forbidden, InternalServerError |
| PUT | `/user-management/user` | `UserManagementUserPut` | 204 | ValidationError, Unauthorized, Forbidden, InternalServerError |
| PUT | `/user-management/user/phone-number-change` | `UserManagementUserPhoneNumberChangePut` | 200 `{otpID, otpExpiresInSeconds, otpResendInSeconds}` | ValidationError, Unauthorized, Forbidden, Conflict, InternalServerError |
| PUT | `/user-management/user/phone-number-change/confirm` | `UserManagementUserPhoneNumberChangeConfirmPut` | 204 | BadRequest, ValidationError, Unauthorized, UnauthorizedOtp, Forbidden, Conflict, InternalServerError |

Shapes in `domain/UserManagement.smithy`:

- `UserManagementUserGetResponse { @required fullName: String, @required email: String, @required phoneNumber: PhoneNumberRequest }` — the shared `PhoneNumberRequest` value shape is reused in a response, as Organization Management does.
- `UserManagementUserPutRequest { @required fullName: String }`.
- `UserManagementUserPhoneNumberChangePutRequest { @required phoneNumber: PhoneNumberRequest }`; `UserManagementUserPhoneNumberChangePutResponse { @required otpID: UUID, @required otpExpiresInSeconds: Long, @required otpResendInSeconds: Long }`. `otpResendInSeconds` is the epic's "OTP Resend In Seconds" (EM naming, issue 607).
- `UserManagementUserPhoneNumberChangeConfirmPutRequest { @required otpID: UUID, @required otp: String }`.

The phone-number change is a singleton sub-resource of the person (at most one per account), so asking for one is a `PUT` that replaces it, and confirming it is a `PUT` to the `confirm` transition segment ([Resource paths](../standards/smithy.md#resource-paths)).

Gates (middleware, `AuthorizationService` with `requiresCompletedOnboardStage`): missing/invalid/expired token → `401 UNAUTHORIZED_ERROR`; stage not in `OnboardStage.completedStages` → `403 FORBIDDEN_ERROR`; no `user_details` row → `500`. All run before the request body is validated, so a person who has not finished onboarding gets `403` even with an invalid body.

## Flow and decisions

### GET /user-management/user

`authState.get` → `userDetailsRepository.getUserDetails(userID)` → response from `user_details` only, so a pending phone change is never shown. Branches the types force but the flow rules out (`PhoneVerified` always has a row, a name and a number) fail `500 UnexpectedError` with these messages:

- `User details not found for userID: [<userID>]`
- `Full name not found for userID: [<userID>]`
- `Phone number not found for userID: [<userID>]`

### PUT /user-management/user

Validate (`fullName` with `FullName.either`: 1–255 characters, trimmed, unchanged from onboarding) → `userDetailsRepository.updateUserDetails(userID, OnboardStage.PhoneVerified, fullNameOptUpdate = Some(fullName))`. The existing method requires a stage; the middleware has already proved the stage is `PhoneVerified`, the only member of `completedStages`, so writing it again changes nothing. If `completedStages` ever gains a second stage, this call must stop hard-coding `PhoneVerified`.

The update runs even when the name is the same as the stored one: every business field stays the same and only `updated_at` moves, which no client sees. That is the epic's "accepted; nothing changes".

### Pending phone change: storage

One row per account in `user_phone_number_change`, holding the requested number **and its own passcode**. It does not use `user_otp`.

- Why not `user_otp` with a new `OtpType`: the pending number must be replaced and deleted together with its passcode. In `user_otp` that needs either a cross-repository transaction (`user_otp` belongs to `UserOtpRepository`, against [repository boundaries](flow/04-repository.md#repository-boundary)) or two transactions that can leave a passcode without its number. One row in one table makes every replace and delete a single atomic statement and leaves `user_otp`, `UserOtpRow` and the sign up, forgot password and onboarding flows untouched. Cost: passcodes now live in two tables, so any future clean-up of expired passcodes covers both.
- The wrong-try counter is the shared `user_action_attempt` mechanism with a new `ActionAttemptType.PhoneNumberChangeVerifyOTP` (stored as text; no schema change). It is not the onboarding `PhoneVerificationVerifyOTP` counter.
- Passcodes come from the existing `OtpGenerator` (6 characters, uppercase letters and digits, `Otp` newtype); the ID is a UUIDv7 `OtpID` generated by the repository.
- A pending number is not on any account, so it is not covered by `uq_user_details_phone_number`. Several accounts may hold pending changes to the same number.

### PUT /user-management/user/phone-number-change

In this order; the number is always checked before the resend timer:

1. Validate `phoneNumber` with `PhoneNumberDomainValidator` → `400 ValidationError` (`phoneCountryCode`/`phoneNationalNumber`), before any read.
2. `userDetailsRepository.getUserDetailsByPhoneNumber(phoneNumber.phoneNumberE164)`:
   - the person's own row → `400 ValidationError` with one `InvalidFieldError("phoneNumber", "The phone number is already on this account", Seq(<e164>))`, like Organization Management's handover-to-self rule;
   - another account's row, at any onboard stage → `409` `ServiceError.ConflictError.PhoneNumberTaken`, whose message is exactly `The phone number given already belongs to a different account` (the client sees it; it never names the other account);
   - none → continue.

   This read is an early answer the product asks for, not the uniqueness check: nothing is written to `user_details` here, and the unique constraint still decides at confirm. It is the documented exception to "never pre-check a uniqueness constraint" in [Repository boundary](flow/04-repository.md#repository-boundary).
3. `userManagementRepository.getUserPhoneNumberChange(userID)`. If a pending change exists, `instantNow` is before `createdAt + otpPhoneNumberChangeResendAtOffset`, and `instantNow` is before `expiresAt`: send nothing, write nothing, and return its `otpID`, `otpExpiresInSeconds = expiresAt.getEpochSecond - instantNow.getEpochSecond` and `otpResendInSeconds = (createdAt + resendAtOffset).getEpochSecond - instantNow.getEpochSecond`. This holds for a different number too. At exactly `createdAt + resendAtOffset` the resend timer has run out.
4. Otherwise (no pending change, resend timer run out, or passcode expired): `otpGenerator.generateOtp` → text it with `twilioClient.sendOtpSms(phoneNumberE164, otp)`, retried with `Schedule.recurs(sendPhoneNumberChangeOtpMaxRetries) && Schedule.exponential(sendPhoneNumberChangeOtpRetryDelay)`, skipped when `is-dev` is true → `userManagementRepository.upsertUserPhoneNumberChange(userID, otp, phoneNumber, ExpiresAt(instantNow + otpPhoneNumberChangeExpiresAtOffset))` → `userActionAttemptRepository.deleteUserActionAttempt(userID, PhoneNumberChangeVerifyOTP)` → return the new `otpID` with the full configured `otpExpiresInSeconds` (45) and `otpResendInSeconds` (30).

**Text first, then store.** A final send failure propagates `TwilioClient`'s `InternalServerError.UnexpectedError` (`500 INTERNAL_SERVER_ERROR`, as in onboarding) and nothing is stored: any earlier pending change stays as it was, and since its resend timer had run out, asking again texts a new passcode at once. Onboarding stores first; this flow does not, so a failed text never leaves a passcode the person did not receive blocking them for 30 seconds. If the store fails after a successful text, the request is `500` and the texted passcode does not work; asking again texts a new one.

Two simultaneous requests from the same account with no pending change can both text a passcode; the later write wins and the earlier passcode is then refused as wrong. No lock is taken, because the text is sent outside any transaction.

### PUT /user-management/user/phone-number-change/confirm

Mirrors `POST /onboard/verify/phone-number` ([User Onboarding](user-onboarding.md#post-onboardverifyphone-number)):

1. Validate `otpID` (`OtpID.either`) and `otp` (`Otp.either`) → `400 ValidationError`.
2. `userManagementRepository.getUserPhoneNumberChange(userID)`; none, or its `otpID` differs from the request's (an unknown id, a replaced passcode, another account's id) → `401 UnauthorizedOtp` (`OtpVerificationFailedError`), nothing deleted, nothing counted.
3. `userActionAttemptRepository.getAndIncreaseUserActionAttempt(userID, PhoneNumberChangeVerifyOTP)`; attempts above `otpVerifyAttemptsMaxRetries` (5) → delete the pending change and `401 UnauthorizedOtp`, without checking the code. The log states the attempt count and the max.
4. `expiresAt` before `instantNow` → delete the pending change and `401 UnauthorizedOtp`. At exactly `expiresAt` the passcode still works.
5. Wrong code (and not the dev code `123QWE` with `is-dev` on, `verifyOtpInDev`) → `400 BadRequest` (`OtpVerifyError`); nothing deleted, the passcode still works.
6. Correct → `userDetailsRepository.updateUserDetails(userID, OnboardStage.PhoneVerified, phoneNumberOptUpdate = Some(pending.phoneNumber))` → `deleteUserPhoneNumberChange(userID, otpID)` → `deleteUserActionAttempt(userID, PhoneNumberChangeVerifyOTP)` → `204`.

**Number taken since the request.** The update hits `uq_user_details_phone_number` and `updateUserDetails` returns `ConflictError.UniqueConstraintViolation` (`409`, the same message as at request time). The service then deletes the pending change (`deleteUserPhoneNumberChange(userID, otpID)`) and fails with that same error. The old number stays. The pending change is deleted because it can no longer succeed while the number is taken, and leaving it would make an early new request repeat a dead passcode id for up to 30 seconds. The wrong-try counter is left for the next new passcode to reset.

**One winner.** Two accounts confirming the same number at the same time both reach the `user_details` update; the unique constraint lets exactly one commit and the other gets `409`. No application lock is needed.

**Not one transaction.** The phone update, the pending-change delete and the counter delete are separate repository calls, as in onboarding. If a delete fails after the number switched, the request is `500`; confirming again with the same passcode writes the same number (no conflict with itself) and finishes the deletes. A confirm that loses a race with a replacing request still switches to the number its passcode proved, and the delete keyed by `(userID, otpID)` never removes the newer pending change.

**Dev mode**: `user-management.is-dev` (`IS_DEV`) skips the text and also accepts `123QWE` at confirm, as onboarding and forgot password do. Must stay off in production.

## Schema

Added to `V2025.05.27__init.sql` under the pre-release policy (no stored data to keep; databases are rebuilt):

```sql
create table user_phone_number_change
(
    user_id               uuid        not null,
    otp_id                uuid        not null,
    otp                   text        not null,
    phone_region          text        not null,
    phone_country_code    text        not null,
    phone_national_number text        not null,
    phone_number_e164     text        not null,
    created_at            timestamptz not null,
    updated_at            timestamptz not null,
    expires_at            timestamptz not null,
    primary key (user_id),
    constraint fk_user_phone_number_change_user_details foreign key (user_id) references user_details (user_id)
);
```

- The primary key on `user_id` is the "at most one pending change" rule.
- No unique constraint on the phone number: pending numbers may repeat across accounts.
- Lifecycle: a short-lived working record with no history, so it is hard-deleted (confirm, expiry, too many tries, conflict at confirm) and replaced in place, like `user_otp`.
- Config: `RepositoryConfig.userPhoneNumberChangeTable` (in `allTableNames`), `user-phone-number-change-table = "user_phone_number_change"` in both `gateway/core/src/main/resources/application.conf` and `gateway/it/src/test/resources/application.conf`. Existing default privileges cover the grants.

## Repository

`UserManagementRepository` (`repository/UserManagementRepository.scala`) with `UserManagementQueries` (`repository/queries/UserManagementQueries.scala`) owns `user_phone_number_change` only. Row `UserPhoneNumberChangeRow(userID, otpID, otp, phoneNumber: PhoneNumber, createdAt, updatedAt, expiresAt)` in schema order; `PhoneNumber` reads/writes as the four adjacent columns.

| Repository method | Query | Behavior |
|---|---|---|
| `upsertUserPhoneNumberChange(userID, otp, phoneNumber, expiresAt): IO[ServiceError, OtpID]` | `upsertUserPhoneNumberChangeRow(row)` | Generates the `OtpID` (private `generateOtpID`) and one `instantNow` for `createdAt`/`updatedAt`. `INSERT … ON CONFLICT (user_id) DO UPDATE SET` every other column from `EXCLUDED`, `created_at` included: a replacement is a new pending change, and the resend timer is measured from `created_at`. |
| `getUserPhoneNumberChange(userID): IO[ServiceError, Option[UserPhoneNumberChangeRow]]` | `getUserPhoneNumberChangeRow(userID)` | The pending change, if any. |
| `deleteUserPhoneNumberChange(userID, otpID): IO[ServiceError, Unit]` | `deleteUserPhoneNumberChangeRow(userID, otpID)` | Deletes only that passcode's row, so it never removes a newer replacement. |
| — | `getAllUserPhoneNumberChangeRowsTesting` | Test readback. |

None of these can raise a unique violation (the only key is the conflict target), so errors map directly to `RepositoryError`; the foreign key surfaces as `RepositoryError` too (unreachable through the service, which only writes for an authenticated user with a details row).

`UserDetailsRepository.getUserDetailsByPhoneNumber(phoneNumberE164: PhoneNumberE164): IO[ServiceError, Option[UserDetailsRow]]` with `UserDetailsQueries.getUserDetailsByPhoneNumber` (`WHERE phone_number_e164 = …`, served by the unique constraint's index). The phone switch reuses the existing `UserDetailsRepository.updateUserDetails` and its `uq_user_details_phone_number` → `409` mapping.

## Key files and config

- Smithy: `backend/gateway/core/src/main/smithy/UserManagementService.smithy`, `.../smithy/domain/UserManagement.smithy`
- Domain requests: `backend/domain/src/main/scala/io/mesazon/domain/gateway/UserManagement.scala` (`UserManagementUserPutRequest(fullName)`, `UserManagementUserPhoneNumberChangePutRequest(phoneNumber)`, `UserManagementUserPhoneNumberChangeConfirmPutRequest(otpID, otp)`); no new newtypes
- Shared domain additions: `ActionAttemptType.PhoneNumberChangeVerifyOTP`; `ServiceError.ConflictError.PhoneNumberTaken` (a `409` without a database exception behind it; `HttpErrorHandler` already maps every `ConflictError` to `Conflict` with its message)
- Validator: `validation/service/UserManagementRequestValidator.scala` (`validatedUserManagementUserPutRequest`, `validatedUserManagementUserPhoneNumberChangePutRequest`, `validatedUserManagementUserPhoneNumberChangeConfirmPutRequest`; depends on `PhoneNumberDomainValidator`). The GET has no input and no validator.
- Service: `service/UserManagementService.scala` (`.local`/`.observed`/`.live`), wired in `Main.scala` and `HttpApp.externalSmithyRoutes` and the Smithy docs list
- Config: `config/UserManagementConfig.scala`, block `user-management` in `gateway/core/src/main/resources/application.conf`:

| Key | Default | Env override |
|---|---|---|
| `is-dev` | `false` | `IS_DEV` |
| `otp-phone-number-change-expires-at-offset` | `45 seconds` (expiry timer) | `USER_MANAGEMENT_OTP_PHONE_NUMBER_CHANGE_EXPIRES_AT_OFFSET` |
| `otp-phone-number-change-resend-at-offset` | `30 seconds` (resend timer, from when the passcode was issued) | `USER_MANAGEMENT_OTP_PHONE_NUMBER_CHANGE_RESEND_AT_OFFSET` |
| `send-phone-number-change-otp-max-retries` | `3` | `USER_MANAGEMENT_SEND_PHONE_NUMBER_CHANGE_OTP_MAX_RETRIES` |
| `send-phone-number-change-otp-retry-delay` | `100 milliseconds` | `USER_MANAGEMENT_SEND_PHONE_NUMBER_CHANGE_OTP_RETRY_DELAY` |
| `otp-verify-attempts-max-retries` | `5` | `USER_MANAGEMENT_OTP_VERIFY_ATTEMPTS_MAX_RETRIES` |

  Every override is optional, so Terraform needs no change. The onboarding keys are unrelated and unchanged (onboarding's `otp-phone-verification-resend-cooldown` counts back from expiry; this resend timer counts forward from issue).

## Tests

Planned; each layer proves the rules listed.

- **Unit** `unit/validation/service/UserManagementRequestValidatorSpec.scala`: round-trip and accumulation for each of the three validators (phone edge cases stay in `PhoneNumberDomainValidatorSpec`).
- **Integration** `it/UserManagementRepositorySpec.scala` (new, `withContext` style, `AuthorizationRepositorySpec` as reference): insert; replace (new `otpID`, number, `createdAt`, `expiresAt`; still one row); get present/absent; delete the matching row; delete with an older `otpID` leaves the row; the foreign key rejects a user with no details row. `it/UserDetailsRepositorySpec.scala`: `getUserDetailsByPhoneNumber` found/absent.
- **Functional** `fun/UserManagementServiceSpec.scala` (`withContext` style): every branch above, in call order — including the resend boundary (exactly `createdAt + 30s` texts a new passcode), the expiry boundary (exactly `expiresAt` still works), reuse for a different number, text retried then sent (`maxRetries + 1` calls), final text failure (nothing stored, counter untouched), dev mode skipping the text and accepting `123QWE`, the last allowed attempt (counter at max) succeeding, and the confirm-time `409` deleting the pending change.
- **Acceptance** `it/UserManagementApiSpec.scala`, registered in `GatewayAcceptanceSpec`; sections in operation order, then `"middleware"` with four gates on all four endpoints (missing token, invalid token, stage from `OnboardStage.values diff completedStages`, missing user details). Endpoint cases: profile read, also with a pending change; name change and same name; name `400`; phone request first time, after the resend timer (different number), after expiry, before the resend timer (different number, nothing changed), a number another account only has pending; `400` malformed, `400` own number, `409` another account's number (one at `PhoneVerification`), `409` before the resend timer; confirm success, last allowed attempt, `400` wrong code, `400` validation, `401` expired, `401` too many tries, `401` replaced/unknown id, `401` nothing pending, `401` another account's id, `409` number taken since the request (old number kept, pending deleted), and two accounts confirming the same number in parallel (exactly one `204` and one `409`).
- **Not covered at acceptance, by design**: that the text is actually sent, to which number, and that none is sent on an early request — the acceptance suite does not read WireMock's journal (as onboarding). `fun/UserManagementServiceSpec` proves when the service sends, and `it/TwilioClientSpec` proves the request itself.

**Test data:** `GatewayArbitraries.arbPhoneNumber` draws from large per-region ranges, so two draws almost never match but are not guaranteed to differ. Any test that needs the requested number to differ from the account's number, or two accounts to hold different numbers, forces it explicitly.
