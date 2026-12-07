---
title: User Onboarding
---

# User Onboarding

### Overview

People create their own account with their email address. They prove they own the email, set a password, add their name and phone number, and prove they own the phone. Once that is done they can create an organization.

### Related / Out of scope

- **Related** — Signing in. Someone who stops partway through, for example after setting a password but before verifying their phone, comes back by signing in rather than starting sign up again.
- **Out of scope** — Resetting a forgotten password. That only applies once someone has set a password, and it is covered on its own.
- **Related** — Archived accounts, from [User Management]({{ site.baseurl }}{% link epics/09-user-management.md %}#6-user-verifies-archiving-their-account). Signing up with an archived account's email emails a passcode as for a new email, but the correct passcode is rejected like a wrong one and no account is created ([step 1](#1-user-signs-up), scenario 8, and [step 2](#2-user-verifies-email), scenario 6); an archived account's phone number is free for another account.
- **Not built yet** — Finishing this flow lets someone create an organization. Joining an organization that already exists is not built, so it is not part of this flow today.

### Requirements across the epic

These hold true for the whole of sign up. Requirements that belong to a single step are listed with that step.

Throughout this epic, a **one-time passcode** (OTP) is a short code we send to someone to prove they own an email address or a phone number. Hover over any acronym to see what it stands for, or see the [glossary]({{ site.baseurl }}{% link glossary.md %}).

#### Functional

1. Everyone moves through the same five steps in the same order. Steps 3 to 5 only accept people at the right onboard stage and turn anyone else away. Steps 1 and 2 work from the email address alone and answer every email the same way, whether or not it already has an account. Only a correct passcode in step 2 finds out, and even then an email that cannot sign up is answered like a wrong passcode.
2. A passcode is six characters long and mixes letters and digits. Email and phone passcodes both last 5 minutes, then they stop working.
3. Every passcode has its own id. To use a passcode the person sends back both the id and the code they received.
4. Someone who leaves partway through keeps their progress. Once they have set a password they come back by signing in; before that, they sign up again with the same email and carry on.
5. An email address belongs to one account only. We strip surrounding spaces and lower-case it first, so `Sam@Example.com ` and `sam@example.com` are the same person.
6. A rejected passcode never uses the access-token error. A missing, invalid, or expired access token gets the same `UNAUTHORIZED_ERROR` used everywhere else in the product.
7. A phone number belongs to one account only, and goes on the account only once it is verified. A number waiting for verification is not on any account, so several people may wait on the same number, and whoever verifies first keeps it. An archived account's number is free.

#### Non-functional

1. Signing up and verifying an email do not need a sign in. They are protected instead by the resend timer, a daily limit on new passcodes, the limit on wrong tries, and by never revealing whether an email is already registered.
2. Every passcode, email or phone, has a **resend timer** of 30 seconds from when it was issued. Asking again before it runs out sends nothing: sign up hands back the waiting passcode (see [step 1](#1-user-signs-up)), and the phone step refuses the request (see [step 4](#4-user-provides-details)). A phone passcode with 30 seconds or less left is **nearly expired**: asking for a new one, or looking it up, treats it as expired, even before the resend timer has run out, but entering it still works until it really expires. Email passcodes have no such margin: with 5 minutes to live, a passcode still inside its 30-second resend timer always has more than 4.5 minutes left.
3. If a verification email or text cannot be sent, the request fails and the person is told. The welcome email is the exception: if it cannot be sent, the person carries on.
4. After 5 wrong tries in a row on the same passcode, the next attempt is rejected like an expired passcode and the passcode is deleted. The count restarts only when a genuinely new passcode is issued or the passcode is verified correctly; handing back a waiting passcode does not restart it. The person is never told how many tries are left.
5. A passcode id we no longer hold, such as a stale browser tab, a reused link, or a passcode already used, is rejected like an expired passcode.
6. Every request for a sign-up passcode takes at least 3 seconds, whether or not an email is actually sent, so the reply time does not hint which emails are registered. Accepted for issue 607: a send that takes longer than 3 seconds, for example because it is retried, still makes the reply slower than for an email that already has a password, where sign up skips the email; and during an email outage only a real send can fail with a server error and be taken off the daily count. Someone timing the replies, or watching an outage, could still guess which emails are registered. The user accepted this rather than sending the email in the background, which would have hidden a failed send from the person.
7. The daily limit is counted per email address, not per person, so anyone who knows an address can use up its 4 sign-up passcodes for the day, and the owner of the address then waits for the 24 hours to end. Accepted with the daily limit for issue 607.
8. Accepted for issue 607: signing up again within the resend timer hands the waiting passcode's id to whoever asks. Anyone who knows an address can therefore send 5 wrong passcodes with that id and get the real passcode deleted. The person then has to ask for a new one, which uses one of their 4 a day. No access is gained, only delay.
9. Accepted for issue 607: someone whose email already has a password, or belongs to an archived account, cannot finish signing up and is never told why. They get a passcode by email (archived account) or none at all (password set), and a correct passcode is answered "wrong code". This is the price of never revealing whether an email is registered.

### User flow

1. [User Sign's Up](#1-user-signs-up)
2. [User Verifies Email](#2-user-verifies-email)
3. [User Provides Password](#3-user-provides-password)
4. [User Provides Details](#4-user-provides-details)
5. [User Verifies Phone Number](#5-user-verifies-phone-number)

### Prerequisites

Every account has an **onboard stage** saying how far through sign up it has got. Each step below lists the stages it accepts.

#### Onboard Stages Example:

| **Field Name** | **Type** | **Values** | **Description** |
| --- | --- | --- | --- |
| onboardStage | `OnboardStage` | `EmailVerified` `PasswordProvided` `PhoneVerification` `PhoneVerified` | Users onboard stages |

A new account is created at `EmailVerified`, when its email is verified in step 2; there is no earlier stage. The former `EmailVerification` stage was removed in issue 607, because no account can be in it any more: apps must not expect it.

An account that has **not set a password yet** is one at `EmailVerified`. Sign up treats it as still signing up. An account that has set a password, and is not archived, is **registered**. Sign up decides whether to email a passcode only by looking up the account with that email, and that lookup does not see archived accounts. So an archived account's email is treated as an email with no account and gets a passcode, but it stays taken, so its correct passcode is refused in step 2.

### 1. User Sign's Up

**Who can reach this step: anyone — no sign-in required.** Every email gets the same answer, whether or not it has an account.

- The person comes from the sign in page and enters their email.
- We email a passcode, and they always go on to the verify passcode page. The email waits with the passcode; no account is created or changed until the passcode is verified in [step 2](#2-user-verifies-email).
- The reply carries the expiry timer and the resend timer. It takes at least 3 seconds, whether or not an email is sent.
- Asking again before the resend timer has run out hands back the waiting passcode with its real time left, and sends nothing. Once the resend timer has run out, a new passcode is emailed.
- At most 4 new passcodes per email in 24 hours.
- The step never says whether the email is registered. For a registered email the reply is the usual one, but nothing is emailed.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. Signs up with an email that has no account | - A passcode is emailed, and the email waits with it - No account yet; it is created when the passcode is verified - The reply gives both timers |
| 2. Signs up again before the resend timer has run out | - The same passcode id comes back, with the real time left on both timers - Nothing is sent and nothing changes - It does not count towards the daily limit |
| 3. Signs up again once the resend timer has run out, including after the passcode expired | - A new passcode is emailed, with fresh timers - The earlier passcode stops working - The wrong-try count starts over |
| 4. Signs up again with an account that has not set a password yet, whether or not it verified its email before | - Handled exactly as scenarios 1 to 3: a passcode is emailed - The account is not changed until the passcode is verified in step 2, scenario 2 |
| 5. Signs up with a registered email: it already has a password | - Handled exactly as scenarios 1 to 3, with the same reply, timers and daily limit - The passcode waits with the email but is never emailed - A correct passcode is refused in step 2, scenario 6 |
| 6. The passcode email cannot be sent | - The request fails and the person is told - It does not count towards the daily limit; earlier requests still count and the 24 hours do not restart (scenario 7) - The earlier waiting passcode, if any, and its wrong tries stay as they were |
| 7. Asks for a new passcode a fifth time within 24 hours of the first counted request | - Rejected as too many requests - Nothing sent and nothing changes - A request counts once it gets past the form and resend-timer checks, even if the email is skipped for a registered email - Handing back the waiting passcode does not count - A failed send does not count (scenario 6) |
| 8. Signs up with an archived account's email | - Handled exactly as scenario 1: a passcode is emailed - The email stays taken, so a correct passcode is refused in step 2, scenario 6 |

#### Requirements

1. Signing up never creates or changes an account. The email waits with the passcode until it is verified in step 2.
2. Each new passcode gets a full expiry timer (5 minutes) and resend timer (30 seconds), and the earlier passcode stops working.
3. Before the resend timer has run out, signing up again hands back the waiting passcode: the same id, with the real time left on both timers. Nothing is sent. There is no nearly-expired exception: with 5 minutes to live, a passcode inside its resend timer always has more than 4.5 minutes left.
4. At most 4 new passcodes per email in 24 hours, counted per email address in exactly the same way whether or not it has an account. Every request that gets past the form and resend-timer checks counts, even if the email is skipped. Handing back the waiting passcode does not count. The 24 hours start with the first counted request; once they are over, the next counted request starts a new 24 hours. If the passcode email fails to send, only that request is taken off the count; earlier requests still count and the 24 hours do not restart. For example, after 3 passcodes sent and a 4th that failed to send, the next request is number 4 of 4. A fifth counted request within the 24 hours is refused as too many requests, and nothing is sent or changed. Verifying does not reset the count. This limit is separate from forgot password's.
5. Sign up never reveals whether an email is registered: every email gets the same replies, timers, limit and errors. The only difference is that nothing is emailed to a registered email.
6. The checks run in this order: the form, then the resend timer, then the daily limit.

#### Request / Response / Outcome

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Email | `String` | Standardised by [RFC 5322](https://www.rfc-editor.org/rfc/rfc5322) & [RFC 6854](https://www.rfc-editor.org/rfc/rfc6854); max 255 characters | ✅ | Users email |

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| OTP ID | `UUID` | Canonical 36-character form | ✅ | Identifies the passcode waiting for this email: a new one, or the waiting one handed back. Sent back together with the passcode to verify the email. |
| OTP Expires In Seconds | `Long` | Whole seconds | ✅ | The expiry timer: how long the passcode stays usable. The full 5 minutes for a new passcode, the real time left for one handed back. |
| OTP Resend In Seconds | `Long` | Whole seconds | ✅ | The resend timer: how long until signing up again emails a new passcode. |

This response looks the same whatever the email turns out to be. For a registered email the OTP ID is real, but its passcode was never emailed.

**Outcome**

- The email has one passcode waiting with it, emailed unless the email is registered; any earlier passcode no longer works.
- Before the resend timer has run out: the waiting passcode comes back; nothing is sent and nothing changes.
- Over the daily limit: the request is refused; nothing is sent and nothing changes.
- No account is created or changed by this step.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - Form validation error - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 429 | `TOO_MANY_REQUESTS_ERROR` | - Asked for a new passcode a fifth time within 24 hours of the first counted request |
| 500 | `INTERNAL_SERVER_ERROR` | - Unexpected error, including the passcode email failing to send |

### 2. User Verifies Email

**Who can reach this step: anyone holding a passcode id — no sign-in required.**

- The person arrives from sign up and enters the passcode from their email.
- On success their account is created, or picked up again if it never set a password, and they are signed in and go on to set a password.
- Only here, after a correct passcode, do we find out whether the email can sign up. If it is registered or belongs to an archived account, the correct passcode is answered exactly like a wrong one, so this step never reveals whether an email is registered either.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. Enters the correct passcode for an email with no account | - Account created at `EmailVerified` - A fresh session starts |
| 2. Enters the correct passcode for an account that has not set a password yet | - That account stays at `EmailVerified` - Earlier sign-ins are cancelled and a fresh session starts |
| 3. Enters a wrong passcode, under the limit | - Plain rejection - The passcode still works |
| 4. Enters an expired passcode | - The passcode is deleted - Plain rejection |
| 5. Tries again after 5 wrong tries in a row | - Rejected without checking the code, and the passcode is deleted - A new one means signing up again (see [step 1](#1-user-signs-up)) |
| 6. Enters the correct passcode, but the email cannot sign up: it is registered or belongs to an archived account, whether it already was when they signed up or became so since | - Rejected exactly like a wrong passcode, with the same answer - It counts as a wrong try; the passcode is kept, and after 5 tries the next attempt deletes it, as in scenario 5 - No account is created or changed, and no session starts - The app shows "wrong code"; the person is never told why |
| 7. Sends a passcode id we hold no record of, including an earlier passcode replaced by a newer one | - Plain rejection - Nothing deleted |
| 8. Enters the correct passcode in its last seconds | - Accepted as in scenario 1 or 2; a passcode works until it really expires |
| 9. The same new email's correct passcode is verified twice at the same moment, for example by a double click | - Exactly one account is created - The second verify may also sign in, ending the first one's session, or may get the wrong-passcode answer, as in scenario 6 |

#### Requirements

1. The correct passcode for an email with no account creates the account at `EmailVerified`. For an account that has not set a password yet, it signs the person into that account, which stays at `EmailVerified`.
2. Verifying starts a fresh session and cancels any sign-in the person had before.
3. Every passcode failure here (wrong, expired, too many wrong tries, or an unknown id) gets the same plain rejection.
4. This is the only place a registered email, or an archived account's email, is refused, and only after a correct passcode. The answer is exactly the wrong-passcode rejection, counted as a wrong try, and nothing else changes. A registered email is never sent a passcode, so only someone who guesses the code, or whose email became registered after asking, reaches it. An archived account's email is sent a passcode, so whoever reads that mailbox reaches it.
5. Two verifies of the same new email's passcode at the same moment create exactly one account. The second may also sign in, ending the first one's session, or get the wrong-passcode answer.

#### Request / Response / Outcome

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| OTP ID | `UUID` | Canonical 36-character form | ✅ | The passcode id returned by sign up. |
| OTP | `String` | Exactly 6 characters, uppercase letters and digits only | ✅ | The passcode from the email. |

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Access Token | `String` | JWT | ✅ | Signs the person in so they can carry on through the remaining steps. |
| Access Token Expires In Seconds | `Long` | Whole seconds | ✅ | How long the access token stays usable. |
| Refresh Token | `String` | JWT | ✅ | Used to get a new access token once the current one runs out. |
| Onboard Stage | `OnboardStage` | `EmailVerified` | ✅ | The stage the person has moved to. |

**Outcome**

- The person has an account at `EmailVerified` and is signed in; the passcode cannot be used again and any earlier sign-in stops working.
- A wrong passcode changes nothing. An expired passcode, or a try after 5 wrong ones, deletes it, and the person must sign up again for a new one.
- An unknown passcode id changes nothing.
- A correct passcode for an email that cannot sign up changes only the wrong-try count, exactly like a wrong passcode.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - Form validation error - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 400 | `BAD_REQUEST_ERROR` | - Wrong, expired or unrecognised passcode, or too many wrong tries - A correct passcode for an email that cannot sign up, answered exactly like a wrong one |
| 500 | `INTERNAL_SERVER_ERROR` | - Unexpected error |

### 3. User Provides Password

**Allowed onboard stages: \[EmailVerified\]**

- The person sets a password for their account, then goes on to add their details.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. Sets a password | - Password saved; moves to `PasswordProvided` and can now sign in - A welcome email is attempted and never holds them up |

#### Requirements

1. The password is stored scrambled, never as the person typed it.
2. The person moves to `PasswordProvided` and from then on signs in with the password.
3. We try to send a welcome email; if it fails, the step still succeeds.

#### Request / Response / Outcome

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Password | `String` | At least 1 lowercase letter, 1 uppercase letter, 1 digit and 1 special character `@$!%#*^,?)(&._-`; length 8–72; no other characters allowed | ✅ | The user password |

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Onboard Stage | `OnboardStage` | `PasswordProvided` | ✅ | The stage the person has moved to. |

**Outcome**

- The person has a password, is at `PasswordProvided`, and can sign in.
- They receive a welcome email if it could be sent.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - Form validation error - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Invalid onboard stage |
| 500 | `INTERNAL_SERVER_ERROR` | - Unexpected error |

### 4. User Provides Details

**Allowed onboard stages: \[PasswordProvided, PhoneVerification\]**

- The person gives their full name and phone number, then goes on to verify the phone.
- We text a passcode to the number. The number is not on the account yet: it waits with the passcode until it is verified in [step 5](#5-user-verifies-phone-number).
- The reply carries the expiry timer and the resend timer, so the app can stop the person going back here until the resend timer has run out.
- Once the resend timer has run out, or the waiting passcode is nearly expired, they can come back here to change their number or get a new passcode. Coming back earlier is refused as too many requests.
- A person can ask for at most 4 passcodes in 24 hours.
- The step never says whether the number belongs to someone else. For a number on another account no text is sent, and the number is refused only when verified in step 5.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. Submits their details for the first time | - Name saved; moves to `PhoneVerification` - A passcode is texted and the number waits with it - The reply gives both timers |
| 2. Submits again, with the same number or a different one, once the resend timer has run out, including after the passcode expired | - Name saved - A new passcode is texted to the number now given, with fresh timers - The earlier passcode stops working - The wrong-try count starts over |
| 3. Submits again, with the same number or a different one, before the resend timer has run out, while the waiting passcode has more than 30 seconds left | - Rejected as too many requests - Nothing sent and nothing changes: not the name, the waiting number, or its passcode |
| 4. Submits again before the resend timer has run out, but the waiting passcode is nearly expired (30 seconds or less left) | - Treated as if the passcode had expired: accepted as in scenario 2 |
| 5. Gives a number that belongs to a different account | - Accepted as in scenario 1 or 2, with the same reply, but no text is sent - Refused when verified ([step 5](#5-user-verifies-phone-number), scenario 7) |
| 6. Gives a number another account is only waiting to verify | - Accepted as in scenario 1 or 2; the number is not taken yet - Whoever verifies first keeps it |
| 7. The passcode text cannot be sent | - The request fails and the person is told - It still counts towards the daily limit (scenario 8) |
| 8. Asks for a passcode a fifth time within 24 hours of the first counted request | - Rejected as too many requests - Nothing sent and nothing changes - A request counts once it gets past the form and resend-timer checks, even if the text then fails to send or is skipped for a number on another account - Requests refused earlier, for a form error or asking before the resend timer ended, do not count |

#### Requirements

1. Each accepted submission saves the full name, replacing what was there, and moves the person to `PhoneVerification`. The phone number is not saved on the account; it waits with the passcode until step 5.
2. Each accepted submission issues a brand-new passcode with a full expiry timer (5 minutes) and resend timer (30 seconds). The earlier passcode stops working.
3. The resend timer counts 30 seconds from when the passcode was issued. Before it runs out, every submission, with the same number or a different one, is refused as too many requests, and nothing is sent or changed. The one exception is a waiting passcode that is nearly expired (30 seconds or less left): it is treated as expired, and the submission is accepted.
4. The step does not refuse a number that belongs to a different account, so it never reveals whether a number is someone else's. For such a number the reply is the usual one but no text is sent; it is refused at step 5.
5. A person can ask for at most 4 passcodes in 24 hours, as in [User Management]({{ site.baseurl }}{% link epics/09-user-management.md %}#3-user-asks-to-change-their-phone-number). The two limits are counted separately: passcodes asked for here never count towards the phone change's limit, or the other way round. Every request that gets past the form and resend-timer checks counts, even if the text then fails to send or is skipped. Requests refused earlier do not count. The 24 hours start with the first counted request; once they are over, the next counted request starts a new 24 hours. A fifth counted request within the 24 hours is refused as too many requests, and nothing is sent or changed.
6. The checks run in this order: the form, then the onboard stage, then the resend timer, then the daily limit.

#### Request / Response / Outcome

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Full Name | `String` | 1–255 characters, trimmed | ✅ | The user full name |
| Phone Number | `PhoneNumber` | — | ✅ | The number to send the passcode to. It goes on the account only once verified in step 5. See **PhoneNumber** below |

**PhoneNumber**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Phone National Number | `String` | 1–255 characters, trimmed; must be a real number for its country | ✅ | The number without its country code |
| Phone Country Code | `String` | 1–255 characters, trimmed; must be a real country dialling code | ✅ | The country dialling code |

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Onboard Stage | `OnboardStage` | `PhoneVerification` | ✅ | The stage the person has moved to. |
| OTP ID | `UUID` | Canonical 36-character form | ✅ | Identifies the newly issued passcode on the number given. Sent back together with the passcode in the next step. |
| OTP Expires In Seconds | `Long` | Whole seconds | ✅ | The expiry timer: how long the passcode stays usable. |
| OTP Resend In Seconds | `Long` | Whole seconds | ✅ | The resend timer: how long until this step may be submitted again for a new passcode, with the same number or a different one. |

**Outcome**

- On the first submission, once the resend timer has run out, or once the waiting passcode is nearly expired: the person's name is saved, they are at `PhoneVerification`, and a newly texted passcode waits with the number given; any earlier passcode no longer works.
- The number is not on the account yet; it goes there only when verified in step 5.
- Before the resend timer has run out, while the waiting passcode has more than 30 seconds left: the request is refused; nothing is sent and nothing changes.
- Over the daily limit: the request is refused; nothing is sent and nothing changes.
- A number on another account gets the same reply and a waiting passcode, but no text is sent. Without a text the person cannot verify it, so they come back here and give a different number.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - Form validation error - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Invalid onboard stage |
| 429 | `TOO_MANY_REQUESTS_ERROR` | - Submitted again before the resend timer ended, while the waiting passcode had more than 30 seconds left - Asked for a passcode a fifth time within 24 hours of the first counted request |
| 500 | `INTERNAL_SERVER_ERROR` | - Unexpected error |

### 5. User Verifies Phone Number

**Allowed onboard stages: \[PhoneVerification\]**

- The person arrives from providing details and enters the passcode from the text message.
- On success the number goes on their account, sign up is finished and they go on to create an organization.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. Enters the correct passcode | - The waiting number is saved on the account - Moves to `PhoneVerified`; sign up is finished |
| 2. Enters a wrong or expired passcode | - Told what went wrong - A wrong one still works; an expired one is deleted |
| 3. Reloads the page while a passcode is waiting with more than 30 seconds left | - Can look up the passcode id, the time left, and the time until a new passcode may be asked for - Nothing new is made or sent |
| 4. Tries again after 5 wrong tries in a row | - Rejected like an expired passcode, and the passcode is deleted - A new one means going back to [providing details](#4-user-provides-details) |
| 5. Sends a passcode id we hold no record of | - Rejected like an expired passcode; nothing deleted - A new one means going back to [providing details](#4-user-provides-details) |
| 6. Opens the page when no passcode is waiting, or the waiting one is nearly expired (30 seconds or less left) or has expired | - Rejected like an expired passcode; a nearly expired or expired one is deleted - A new one means going back to [providing details](#4-user-provides-details) |
| 7. Enters the correct passcode, but the number belongs to a different account, whether it already did when they gave it or was taken since | - Rejected as a conflict - The passcode is deleted - Stays at `PhoneVerification` with no number on the account - They go back to [providing details](#4-user-provides-details) for a different number; with no passcode waiting, the resend timer does not hold them back |
| 8. Enters the correct passcode with 30 seconds or less left | - Accepted as in scenario 1; a nearly expired passcode still works until it really expires |

#### Requirements

1. The correct passcode saves the waiting number on the account and moves the person to `PhoneVerified`; sign up is finished and they can create an organization.
2. A wrong passcode gets its own answer. An expired passcode, too many wrong tries, an unknown id, or no passcode waiting all get the expired answer, never a server error.
3. Someone who reloads this page can look up the passcode they are waiting on, while it has more than 30 seconds left, without filling in their details again, including how long is left on its resend timer, so the app can keep stopping them going back until it runs out. A nearly expired passcode is treated as expired: it is deleted and the person goes back to providing details for a new one.
4. This is where a number on a different account is refused, after a correct passcode. Step 4 never reveals whether a number belongs to someone else, so this is the only check, and a verified number never belongs to two accounts.

#### Request / Response / Outcome

**Request**

Submitting the passcode:

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| OTP ID | `UUID` | Canonical 36-character form | ✅ | The passcode id returned by providing details. |
| OTP | `String` | Exactly 6 characters, uppercase letters and digits only | ✅ | The passcode from the text message. |

Looking up a passcode already waiting: request is empty — the person is identified by their session.

**Response**

After submitting the passcode:

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Onboard Stage | `OnboardStage` | `PhoneVerified` | ✅ | The stage the person has moved to. Sign up is complete. |

When looking up a passcode already waiting:

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| OTP ID | `UUID` | Canonical 36-character form | ✅ | Identifies the passcode still outstanding. |
| OTP Expires In Seconds | `Long` | Whole seconds | ✅ | The expiry timer: how long that passcode stays usable. |
| OTP Resend In Seconds | `Long` | Whole seconds; 0 once the resend timer has run out | ✅ | The resend timer: how long until providing details again texts a new passcode. |

**Outcome**

- The verified number is on the person's account, they are at `PhoneVerified`, the passcode cannot be used again, and they can create an organization.
- A wrong passcode changes nothing. An expired passcode, or a try after 5 wrong ones, deletes it, and the person goes back to providing details for a new one.
- An unknown passcode id, or no passcode waiting, changes nothing.
- A number on a different account deletes the passcode; the person stays at `PhoneVerification` with no number on the account.
- Looking up a passcode changes nothing while it has more than 30 seconds left. Looking up a nearly expired or expired one deletes it.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - Form validation error - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 400 | `BAD_REQUEST_ERROR` | - OTP was wrong |
| 401 | `UNAUTHORIZED_OTP_ERROR` | - Expired or unrecognised passcode, too many wrong tries, or no passcode waiting - On lookup, a nearly expired passcode |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Invalid onboard stage |
| 409 | `CONFLICT_ERROR` | - The number belongs to a different account |
| 500 | `INTERNAL_SERVER_ERROR` | - Unexpected error |

{% include abbreviations.md %}
