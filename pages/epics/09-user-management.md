---
title: User Management
---

# User Management

### Overview

Once someone has finished onboarding, they look after their own account: they read their profile, correct their full name, move to a new phone number after proving they own it, sign out, change their password by giving the current one, and archive the account, after proving they own its email, when they stop using the product.

**Status: steps 1 to 8 built for issue 607.** Today a person can read their profile, change their full name, change their phone number with a texted passcode, archive their account with an emailed passcode, sign out ([step 7](#7-user-signs-out)) and change their password by giving the current one ([step 8](#8-user-changes-their-password)). How an archived account is treated everywhere (rules 5 to 7 across the epic) and how signing out and changing the password end the session (rule 8) are built too.
### Related / Out of scope

- **Related** — [User Onboarding]({{ site.baseurl }}{% link epics/01-user-onboarding.md %}). The name and phone number are first set there, and the passcode rules used here are defined there. Onboarding's phone step works like the phone change here: the same two timers (5 minutes and 30 seconds), the same refusal of an early request, the same treatment of a nearly expired passcode, its own daily limit of 4 passcodes in 24 hours, counted separately from the one here, and the same refusal of another account's number only at verification.
- **Related** — [Organization Management]({{ site.baseurl }}{% link epics/08-organization-management.md %}). The organization's user list shows each person's name, so a changed name shows there too. An owner hands over ownership or archives the organization there before archiving their account here.
- **Related** — [Sign In]({{ site.baseurl }}{% link epics/03-sign-in.md %}) and [Forgot Password]({{ site.baseurl }}{% link epics/02-forgot-password.md %}). An archived account is treated there as if it never existed.
- **Related** — [Sign In]({{ site.baseurl }}{% link epics/03-sign-in.md %}). Signing in starts the account's one session and ends any other; signing out and changing the password here end the session the same way (rule 8 across the epic).
- **Related** — [Forgot Password]({{ site.baseurl }}{% link epics/02-forgot-password.md %}). Changing the password here uses the same password rules and the same confirmation email as its last step. Signing out and changing the password here stop a reset token already handed out there (rule 8 across the epic).
- **Out of scope** — Creating an account. Accounts come only from sign up and onboarding; this epic never creates one.
- **Out of scope** — Changing a forgotten password. That is [Forgot Password]({{ site.baseurl }}{% link epics/02-forgot-password.md %}).
- **Not built yet** — Cleaning up after an archived account. Archiving deletes the account's session-renewal and password-reset tokens but nothing else: its memberships, passcodes and counters are kept as they are. Any further cleanup is for a later epic.
- **Not built yet** — Raising the archive passcode from 45 seconds to 5 minutes, as the phone-change, sign-up and forgot-password passcodes now have. The archive passcode was left out of that change in issue 607 and stays at 45 seconds.
- **Not built yet** — Changing the email address. The email is how the person signs in, and it cannot be changed anywhere.
- **Not built yet** — A separate lookup of a waiting phone-change passcode after reloading the page, as onboarding has. Asking for the change again before the resend timer runs out is refused, unless the waiting passcode is nearly expired, so after a reload the person waits for the resend timer and asks again, which texts a new passcode within the daily limit.

### Requirements across the epic

#### Functional

1. Every request is about the signed-in person's own account. No request names another person.
2. The email address cannot be changed.
3. A phone number is unique: it is on at most one account at any moment. An archived account's number does not count. Onboarding follows the same rule: a number given there goes on the account only once it is verified. A number already on a different account is refused as a conflict when the change is verified in step 4. Asking for the change never reveals whether a number belongs to someone else. A number only waiting for verification is not on any account, so it does not count as taken: several people may ask for the same number, and whoever verifies first keeps it.
4. Changing the name or the phone number never changes the onboard stage. The person keeps full use of the product throughout, and their organizations and roles stay as they were.
5. An **archived** account is treated everywhere as if it never existed, and goes down exactly the same error paths as an account that does not exist. It cannot sign in or recover a password. Archiving ends every session: renewing one is refused as not signed in, and a session that is still valid gets a server error until it expires, within 15 minutes. It never appears in any list, including every organization's list of users. Archiving is permanent and cannot be undone. Apart from ending the sessions, it only marks the account archived: nothing else is deleted and nothing else is archived, so its organization memberships are kept as history.
6. An archived account's email stays taken forever, so it can never be used to sign up again. Its phone number becomes free for another account.
7. In every organization, an archived member is treated as someone outside the organization, although their membership is kept. They are left out of the organization's list of users. Changing their role is refused as not allowed. Removing them is refused as not allowed. Handing ownership to them is refused as not allowed.
8. Signing out ([step 7](#7-user-signs-out)) and changing the password ([step 8](#8-user-changes-their-password)) end the account's session the way signing in does: it can no longer be renewed, and a reset token already handed out by [Forgot Password]({{ site.baseurl }}{% link epics/02-forgot-password.md %}#2-user-verifies-the-reset-code) stops working too. As after signing in, a Forgot Password code that was emailed but not yet entered still works until it expires, and entering it ends the session again. A sign-in already in hand keeps working until it runs out, within 15 minutes; it cannot be stopped sooner. Changing the password then starts a new session at once; signing out starts none.

#### Non-functional

1. Every request needs a signed-in person who has finished onboarding (`PhoneVerified`). A missing, invalid, or expired access token is refused with the same `UNAUTHORIZED_ERROR` used everywhere else in the product.
2. Two kinds of passcode are used here: one texted to a new phone number (steps 3 and 4) and one emailed to verify archiving (steps 5 and 6). Both follow the onboarding rules. A one-time passcode (OTP) is six characters long. A phone-change passcode lasts 5 minutes; an archive passcode lasts 45 seconds. After 5 wrong tries in a row a passcode is refused like an expired passcode and deleted. The person is never told how many tries are left.
3. Every passcode comes with two countdowns, both set in configuration: the **expiry timer**, how long the passcode stays usable (5 minutes for the phone change, 45 seconds for archiving), and the **resend timer**, how long until a new request sends a new passcode (30 seconds).
4. A phone-change passcode with 30 seconds or less left is **nearly expired**: a new request treats it as expired, even before the resend timer has run out, but entering it in step 4 still works until it really expires. This applies to the phone change only, not to archiving.
5. If a passcode text or email cannot be sent, the request fails and the person is told.
6. No email is sent for a profile or phone change (see [gap 1](#1-nobody-is-told-when-the-phone-number-changes)), or for signing out. The emails in this epic are the archive passcode in [step 5](#5-user-asks-to-archive-their-account), the notice once the account is archived in [step 6](#6-user-verifies-archiving-their-account), and the password-change confirmation after a password change in [step 8](#8-user-changes-their-password).

### User flow

These are separate operations on the person's own account. Changing the phone number takes two steps, 3 and then 4, and archiving the account takes two steps, 5 and then 6.

1. [User Opens Their Profile](#1-user-opens-their-profile)
2. [User Changes Their Full Name](#2-user-changes-their-full-name)
3. [User Asks to Change Their Phone Number](#3-user-asks-to-change-their-phone-number)
4. [User Verifies the New Phone Number](#4-user-verifies-the-new-phone-number)
5. [User Asks to Archive Their Account](#5-user-asks-to-archive-their-account)
6. [User Verifies Archiving Their Account](#6-user-verifies-archiving-their-account)
7. [User Signs Out](#7-user-signs-out)
8. [User Changes Their Password](#8-user-changes-their-password)

### Prerequisites

The **profile** is the person's full name, email address and phone number.

A **pending phone change** is a new number the person has asked for but not yet verified with its passcode. Until it is verified, the account keeps its current number. A person has at most one pending phone change; a new request, once the resend timer has run out, replaces it.

A **pending archive request** is an archive the person has asked for but not yet verified with the emailed passcode. Until it is verified, the account is untouched. A person has at most one; a new request replaces it.

The onboard stages are explained in [User Onboarding]({{ site.baseurl }}{% link epics/01-user-onboarding.md %}#prerequisites). Only `PhoneVerified` can use this epic.

A **session** is what keeps a person signed in. An account has one at a time ([Sign In]({{ site.baseurl }}{% link epics/03-sign-in.md %})). It is a short-lived access token, which lasts up to 15 minutes and cannot be stopped early, and a refresh token that renews it.

One counter sits behind [step 8](#8-user-changes-their-password):

| **Counter** | **What it counts** |
| --- | --- |
| Password-change tries | How many times the current password has been tried when changing the password. Cleared the moment the current password is accepted. Separate from the sign-in attempts counter: neither counts towards the other. |

**PhoneNumber** — the phone number shape used by steps 1 and 3. Requests use the constraints below. In a response the same two fields are always present.

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Phone National Number | `String` | 1–255 characters, trimmed; must be a real number for its country | ✅ | The number without its country code |
| Phone Country Code | `String` | 1–255 characters, trimmed; must be a real country dialling code | ✅ | The country dialling code |

### 1. User Opens Their Profile

**Who can reach this step: a signed-in person at `PhoneVerified`.**

- The person opens their profile to see their current details, for example before editing them.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. Opens their profile | - Their full name, email and phone number are returned |
| 2. Has asked for a phone change that is not verified yet | - The current number is returned, not the pending one |
| 3. Has not finished onboarding | - Rejected |

#### Requirements

1. The profile shows the account's current details only. A pending phone change is never shown.

#### Request / Response / Outcome

**Request**

Request is empty. The person is identified by their session.

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Full Name | `String` | — | ✅ | The person's full name |
| Email | `String` | — | ✅ | The account email, used to sign in |
| Phone Number | `PhoneNumber` | — | ✅ | The account's current, verified phone number. See **PhoneNumber** above |

**Outcome**

Nothing changes. This step only reads.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Onboarding is not finished |
| 500 | `INTERNAL_SERVER_ERROR` | - Unexpected error |

### 2. User Changes Their Full Name

**Who can reach this step: a signed-in person at `PhoneVerified`.**

- The person corrects or replaces their full name.
- The phone number is not part of this step; it has its own steps, 3 and 4.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. Changes their name | - The new name is saved and shows everywhere their name appears from then on |
| 2. Sends an empty or too-long name | - Rejected and nothing is saved |
| 3. Sends the name they already have | - Accepted; nothing changes |
| 4. Has not finished onboarding | - Rejected |

#### Requirements

1. The name follows the same rule as in onboarding and replaces the stored name.
2. Nothing else changes: the email, the phone number, a pending phone change and the onboard stage stay as they were.

#### Request / Response / Outcome

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Full Name | `String` | 1–255 characters, trimmed | ✅ | The new full name |

**Response**

Response is empty.

**Outcome**

- The person's full name is the new one.
- On any refusal nothing changes.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - Form validation error - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Onboarding is not finished |
| 500 | `INTERNAL_SERVER_ERROR` | - Unexpected error |

### 3. User Asks to Change Their Phone Number

**Who can reach this step: a signed-in person at `PhoneVerified`.**

- The person enters a new phone number, and we text a passcode to it.
- The reply carries the expiry timer and the resend timer, so the app can count both down.
- They go on to [verify the new number](#4-user-verifies-the-new-phone-number). Until then their current number stays on the account.
- Once the resend timer has run out, or the waiting passcode is nearly expired, asking again, for the same number or a different one, texts a new passcode. Asking earlier is refused as too many requests.
- A person can ask for at most 4 passcodes in 24 hours.
- The request never says whether the number belongs to someone else. For a number on another account no text is sent, and the change is refused only when verified in step 4.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. Asks for a number no other account has | - A passcode is texted to the new number - The reply gives both timers - The current number stays until the change is verified |
| 2. Asks again, for the same number or a different one, once the resend timer has run out, including after the passcode expired | - A new passcode is texted to the number now asked for, with fresh timers - The earlier passcode stops working - The wrong-try count starts over |
| 3. Asks again, for the same number or a different one, before the resend timer has run out, while the waiting passcode has more than 30 seconds left | - Rejected as too many requests - Nothing sent and nothing changes: the pending number and its passcode stay as they were - The number is still checked first: a malformed number or the account's current number is refused exactly as in scenario 5 |
| 4. Asks for a number that belongs to a different account | - Accepted as in scenario 1, with the same reply, but no text is sent - The reply never reveals that the number belongs to someone else - The change is refused when verified (step 4, scenario 6) |
| 5. Asks for the number already on their own account | - Rejected - Nothing sent and nothing changes |
| 6. The passcode text cannot be sent | - The request fails and the person is told - It still counts towards the daily limit (scenario 9) |
| 7. Has not finished onboarding | - Rejected |
| 8. Asks for a number that another account is only waiting to verify | - Accepted as in scenario 1; the number is not taken yet - Whoever verifies first keeps it; the other is refused at verification (step 4, scenario 6) |
| 9. Asks for a passcode a fifth time within 24 hours of the first counted request | - Rejected as too many requests - Nothing sent and nothing changes - A request counts once it gets past the number and resend-timer checks, even if the text then fails to send - Requests refused for a malformed number, their own number, or asking before the resend timer ended do not count - Verifying a change does not reset the count |
| 10. Asks again before the resend timer has run out, but the waiting passcode is nearly expired (30 seconds or less left) | - Treated as if the passcode had expired: accepted as in scenario 2 |

#### Requirements

1. The new number is checked like an onboarding number. It must be real for its country and must not be the account's current number.
2. The request does not refuse a number that belongs to a different account, so it never reveals whether a number is someone else's; that refusal happens only at verification, in step 4. For such a number the request is answered as usual but no text is sent.
3. Asking for a change never changes the account's number. Only a correct passcode in step 4 does.
4. Once the resend timer has run out, a request texts a brand-new passcode and replaces any pending change.
5. Before the resend timer has run out, a request is refused as too many requests, for the same number or a different one. Nothing is sent and nothing changes. The one exception is a waiting passcode that is nearly expired (30 seconds or less left): it is treated as expired, and the request is accepted.
6. A person can ask for at most 4 passcodes in 24 hours. Every request that gets past the number and resend-timer checks counts, even if the text then fails to send. Requests refused earlier, for a malformed number, their own number, or asking before the resend timer ended, do not count. The 24 hours start with the first counted request; once they are over, the next counted request starts a new 24 hours. A fifth counted request within the 24 hours is refused as too many requests, and nothing is sent or changed. Verifying a change does not reset the count.
7. The checks run in this order: a malformed number, then the account's current number, then the resend timer, then the daily limit. So a number refused under requirement 1 gets that refusal even when asked for early or over the limit.
8. Requests sent at the very same moment are not always held back: a burst can text more than one passcode within one resend window, though never more than the daily limit allows. This is accepted for issue 607.

#### Request / Response / Outcome

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Phone Number | `PhoneNumber` | Must not be the account's current number | ✅ | The new number to text the passcode to. See **PhoneNumber** above |

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| OTP ID | `UUID` | Canonical 36-character form | ✅ | Identifies the newly texted passcode on the pending number. Sent back together with the passcode in step 4. |
| OTP Expires In Seconds | `Long` | Whole seconds | ✅ | The expiry timer: how long the passcode stays usable. |
| OTP Resend In Seconds | `Long` | Whole seconds | ✅ | The resend timer: how long until a new request texts a new passcode, for the same number or a different one. |

**Outcome**

- Once the resend timer has run out, or the waiting passcode is nearly expired: the person has one pending phone change and a newly texted passcode on the asked-for number; any earlier passcode no longer works.
- Before the resend timer has run out, while the waiting passcode has more than 30 seconds left: the request is refused; nothing is sent and nothing changes, and the pending number and its passcode stay as they were.
- Over the daily limit: the request is refused; nothing is sent and nothing changes.
- Their current number, name and onboard stage are unchanged.
- The account's own current number is refused; nothing changes and nothing is sent.
- A number on another account gets the same reply and a pending change, but no text is sent; it is refused when the change is verified in step 4.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - Form validation error - The number is the account's current number - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Onboarding is not finished |
| 429 | `TOO_MANY_REQUESTS_ERROR` | - Asked again before the resend timer ended, while the waiting passcode had more than 30 seconds left - Asked for a passcode a fifth time within 24 hours of the first counted request |
| 500 | `INTERNAL_SERVER_ERROR` | - Unexpected error |

### 4. User Verifies the New Phone Number

**Who can reach this step: a signed-in person at `PhoneVerified`.**

- The person enters the passcode texted to their new number.
- On success the new number replaces the old one on the account.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. Enters the correct passcode | - The new number replaces the old one - The passcode cannot be used again |
| 2. Enters a wrong passcode, under the limit | - Plain rejection - The passcode still works and the old number stays |
| 3. Enters an expired passcode | - Rejected - The passcode is deleted and the old number stays; a new one means asking again in step 3 |
| 4. Tries again after 5 wrong tries in a row | - Rejected like an expired passcode, and the passcode is deleted - A new one means asking again in step 3 |
| 5. Sends a passcode id we hold no record of, including an earlier passcode replaced by a newer request, or has no phone change waiting | - Rejected like an expired passcode; nothing deleted |
| 6. Enters the correct passcode, but the new number belongs to a different account, whether it already did when they asked or was taken since | - Rejected as a conflict - The pending change is deleted - The old number stays |
| 7. Has not finished onboarding | - Rejected |
| 8. Enters the correct passcode with 30 seconds or less left | - Accepted as in scenario 1; a nearly expired passcode still works until it really expires |

#### Requirements

1. Only the correct passcode switches the number. Every other outcome leaves the current number on the account.
2. A wrong passcode gets its own answer. An expired passcode, too many wrong tries, an unknown id, or no change waiting all get the expired answer.
3. This is where a number on a different account is refused, after a correct passcode. Step 3 never reveals whether a number belongs to someone else, so this is the only check, and a verified number never belongs to two accounts.
4. The onboard stage stays `PhoneVerified` throughout.

#### Request / Response / Outcome

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| OTP ID | `UUID` | Canonical 36-character form | ✅ | The passcode id returned by step 3. |
| OTP | `String` | Exactly 6 characters, uppercase letters and digits only | ✅ | The passcode from the text message. |

**Response**

Response is empty.

**Outcome**

- The account's phone number is the new one, and the old number is no longer on the account.
- A wrong passcode changes nothing. An expired passcode, or a try after 5 wrong ones, deletes it and the old number stays.
- An unknown passcode id or no change waiting leaves the old number on the account.
- A number on a different account deletes the pending change and leaves the old number on the account.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - Form validation error - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 400 | `BAD_REQUEST_ERROR` | - OTP was wrong |
| 401 | `UNAUTHORIZED_OTP_ERROR` | - Expired or unrecognised passcode, too many wrong tries, or no phone change waiting |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Onboarding is not finished |
| 409 | `CONFLICT_ERROR` | - The new number belongs to a different account |
| 500 | `INTERNAL_SERVER_ERROR` | - Unexpected error |

### 5. User Asks to Archive Their Account

**Who can reach this step: a signed-in person at `PhoneVerified` who does not own any active organization.**

- The person asks to close their own account when they stop using the product. Nobody else can archive it.
- We email a passcode to the account's email address. The reply carries the expiry timer and the resend timer.
- They go on to [verify archiving](#6-user-verifies-archiving-their-account). Until then nothing about the account changes.
- An owner first hands over ownership or archives each organization they own, in [Organization Management]({{ site.baseurl }}{% link epics/08-organization-management.md %}).

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. Asks to archive, owning no active organization | - A passcode is emailed to the account's email address - The reply gives both timers - Nothing else changes |
| 2. Asks again once the resend timer has run out, including after the passcode expired | - A new passcode is emailed, with fresh timers - The earlier passcode stops working - The wrong-try count starts over |
| 3. Asks again before the resend timer has run out | - Rejected as too many requests - Nothing sent and nothing changes: the waiting passcode stays as it was - The ownership check below still comes first |
| 4. Owns at least one active organization | - Refused as not allowed - Nothing sent and nothing changes - They must hand over ownership or archive that organization first |
| 5. Owned organizations only in the past, all now handed over or archived | - Allowed as in scenario 1 |
| 6. The passcode email cannot be sent | - The request fails and the person is told |
| 7. Has not finished onboarding | - Rejected |

#### Requirements

1. Only the person can ask to archive their own account, and only once onboarding is finished.
2. Asking is refused while the person owns any active organization. This is checked before the resend timer is considered.
3. Asking never archives anything. Only a correct passcode in step 6 does.
4. Once the resend timer has run out, a request emails a brand-new passcode and the earlier one stops working. Before that, a request is refused as too many requests; nothing is sent and nothing changes. Unlike the phone change, there is no daily limit on archive passcodes.
5. The passcode email uses its own template, in the same style as our other emails.

#### Request / Response / Outcome

**Request**

Request is empty. The person is identified by their session.

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| OTP ID | `UUID` | Canonical 36-character form | ✅ | Identifies the newly emailed passcode waiting in the person's inbox. Sent back together with the passcode in step 6. |
| OTP Expires In Seconds | `Long` | Whole seconds | ✅ | The expiry timer: how long the passcode stays usable. |
| OTP Resend In Seconds | `Long` | Whole seconds | ✅ | The resend timer: how long until a new request emails a new passcode. |

**Outcome**

- Once the resend timer has run out: a newly emailed passcode is waiting; any earlier one no longer works.
- Before the resend timer has run out: the request is refused; nothing is sent and nothing changes, and the waiting passcode stays as it was.
- The account itself is unchanged.
- On any refusal nothing changes and nothing is sent.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Onboarding is not finished - The person owns at least one active organization |
| 429 | `TOO_MANY_REQUESTS_ERROR` | - Asked again before the resend timer ended |
| 500 | `INTERNAL_SERVER_ERROR` | - Unexpected error |

### 6. User Verifies Archiving Their Account

**Who can reach this step: a signed-in person at `PhoneVerified` who does not own any active organization.**

- The person enters the passcode from the email.
- On success the account is archived for good.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. Enters the correct passcode, owning no active organization | - Every session ends: renewing one is refused as not signed in, and a session that is still valid gets a server error until it expires, within 15 minutes - The account is marked archived for good - Its password-reset tokens are deleted too - Nothing else is deleted: organization memberships, passcodes and counters stay as they are - The person no longer appears in any organization's list of users - A notice is emailed to the account's email address |
| 2. Enters a wrong passcode, under the limit | - Plain rejection - The passcode still works and nothing changes |
| 3. Enters an expired passcode | - Rejected - The passcode is deleted and nothing changes; a new one means asking again in step 5 |
| 4. Tries again after 5 wrong tries in a row | - Rejected like an expired passcode, and the passcode is deleted - A new one means asking again in step 5 |
| 5. Sends a passcode id we hold no record of, including an earlier passcode replaced by a newer request, or has no archive request waiting | - Rejected like an expired passcode; nothing deleted |
| 6. By the time they verify, they own an active organization again, for example ownership was handed to them | - Refused as not allowed and nothing changes |
| 7. The notice email cannot be sent | - The account is still archived; the failed email never makes the request fail |
| 8. Uses a session from before archiving | - Renewing it is refused as not signed in, like any signed-out session - Until it expires, within 15 minutes, every request with it gets a server error, as for an account that does not exist |
| 9. Tries to sign in, or to recover the password, after archiving | - Answered exactly as for an email with no account; nothing is sent - A correct forgot-password code for the archived email, even one asked for before archiving, is rejected like a wrong code, and nothing changes - A reset token issued before archiving fails with a server error, as for an account that does not exist, and nothing changes |
| 10. Anyone signs up with the archived email | - A passcode is emailed as for a new email - Entering it correctly is rejected like a wrong passcode, and no account is created ([User Onboarding]({{ site.baseurl }}{% link epics/01-user-onboarding.md %}#2-user-verifies-email), step 2) |
| 11. Another account asks for the archived account's phone number | - Allowed; the number is free |
| 12. Had a phone change waiting | - It is kept, but can no longer be verified, because every request on the account is refused |
| 13. Wants the account back | - Not possible. Archiving cannot be undone |
| 14. Someone lists the users of an organization the archived person belonged to | - The archived person is not listed, although their membership is kept |
| 15. Has not finished onboarding | - Rejected |

#### Requirements

1. Only the correct passcode archives the account. Every other outcome leaves it exactly as it was.
2. A wrong passcode gets its own answer. An expired passcode, too many wrong tries, an unknown id, or no archive request waiting all get the expired answer.
3. The ownership rule is checked again here. In the rare case that ownership of an active organization is handed to the person, or they create one, at the very moment the archive goes through, the account can still end up archived while owning it. This is accepted for issue 607; reports in a later epic are to catch it.
4. Archiving marks the account archived, for good, and first deletes all of the account's tokens, both those that renew its sessions and its password-reset tokens. So every session ends: renewing is refused as not signed in, and a session that is still valid gets a server error until it expires, within 15 minutes. Nothing else is deleted and nothing else is archived: organization memberships stay, and passcodes and counters are kept. If the ownership check refuses the archive, nothing is deleted. Any further cleanup is for a later epic.
5. From then on the account is treated as if it never existed, as in the rules across the epic. Renewing a session is refused as not signed in, and a session that is still valid gets a server error, as for an account that does not exist, until it expires. Signing in is refused exactly as for an email with no account, and forgot password gives its usual answer with nothing emailed. Sign up emails a passcode to the archived email as for a new email, but its correct passcode is rejected like a wrong one and no account is created. A correct forgot-password code for the archived email is rejected like a wrong code, and a reset token issued before archiving fails with a server error; nothing changes. In every organization the person is treated as someone outside it (rule 7 across the epic). Its email stays taken forever; its phone number is freed.
6. After archiving we email a notice to the account's email address, in the same style as our other emails. It says the person asked to delete their account, that if it was not them they should contact our support team, and that we are sorry to see them go. Like the welcome and password-change emails, it is attempted and never makes the request fail.

#### Request / Response / Outcome

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| OTP ID | `UUID` | Canonical 36-character form | ✅ | The passcode id returned by step 5. |
| OTP | `String` | Exactly 6 characters, uppercase letters and digits only | ✅ | The passcode from the email. |

**Response**

Response is empty.

**Outcome**

- The account is marked archived for good, and every session on it has ended: renewing is refused as not signed in, and a session that is still valid gets a server error until it expires, within 15 minutes.
- Their organization memberships are kept, but they no longer appear in any organization's list of users.
- Its password-reset tokens are deleted. Nothing else is deleted: passcodes and counters are kept.
- Their email can never be used again; their phone number can be used by another account.
- They receive the archive notice by email, if it could be sent.
- A wrong passcode changes nothing. An expired passcode, or a try after 5 wrong ones, deletes it and the account stays as it was.
- An unknown passcode id, no archive request waiting, or owning an active organization leaves the account as it was.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - Form validation error - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 400 | `BAD_REQUEST_ERROR` | - OTP was wrong |
| 401 | `UNAUTHORIZED_OTP_ERROR` | - Expired or unrecognised passcode, too many wrong tries, or no archive request waiting |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Onboarding is not finished - The person owns at least one active organization |
| 500 | `INTERNAL_SERVER_ERROR` | - Unexpected error |

### 7. User Signs Out

**Who can reach this step: a signed-in person at `PhoneVerified`.**

- The person chooses to sign out, and their session ends.
- The app then forgets its tokens and returns to the sign-in page.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. Signs out | - The session ends: renewing it is refused as not signed in - A Forgot Password reset token stops working too - Nothing else changes |
| 2. Uses the sign-in they had in hand after signing out | - It keeps working until it runs out, within 15 minutes; renewing it is refused |
| 3. Signs out again before that sign-in runs out, for example after the reply to the first sign-out was lost | - Accepted; there is no session left to end |
| 4. Has not finished onboarding | - Rejected |

#### Requirements

1. Signing out ends the account's session as in rule 8 across the epic. It starts no new one.
2. Nothing else changes: the profile, a pending phone change or archive request, and organization memberships stay as they were. No email is sent.

#### Request / Response / Outcome

**Request**

Request is empty. The person is identified by their session.

**Response**

Response is empty.

**Outcome**

- The session can no longer be renewed, and a Forgot Password reset token no longer works.
- A sign-in already in hand keeps working until it runs out, within 15 minutes.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Onboarding is not finished |
| 500 | `INTERNAL_SERVER_ERROR` | - Unexpected error |

### 8. User Changes Their Password

**Who can reach this step: a signed-in person at `PhoneVerified`.**

- The person types their current password and a new one.
- The new password replaces the old one, and they stay signed in with a new session.
- We email them that their password changed, and to contact support straight away if it was not them.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. Gives the right current password and a new password that meets the rules | - The new password replaces the old one - The old session ends and a Forgot Password reset token stops working - A new session comes back, so they stay signed in - The password-tries count is cleared - The password-change confirmation email is sent |
| 2. Gives a wrong current password, not blocked | - Rejected as a wrong current password - The try is counted - Nothing else changes, and they stay signed in |
| 3. Tries again after 10 counted tries, the last less than 15 minutes ago | - Rejected as too many requests, even with the right current password - The try is counted and the 15 minutes start again - Nothing else changes |
| 4. Tries once 15 minutes have passed with no tries | - Handled as scenario 1 or 2 |
| 5. Gives a current or new password that breaks the password rules | - Rejected with what is wrong - Not counted, and nothing changes |
| 6. Gives a new password equal to the current one | - Accepted as in scenario 1: the password is saved again, a new session comes back and the email is sent |
| 7. The confirmation email cannot be sent | - The change still stands and the new session still comes back |
| 8. Uses the old sign-in after the change | - It keeps working until it runs out, within 15 minutes; renewing it is refused |
| 9. Has not finished onboarding | - Rejected |

#### Requirements

1. The new password follows the same rules as every other password on the account.
2. The current password must be right. A wrong one is counted and rejected, and the person stays signed in. One that breaks the password rules can never be right, so it is refused as a form error instead and not counted.
3. After 10 counted tries, the next try is refused, even with the right current password, until 15 minutes pass with no tries at all. Every try, including one while blocked, counts and starts the 15 minutes again. A right current password clears the count. These are the same numbers as sign in, on a separate counter.
4. The checks run in this order: the form, then the block, then the current password. A form error is not counted.
5. A successful change ends the session as in rule 8 across the epic, then starts a new one and hands it back.
6. A new password equal to the current one is accepted like any other.
7. After a change we email the account's address the same password-change confirmation that [Forgot Password]({{ site.baseurl }}{% link epics/02-forgot-password.md %}#3-user-sets-a-new-password) sends: the password was changed and, if it was not them, they should contact our support team immediately. It is attempted and never makes the request fail.

#### Request / Response / Outcome

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Password Old | `String` | At least 1 lowercase letter, 1 uppercase letter, 1 digit and 1 special character `@$!%#*^,?)(&._-`; length 8–72; no other characters allowed | ✅ | The account's current password |
| Password New | `String` | At least 1 lowercase letter, 1 uppercase letter, 1 digit and 1 special character `@$!%#*^,?)(&._-`; length 8–72; no other characters allowed | ✅ | The password to use from now on |

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Access Token | `String` | JWT | ✅ | Signs the person in for ordinary requests, replacing the one they had. |
| Access Token Expires In Seconds | `Long` | Whole seconds | ✅ | How long the new access token stays usable. |
| Refresh Token | `String` | JWT | ✅ | Used to get a new access token once the current one runs out, replacing the one they had. |

**Outcome**

- The new password is the one that signs the person in from now on.
- The old session can no longer be renewed, and a Forgot Password reset token no longer works. The old access token keeps working until it runs out, within 15 minutes.
- The person is signed in with the new session.
- The password-tries count is cleared.
- They receive the password-change confirmation by email, if it could be sent.
- A wrong current password, or a try while blocked, only counts the try. A form error changes nothing.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - Form validation error - The current or the new password does not meet the password rules - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 400 | `BAD_REQUEST_ERROR` | - The current password is wrong |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Onboarding is not finished |
| 429 | `TOO_MANY_REQUESTS_ERROR` | - Tried again after 10 counted tries, the last less than 15 minutes ago |
| 500 | `INTERNAL_SERVER_ERROR` | - Unexpected error |

### Known gaps and open questions

Nothing in this section exists yet; each one needs a product answer.

#### 1. Nobody is told when the phone number changes

No email or other notice is sent when the phone number changes (agreed for issue 607). If someone else uses an open session to move the account to their own number, the owner gets no warning.

**To decide:** whether a successful phone change should send a notice to the account email, and what happens if that notice cannot be sent.

{% include abbreviations.md %}
