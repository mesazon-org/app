# User Management

Lets a signed-in person who has finished onboarding (`PhoneVerified`) read their own profile, change their full name, move to a new phone number after proving they own it with a texted one-time passcode (OTP), archive (close) their own account, sign out, and change their password while signed in by giving the current one ([Sign out and change password](#sign-out-and-change-password-issue-607)). Product contract: [User Management epic](../../pages/epics/09-user-management.md) (issue 607).

## Status

Issue 607 is complete: all eight endpoints, the archived-user handling across the product, and the rename to `UserManagementRepository`/`UserManagementQueries`. Delivered in slices 1R (skeleton on `user_otp.data`), 2 (validation and persistence), 3 (profile, name and phone change), 4 round A (archived users everywhere), 4 follow-ups (missing-user suffix, removal of a non-current member → `403`), 4 round B (archive ask and verify), 5 (rename) and 6 (timestamp assertions and test titles).

Decisions the user reopened along the way, all reflected below:

- The original separate `user_phone_number_change` table, `UserManagementRepository` and `ConflictError.PhoneNumberTaken` were dropped. No new conflict error; the pending change lives in `user_otp.data`.
- The request-time `409` was removed: the conflict surfaces only at verify. The request does skip the text for a number another non-archived user already holds (`isUniqueUserPhoneNumber`, user decision, issue 607).
- The `429` resend freeze replaced "repeat the waiting passcode".
- A daily cap applies to phone-change requests.
- `updateUserDetails` returns `Unit`, with no `RETURNING`.
- The attempt counter is atomic.
- Archiving sets `is_archived` and deletes all of the user's stored tokens (refresh and reset-password) with the existing `deleteAllUserTokens`, ending their sessions; nothing else is cleaned up.
- New user-table queries lived in `UserDetails*` until the final rename.

Not built, by product decision: cleaning up the rest of an archived user's data (memberships, passcodes, counters) and a notice when the phone number changes; see the epic's known gaps.

**Built (issue 607, branch `607-sign-out`):** epic steps 7 (sign out) and 8 (change password), in three slices: the skeleton with every failing test, then the validator and sign-out, then the password change ([Sign out and change password](#sign-out-and-change-password-issue-607)).

## Scope

- **Owns:** reading the person's own profile, changing their full name, the pending phone-number change with its passcode, switching the account's phone number once that passcode is verified, and archiving the account (`user_details.is_archived`).
- **Also owns:** signing out, which ends the session, and changing the password while signed in by giving the current one, with its own wrong-try counter.
- **Does not own:** account creation and the first name/phone ([User Onboarding](user-onboarding.md), which also owns `OnboardStage`), the email address (cannot be changed anywhere), setting the first password ([User Onboarding](user-onboarding.md)) and recovering a forgotten one ([User Forgot Password](user-forgot-password.md)), starting a session ([User Sign in](user-signin.md)) and renewing it ([User Token Management](user-token-management.md)).
- **Never changes:** the onboard stage or roles. User Management never writes `onboard_stage` (user decision, issue 607): every write goes through `updateUserDetailsOptional` with no onboard stage. The account's `user_details` row stays at `PhoneVerified`. The archive sets `user_details.is_archived` and deletes all of the user's stored tokens; it touches no organization or membership.
- Every request is about the person behind the access token. No endpoint takes a user ID, so nobody can address another account.

## Endpoints

Service `UserManagementService` (`@simpleRestJson`, `@completedOnboardStage`, `@httpBearerAuth`; service doc `/// **Required Onboard Stage:** COMPLETED`). No organization header, no role trait, no middleware change. The person is the addressed resource and is identified by the token, so the paths carry no label. Operation names follow the [Smithy naming rule](../standards/smithy.md#names).

| Method | Path | Operation | Success | Errors |
|---|---|---|---|---|
| GET | `/user-management/user` | `UserManagementUserGet` | 200 `{fullName, email, phoneNumber}` | Unauthorized, Forbidden, InternalServerError |
| PUT | `/user-management/user` | `UserManagementUserPut` | 204 | ValidationError, Unauthorized, Forbidden, InternalServerError |
| PUT | `/user-management/user/phone-number` | `UserManagementUserPhoneNumberPut` | 200 `{otpID, otpExpiresInSeconds, otpResendInSeconds}` | ValidationError, Unauthorized, Forbidden, TooManyRequests, InternalServerError |
| PUT | `/user-management/user/phone-number/verify` | `UserManagementUserPhoneNumberVerifyPut` | 204 | BadRequest, ValidationError, Unauthorized, UnauthorizedOtp, Forbidden, Conflict, InternalServerError |
| PUT | `/user-management/user/archive` | `UserManagementUserArchivePut` | 200 `{otpID, otpExpiresInSeconds, otpResendInSeconds}` | Unauthorized, Forbidden, TooManyRequests, InternalServerError |
| PUT | `/user-management/user/archive/verify` | `UserManagementUserArchiveVerifyPut` | 204 | BadRequest, ValidationError, Unauthorized, UnauthorizedOtp, Forbidden, InternalServerError |
| PUT | `/user-management/user/sign-out` (path: user answer 1a, issue 607) | `UserManagementUserSignOutPut` | 204 | Unauthorized, Forbidden, InternalServerError |
| PUT | `/user-management/user/password` | `UserManagementUserPasswordPut` | 200 `{accessToken, accessTokenExpiresInSeconds, refreshToken}` | BadRequest, ValidationError, Unauthorized, Forbidden, TooManyRequests, InternalServerError |

Shapes in `domain/UserManagement.smithy`:

- `UserManagementUserGetResponse { @required fullName: String, @required email: String, @required phoneNumber: PhoneNumberRequest }`. The shared `PhoneNumberRequest` value shape is reused in a response, as Organization Management does.
- `UserManagementUserPutRequest { @required fullName: String }`.
- `UserManagementUserPhoneNumberPutRequest { @required phoneNumber: PhoneNumberRequest }`; `UserManagementUserPhoneNumberPutResponse { @required otpID: UUID, @required otpExpiresInSeconds: Long, @required otpResendInSeconds: Long }`. `otpResendInSeconds` is the epic's "OTP Resend In Seconds" (EM naming, issue 607).
- `UserManagementUserPhoneNumberVerifyPutRequest { @required otpID: UUID, @required otp: String }`.
- Archive, ask step: no input (a bodiless `PUT` to the `archive` segment, so no validator); `UserManagementUserArchivePutResponse { @required otpID: UUID, @required otpExpiresInSeconds: Long, @required otpResendInSeconds: Long }`.
- Archive, verify step: `UserManagementUserArchiveVerifyPutRequest { @required otpID: UUID, @required otp: String }`, the `verify` sub-path, as for the phone change; validator `validatedUserManagementUserArchiveVerifyPutRequest`.

The phone-number change is a singleton sub-resource of the person (at most one per account). Asking for one is therefore a `PUT` that replaces it, and verifying it is a `PUT` to the `verify` sub-path ([Resource paths](../standards/smithy.md#resource-paths)).

Gates (middleware, `AuthorizationService` with `requiresCompletedOnboardStage`):

- missing, invalid or expired token → `401 UNAUTHORIZED_ERROR`;
- stage not in `OnboardStage.completedStages` → `403 FORBIDDEN_ERROR`;
- no `user_details` row → `500`.

All of them run before the request body is validated, so a person who has not finished onboarding gets `403` even with an invalid body.

## Flow and decisions

### GET /user-management/user

`authState.get` → `userManagementRepository.getUserDetails(userID)` → response from `user_details` only, so a pending phone change is never shown. The types allow three cases that onboarding rules out (`PhoneVerified` always has a row, a name and a number). Each fails `500 UnexpectedError` with its own message:

- `User details not found for userID: [<userID>] or the user is archived`
- `Full name not found for userID: [<userID>]`
- `Phone number not found for userID: [<userID>]`

### PUT /user-management/user

Validate (`fullName` with `FullName.either`: 1–255 characters, trimmed, unchanged from onboarding) → `userManagementRepository.updateUserDetailsOptional(userID, fullNameOptUpdate = Some(fullName))`. No onboard stage is passed, so `onboard_stage` is not in the `UPDATE` at all.

The update runs even when the name equals the stored one. Every business field stays the same and only `updated_at` moves, which no client sees. That is the epic's "accepted; nothing changes".

### Pending phone change: storage in `user_otp` (user decision, issue 607)

A pending change is one `user_otp` row with the new `OtpType.PhoneNumberChange`. The row's new nullable `data` column (`jsonb`) carries `UserOtpData.PhoneNumberChange(phoneNumber)`, the requested number.

- **One per account:** the existing `unique (user_id, otp_type)`.
- **Replace on a new request:** the existing `UserOtpRepository.upsertUserOtp`, which deletes the `(user_id, otp_type)` row and inserts a new one in one transaction. That gives a new `otp_id` and `created_at`, and the resend timer counts from `created_at`.
- **Read, delete, check:** the existing `getUserOtpByUserID(userID, PhoneNumberChange)`, `getUserOtp(otpID, userID, PhoneNumberChange)` and `deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, userOtpRow.otpType)` (the type of the row read, always `PhoneNumberChange`). The delete is keyed by `otpID`, so it never removes a newer replacement.
- **Atomicity:** the passcode and its number are one row, so every replace and delete is atomic inside `UserOtpRepository`. No second table and no cross-repository transaction is involved.
- **Wrong-try counter:** the shared `user_action_attempt` mechanism with `ActionAttemptType.PhoneNumberChangeVerifyOTP` (stored as text; no schema change). It is not the onboarding `PhoneNumberOnboardVerifyOTP` counter.
- **Passcodes:** from the existing `OtpGenerator` (6 characters, uppercase letters and digits).
- **Uniqueness:** a pending number is not on any account, so `uq_user_details_phone_number` does not cover it. Several accounts may hold pending changes to the same number.
- **Mismatched data:** a `PhoneNumberChange` passcode always carries its number. A row of that type whose `data` is absent or of another kind is a state the flow rules out. It fails `500 UnexpectedError` with `Phone number change OTP has no phone number for otpID: [<otpID>]`.
- **Other passcode types:** sign up stores the email as `UserOtpData.EmailVerification` under an email stand-in id (issue 607 rework); forgot password stores `UserOtpData.ForgotPassword` the same way (issue 607 rework) ([User Sign up](user-signup.md#storage-the-email-stand-in-id-user-decision-1a-issue-607)). Onboarding's `PhoneNumberOnboard` passcode carries its own pending number as `UserOtpData.PhoneNumberOnboard` (issue 607 rework, [User Onboarding](user-onboarding.md#pending-number-storage)). Two simultaneous first requests from one account can collide on `unique (user_id, otp_type)` inside `upsertUserOtp`. The loser gets `500 RepositoryError`, as onboarding already does today. In the phone change, both requests have passed the resend freeze, both are counted towards the daily cap and both have texted a passcode before the collision, so the loser's `500` comes after its passcode was texted and counted; that passcode does not work. The resend freeze is a read followed by a write, not a lock: a burst of simultaneous requests can all pass it, so within one resend window several passcodes can be texted, each to the request's own number (accepted, user decision, issue 607). The daily cap still holds for such a burst, because each request gets its own number from the counter (see step 5 below).

### PUT /user-management/user/phone-number

The steps run in this order (user decision, issue 607). The request never refuses a number another user holds: the response is the same `200`, and the conflict surfaces only at verify, after the passcode is proved (`409`, pending change deleted). For such a number the request only skips the text (step 6.3).

1. Validate `phoneNumber` with `PhoneNumberDomainValidator`. A failure is `400 ValidationError` (`/phoneNumber/phoneCountryCode`, `/phoneNumber/phoneNationalNumber`), before any read.
2. Read the person's own row with `userManagementRepository.getUserDetails(userID)` (`AuthedUser` carries only the `userID`). The types allow two cases that onboarding rules out (`PhoneVerified` always has a row and a number); each fails `500 UnexpectedError` with the same message as the profile read:
   - `None` → `User details not found for userID: [<userID>] or the user is archived`;
   - no phone number → `Phone number not found for userID: [<userID>]`.
3. **Own number:** the requested `phoneNumberE164` equals the row's current one → `400 ValidationError` with one `InvalidFieldError(FieldInfo("/phoneNumber"), "The phone number is already on this account", Seq(<e164>))`, like Organization Management's handover-to-self rule. Nothing else is read.
4. **Resend freeze:** read any pending change with `userOtpRepository.getUserOtpByUserID(userID, OtpType.PhoneNumberChange)`, then `timeProvider.instantNow`. If one exists, `instantNow.isBefore(createdAt + otpPhoneNumberChangeResendAtOffset)` and it is not nearly expired (`instantNow.isBefore(expiresAt − otpPhoneNumberChangeExpiryMargin)`, 30 s; user decision, issue 607), fail `429 TOO_MANY_REQUESTS_ERROR` with `ServiceError.TooManyRequestsError.OtpResendNotAllowedError(userID, OtpType.PhoneNumberChange, <createdAt + resendAtOffset>)`; nothing is counted, texted or written.
   - This holds for the same number and a different number alike.
   - **Nearly expired** (user decision, issue 607): a pending passcode with `otpPhoneNumberChangeExpiryMargin` (30 s) or less left counts as expired here, so the request carries on as an ordinary accepted request (counted towards the daily cap, wrong-try counter reset, new passcode). At exactly 30 s left it is let through; at 30 s and 1 ms left it is `429`. Milliseconds, against the row's own `expiresAt`. With the defaults (5 minutes expiry, 30 s resend timer) the exception never fires; it does when the expiry is configured shorter than resend timer + margin. The verify ignores the margin. Onboarding has the same rule ([User Onboarding](user-onboarding.md#passcode-timers)).
   - At exactly `createdAt + resendAtOffset` the freeze is over.
   - The client gets only the fixed `TooManyRequests` body (`code`, `message`); the `otpID` and the resend instant are only logged.
5. **Daily cap** (user decision, issue 607): at most `phone-number-change-request-max-attempts` (4) passcode requests per `phone-number-change-request-attempts-window` (24 hours), counted in `user_action_attempt` with `ActionAttemptType.PhoneNumberChangeRequest` (stored as text; no schema change).
   - `userActionAttemptRepository.getAndIncreaseUserActionAttempt(userID, PhoneNumberChangeRequest)` counts the request. It returns the counter as it was before this request, so `attempts` is this request's 1-based number in the window, and `createdAt` is when the window's first request was counted (the increment never moves `created_at`).
   - The count is one repository call, made atomic by a row lock ([sign in](user-signin.md) describes the mechanics), so simultaneous requests each get a distinct number and a parallel burst texts at most 4 passcodes in a window. What remains:
     - The window reset below is guarded too (user answer 2b, issue 607 end review; slice L1b, built; it was accepted as a gap at first): it takes effect only while the counter is still the one read (same `action_attempt_id`), and a losing request is counted in the new window, so exactly one request per window is number 1 ([Service: window reset](flow/05-service.md#window-reset)).
   - If `instantNow` is not before `createdAt + window`, the window is over: `userActionAttemptRepository.resetUserActionAttempt(actionAttemptID, userID, PhoneNumberChangeRequest)` with the counted row's id: one conditional `UPDATE` that starts the counter again with a new ID and a window starting now while it is still the counter read (it returns attempts 1 and stores 2, exactly as a first count does), so this request is number 1 of a new window starting now. If another request restarted it first, the repository counts this request in that new window and returns that row. At exactly `createdAt + window` the old window is over.
   - `attempts > 4` → `429 TOO_MANY_REQUESTS_ERROR` with `ServiceError.TooManyRequestsError.OtpRequestLimitReachedError(userID, OtpType.PhoneNumberChange, 4, <createdAt + window>)`; nothing is texted or written. The 4th request in a window is texted; the 5th is refused.
   - A refused request is still counted. That changes nothing, because the window is fixed from its first counted request. A request whose text then fails also counts (accepted, user decision, issue 607). Requests refused earlier (`400`, freeze `429`) are not counted.
   - A successful verify does not reset the cap.
6. Otherwise:
   1. `otpGenerator.generateOtp`.
   2. `userManagementRepository.isUniqueUserPhoneNumber(phoneNumberE164)`, read just before the text (user decision, issue 607: never pay for a text to a number that cannot be verified). If another non-archived user holds the number, the text is skipped. Everything else carries on unchanged: the pending change is stored, the counters are as for any request, and the response is the same `200` with the same timers. The verify then answers `409`, as for a number taken after the request. An archived user's number counts as free, and a number only pending for someone else is not in `user_details`, so it is free too. The person's own number never reaches this step (step 3).
   3. Text it with `twilioClient.sendOtpSms(phoneNumberE164, otp)`, only when the number is unique and `is-dev` is false. The send is retried with `Schedule.recurs(sendPhoneNumberChangeOtpMaxRetries) && Schedule.exponential(sendPhoneNumberChangeOtpRetryDelay)`.
   4. `userActionAttemptRepository.deleteUserActionAttempt(userID, PhoneNumberChangeVerifyOTP)`: the wrong-try counter is reset only after the text went out or was skipped (user answer 9b, issue 607, the 7a order). If the reset fails, the request is `500` after the text and nothing is stored.
   5. `userOtpRepository.upsertUserOtp(userID, OtpType.PhoneNumberChange, otp, ExpiresAt(instantNow + otpPhoneNumberChangeExpiresAtOffset), Some(UserOtpData.PhoneNumberChange(phoneNumber)))`.
   6. Return the new `otpID` with the full configured `otpExpiresInSeconds` (300) and `otpResendInSeconds` (30).

**Text first, then store.** A final send failure propagates `TwilioClient`'s `InternalServerError.UnexpectedError` (`500 INTERNAL_SERVER_ERROR`, as in onboarding), and nothing is stored; the request stays counted (the email flows' count take-back does not apply to the phone) and the wrong-try counter is untouched. Any earlier pending change stays as it was, with the tries it had left; its resend timer had already run out, so asking again texts a new passcode at once.

Onboarding's details step follows the same order since the issue 607 rework ([User Onboarding](user-onboarding.md#post-onboarddetails)). That way a failed text never leaves an unreceived passcode blocking the person for 30 seconds. If the store fails after a successful text, the request is `500` and the texted passcode does not work; asking again texts a new one.

### PUT /user-management/user/phone-number/verify

This mirrors `POST /onboard/verify/phone-number` ([User Onboarding](user-onboarding.md#post-onboardverifyphone-number)):

1. Validate `otpID` (`OtpID.either`) and `otp` (`Otp.either`). A failure is `400 ValidationError`.
2. `userOtpRepository.getUserOtp(otpID, userID, OtpType.PhoneNumberChange)`. If there is none → `401 UnauthorizedOtp` (`OtpVerificationFailedError`), with nothing deleted and nothing counted. This covers an unknown id, a replaced passcode, another account's id, another passcode type's id, and no change waiting.
3. `userActionAttemptRepository.getAndIncreaseUserActionAttempt(userID, PhoneNumberChangeVerifyOTP)`. Attempts above `otpVerifyAttemptsMaxRetries` (5) → `deleteUserOtp` and `401 UnauthorizedOtp`, without checking the code. The log states the attempt count and the max.
4. `expiresAt` before `instantNow` → `deleteUserOtp` and `401 UnauthorizedOtp`. At exactly `expiresAt` the passcode still works.

   **Passcode and counter deletes never fail the request (user decision, issue 607).** Every `deleteUserOtp` in this verify runs after the outcome is decided: the `401` in steps 3 and 4, the `409` below, and the success in step 6. The counter delete after a successful switch (step 6.4) is recovered the same way, logging `Failed to delete phone number change OTP attempts for userID: [<userID>]`. A failing delete is recovered with `.catchAllCause(cause => ZIO.logErrorCause("Failed to delete phone number change OTP for otpID: [<otpID>], userID: [<userID>]", cause))` ([Scala](../standards/scala.md), best-effort recovery) and the request still returns its decided result. The leftover passcode stays until it is replaced or expires.
5. A wrong code → `400 BadRequest` (`OtpVerifyError`). The dev code `123QWE` counts as correct when `is-dev` is on (`verifyOtpInDev`). Nothing is deleted, and the passcode still works.
6. A correct code:
   1. Take the number from `data` (`500` if it is missing; see storage above).
   2. `userManagementRepository.updateUserDetailsOptional(userID, phoneNumberOptUpdate = Some(phoneNumber))` (no onboard stage).
   3. `deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, userOtpRow.otpType)`.
   4. `deleteUserActionAttempt(userID, PhoneNumberChangeVerifyOTP)`.
   5. Return `204`.

**Number taken since the request.** The update hits `uq_user_details_phone_number`, and `updateUserDetailsOptional` returns `ConflictError.UniqueConstraintViolation` (`409`, `The phone number given already belongs to a different account`). The service then calls `deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, userOtpRow.otpType)`, logging and ignoring a delete failure, and fails with that same error. The old number stays.

The pending change is deleted because it can no longer succeed while the number is taken. Leaving it would make an early new request repeat a dead passcode id for up to 30 seconds. The wrong-try counter is left for the next new passcode to reset.

**One winner.** Two accounts verifying the same number at the same time both reach the `user_details` update. The unique constraint lets exactly one commit, and the other gets `409`. No application lock is needed.

**Not one transaction.** The phone update, the passcode delete and the counter delete are separate repository calls, as in onboarding.

- If the passcode delete or the counter delete fails after the number switched, it is logged and the request still succeeds. A leftover passcode can only switch to the same number again; a leftover counter is reset by the next passcode request.
- A verify that loses a race with a replacing request still switches to the number its passcode proved. The delete keyed by `otpID` never removes the newer passcode.

**Dev mode**: `user-management.is-dev` (`IS_DEV`) skips the text and also accepts `123QWE` at verify, as onboarding and forgot password do. It must stay off in production.

## Schema

The change is made in `V2025.05.27__init.sql` under the pre-release policy (no stored data to keep; databases are rebuilt):

- `user_otp` gains `data jsonb` (nullable), placed after `otp_type`: `otp_id, user_id, otp, otp_type, data, created_at, updated_at, expires_at`. It holds `UserOtpData` as jsoniter JSON with its case discriminator field (`{"type": "PhoneNumberChange", "phoneNumber": {...}}`), set explicitly in the codec (user decision, issue 607: every enum/ADT stored as JSON carries a `type` discriminator field). It is a small value read and written with its row and never queried on its own ([PostgreSQL](../standards/postgres.md#names-and-types)).
- No new table and no new constraint. The `user_phone_number_change` table, `RepositoryConfig.userPhoneNumberChangeTable` and both `user-phone-number-change-table` config keys from the first skeleton are removed.

## Repository

- **`UserOtpRow`** gains `data: Option[UserOtpData]` at its column position. `UserOtpQueries.frUserOtpFields` lists `data` in the same place. A named `userOtpDataCodec` (`JsonCodecMaker.make(CodecMakerConfig.withDiscriminatorFieldName(Some("type")))`) and `userOtpDataMeta` (through `jsonbMeta`) live in `UserOtpQueries`, with the Iron jsoniter import ([Codecs](flow/04-repository.md#codecs)). The test-only `getAllUserOtpDataJsonTesting` reads the stored `data` as text so the spec can pin the stored shape.
- **`UserOtpRepository.upsertUserOtp(userID, otpType, otp, expiresAt, data: Option[UserOtpData])`** gains an explicit `data` parameter with no default.
  - Sign up passes `Some(UserOtpData.EmailVerification(email))`, forgot password `Some(UserOtpData.ForgotPassword(email))` and onboarding `Some(UserOtpData.PhoneNumberOnboard(phoneNumber))` (issue 607 reworks).
  - Their strict mock expectations gain the same argument ([New column](../standards/postgres.md#checklists)).
- **Reads and deletes** (`getUserOtp`, `getUserOtpByUserID`, `getUserOtpByOtpID`, `deleteUserOtp`) keep their signatures; their rows carry `data`. `updateUserOtp` was removed when the forgot-password rework dropped its only caller ([User Forgot Password](user-forgot-password.md#post-forgotpassword)).
- **`UserManagementRepository.isUniqueUserPhoneNumber(phoneNumberE164: PhoneNumberE164): IO[ServiceError, Boolean]`**, with the query `UserManagementQueries.isUniqueUserPhoneNumber`: `SELECT NOT EXISTS (SELECT 1 FROM user_details WHERE phone_number_e164 = ? AND is_archived = false)`. It follows the `isUnique…` pattern (`isUniqueOrganizationSlug`, `isUniqueCustomerName`) and maps errors directly to `RepositoryError`. It is only an advisory read that decides whether to text; `uq_user_details_phone_number` still decides at verify.
- **`UserManagementRepository.updateUserDetailsOptional(userID, onboardStageOptUpdate: Option[OnboardStage] = None, fullNameOptUpdate = None, phoneNumberOptUpdate = None): IO[ServiceError, Unit]`** (committed separately before the service switch) serves the name change and the phone switch. It shares `UserManagementQueries.updateUserDetails` (now taking `onboardStageOptUpdate`; `onboard_stage` is set only when given) with onboarding's `updateUserDetails` through one private repository method, and keeps the `uq_user_details_phone_number` → `409` mapping. The query has no `RETURNING` (`.update.run.void`); for both methods a missing user is a silent no-op, like every other `Unit` update (user decision, issue 607).

## Archive (PUT /user-management/user/archive)

Product rules: epic [step 5, ask](../../pages/epics/09-user-management.md#5-user-asks-to-archive-their-account) and [step 6, verify](../../pages/epics/09-user-management.md#6-user-verifies-archiving-their-account). Archiving is permanent and sets `user_details.is_archived = true` after deleting all of the user's stored tokens (refresh and reset-password), so every session ends (user decision, issue 607). No membership is archived, and no passcode or counter is deleted; cleaning that up is a later epic. An archived account goes down exactly the paths of an account that does not exist, with no error handling of its own (user decision): every `user_details` read skips it.

**Schema** (`V2025.05.27__init.sql`, pre-release in-place edit; built in round A):

- `user_details` gains `is_archived boolean not null`, set by the application with no default, placed before `created_at`.
- `unique (email)` becomes `constraint uq_user_details_email unique (email)`. It stays global, so the email is reserved forever.
- `constraint uq_user_details_phone_number unique (phone_number_e164)` becomes `create unique index uq_user_details_phone_number on user_details (phone_number_e164) where is_archived = false`. The number is freed, and the name-based `409` mapping is unchanged, because Postgres reports the index name as the constraint.

**Reads (user decision: no `UserManagementRepository` select returns an archived user; built in round A):**

- `UserDetailsRow` gains `isArchived: Boolean` at its column position; `insertUserDetails` writes `false`, and `RepositoryArbitraries` always generates `false`.
- `getUserDetails`, `getUserDetailsByEmail`, `getUserDetailsByUserIDs` and the `updateUserDetails` `UPDATE` all add `is_archived = false`; an update of an archived user changes nothing, like one of a missing user. The partial unique index lets another account take an archived account's number.
- `UserManagementRepository.archiveUserDetails(userID): IO[ServiceError, Unit]` runs `UPDATE … SET is_archived = true, updated_at = … WHERE user_id = … AND is_archived = false` (a missing or already archived user: nothing changes).
- `insertUserDetails` maps `uq_user_details_email` to `ConflictError.UniqueConstraintViolation` ("The email given already belongs to a different account") through `catchUniqueConstraintViolation`.
- `getAllUserDetailsTesting` stays unfiltered.
- `AuthorizationQueries.getUserAccessRow` and `getOrganizationAccessRow` add `is_archived = false` on `user_details` and return no flag (user decision), so an archived user has no access row, exactly like a missing user. Its `user_details` column list for `insertUserOrganizationRowsTesting` gains `is_archived`.

**What an archived account gets afterwards** (round A; the actual codes, because nothing archived-specific was added):

- **Bearer routes:** the middleware is unchanged. With `@completedOnboardStage` or a role trait it finds no access row → `500 INTERNAL_SERVER_ERROR`, as for a missing user. Onboarding routes read nothing in the middleware and answer `500` from their own `getUserDetails` ([Authentication](../project/authentication.md#bearer-auth)).
- **Refresh:** the archive verify deleted all of the user's tokens, so a refresh with an old token gets the existing `401` ("Refresh token not found in database"). The refresh flow itself is unchanged and never reads `user_details`. An access token that is still valid gets `500` as above until it expires (15 minutes) ([User Token Management](user-token-management.md#archived-accounts-issue-607)).
- **Sign in:** like an unknown email, `401` with no attempt counted ([User Sign in](user-signin.md#archived-accounts-issue-607)).
- **Forgot password** (since the issue 607 recovery rework): the same reply as for every email, with a code stored but not emailed. A correct code for it gets the wrong-code `400` with nothing changed, and a reset token issued before the archive gets the missing-user `500` ([User Forgot Password](user-forgot-password.md#archived-users)).
- **Sign up:** the same reply as every email, and the code is emailed, because `getUserDetailsByEmail` does not return the archived user (user correction, issue 607 sign-up slice 3). A correct code hits the `uq_user_details_email` insert conflict and gets the same `400` as a wrong code; nothing is created ([User Sign up](user-signup.md#archived-users)).
- **Organization Management:** left out of every organization's user list and treated as a user outside the organization in role changes, removals and handovers; the memberships stay current in the table ([Organization Management](organization-management.md#account-archive-issue-607)).

**Passcode** (user decision, issue 607). A user-archive passcode is a `user_otp` row:

- `OtpType.UserArchive` with `data = None`, through the existing `UserOtpRepository` methods: one per account, replaced by `upsertUserOtp`, resend timer from `created_at`, deleted by `(otpID, userID, type)`.
- Wrong tries use `ActionAttemptType.UserArchiveVerifyOTP`.
- The passcode rules mirror the phone change exactly.

**Ask: `PUT /user-management/user/archive`**, in order, after the middleware (bearer, completed stage):

1. `organizationManagementRepository.getUserOrganizations(userID)` (existing: current memberships in active organizations). Any `Owner` role → `403 FORBIDDEN_ERROR` (`ForbiddenError.InvalidAction("archiveUserDetails", "User [<userID>] owns organizations [<organizationIDs>]; hand over ownership or archive them first")`); nothing is sent and nothing changes. This runs before the resend timer is considered. Verify checks it again the same way.
2. `userOtpRepository.getUserOtpByUserID(userID, OtpType.UserArchive)`. If one exists and `instantNow.isBefore(createdAt + otpUserArchiveResendAtOffset)`, fail `429 TOO_MANY_REQUESTS_ERROR` with `OtpResendNotAllowedError(userID, OtpType.UserArchive, <resend instant>)`, exactly as for the phone change (user decision, issue 607), but with no nearly-expired exception (user decision, issue 607: the margin is for the phone passcodes only); nothing is sent or written. The phone change's daily cap does not apply to the archive request (user decision, issue 607: the cap was asked for the phone change only).
3. Otherwise:
   1. `userManagementRepository.getUserDetails(userID)` for the email. `None` → the type-forced `500` (`User details not found for userID: [<userID>] or the user is archived`).
   2. `otpGenerator.generateOtp`.
   3. `emailClient.sendUserArchiveOtpEmail(email, otp)`, retried with `Schedule.recurs(sendUserArchiveOtpEmailMaxRetries) && Schedule.exponential(sendUserArchiveOtpEmailRetryDelay)`. A final failure fails the request (`500`), nothing is stored and the wrong-try counter is untouched, the same "send first, then store" rule as the phone change.
   4. `userActionAttemptRepository.deleteUserActionAttempt(userID, UserArchiveVerifyOTP)`: the wrong-try counter is reset only after the email went out (user answer 15a, issue 607, the same order as the phone flows). If the reset fails, the request is `500` after the email and nothing is stored.
   5. `userOtpRepository.upsertUserOtp(userID, OtpType.UserArchive, otp, ExpiresAt(instantNow + otpUserArchiveExpiresAtOffset), None)`.
   6. Return the new `otpID` with the full configured timers (45 / 30).

   The email is sent in dev mode too, as sign up and forgot password do.

**Verify: `PUT /user-management/user/archive/verify`**, in order, after the middleware:

1. Validate `otpID` and `otp` → `400 ValidationError`.
2. `userOtpRepository.getUserOtp(otpID, userID, OtpType.UserArchive)`; none → `401 UnauthorizedOtp`, nothing deleted, nothing counted.
3. `getAndIncreaseUserActionAttempt(userID, UserArchiveVerifyOTP)`; above `otpVerifyAttemptsMaxRetries` (5) → `deleteUserOtp` and `401 UnauthorizedOtp`, without checking the code.
4. `expiresAt` before `instantNow` → `deleteUserOtp` and `401 UnauthorizedOtp`. At exactly `expiresAt` the passcode still works.

   As in the phone change, a failed `deleteUserOtp` in steps 3 and 4 never changes the answer: it is logged and the `401` stands (user decision, issue 607).
5. A wrong code → `400 BadRequest`; nothing is deleted. The dev code `123QWE` is accepted when `is-dev` is on.
6. A correct code:
   1. `userManagementRepository.getUserDetails(userID)` for the email (`None` → type-forced `500`).
   2. `organizationManagementRepository.getUserOrganizations(userID)` again, unlocked (user decision, issue 607). Any `Owner` role → `403 FORBIDDEN_ERROR` (`ForbiddenError.InvalidAction("archiveUserDetails", …)`, as at the ask) and nothing changes. **On this `403` the passcode is kept** (EM decision, issue 607): the person may hand the organization over and verify again while the passcode still lives. The wrong-try count keeps this attempt, as every verify attempt is counted.
   3. `userTokenRepository.deleteAllUserTokens(userID)`: the existing method sign in, sign up and forgot password already use. It deletes all of the user's stored tokens, refresh and reset-password, so no session can be renewed (user decision, issue 607). Other users' tokens are kept. A `403` in step 2 deletes nothing.
   4. `userManagementRepository.archiveUserDetails(userID)`: sets only `is_archived = true` and `updated_at`.
   5. `emailClient.sendUserArchivedEmail(email)`, retried with `Schedule.recurs(sendUserArchivedEmailMaxRetries) && Schedule.exponential(sendUserArchivedEmailRetryDelay)`. It is **best-effort**: a final failure is logged (`catchAllCause`) and never fails the archive, like the welcome and password-change confirmation emails. A refused verify sends nothing.
   6. Return `204`.

   The archive passcode, the wrong-try counter, memberships and any other passcode are left as they are (user decision, issue 607). They cannot be used: every later request from the user gets the missing-user answer above.

**Two writes, no transaction across repositories.** Steps 6.3 (`UserTokenRepository`) and 6.4 (`UserManagementRepository`) are separate repository calls, keeping the repository-boundary rule (orchestrator's choice; the user may override). Tokens go first: if the archive then fails, the request is `500` and the user is signed out but not archived, and verifying again with the same passcode finishes the archive.

- **Accepted race** (user decision, issue 607): the ownership check in step 6.2 is an unlocked read. A handover to the person, or the person creating an organization, landing between steps 6.2 and 6.3 leaves an active organization owned by an archived account. It is to be detected by reports from another service in a later epic.
- **Refresh in flight** at the moment of archiving: a refresh that rotated its token just before step 6.3 has its new token deleted there. One that commits between steps 6.3 and 6.4 leaves a refresh token for the archived user. It can renew until it expires, but every access token it yields gets `500` ([User Token Management](user-token-management.md#archived-accounts-issue-607)).

**Emails.** Both templates follow `PasswordChangeConfirmationHTML.scala.html`: header, body, red notice box, footer with "Please do not reply directly to this email".

- **Passcode:** template `backend/gateway/core/src/main/twirl/UserArchiveOtpHTML.scala.html(otp: String)`, laid out like `ForgotPasswordHTML` with the code block. Subject `Mesazon account deletion code`. Copy: use this code to confirm deleting your Mesazon account; it expires shortly; if you did not ask for this, ignore it, or contact our support team (`https://www.mesazon.com/support`). Method `EmailClient.sendUserArchiveOtpEmail(email: Email, otp: Otp)`.
- **Notice:** template `backend/gateway/core/src/main/twirl/UserArchivedHTML.scala.html` (no parameters). Subject `Mesazon account deletion confirmation`. Copy, in the user's word "delete": you asked to delete your Mesazon account and it is done; if it was not you, contact our support team (`https://www.mesazon.com/support`); we are sorry to see you go. Method `EmailClient.sendUserArchivedEmail(email: Email)`.

**Config** (`user-management` block):

| Key | Default | Env override |
|---|---|---|
| `otp-user-archive-expires-at-offset` | `45 seconds` (expiry timer; kept when the phone passcodes moved to 5 minutes, user decision, issue 607: the email and archive passcode expiry is a separate future feature) | `USER_MANAGEMENT_OTP_USER_ARCHIVE_EXPIRES_AT_OFFSET` |
| `otp-user-archive-resend-at-offset` | `30 seconds` (resend timer, from issue) | `USER_MANAGEMENT_OTP_USER_ARCHIVE_RESEND_AT_OFFSET` |
| `send-user-archive-otp-email-max-retries` | `3` | `USER_MANAGEMENT_SEND_USER_ARCHIVE_OTP_EMAIL_MAX_RETRIES` |
| `send-user-archive-otp-email-retry-delay` | `100 milliseconds` | `USER_MANAGEMENT_SEND_USER_ARCHIVE_OTP_EMAIL_RETRY_DELAY` |
| `send-user-archived-email-max-retries` | `5` | `USER_MANAGEMENT_SEND_USER_ARCHIVED_EMAIL_MAX_RETRIES` |
| `send-user-archived-email-retry-delay` | `100 milliseconds` | `USER_MANAGEMENT_SEND_USER_ARCHIVED_EMAIL_RETRY_DELAY` |

The verify reuses `otp-verify-attempts-max-retries` (5) and `is-dev`. The notice-email defaults match the welcome email.

## Sign out and change password (issue 607)

Product rules: epic [step 7](../../pages/epics/09-user-management.md#7-user-signs-out) and [step 8](../../pages/epics/09-user-management.md#8-user-changes-their-password), rule 8 across the epic. User decisions, issue 607: 1a (sign-out only at `PhoneVerified`, in this service), 2a (a separate counter with sign in's numbers), 3a (wrong current password → `400 BAD_REQUEST_ERROR`), 4b (a new password equal to the current one is accepted), 5 (the person stays signed in with a new pair), 6a (the existing confirmation email, unchanged), 7a (the old access token works until it expires; no change to the shared auth check), 8a (change password deletes all stored tokens, then issues the new pair), and sign-out question 1a (the path). The rest is EM decisions, listed as such; the user may override them at the plan gate.

Neither operation changes middleware, a Smithy trait or mixin, `AuthState` or the schema. Both inherit the service's `@completedOnboardStage` and `@httpBearerAuth`, so the gates are exactly those in [Endpoints](#endpoints): `401` (missing, invalid or expired access token, or a refresh or reset-password token sent as Bearer), `403` (stage not completed), `500` (missing or archived user), all before the body is read.

### Contract

- **Sign out:** `PUT /user-management/user/sign-out`, `UserManagementUserSignOutPut`, bodiless, no output, `204`. Errors `[Unauthorized, Forbidden, InternalServerError]`. `sign-out` is a state-transition segment on the person, like `archive`: repeating it leaves the same state ([Resource paths](../standards/smithy.md#resource-paths); user answer 1a, issue 607).
- **Change password:** `PUT /user-management/user/password`, `UserManagementUserPasswordPut`, `200`. Errors `[BadRequest, ValidationError, Unauthorized, Forbidden, TooManyRequests, InternalServerError]`.
  - `UserManagementUserPasswordPutRequest { @required passwordOld: String, @required passwordNew: String }`. The shape holds two passwords, so each takes a role qualifier after the noun ([Smithy names](../standards/smithy.md#names)). They are the epic's "Password Old" and "Password New". The replaced value is `passwordOld`, not `passwordCurrent` (user correction, issue 607; [Smithy names](../standards/smithy.md#names)).
  - `UserManagementUserPasswordPutResponse { @required accessToken: String, @required accessTokenExpiresInSeconds: Long, @required refreshToken: String }`. It is its own shape, named for its operation, with the same members as `TokenRefreshPostResponse`.

### Domain, config and errors

- Domain request `UserManagementUserPasswordPutRequest(passwordOld: Password, passwordNew: Password)` in `UserManagement.scala`. No new newtype.
- `ActionAttemptType.PasswordChange`: the password-change tries counter, the flow's name like `SignIn`. Stored as text in `user_action_attempt.action_attempt_type`; no schema change.
- `ServiceError.BadRequestError.PasswordChangeInvalidCredentialsError(userID)`: a wrong current password. The existing `BadRequestError` branch of `HttpErrorHandler` answers `400 BAD_REQUEST_ERROR` with the fixed body.
- `ServiceError.TooManyRequestsError.PasswordChangeTooManyAttemptsError(userID, actionAttemptType, blockDurationSeconds)`: the block, shaped like `AuthenticationTooManySignInAttempts`. The existing branch answers `429 TOO_MANY_REQUESTS_ERROR`.
- No `HttpErrorHandler` change. Every message names the `userID`, never a password, a hash or the email.
- Config, block `user-management`. These are separate keys (EM decision): sign in's `authentication` keys and forgot password's email keys are not reused, so each flow keeps its own numbers and names ([Scala naming](../standards/scala.md#naming), flow names). The counter keys use sign in's lockout naming (`-attempts-max`, `-attempts-block-duration`), not the daily cap's `-attempts-window`, because the block restarts on every try (user decision, issue 607, slice 1). Every override is optional, so Terraform needs no change.

| Key | Default | Env override |
|---|---|---|
| `password-change-attempts-max` | `10` (counted tries before the block) | `USER_MANAGEMENT_PASSWORD_CHANGE_ATTEMPTS_MAX` |
| `password-change-attempts-block-duration` | `15 minutes` (after the last try) | `USER_MANAGEMENT_PASSWORD_CHANGE_ATTEMPTS_BLOCK_DURATION` |
| `send-password-change-confirmation-email-max-retries` | `5` | `USER_MANAGEMENT_SEND_PASSWORD_CHANGE_CONFIRMATION_EMAIL_MAX_RETRIES` |
| `send-password-change-confirmation-email-retry-delay` | `100 milliseconds` | `USER_MANAGEMENT_SEND_PASSWORD_CHANGE_CONFIRMATION_EMAIL_RETRY_DELAY` |

- `UserManagementService` gains the dependencies `PasswordService`, `JwtService` and `UserCredentialsRepository`, all already in `Main`'s graph (`ZLayer.derive`).
- Validator `validatedUserManagementUserPasswordPutRequest`. Both fields use `validateRequiredFieldSensitive(…, Password.either)`, so a rejected value is recorded as `<redacted>` ([Security: logging](../standards/security.md#logging)).

### PUT /user-management/user/sign-out

1. `authState.get`.
2. `userTokenRepository.deleteAllUserTokens(userID)`: the existing method used by sign in and the archive. It deletes every stored token of the user, the refresh token and any reset-password token.
3. `204`.

- Nothing else is read or written: no counter (sign in's or password change's), no passcode, no profile field, no membership, no email.
- Signing out again while the access token is still valid deletes nothing and answers `204` (epic scenario 3). There is no special branch.
- A failing delete → its `RepositoryError` (`500`).
- After it, `/token/refresh` with the old refresh token gets the existing `401` "Refresh token not found in database". A reset-password token from before gets the reset step's missing-row `500` ([User Forgot Password](user-forgot-password.md#post-forgotpasswordreset)). The access token keeps working until it expires (15 minutes), because access verification never reads `user_token` (user decision 7a; [User Token Management](user-token-management.md)).

### PUT /user-management/user/password

The checks run in the epic's order, form → block → current password. The counter mechanics are exactly those of sign in ([User Sign in](user-signin.md) step 4).

1. `authState.get`; validate. A failure → `400 ValidationError`, before any read; nothing is counted.
   - `passwordOld` is checked against the same password rules as `passwordNew`, as sign in checks its password (EM decision). Every stored password was set under these rules, so a value that breaks them can never be right. It gets the uncounted `400 VALIDATION_ERROR`, not the counted `400 BAD_REQUEST_ERROR`.
2. `userActionAttemptRepository.getAndIncreaseUserActionAttempt(userID, ActionAttemptType.PasswordChange)`: one atomic, row-locked call ([Security: concurrency](../standards/security.md#concurrency)). It returns the row as it was before this try (stored count one ahead), so `attempts` is this try's number and `updatedAt` is the previous try's time. Every try that passes the form is counted, including one made while blocked.
3. `timeProvider.instantNow`. If `attempts > passwordChangeAttemptsMax` (10) **and** `updatedAt + passwordChangeAttemptsBlockDuration` (15 minutes) is after `instantNow` → `429` `PasswordChangeTooManyAttemptsError`, with no password checked. Tries 1 to 10 reach the check, and the 11th is refused while the 10th is under 15 minutes old. At exactly `updatedAt + 15 minutes` the block has lapsed. Each try restarts the 15 minutes, so the block lapses only after 15 minutes with no tries. A lapsed block lets one try through; if it is wrong, the next try within 15 minutes is refused again, as in sign in.
4. `userCredentialsRepository.getUserCredentials(userID)`. `None` → `500 UnexpectedError("User credentials not found for userID: [<userID>]")`, still counted, as sign in does. Onboarding rules this out at `PhoneVerified`.
5. `passwordService.verifyPassword(passwordOld, passwordHash)`. `false` → `400` `PasswordChangeInvalidCredentialsError`. It is counted, and nothing else changes: the tokens are kept and the person stays signed in.
6. `userActionAttemptRepository.deleteUserActionAttempt(userID, ActionAttemptType.PasswordChange)`: the right password clears the count, right after it is verified, as in sign in. This is not best-effort: a failure is `500` with nothing changed and this try still counted.
7. `userManagementRepository.getUserDetails(userID)` for the email. `None` → the type-forced `500` `User details not found for userID: [<userID>] or the user is archived`.
8. `passwordService.hashPassword(passwordNew)`, before any write. A hashing failure (`PasswordServiceError`, `500`) changes nothing.
9. `userTokenRepository.deleteAllUserTokens(userID)`: ends the session and a reset in progress (decision 8a).
10. `userCredentialsRepository.updateUserCredentials(userID, passwordHash)`.
11. `jwtService.generateAccessToken(userID)`, `jwtService.generateRefreshToken(userID)`, then `userTokenRepository.upsertUserToken(tokenID = refreshJwt.tokenID, userID, TokenType.RefreshToken, refreshJwt.expiresAt)`. This is the same sequence as `UserSignInService`, written inline, with no shared helper.
12. `emailClient.sendPasswordChangeConfirmationEmail(email)`, retried with `Schedule.recurs(sendPasswordChangeConfirmationEmailMaxRetries) && Schedule.exponential(sendPasswordChangeConfirmationEmailRetryDelay)`. It is **best-effort**: a final failure is logged with `.catchAllCause(cause => ZIO.logErrorCause("Failed to send password change confirmation email for userID: [<userID>]", cause))` and never fails the request (decision 6a; the same template and subject as forgot password's reset).
13. `200` with `accessToken`, `accessTokenExpiresInSeconds` (`accessJwt.expiresIn.toSeconds`) and `refreshToken`.

- A new password equal to the current one takes the same path: hashed and saved again, a new session, the email sent (decision 4b). There is no comparison.
- Never touched: the sign-in counter (in either direction), any passcode, memberships, and the profile.
- **Not touched: a waiting forgot-password code** (product note A, issue 607). Epic rule 8 ends the reset-password token only, as at sign in, and says a waiting code still works. A forgot-password code that was emailed but not yet verified is stored under the email stand-in id, not the user's id, so neither step deletes it, exactly as sign in does not. Verifying it later still works within its 5 minutes: it issues a reset-password token and, as today, deletes all of the user's tokens, which ends the session this change or a later sign-in started ([User Forgot Password](user-forgot-password.md#post-forgotpasswordverify-otp)).
- No minimum response time and no constant-work dummy check. The caller is already that account's session holder, and the `429`, `400 VALIDATION_ERROR` and `400 BAD_REQUEST_ERROR` differ by status anyway, so the sign-in timing rule (credentials `401`s that must look alike) does not apply ([Security: timing](../standards/security.md#timing)).
- Only a holder of the account's access token can trigger this block, so unlike sign in's block it gives a stranger no way to lock the account.

### Writes without one transaction (EM decision)

Steps 9 to 11 are separate repository calls, because a feature's repository writes only its own tables ([Repository boundary](flow/04-repository.md#repository-boundary)). The archive verify does the same. **Tokens are deleted before the password changes**, so there is never a moment when the new password is set while an old, possibly stolen, refresh token still renews. Each partial failure answers `500`:

- **Step 9 fails:** nothing changed. The count is already cleared.
- **Step 10 fails:** the stored tokens are gone and the password is unchanged. The access token in hand still works, so the same request can be sent again.
- **Step 11 fails:** the password changed and no new session exists. The person signs in with the new password. A retry that sends the old password as the current one gets the counted `400`.
- **Step 12** never fails the request.

### Races (accepted, no lock; EM decision)

- **A refresh in flight** that read its token before step 9 and commits its rotation after step 9 leaves one renewable refresh token, as for sign in and the archive ([User Token Management](user-token-management.md)).
- **Two simultaneous correct changes:** both pass the check. The last `updateUserCredentials` decides the password. The other request's new refresh token may be deleted by the later step 9, so that client's next refresh gets `401` and it signs in again.
- **A sign-in, sign-out or password change racing another:** each deletes all stored tokens before issuing any, so at most the last one's session survives (single-session policy).
- **Simultaneous tries:** the counter is atomic, so each gets a distinct number and a parallel burst cannot push more than 10 through the check.

### Tests (written in the skeleton slice, all passing)

- **Unit** `unit/validation/service/UserManagementRequestValidatorSpec`: the password request round-trips; both fields breaking the rules accumulate two field errors, `passwordOld` and `passwordNew`, with the values recorded as `<redacted>`.
- **Integration:** none new. The existing `it/UserActionAttemptRepositorySpec` (the shared counter), `it/UserTokenRepositorySpec` (`deleteAllUserTokens`, `upsertUserToken`), `it/UserCredentialsRepositorySpec` (`updateUserCredentials`) and `it/EmailClientSpec` (the confirmation email) cover every call.
- **Functional** `fun/UserManagementServiceSpec`: the context gains `PasswordService`, `JwtService` and `UserCredentialsRepository` mocks and the four config fields at their `application.conf` values.
  - Sign out:
    - `deleteAllUserTokens` once, then `204`, with nothing else called;
    - a failing delete → `RepositoryError`.
  - Change password, successes:
    - the full call order above, with the email retried and then sent (`maxRetries + 1` calls);
    - a new password equal to the current one;
    - the last allowed try (returned attempts = max);
    - the block lapsed at exactly `updatedAt + 15 minutes`;
    - the email failing after every retry, still a success with the new pair.
  - Change password, failures:
    - blocked 1 ms before the lapse → `429` with no credentials read, even though the mock password would match;
    - wrong current password → `400` `PasswordChangeInvalidCredentialsError`, with no clear, hash, token or credentials write;
    - validation `400` with no counter call;
    - missing credentials → `500` after the count;
    - a failing `deleteAllUserTokens` → no credentials update;
    - a failing `updateUserCredentials` after the token delete → no token issued, no email;
    - a failing `upsertUserToken` → `500`, no email.
- **Acceptance** `it/UserManagementApiSpec`, with `GatewayClient` methods `userManagementUserSignOutPut` and `userManagementUserPasswordPut`. In operation order:
  - `PUT /user-management/user/sign-out`:
    - the user's refresh and reset-password rows are deleted and another user's are kept, with the profile, passcodes and counters unchanged and no email;
    - a user with no stored tokens → `204`;
    - signing out again with the same access token → `204`.
  - `PUT /user-management/user/password`, successes:
    - one test for the whole success: the stored hash verifies with the new password and not the old one, `updated_at` moves, the old refresh and reset-password rows are gone, exactly one new `RefreshToken` row exists whose id is the returned refresh token's `jti`, the returned access token belongs to the user, the response timer equals the configured access lifetime, the `PasswordChange` counter is deleted and one email is sent ([one scenario, one test](../project/acceptance-testing.md#assertions));
    - a new password equal to the current one;
    - the last allowed try (counter seeded at max);
    - the block lapsed (counter seeded above max, `updated_at` over 15 minutes ago);
    - a `SignIn` counter seeded over its limit neither blocks the change nor is touched.
  - `PUT /user-management/user/password`, rejections:
    - `400 BadRequest` for a wrong current password: counter stored at 2, hash and tokens unchanged, no email;
    - `429` with the right password while blocked: counted, hash and tokens unchanged, no email;
    - `400 ValidationError` for a new password that breaks the rules, and, as its own test, for an old one that does: no counter row, nothing changed.
  - The `"middleware"` section covers all eight endpoints in every gate. The not-onboarded and archived-user gates also seed the caller's refresh token and credentials and assert both are kept.
  - Not over HTTP:
    - The email failing ([Acceptance test gaps](../acceptance-test-gaps.md) entry 22).
    - The old refresh token refused after sign-out or a change. That is proven in two parts, as for the archive: the rows are deleted here, and `UserTokenRefreshApiSpec`'s revocation case answers `401` (entry 23).

## Rename (last slice, user decision, issue 607)

Done in slice 5: `UserDetailsRepository` → `UserManagementRepository` and `UserDetailsQueries` → `UserManagementQueries`, with every usage replaced. That covered:

- file names and layers;
- every injected parameter, context field and binding named after them (`userDetailsRepository` → `userManagementRepository`, `userDetailsQueries` → `userManagementQueries`);
- the integration spec named after the repository (`it/UserDetailsRepositorySpec` → `it/UserManagementRepositorySpec`);
- every `agent-docs/` mention.

It is a pure rename with no behaviour change. `UserDetailsRow`, the `user_details` table, `RepositoryConfig.userDetailsTable` and the method names (`getUserDetails`, `updateUserDetails`, …) keep their names. `UserOtpRepository`/`UserOtpQueries` are not part of the rename.

## Key files and config

- Smithy: `backend/gateway/core/src/main/smithy/UserManagementService.smithy`, `.../smithy/domain/UserManagement.smithy`
- Domain requests: `backend/domain/src/main/scala/io/mesazon/domain/gateway/UserManagement.scala` (`UserManagementUserPutRequest(fullName)`, `UserManagementUserPhoneNumberPutRequest(phoneNumber)`, `UserManagementUserPhoneNumberVerifyPutRequest(otpID, otp)`, `UserManagementUserArchiveVerifyPutRequest(otpID, otp)`, `UserManagementUserPasswordPutRequest(passwordOld, passwordNew)`); no new newtypes
- Shared domain additions:
  - `OtpType.PhoneNumberChange` and `OtpType.UserArchive`;
  - `ActionAttemptType.PhoneNumberChangeVerifyOTP`, `ActionAttemptType.PhoneNumberChangeRequest`, `ActionAttemptType.UserArchiveVerifyOTP` and `ActionAttemptType.PasswordChange`;
  - `ServiceError.TooManyRequestsError` (`OtpResendNotAllowedError`, `OtpRequestLimitReachedError`, `PasswordChangeTooManyAttemptsError`) for the `429`, and `ServiceError.BadRequestError.PasswordChangeInvalidCredentialsError` for a wrong old password;
  - `UserOtpData` (`backend/domain/src/main/scala/io/mesazon/domain/gateway/UserOtpData.scala`: `enum UserOtpData { case PhoneNumberChange(phoneNumber: PhoneNumber) }`).
- Validator: `validation/service/UserManagementRequestValidator.scala` (`validatedUserManagementUserPutRequest`, `validatedUserManagementUserPhoneNumberPutRequest`, `validatedUserManagementUserPhoneNumberVerifyPutRequest`, `validatedUserManagementUserArchiveVerifyPutRequest`, `validatedUserManagementUserPasswordPutRequest`; depends on `PhoneNumberDomainValidator`). The GET, the archive ask and sign-out have no input and no validator.
- Service: `service/UserManagementService.scala` (`.local`/`.observed`/`.live`), depending on `UserManagementConfig`, `AuthState`, `UserManagementRepository`, `UserOtpRepository`, `UserActionAttemptRepository`, `TwilioClient`, `TimeProvider`, `OtpGenerator` and `UserManagementRequestValidator`, plus `OrganizationManagementRepository` (the ownership check), `UserTokenRepository` (ending sessions) and `EmailClient` (the archive passcode and notice, and the password-change confirmation) from slice 4, and `UserCredentialsRepository`, `PasswordService` and `JwtService` for the password change. Emails: `clients/EmailClient.scala` with `twirl/UserArchiveOtpHTML.scala.html` and `twirl/UserArchivedHTML.scala.html`. It is wired in `Main.scala`, `HttpApp.externalSmithyRoutes` and the Smithy docs list.
- Config: `config/UserManagementConfig.scala`, block `user-management` in `gateway/core/src/main/resources/application.conf`:

| Key | Default | Env override |
|---|---|---|
| `is-dev` | `false` | `IS_DEV` |
| `otp-phone-number-change-expires-at-offset` | `5 minutes` (expiry timer) | `USER_MANAGEMENT_OTP_PHONE_NUMBER_CHANGE_EXPIRES_AT_OFFSET` |
| `otp-phone-number-change-resend-at-offset` | `30 seconds` (resend timer, from when the passcode was issued) | `USER_MANAGEMENT_OTP_PHONE_NUMBER_CHANGE_RESEND_AT_OFFSET` |
| `otp-phone-number-change-expiry-margin` | `30 seconds` (nearly expired: this much or less left; phone change only) | `USER_MANAGEMENT_OTP_PHONE_NUMBER_CHANGE_EXPIRY_MARGIN` |
| `send-phone-number-change-otp-max-retries` | `3` | `USER_MANAGEMENT_SEND_PHONE_NUMBER_CHANGE_OTP_MAX_RETRIES` |
| `send-phone-number-change-otp-retry-delay` | `100 milliseconds` | `USER_MANAGEMENT_SEND_PHONE_NUMBER_CHANGE_OTP_RETRY_DELAY` |
| `otp-verify-attempts-max-retries` | `5` | `USER_MANAGEMENT_OTP_VERIFY_ATTEMPTS_MAX_RETRIES` |
| `phone-number-change-request-max-attempts` | `4` (passcode requests per window) | `USER_MANAGEMENT_PHONE_NUMBER_CHANGE_REQUEST_MAX_ATTEMPTS` |
| `phone-number-change-request-attempts-window` | `24 hours` (from the window's first counted request) | `USER_MANAGEMENT_PHONE_NUMBER_CHANGE_REQUEST_ATTEMPTS_WINDOW` |

The archive keys and the four password-change keys (`password-change-attempts-max`, `password-change-attempts-block-duration`, `send-password-change-confirmation-email-max-retries`, `send-password-change-confirmation-email-retry-delay`) are listed in their own sections ([Archive](#archive-put-user-managementuserarchive), [Sign out and change password](#sign-out-and-change-password-issue-607)).

Every override is optional, so Terraform needs no change. The onboarding keys are separate: onboarding has its own `otp-phone-number-onboard-resend-at-offset` (30 s, counted forward from issue like this one) and its own daily limit keys and counter (`ActionAttemptType.PhoneNumberOnboardRequest`), so neither limit counts towards the other ([User Onboarding](user-onboarding.md#key-files)).

## Tests

Built for the profile, name and phone-change endpoints (slices 1–3), for archived accounts (slice 4, round A), for the archive endpoints (slice 4, round B) and for sign-out and the password change (branch `607-sign-out`, listed in [their own section](#tests-written-in-the-skeleton-slice-all-passing)). Each layer proves the rules listed.

- **Unit** `unit/validation/service/UserManagementRequestValidatorSpec.scala`: round-trip and accumulation for the name, phone-change and phone-verify validators (the archive verify validator is listed under round B). Phone edge cases stay in `PhoneNumberDomainValidatorSpec`.
- **Integration**
  - `it/UserOtpRepositorySpec.scala`: insert and read back a row with `data = Some(PhoneNumberChange(...))`, asserting the stored JSON text carries `"type": "PhoneNumberChange"`, and one with `None`; `upsertUserOtp` replacing a `PhoneNumberChange` row with a new `otpID`, `createdAt`, `expiresAt` and `data` (still one row); the existing cases updated for the new column.
  - `it/UserManagementRepositorySpec.scala`: `updateUserDetailsOptional` updates the full name, the phone number, and the onboard stage when one is given, each leaving the other fields unchanged and proving the value changed; leaves the onboard stage unchanged when none is given; changes nothing for a user that does not exist, as `updateUserDetails` also does (its own case); and maps a duplicate phone number to `UniqueConstraintViolation`, leaving both rows unchanged.
  - `it/UserManagementRepositorySpec.scala`, `isUniqueUserPhoneNumber`: `false` when a non-archived user holds the number (any onboard stage); `true` when no user holds it (another user with a different number is seeded) and when only an archived user holds it.
  - `it/UserActionAttemptRepositorySpec.scala`: the phone-change daily cap's counter, including the conditional `resetUserActionAttempt` cases of slice L1b ([User Sign up](user-signup.md#integration)); see [User Sign in](user-signin.md#tests) for what it proves (first and later returned values, a deleted counter starting again at 1, ten parallel attempts each getting a distinct number).
- **Functional** `fun/UserManagementServiceSpec.scala` (`withContext` style): every branch above, in call order. That includes:
  - the resend boundary (exactly `createdAt + 30s` texts a new passcode) and the expiry boundary (exactly `expiresAt` still works);
  - the nearly-expired exception inside the resend timer (exactly 30 s left texts a new passcode; 30 s and 1 ms left is `429`), with rows seeded with their own `createdAt`/`expiresAt` and the config copies at `application.conf` values (phone change 5 minutes, 30 s, 30 s; archive 45 s, 30 s);
  - an early request inside the resend window, for a different number, failing `429` with nothing texted or stored (the same check covers the same number);
  - the own-number `400` from the caller's row;
  - the daily cap: the 4th request in a window texted, the 5th refused `429` with nothing texted or stored, and a new count once the window is over (at exactly its end, one `resetUserActionAttempt` call);
  - window reset fix (slice L1b, built; [Service: window reset](flow/05-service.md#window-reset)): the new-window case passes the counted row's `actionAttemptID`; the lost-reset recount is inside the repository and proven by `it/UserActionAttemptRepositorySpec`;
  - the caller's row missing, or missing its phone number, giving `500` at the phone-change request;
  - a `RepositoryError` from `getUserDetails` at the phone-change request, texting and storing nothing;
  - a text retried then sent (`maxRetries + 1` calls), and a final text failure (nothing stored, the wrong-try counter untouched); a failing counter reset after the text (`500`, nothing stored); the reset sits after the send, before the store (user answer 9b); a failing counter delete after a successful switch (logged, still `204`);
  - dev mode skipping the text and accepting `123QWE`;
  - a number another user holds (`isUniqueUserPhoneNumber` false): `sendOtpSms` is never called, the pending change is still upserted and the response is the usual `200`; a unique number is texted as before. Every phone request that reaches `generateOtp` expects `isUniqueUserPhoneNumber` right after it, returning `true`: the successes (dev mode included, where it sits before `upsertUserOtp`), the final text failure and the failing store. A `RepositoryError` from `isUniqueUserPhoneNumber` propagates unchanged, with nothing texted, reset or stored;
  - a `RepositoryError` from `isUniqueUserPhoneNumber`, after `generateOtp`, failing the request with that error, texting, resetting and storing nothing;
  - the last allowed attempt (counter at max) succeeding;
  - a `PhoneNumberChange` passcode without data giving `500`;
  - the verify-time `409` deleting the passcode;
  - each passcode delete failing (too many tries, expired, verify-time `409`, after the switch), logged while the request keeps its `401`, `409` or success.

  `fun/UserSignUpServiceSpec`, `fun/UserForgotPasswordServiceSpec` and `fun/UserOnboardServiceSpec` gain only the `None` data argument in their `upsertUserOtp` expectations.
- **Acceptance** `it/UserManagementApiSpec.scala`, registered in `GatewayAcceptanceSpec`. The pending change is seeded through `userOtpQueries.insertUserOtp` with `data` and read back through `getAllUserOtpsTesting`. The endpoint sections follow operation order, then a `"middleware"` section with five gates on all six endpoints: missing token, invalid token, a stage from `OnboardStage.values diff completedStages`, missing user details, and an archived user (the same `500`).
  - Profile read: plain; with a pending change.
  - Name change: success; same name; `400` invalid name.
  - Phone request, successes:
    - first time;
    - after the resend timer, with a different number;
    - after expiry;
    - before the resend timer has run out, when the pending passcode is nearly expired (30 s or less left);
    - a number another account only has pending;
    - a number a different user holds (at `PhoneVerification`): the usual `200` body, the pending change stored and counted as for any number, both users' numbers kept. That no text is sent is not observable over HTTP; the functional spec proves it. The case calls only the request endpoint; the verify for that state is the verify-time `409` case below;
    - the 4th request in a 24-hour window;
    - a new count once 24 hours have passed since the window's first counted request.
  - Phone request, rejections: `400` malformed; `400` own number; `429` before the resend timer, with a different number (nothing changes); `429` the same way with the same number as the pending change; and, as a success, an onboarding counter (`PhoneNumberOnboardRequest`) seeded over its limit neither blocks the request (`200`) nor is touched, since the two daily limits are separate; `429` for the 5th request in a window (nothing texted or stored; the counter still counts it and the window start is kept).
  - Verify, successes: success; the last allowed attempt; a correct code with 30 s or less left (nearly expired) still switches the number.
  - Verify, rejections:
    - `400` wrong code; `400` validation;
    - `401` expired; `401` too many tries; `401` replaced or unknown id; `401` nothing pending; `401` another account's id; `401` the person's own passcode of another type;
    - `409` number taken since the request (old number kept, passcode deleted). It seeds the pending change for a number a different user holds, so it also stands for a number already taken when the change was asked for: the verify reads nothing that tells the two apart;
    - two accounts verifying the same number in parallel (exactly one `204` and one `409`).

  `UserSignUpApiSpec`, `UserForgotPasswordApiSpec` and `UserOnboardApiSpec` gain `data = None` wherever they build a `UserOtpRow`.
- **Archived accounts (slice 4, round A, built):**
  - **Integration:**
    - `it/UserManagementRepositorySpec`: an insert with an archived account's email → `UniqueConstraintViolation` with nothing stored; `updateUserDetails` and `updateUserDetailsOptional` change nothing for an archived user; another account takes an archived account's phone number; `archiveUserDetails` moves only the flag and the update time, and changes nothing for an already archived user; `getUserDetails`, `getUserDetailsByEmail` and `getUserDetailsByUserIDs` skip archived users.
    - `it/AuthorizationRepositorySpec`: `getUserAccess` and `getOrganizationAccess` return `None` for an archived user, even with a current membership.
  - **Functional:**
    - `fun/UserSignUpServiceSpec`: the archived-email look-alike, where the insert conflict gave a fake id. Replaced by the issue 607 sign-up rework: an archived user's email now gets a code like an email with no user, and a correct code gets the wrong-code `400` at the insert ([User Sign up](user-signup.md#tests)).
    - `fun/OrganizationManagementServiceSpec`: an archived member left out of the read; a role item naming one → `403`; a removal item naming one, or a user outside the organization, → `403` with no write; a handover to one → `403` before any write.
  - **Acceptance:**
    - Every bearer spec's middleware section has an archived-account gate next to its missing-user gate, with the same `500` on every endpoint: `CatalogueApiSpec`, `CatalogueFileApiSpec`, `CustomerBookApiSpec`, `CustomerBookFileApiSpec`, `OrganizationManagementApiSpec`, `OrganizationManagementFileApiSpec`, `UserOnboardApiSpec`, `UserManagementApiSpec`. The archived account is a full member (owner or an allowed role) of an active organization where the route needs one, so only the archive explains the refusal.
    - `UserSignInApiSpec`: archived account → `401`, no attempt counted, no token.
    - `UserForgotPasswordApiSpec` (replaced in forgot-password slice 8 of the issue 607 rework: an archived email now gets a stored, unsent code and a correct code gets the wrong-code `400`, and the middleware tests cover reset only; [User Forgot Password](user-forgot-password.md#archived-users)): was archived email → look-alike, nothing stored or sent; in its middleware section, a forgot-password passcode and a reset-password token issued before the archive both get `500` on verify-otp and reset, as for a missing user, with nothing changed (slice 7).
    - `UserSignUpApiSpec`: archived email → look-alike, no new row, nothing sent. Removed in the issue 607 sign-up rework (slice 1); its replacement cases (an archived user's email is emailed a code; a correct code gets the wrong-code `400`, no user written) come in sign-up slice 4 ([User Sign up](user-signup.md#tests)).
    - `OrganizationManagementApiSpec`: a removal list naming a user outside the organization, or one already removed, → `403` with nothing changed (slice 7); an archived member left out of the read; role change, removal and handover each `403`, with every membership unchanged.
    - Refresh after the archive is proven in two parts, not by a cross-feature chain: `UserManagementApiSpec`'s archive verify deletes all of the user's tokens, and `UserTokenRefreshApiSpec`'s existing "refresh token not found in database" case gets `401`. The end-to-end story (archive, then verify, then refresh → `401`) is a QA user story for a later epic ([Acceptance test gaps](../acceptance-test-gaps.md) entry 20; user decision, issue 607).
  - **Test data:** `arbUserDetailsRow` generates `isArchived = false`. An archived row is only ever an explicit `.copy(isArchived = true)`; otherwise every seeded user would randomly be archived.
- **Archive endpoints (slice 4, round B, built):**
  - **Unit** `unit/validation/service/UserManagementRequestValidatorSpec`: the archive verify request round-trips; an invalid OTP gives the `otp` field error.
  - **Integration** `it/EmailClientSpec`: `sendUserArchiveOtpEmail` and `sendUserArchivedEmail` each deliver one email to MailHog.
  - **Functional** `fun/UserManagementServiceSpec`:
    - ask: passcode issued with no organization owned (call order: ownership read, passcode read, clock, details, generate, email, counter reset, store; user answer 15a); the resend boundary at exactly `createdAt + 30s`; the passcode email retried then sent (`maxRetries + 1` calls); owner of an active organization `403` with nothing after the ownership read; early repeat inside the resend window `429`; missing user details `500`; final email failure (`500`, nothing stored, the wrong-try counter untouched).
    - verify: the archive call sequence (passcode read, counter, clock, details, ownership read, `deleteAllUserTokens`, archive, notice), deleting nothing else; the failure cases never call the token delete; the expiry boundary; the last allowed attempt; the dev code; the notice email failing after every retry (`maxRetries + 1` calls, still `204`); wrong `400` (nothing deleted); validation `400`; unknown id `401` (nothing counted or deleted); too many tries `401` (deleted, code not checked); expired `401` (deleted); owner at verify `403` (passcode kept, nothing archived); missing user details `500`; `archiveUserDetails` failing after `deleteAllUserTokens` succeeded → the same `RepositoryError`, no notice sent (the user is signed out but not archived, and verifying again finishes).
  - **Acceptance** `it/UserManagementApiSpec` (MailHog cleared and organization and token tables truncated before each test):
    - ask: success (one stored `UserArchive` passcode with `data = None`, 45 s apart from its creation, both timers, one email, user unchanged); after the resend timer (a new passcode and email, the wrong-try counter reset); allowed when the only owned organization is archived; `403` when owning an active organization, also inside the resend window (nothing stored, no email); `429` before the resend timer (no email, nothing changed); `429` before the resend timer even with 30 s or less left, since the archive has no nearly-expired exception.
    - verify: success (`is_archived` and `updated_at` set and all of this user's tokens deleted; the membership, other users' tokens, passcode and counter kept, the counter counting the try; one notice email); the last allowed attempt; `400` wrong code (passcode kept, try counted); `400` validation; `401` expired (deleted); `401` too many tries (deleted); `401` replaced or unknown id; `401` nothing waiting; `401` another user's archive passcode; `401` the user's own passcode of another type; `403` owning an active organization again (passcode and tokens kept, try counted, no email); wrong code and expired also keep the tokens.
    - phone change: verify switches to a number an archived user still holds (no `409`).
    - the middleware section covers all six endpoints in each gate.
- **Not covered at acceptance, by design**: that the text is actually sent, to which number, and that none is sent on an early request. As in onboarding, the acceptance suite does not read WireMock's journal. `fun/UserManagementServiceSpec` proves when the service sends, and `it/TwilioClientSpec` proves the request itself.

**Test data:**

- `GatewayArbitraries.arbPhoneNumber` draws from large per-region ranges, so two draws almost never match but are not guaranteed to differ. Any test that needs two numbers (or passcodes, names, onboard stages) to differ hand-writes two distinct fixed values, for example literal `PhoneNumber`s built with `PhoneRegion.assume`/`PhoneCountryCode.assume`/`PhoneNationalNumber.assume`/`PhoneNumberE164.assume` from valid CY/GB mobiles; they never draw until different (user decision, issue 607; [Acceptance testing](../project/acceptance-testing.md) hard-coded distinct values).
- `RepositoryArbitraries.arbUserOtpRow` must keep `data` consistent with `otpType`: `Some(PhoneNumberChange(...))` only for `PhoneNumberChange`, `Some(PhoneNumberOnboard(...))` only for onboarding's `PhoneNumberOnboard`, `None` otherwise.
