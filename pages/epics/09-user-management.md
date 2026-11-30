---
title: User Management
---

# User Management

### Overview

Once someone has finished onboarding, they look after their own account: they read their profile, correct their full name, and move to a new phone number after proving they own it.

**Status: agreed for issue 607, not built yet.** Today nobody can read their own profile, and once onboarding is finished nobody can change their name or phone number. Everything below describes the agreed behaviour, not something that works today.

### Related / Out of scope

- **Related** — [User Onboarding]({{ site.baseurl }}{% link epics/01-user-onboarding.md %}). The name and phone number are first set there, and the passcode rules used here are defined there.
- **Related** — [Organization Management]({{ site.baseurl }}{% link epics/08-organization-management.md %}). The organization's user list shows each person's name, so a changed name shows there too.
- **Out of scope** — Creating an account. Accounts come only from sign up and onboarding; this epic never creates one.
- **Out of scope** — Changing a forgotten password. That is [Forgot Password]({{ site.baseurl }}{% link epics/02-forgot-password.md %}).
- **Not built yet** — Changing the email address. The email is how the person signs in, and it cannot be changed anywhere.
- **Not built yet** — A separate lookup of a waiting phone-change passcode after reloading the page, as onboarding has. Asking for the change again before the resend timer runs out returns the waiting passcode id and its timers instead.

### Requirements across the epic

#### Functional

1. Every request is about the signed-in person's own account. No request names another person.
2. The email address cannot be changed.
3. A phone number is unique: it is on at most one account at any moment. That includes a number saved by an account still in onboarding, before it is verified. A number already on a different account is refused as a conflict, both when the change is asked for and when it is confirmed. A number only waiting for confirmation is not on any account, so it does not count as taken: several people may ask for the same number, and whoever confirms first keeps it.
4. Changing the name or the phone number never changes the onboard stage. The person keeps full use of the product throughout, and their organizations and roles stay as they were.

#### Non-functional

1. Every request needs a signed-in person who has finished onboarding (`PhoneVerified`). A missing, invalid, or expired access token is refused with the same `UNAUTHORIZED_ERROR` used everywhere else in the product.
2. Phone-change passcodes follow the onboarding rules. A one-time passcode (OTP) is six characters long and lasts 45 seconds. After 5 wrong tries in a row it is refused like an expired passcode and deleted. The person is never told how many tries are left.
3. Every phone-change passcode comes with two countdowns, both set in configuration: the **expiry timer**, how long the passcode stays usable (45 seconds), and the **resend timer**, how long until a new request texts a new passcode (30 seconds, so a new request opens in the last 15 seconds before expiry, as in onboarding).
4. If the passcode text cannot be sent, the request fails and the person is told.
5. No email is sent for any change in this epic. See [gap 1](#1-nobody-is-told-when-the-phone-number-changes).

### User flow

These are separate operations on the person's own account. Changing the phone number takes two steps, 3 and then 4.

1. [User Opens Their Profile](#1-user-opens-their-profile)
2. [User Changes Their Full Name](#2-user-changes-their-full-name)
3. [User Asks to Change Their Phone Number](#3-user-asks-to-change-their-phone-number)
4. [User Confirms the New Phone Number](#4-user-confirms-the-new-phone-number)

### Prerequisites

The **profile** is the person's full name, email address and phone number.

A **pending phone change** is a new number the person has asked for but not yet confirmed with its passcode. Until it is confirmed, the account keeps its current number. A person has at most one pending phone change; a new request replaces it.

The onboard stages are explained in [User Onboarding]({{ site.baseurl }}{% link epics/01-user-onboarding.md %}#prerequisites). Only `PhoneVerified` can use this epic.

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
| 2. Has asked for a phone change that is not confirmed yet | - The current number is returned, not the pending one |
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
| 400 | `VALIDATION_ERROR` | - Form validation error |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Onboarding is not finished |
| 500 | `INTERNAL_SERVER_ERROR` | - Unexpected error |

### 3. User Asks to Change Their Phone Number

**Who can reach this step: a signed-in person at `PhoneVerified`.**

- The person enters a new phone number, and we text a passcode to it.
- The reply carries the expiry timer and the resend timer, so the app can count both down.
- They go on to [confirm the new number](#4-user-confirms-the-new-phone-number). Until then their current number stays on the account.
- Once the resend timer has run out, asking again, for the same number or a different one, texts a new passcode. Asking earlier only repeats the waiting passcode's id and timers.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. Asks for a number no other account has | - A passcode is texted to the new number - The reply gives both timers - The current number stays until the change is confirmed |
| 2. Asks again, for the same number or a different one, once the resend timer has run out, including after the passcode expired | - A new passcode is texted to the number now asked for, with fresh timers - The earlier passcode stops working - The wrong-try count starts over |
| 3. Asks again, for the same number or a different one, before the resend timer has run out | - Nothing sent and nothing changes: the pending number and its passcode stay as they were - The reply gives the existing passcode id with the time left on both timers - The number is still checked first: a malformed number, a number taken by another account, or the account's current number is refused exactly as in scenarios 4 and 5 |
| 4. Asks for a number that belongs to a different account | - Rejected as a conflict - Nothing sent and nothing changes |
| 5. Asks for the number already on their own account | - Rejected - Nothing sent and nothing changes |
| 6. The passcode text cannot be sent | - The request fails and the person is told |
| 7. Has not finished onboarding | - Rejected |
| 8. Asks for a number that another account is only waiting to confirm | - Accepted as in scenario 1; the number is not taken yet - Whoever confirms first keeps it; the other is refused at confirmation (step 4, scenario 6) |

#### Requirements

1. The new number is checked like an onboarding number. It must be real for its country, must not be the account's current number, and must not belong to a different account.
2. Asking for a change never changes the account's number. Only a correct passcode in step 4 does.
3. Once the resend timer has run out, a request texts a brand-new passcode and replaces any pending change.
4. Before the resend timer has run out, a request sends nothing and changes nothing, even for a different number. It answers with the existing passcode id and the time left on both timers.
5. The number is checked before the resend timer is considered, so a number refused under requirement 1 is refused even when asked for early.

#### Request / Response / Outcome

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Phone Number | `PhoneNumber` | Must not be the account's current number; must not already belong to a different account | ✅ | The new number to text the passcode to. See **PhoneNumber** above |

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| OTP ID | `UUID` | Canonical 36-character form | ✅ | Identifies the passcode waiting on the pending number: a newly texted one, or the existing one when asked again too early. Sent back together with the passcode in step 4. |
| OTP Expires In Seconds | `Long` | Whole seconds | ✅ | The expiry timer: how long the passcode stays usable. |
| OTP Resend In Seconds | `Long` | Whole seconds | ✅ | The resend timer: how long until a new request texts a new passcode, for the same number or a different one. |

**Outcome**

- Once the resend timer has run out: the person has one pending phone change and a newly texted passcode on the asked-for number; any earlier passcode no longer works.
- Before the resend timer has run out: nothing is sent and nothing changes; the reply repeats the existing passcode id with its remaining timers.
- Their current number, name and onboard stage are unchanged.
- A conflicting number, or the account's own current number, is refused; nothing changes and nothing is sent.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - Form validation error - The number is the account's current number |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Onboarding is not finished |
| 409 | `CONFLICT_ERROR` | - The phone number given already belongs to a different account |
| 500 | `INTERNAL_SERVER_ERROR` | - Unexpected error |

### 4. User Confirms the New Phone Number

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
| 6. By the time they confirm, the new number has been taken by a different account | - Rejected as a conflict - The old number stays |
| 7. Has not finished onboarding | - Rejected |

#### Requirements

1. Only the correct passcode switches the number. Every other outcome leaves the current number on the account.
2. A wrong passcode gets its own answer. An expired passcode, too many wrong tries, an unknown id, or no change waiting all get the expired answer.
3. The one-account-per-number rule is checked again here, so a confirmed number never belongs to two accounts.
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
- An unknown passcode id, no change waiting, or a number taken in the meantime leaves the old number on the account.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - Form validation error |
| 400 | `BAD_REQUEST_ERROR` | - OTP was wrong |
| 401 | `UNAUTHORIZED_OTP_ERROR` | - Expired or unrecognised passcode, too many wrong tries, or no phone change waiting |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Onboarding is not finished |
| 409 | `CONFLICT_ERROR` | - The new number now belongs to a different account |
| 500 | `INTERNAL_SERVER_ERROR` | - Unexpected error |

### Known gaps and open questions

Nothing in this section exists yet; each one needs a product answer.

#### 1. Nobody is told when the phone number changes

No email or other notice is sent when the phone number changes (agreed for issue 607). If someone else uses an open session to move the account to their own number, the owner gets no warning.

**To decide:** whether a successful phone change should send a notice to the account email, and what happens if that notice cannot be sent.

#### 2. Onboarding's phone step has no resend timer

Here the reply tells the app when it may ask again. Onboarding's phone step returns only the expiry, so its app cannot show a resend countdown. Both keep the existing passcode on an early request, but onboarding still saves a changed number then, while this epic changes nothing. Onboarding is unchanged by issue 607.

**To decide:** whether onboarding's phone step should also return a resend timer, and treat an early request the same way as here.
{% include abbreviations.md %}
