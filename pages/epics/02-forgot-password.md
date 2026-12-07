---
title: Forgot Password
---

# Forgot Password

### Overview

Someone who has forgotten their password can get back into their account using only their email address, without help from anyone.

### Related / Out of scope

- **Related** — [User Onboarding]({{ site.baseurl }}{% link epics/01-user-onboarding.md %}). Setting a password for the *first* time happens there; this epic only replaces one that already exists.
- **Related** — [Sign In]({{ site.baseurl }}{% link epics/03-sign-in.md %}). People arrive here after failing to sign in, and go back there once the new password is set.
- **Related** — Archived accounts, from [User Management]({{ site.baseurl }}{% link epics/09-user-management.md %}#6-user-verifies-archiving-their-account). An archived account's email gets the same answer as an unknown address, with nothing emailed. A correct code for it is rejected like a wrong code (step 2, scenario 6). A reset token issued before the account was archived fails with a server error, as for an account that does not exist, and nothing changes.
- **Related** — Changing a password while signed in and knowing the current one, in [User Management]({{ site.baseurl }}{% link epics/09-user-management.md %}#8-user-changes-their-password) step 8. It uses the same password rules and the same confirmation email as step 3 here. That change and signing out ([step 7]({{ site.baseurl }}{% link epics/09-user-management.md %}#7-user-signs-out)) each stop a reset token already handed out in step 2 here, as signing in does; a code emailed in step 1 but not yet entered still works. This is built (issue 607).

### Requirements across the epic

A **one-time passcode** (OTP) here is the same kind of short code used elsewhere in the product: six characters, letters and digits, usable once. See the [glossary]({{ site.baseurl }}{% link glossary.md %}).

#### Functional

1. Recovery is three steps in order: ask for a code by email, enter the code to get a reset token, then use that token to set a new password.
2. Only an account that already has a password can recover one. This is checked only once the correct code is entered, in step 2.
3. No step requires being signed in: the emailed code, and then the reset token, prove who the person is.
4. The code and the reset token each work once; using one uses it up.

#### Non-functional

1. We never confirm or deny that an email address has an account. Every email gets the same answers, timers, limit and errors, a correct code for an email that cannot recover included; the only difference is that a code is emailed only to an account that can recover.
2. A code cannot be requested or guessed without limit: at most 4 new codes per email in 24 hours, and 5 wrong tries per code.
3. If the email carrying a code cannot be sent, the request fails, so nobody waits for a code that never went out. The confirmation email after a reset is best-effort and never blocks the reset.
4. Every request for a code takes at least 3 seconds, whether or not an email is actually sent, so the reply time does not hint which emails have an account. Accepted for issue 607: a send that takes longer than 3 seconds, for example because it is retried, still makes the reply slower than for an email that cannot recover, where step 1 skips the email; and during an email outage only a real send can fail with a server error and be taken off the daily count. Someone timing the replies, or watching an outage, could still guess which emails have an account. The user accepted this rather than sending the email in the background, which would have hidden a failed send from the person.
5. The daily limit is counted per email address, not per person, so anyone who knows an address can use up its 4 codes for the day, and the owner then waits for the 24 hours to end before recovering. Accepted with the daily limit for issue 607.
6. Accepted for issue 607: asking again within the resend timer hands the waiting code's id to whoever asks. Anyone who knows an address can therefore send 5 wrong codes with that id and get the real code deleted. The person then has to ask for a new code, which uses one of their 4 a day. No access is gained, only delay.

### User flow

1. [User Requests a Reset Code by Email](#1-user-requests-a-reset-code-by-email)
2. [User Verifies the Reset Code](#2-user-verifies-the-reset-code)
3. [User Sets a New Password](#3-user-sets-a-new-password)

### Prerequisites

Every account has an **onboard stage** saying how far through sign up it has got. Recovery only works for accounts at `PasswordProvided` or later — accounts that actually have a password. An email **can recover** when it belongs to such an account that is not archived. [User Onboarding]({{ site.baseurl }}{% link epics/01-user-onboarding.md %}) explains the stages.

Every code has two countdowns, with the same numbers as the phone passcodes in [User Onboarding]({{ site.baseurl }}{% link epics/01-user-onboarding.md %}):

- the **expiry timer**: how long the code stays usable, 5 minutes;
- the **resend timer**: how long until asking again emails a new code, 30 seconds from when the code was made.

Unlike the phone passcodes, there is no nearly-expired margin: with 5 minutes to live, a code still inside its resend timer always has more than 4.5 minutes left. A code works until it really expires.

Two counters sit behind several rules below:

| **Counter** | **What it counts** |
| --- | --- |
| Daily requests | New codes made for an email address within 24 hours, whether or not it has an account. Not cleared by a correct code. |
| Wrong attempts | Submissions of one code. Starts over with each new code, and when a code is entered correctly. |

### 1. User Requests a Reset Code by Email

**Who can reach this step: anyone — no sign-in required.** Every email gets the same answer, whether or not it can recover.

- User chooses "forgot password" on the sign-in page.
- User enters the email address on the account — the only thing they need to remember.
- We email them a six-character code, and they move on to entering it. The email waits with the code.
- The reply carries the expiry timer and the resend timer. It takes at least 3 seconds, whether or not an email is sent.
- Asking again before the resend timer has run out hands back the waiting code with its real time left, and sends nothing. Once the resend timer has run out, a new code is emailed.
- At most 4 new codes per email in 24 hours.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. User asks for a code and has none waiting | - A new code is created and emailed, with both timers - The wrong-attempt count starts over - User moves on to entering the code |
| 2. User asks again once the resend timer has run out, including after the code expired | - Same as scenario 1: a new code is created and emailed - The earlier code stops working |
| 3. User asks again before the resend timer has run out | - The same code id comes back, with the real time left on both timers - **No** new email is sent and nothing changes - It does not count towards the daily limit |
| 4. User asks for a code for an email that cannot recover: no account, an archived account, or an account that has not set a password yet | - Handled exactly as scenarios 1 to 3, with the same reply, timers and daily limit - The code waits with the email but is never emailed - A correct code is refused in step 2, scenario 6 |
| 5. The code email cannot be sent | - The request fails and the user is told - It does not count towards the daily limit; earlier requests still count and the 24 hours do not restart (scenario 6) - The earlier waiting code, if any, and its wrong attempts stay as they were |
| 6. User asks for a new code a fifth time within 24 hours of the first counted request | - Rejected as too many requests - Nothing sent and nothing changes - A request counts once it gets past the form and resend-timer checks, even if the email is skipped for an email that cannot recover - Handing back the waiting code does not count - A failed send does not count (scenario 5) |

#### Requirements

1. Anyone can ask for a recovery code with an email address, and the answer never reveals whether that email can recover.
2. Each new code gets a full expiry timer (5 minutes) and resend timer (30 seconds), and the earlier code stops working.
3. Before the resend timer has run out, asking again hands back the waiting code: the same id, with the real time left on both timers. Nothing is sent. There is no nearly-expired exception.
4. At most 4 new codes per email in 24 hours, counted per email address in exactly the same way whether or not it has an account. Every request that gets past the form and resend-timer checks counts, even if the email is skipped. Handing back the waiting code does not count. The 24 hours start with the first counted request; once they are over, the next counted request starts a new 24 hours. If the code email fails to send, only that request is taken off the count; earlier requests still count and the 24 hours do not restart. For example, after 3 codes sent and a 4th that failed to send, the next request is number 4 of 4. A fifth counted request within the 24 hours is refused as too many requests, and nothing is sent or changed. A correct code does not reset the count. This limit is separate from sign up's.
5. The checks run in this order: the form, then the resend timer, then the daily limit.

#### Request / Response / Outcome

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Email | `String` | Standardised by [RFC 5322](https://www.rfc-editor.org/rfc/rfc5322) & [RFC 6854](https://www.rfc-editor.org/rfc/rfc6854); max 255 characters | ✅ | The email address on the account |

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| OTP ID | `UUID` | Canonical 36-character form | ✅ | Identifies the code waiting for this email: a new one, or the waiting one handed back. Sent back with the code in step 2 |
| OTP Expires In Seconds | `Long` | Whole seconds | ✅ | The expiry timer: how long the code stays usable. The full 5 minutes for a new code, the real time left for one handed back |
| OTP Resend In Seconds | `Long` | Whole seconds | ✅ | The resend timer: how long until asking again emails a new code |

**Outcome**

- No code waiting, or the resend timer has run out: a new code waits with the email, emailed only if the email can recover; the earlier code stops working and the wrong-attempt count starts over.
- Before the resend timer has run out: the waiting code comes back; nothing is sent and nothing changes.
- Over the daily limit: the request is refused; nothing is sent and nothing changes.
- No account is changed by this step.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - Form validation error - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 429 | `TOO_MANY_REQUESTS_ERROR` | - Asked for a new code a fifth time within 24 hours of the first counted request |
| 500 | `INTERNAL_SERVER_ERROR` | - Unexpected error, including the code email failing to send |

### 2. User Verifies the Reset Code

**Who can reach this step: anyone holding a code id — no sign-in required.**

- User reads the code in the email and types it in.
- The page sends it back with the code id from step 1.
- We hand back a token that allows one password change.
- Only here, after a correct code, do we find out whether the email can recover. If it cannot, the correct code is answered exactly like a wrong one, so this step never reveals whether an email has an account either.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. User enters the correct code, and the email can recover | - The code is used up and the wrong-attempt count is cleared; the daily count is not - Every other session on the account is signed out - A reset token comes back, and the user moves on to the new-password page |
| 2. User enters a wrong code, still with attempts left | - Rejected, and the attempt is counted - The code still works, so a typo can be corrected |
| 3. User enters a code too many times | - The code is thrown away and rejected, even if it is right - Recovering means asking for a new code in step 1 |
| 4. User enters a code that has expired | - The code is thrown away and rejected |
| 5. User submits a code id we have no record of — an old email, a stale tab, a code already used, or a code replaced by a newer one | - Rejected; there is nothing to throw away |
| 6. User enters the correct code, but the email cannot recover: no account, an archived account, or an account that has not set a password yet, whether it was so when the code was asked for or became so since | - Rejected exactly like a wrong code, with the same answer - It counts as a wrong attempt; the code is kept, and after 5 attempts the next one throws it away, as in scenario 3 - No token is issued and no session is signed out - The app shows "wrong code"; the user is never told why |
| 7. User enters the correct code in its last seconds | - Accepted as in scenario 1; a code works until it really expires |

#### Requirements

1. The correct code proves the person reads that mailbox, and earns one chance to set a new password.
2. A wrong code is counted and rejected, but keeps working, so a typo does not force a restart.
3. A code can be tried 5 times; the 6th attempt throws it away, so it cannot be guessed by trying repeatedly.
4. An expired code is thrown away.
5. Every code rejection here — wrong, expired, too many attempts, or an unknown code id — gets exactly the same answer.
6. The correct code signs every other session out straight away, so someone recovering from a break-in locks the intruder out without waiting for step 3.
7. This is the only place an email that cannot recover is refused, and only after a correct code. The answer is exactly the wrong-code rejection, counted as a wrong attempt, and nothing else changes. Such an email is never sent a code, so only someone who guesses the code, or whose account changed after asking, reaches it.

#### Request / Response / Outcome

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| OTP ID | `UUID` | Canonical 36-character form | ✅ | The code id handed back in step 1 |
| OTP | `String` | Exactly 6 characters, uppercase letters and digits only | ✅ | The code from the email |

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Reset Password Token | `String` | JWT | ✅ | Allows exactly one password change; sent back in step 3 |
| Reset Password Token Expires In Seconds | `Long` | Whole seconds | ✅ | How long that token stays usable |

**Outcome**

- Correct code: the code is used up, the wrong-attempt count is cleared, and every other session is signed out. Those sessions cannot be renewed; a sign-in already in hand keeps working only until it runs out shortly afterwards.
- Wrong code with attempts left: only the attempt count changes.
- Too many attempts, or an expired code: the code is thrown away and nothing is issued.
- Unknown code id: nothing changes.
- Correct code for an email that cannot recover: only the attempt count changes, exactly as for a wrong code.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - Form validation error - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 400 | `BAD_REQUEST_ERROR` | - The code was wrong - The code has expired - Too many attempts - Code id not recognized - A correct code for an email that cannot recover, answered exactly like a wrong one |
| 500 | `INTERNAL_SERVER_ERROR` | - Unexpected error |

### 3. User Sets a New Password

**Who can reach this step: anyone holding a reset token — no sign-in required.**

- User types a new password.
- The page sends it with the reset token from step 2.
- We change the password and send them back to sign in.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. User submits a new password with a valid token | - The password is changed and the token is used up - A confirmation email is sent - User can sign in with the new password |
| 2. User submits a password that breaks the rules | - Rejected with what is wrong - The token still works, so they can try again |
| 3. User submits a token that has already been used, or has expired | - Rejected; recovering means starting again from step 1 - A used token currently gets a server error — see [gap 1](#1-submitting-a-used-reset-token-answers-with-a-server-error) |
| 4. The confirmation email cannot be sent | - The password change still succeeds - The failure is recorded, and the user is not held up |

#### Requirements

1. A valid reset token allows exactly one password change.
2. The new password must meet the same rules as any other password on the account.
3. The account holder is emailed that their password changed, so an unexpected change is noticed.
4. A rejected reset token gets a different answer from the code rejections in step 2, and means starting over from step 1.

#### Request / Response / Outcome

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Reset Password Token | `String` | JWT | ✅ | The token handed back in step 2 |
| Password | `String` | At least 1 lowercase letter, 1 uppercase letter, 1 digit and 1 special character `@$!%#*^,?)(&._-`; length 8–72; no other characters allowed | ✅ | The new password |

**Response**

Response is empty.

**Outcome**

- The new password replaces the old one, and the reset token stops working.
- A confirmation email is sent to the account's address; if it cannot be sent, the reset still stands.
- Other sessions were already signed out in [step 2](#2-user-verifies-the-reset-code); this step does not repeat it.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - Form validation error - Password does not meet the rules - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 401 | `UNAUTHORIZED_ERROR` | - The reset token is invalid or has expired |
| 403 | `FORBIDDEN_ERROR` | - The account has not set a password yet |
| 500 | `INTERNAL_SERVER_ERROR` | - The reset token has already been used - Unexpected error |

### Known gaps and open questions

Everything above describes what the product does today. Nothing in this section exists yet; each one needs a product answer before it can be built.

#### 1. Submitting a used reset token answers with a server error

Today a reset token that has already been used — a second click, or a refresh after a successful reset — gets `500 INTERNAL_SERVER_ERROR`, which says something broke when nothing did.

**To decide:** the right answer here; it looks like "this is no longer valid, please start again".

{% include abbreviations.md %}
