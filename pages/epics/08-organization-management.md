---
title: Organization Management
---

# Organization Management

### Overview

Once an organization exists, its users look after it: they read its details and who belongs to it, keep its details up to date, decide who is an admin, remove people who should no longer have access, hand ownership over, leave, and finally archive the organization when the business stops using it.

**Status: built for issue 607.**

### Related / Out of scope

- **Related** — [Organization Onboarding]({{ site.baseurl }}{% link epics/04-organization-onboarding.md %}). Creating the organization and uploading its logo live there. This epic reuses its contact and address shapes and its slug rules.
- **Related** — [Customer Book]({{ site.baseurl }}{% link epics/05-customer-book.md %}) and [Catalogue]({{ site.baseurl }}{% link epics/06-catalogue.md %}). Updates here follow the same rules for left-out, cleared and replaced fields, and a removed organization user is archived like a customer.
- **Not built yet** — Adding people to an organization. There is no invitation and no request to join, so until that exists role changes, the ownership handover and removals only ever meet the owner. When joining is built, someone who was removed and joins again gets a new membership; the archived one is never brought back.
- **Related** — Archived accounts, from [User Management]({{ site.baseurl }}{% link epics/09-user-management.md %}#6-user-verifies-archiving-their-account). Archiving an account keeps its memberships, and an archived member is treated here as someone outside the organization ([rule 8](#functional)). An owner of an active organization cannot archive their account until they hand over ownership or archive the organization. This is built.
- **Not built yet** — Deleting an organization. An organization can only be archived, which keeps its data.

### Requirements across the epic

#### Functional

1. An organization always has exactly one **owner**. Ownership changes only through the handover in [step 5](#5-owner-hands-over-ownership), never through a role change or a removal.
2. Roles rank **Owner** above **Admin** above **User**. A user may change or remove only users whose role ranks below theirs, with the two exceptions stated in steps 2 and 6: an admin may promote a user to admin in an update, and any admin or user may leave the organization.
3. Nobody can change their own role or remove themselves through an update. Leaving has its own request.
4. An organization user who is removed or leaves is **archived**, not deleted: the membership is kept as history but no longer counts. Archiving is permanent.
5. Only current users are listed, can have their role changed, can be removed, or can receive ownership. Archived memberships are never shown or used.
6. Role changes and removals travel with the organization update and are all or nothing with it.
7. The owner may **archive** the organization. Archiving is permanent. Afterwards nobody, the owner included, can see or use it: it is left out of every sign-in list, and every request naming it is refused as not allowed. Its data is kept, and its slug stays reserved forever.
8. A user whose own account is archived (see [User Management]({{ site.baseurl }}{% link epics/09-user-management.md %})) is treated as someone outside the organization, although their membership is kept. They are left out of the organization's user list. Changing their role is refused as not allowed. Removing them is refused as not allowed, and nothing in the request is stored. Handing ownership to them is refused as not allowed.

#### Non-functional

1. Every request needs a signed-in person who has finished personal onboarding. A missing, invalid, or expired access token is refused with the same error used everywhere else in the product.
2. Every request names the organization it is for, and the person must be a current user of it. The one exception is the global slug check, which names no organization. A request naming an archived organization is refused as not allowed, whoever sends it. As in Customer Book and Catalogue, a person who is not a user of an active organization gets a server error rather than "not allowed" (see [Organization Onboarding gap 3]({{ site.baseurl }}{% link epics/04-organization-onboarding.md %}#3-not-belonging-to-an-organization-is-reported-as-a-server-error)).
3. Reading is open to every user of the organization. Updating details is limited to owners and admins.
4. An ownership handover happens in one step: either both roles change, or neither does. Two handovers racing each other can never leave two owners or none.

### User flow

These are separate operations on one organization, not a single journey.

1. [User Opens the Organization](#1-user-opens-the-organization)
2. [User Updates the Organization](#2-user-updates-the-organization)
3. [User Checks Whether a Slug Is Free](#3-user-checks-whether-a-slug-is-free)
4. [User Checks a New Slug for Their Organization](#4-user-checks-a-new-slug-for-their-organization)
5. [Owner Hands Over Ownership](#5-owner-hands-over-ownership)
6. [User Leaves the Organization](#6-user-leaves-the-organization)
7. [Owner Archives the Organization](#7-owner-archives-the-organization)

### Prerequisites

**Organization role** — what an organization user may do here:

| **Role** | **Read, including the organization's slug check** | **Update details** | **Change roles, within an update** | **Remove, within an update** | **Leave** | **Hand over ownership, archive the organization** |
| --- | --- | --- | --- | --- | --- | --- |
| Owner | Yes | Yes | Promote a user, demote an admin | Admins and users | No; hand over first | Yes |
| Admin | Yes | Yes | Promote a user only | Users | Yes | No |
| User | Yes | No | No | No | Yes | No |

The global slug check in [step 3](#3-user-checks-whether-a-slug-is-free) sits outside this table: it names no organization, so no role applies.

**Slug** — the organization's short web name, such as `acme-foods`, chosen at creation. It is different from the organization's display name. Uniqueness and the availability checks in this epic are always about the slug, never the display name, which may be shared by several organizations. An archived organization's slug stays taken forever.

**Membership status** — a membership is current until the user is removed or leaves, when it becomes archived for good.

**Organization status** — an organization is active until the owner archives it, when it becomes archived for good.

### 1. User Opens the Organization

**Who can reach this step: any current user of the organization.**

- User opens their organization to see its details and who belongs to it.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. A user opens the organization | - Its details, stage and logo link are returned - Every current user is listed with their name, email and role |
| 2. The organization has no logo yet | - The logo link is absent |
| 3. Some users have been removed | - They are not listed |
| 4. The organization has only its owner | - The user list holds just the owner |

#### Requirements

1. Any current user may read the organization, whatever their role.
2. The user list holds only current users, listed in user ID order.
3. A user's phone number is never shown to other users of the organization.

#### Request / Response / Outcome

**Request**

The request names the organization. It has no other fields.

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Organization ID | `UUID` | Canonical 36-character form | ✅ | Identifies the organization |
| Name | `String` | — | ✅ | The business name |
| Slug | `String` | — | ✅ | The organization's short web name |
| Tagline | `String` | Present only when set | ❌ | A short line describing the business |
| Emails | `EmailEntry[]` | May be empty | ✅ | Every recorded email, each marked default or not |
| Phone Numbers | `PhoneNumberEntry[]` | May be empty | ✅ | Every recorded number, each marked default or not |
| Addresses | `AddressEntry[]` | May be empty | ✅ | Every recorded address, each with its type |
| Registration Number | `String` | Present only when set | ❌ |  |
| Tax ID | `String` | Present only when set | ❌ |  |
| VAT ID | `String` | Present only when set | ❌ | The organization's VAT (Value Added Tax) registration number |
| Stage | `OrganizationStage` | `DetailsProvided` or `LogoProvided` | ✅ | How far through setup the organization is |
| Logo URL | `String` | Present only when a logo has been uploaded | ❌ | A link to the organization's logo |
| Users | `OrganizationUser[]` | Current users only; listed in user ID order | ✅ | Who belongs to the organization. See **OrganizationUser** below |

`EmailEntry`, `PhoneNumberEntry` and `AddressEntry` are the shapes defined in [Organization Onboarding step 1]({{ site.baseurl }}{% link epics/04-organization-onboarding.md %}#1-user-creates-an-organization).

**OrganizationUser**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| User ID | `UUID` | Canonical 36-character form | ✅ | Identifies the user; used to change their role, hand over ownership, or remove them |
| Full Name | `String` | — | ✅ | The user's name |
| Email | `String` | — | ✅ | The user's account email |
| Role | `OrganizationUserRole` | `Owner`, `Admin` or `User` | ✅ | The user's role in this organization |

**Outcome**

Nothing changes. This step only reads.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The organization is archived |
| 500 | `INTERNAL_SERVER_ERROR` | - The person is not a current user of the organization - Unexpected error |

### 2. User Updates the Organization

**Who can reach this step: an owner or admin of the organization.**

- User changes the organization's details, including its slug.
- In the same update, user may change other users' roles: promote someone from the user role to admin, or turn an admin back to the user role. Nobody is ever made owner here, and the owner's role is never changed here.
- In the same update, user may also remove other users: the owner removes admins and users, an admin removes users. The owner is never removed, and nobody removes themselves here; leaving has its own request.
- The stage and the logo are not changed here; the logo has its own upload.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. User changes some details | - The change is saved - Fields left out stay as they were |
| 2. User sends an email, phone or address list | - The whole list is replaced - An empty list (`[]`) clears it - The same entry rules as at creation apply |
| 3. User clears the tagline, registration number, tax ID or VAT ID | - An explicit null removes it |
| 4. User changes the slug to one that is free | - The new slug is saved |
| 5. User changes the slug to one another organization already has | - Rejected as a conflict and nothing is stored |
| 6. User sends the organization's current slug | - Accepted; it is not a clash with itself |
| 7. User changes the display name to one another organization already has | - Accepted; display names do not have to be unique |
| 8. User sends several invalid fields | - Every problem is reported together and nothing is stored |
| 9. Someone with the user role tries to update | - Rejected |
| 10. Owner promotes a user and demotes an admin | - Each named user gets their own new role |
| 11. Admin promotes a user to admin | - That user becomes an admin |
| 12. Admin names another admin in the role list, to demote them or with the admin role they already hold | - Rejected and nothing is stored. Only the owner may change an admin's role |
| 13. User tries to change their own role | - Rejected and nothing is stored |
| 14. User tries to change the owner's role, or to make someone owner | - Rejected and nothing is stored. Ownership moves only by handover |
| 15. A named person is not a current user of the organization, including someone already removed | - Rejected as not allowed and nothing is stored |
| 16. A user already holds the requested role | - That user is left as they were; the rest of the update goes ahead |
| 17. User changes details and roles together | - Both are saved together |
| 18. One role change in the request is refused | - Nothing is stored, including the details |
| 19. The new slug clashes and role changes are also sent | - Nothing is stored |
| 20. User sends only role changes | - Only the roles change; every detail stays as it was |
| 21. The same user is named twice in the role list | - Rejected and nothing is stored |
| 22. The role list is left out or empty | - No role changes |
| 23. Owner removes admins and users | - Each named membership is archived - Those people disappear from the user list and lose access to the organization |
| 24. Admin removes users | - Same as scenario 23 |
| 25. Admin names another admin in the removal list | - Rejected and nothing is stored. Only the owner may remove an admin |
| 26. The removal list names the owner | - Rejected and nothing is stored |
| 27. The removal list names the requesting user | - Rejected as an invalid request and nothing is stored. Leaving has its own request |
| 28. The removal list names someone who is not a current user of the organization: an outsider, someone already removed, or someone whose account is archived | - Rejected as not allowed and nothing is stored |
| 29. The same person is named twice in the removal list | - Rejected and nothing is stored |
| 30. The same person is in both the role list and the removal list | - They are removed; their role change is ignored |
| 31. The removal list is left out or empty | - Nobody is removed |
| 32. User changes details, roles and removals together, and one removal is refused | - Nothing is stored |

#### Requirements

1. Every field is optional. A field left out keeps its current value.
2. The display name and the slug can be replaced but never cleared. The tagline, registration number, tax ID and VAT ID can be replaced, or cleared with an explicit null. The tax ID and VAT ID follow the creation rules: free text, with no format or uniqueness check. *Before issue 607, there was no VAT ID (user decision).*
3. Email, phone and address lists are replaced as a whole when sent, never merged. They follow the same entry, default and address-combination rules as at creation.
4. A new slug follows the creation rules and must be free across the whole product. The display name has no uniqueness rule.
5. An update never changes the stage, never touches the logo, and sends no email.
6. A new role is `Admin` or `User`; `Owner` is never accepted. Each user may be named at most once, and different users may get different roles in one request.
7. The owner may promote a user and demote an admin. An admin may only promote a user. Nobody may change their own role or the owner's role, and only current users can have their role changed.
8. Details, role changes and removals succeed or fail together. If a role change or removal is refused, that refusal is answered before any slug conflict, and nothing is stored either way.
9. The owner may remove admins and users. An admin may remove users. Nobody may remove the owner or themselves here. Each person may be named at most once in the removal list.
10. In the removal list, someone who is not a current user of the organization, was already removed, or whose account is archived, is refused as not allowed, and nothing in the request is stored. A person in both lists is removed and their role change is ignored.
11. Removing archives the membership: it is kept as history, is never listed or used again, and cannot be brought back. The person's own account is untouched, and they lose access to the organization from their next request on.

#### Request / Response / Outcome

**Request**

The request names the organization.

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Name | `String` | 1–255 characters, trimmed; cannot be cleared | ❌ | Replacement business name |
| Slug | `String` | Lowercase letters, digits and hyphens only; max 63 characters; unique product-wide; cannot be cleared | ❌ | Replacement slug |
| Tagline | `String` | 1–255 characters, trimmed; explicit null clears it | ❌ | Replacement tagline |
| Emails | `EmailEntry[]` | Nonnullable; omitted keeps; empty clears; non-empty replaces the whole list | ❌ | Send the complete set, not just additions |
| Phone Numbers | `PhoneNumberEntry[]` | Nonnullable; omitted keeps; empty clears; non-empty replaces the whole list | ❌ | Send the complete set, not just additions |
| Addresses | `AddressEntry[]` | Nonnullable; omitted keeps; empty clears; non-empty replaces the whole list; when non-empty, one `ShippingAndBilling` entry, or one `Shipping` and one `Billing` entry | ❌ | Send the complete set, not just additions |
| Registration Number | `String` | 1–255 characters, trimmed; explicit null clears it | ❌ | Replacement registration number |
| Tax ID | `String` | 1–255 characters, trimmed; explicit null clears it | ❌ | Replacement tax ID |
| VAT ID | `String` | 1–255 characters, trimmed; explicit null clears it | ❌ | Replacement VAT ID |
| Users Update | `OrganizationUserUpdate[]` | Empty by default; each user at most once | ❌ | Users whose role changes. See **OrganizationUserUpdate** below |
| Users Archive | `UUID[]` | Empty by default; each user at most once; never the requesting user | ❌ | User IDs of the users to remove |

**OrganizationUserUpdate**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| User ID | `UUID` | Canonical 36-character form; a current user other than the requesting user and the owner | ✅ | The user whose role changes |
| Role | `OrganizationUserRole` | `Admin` or `User` | ✅ | The user's new role |

**Response**

Response is empty.

**Outcome**

- The supplied details replace the stored ones as described, and each named user holds their new role from their next request on. Everything else is unchanged.
- Each removed organization user is archived and no longer belongs to the organization.
- On any refusal nothing is stored: no details, roles or removals.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - One or more fields are invalid, reported together - A new role is `Owner` - A user is named twice in the same list - The removal list names the requesting user - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request - The request cannot be read, such as an address type other than `Shipping`, `Billing` or `ShippingAndBilling`, a malformed user identifier, or an unknown role value |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The person's role does not allow changes - A role change is not allowed: the requesting user named themselves, named the owner, named someone who is not a current user of the organization, or is an admin naming another admin - A removal is not allowed: the owner is named, an admin named another admin, or the removal list names someone who is not a current user of the organization - The organization is archived |
| 409 | `CONFLICT_ERROR` | - Another organization already has that slug |
| 500 | `INTERNAL_SERVER_ERROR` | - The person is not a current user of the organization - Unexpected error |

A refused role change or removal is answered before a slug conflict, and nothing is stored either way.

### 3. User Checks Whether a Slug Is Free

**Who can reach this step: anyone signed in who has finished personal onboarding. No organization is named and no membership is needed.**

- While creating an organization, the user checks whether a slug is available.
- Only the slug is checked. Display names are never checked, because they do not have to be unique.
- The check reserves nothing. A later create or update can still lose a race and be refused as a conflict.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. No organization uses the slug | - Reported as free |
| 2. An organization uses the slug | - Reported as taken |
| 3. User has no organization yet | - The check still works |
| 4. User leaves the slug out or gives one with the wrong shape | - Rejected with a validation error |
| 5. Only an archived organization uses the slug | - Reported as taken; an archived organization's slug is never freed |

#### Requirements

1. The check uses the same product-wide slug rule as creating and updating.
2. The check changes nothing and reserves nothing.

#### Request / Response / Outcome

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Slug | `String` | Lowercase letters, digits and hyphens only; max 63 characters | ✅ | The slug to check |

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Is Slug Unique | `Boolean` | — | ✅ | Whether the slug is free |

**Outcome**

Nothing changes and nothing is reserved.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - The slug is missing or has the wrong shape - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished |
| 500 | `INTERNAL_SERVER_ERROR` | - Unexpected error |

### 4. User Checks a New Slug for Their Organization

**Who can reach this step: any current user of the organization.**

- Before changing the organization's slug, a user checks whether a new slug is available.
- The organization's own current slug never counts as taken.
- The check reserves nothing. A later update can still lose a race and be refused as a conflict.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. User checks the organization's own current slug | - Reported as free, unless another organization uses it |
| 2. User checks a slug another organization uses | - Reported as taken |
| 3. No organization uses the slug | - Reported as free |
| 4. The person is not a current user of the organization | - Rejected, the same way as any other request for an organization the person does not belong to |
| 5. User leaves the slug out or gives one with the wrong shape | - Rejected with a validation error |
| 6. Only an archived organization uses the slug | - Reported as taken; an archived organization's slug is never freed |

#### Requirements

1. The check uses the same product-wide slug rule as creating and updating, ignoring only this organization's own slug.
2. Any current user of the organization may check, whatever their role.
3. The check changes nothing and reserves nothing.

#### Request / Response / Outcome

**Request**

The request names the organization.

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Slug | `String` | Lowercase letters, digits and hyphens only; max 63 characters | ✅ | The slug to check |

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Is Slug Unique | `Boolean` | — | ✅ | Whether the slug is free for this organization |

**Outcome**

Nothing changes and nothing is reserved.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - The slug is missing or has the wrong shape - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The organization is archived |
| 500 | `INTERNAL_SERVER_ERROR` | - The person is not a current user of the organization - Unexpected error |

### 5. Owner Hands Over Ownership

**Who can reach this step: the owner of the organization only.**

- The owner picks another current user of the organization to take over.
- In one step that user becomes the owner and the previous owner becomes an admin.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. Owner hands over to an admin or a user | - That person becomes the owner - The previous owner becomes an admin - Both change together, or neither does |
| 2. Owner names themselves | - Rejected as an invalid request and nothing changes |
| 3. The named person is not a current user of the organization, including someone already removed | - Rejected as not allowed and nothing changes |
| 4. An admin or user tries to hand over ownership | - Rejected |
| 5. Something fails part-way | - Nothing changes; the organization keeps its original owner |

#### Requirements

1. Only the owner may hand over ownership, and only to another current user of the organization.
2. The new owner's previous role, admin or user, does not matter.
3. The previous owner always becomes an admin.
4. The organization has exactly one owner before, during and after the handover.

#### Request / Response / Outcome

**Request**

The request names the organization.

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| User ID | `UUID` | Canonical 36-character form; a current user other than the requesting user | ✅ | The user who becomes the owner |

**Response**

Response is empty.

**Outcome**

- The named user is the owner and the previous owner is an admin.
- On any refusal or failure nothing changes.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request - The request cannot be read: the new owner's identifier is malformed |
| 400 | `VALIDATION_ERROR` | - The owner named themselves - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The requesting user is not the owner - The named person is not a current user of the organization - The organization is archived |
| 500 | `INTERNAL_SERVER_ERROR` | - The person is not a current user of the organization - Unexpected error |

### 6. User Leaves the Organization

**Who can reach this step: an admin or user of the organization.**

- A user who no longer works with the business leaves it.
- The owner cannot leave. To leave, the owner first hands over ownership.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. An admin or a user leaves | - Their membership is archived - They disappear from the user list, lose access to the organization, and no longer see it at sign-in |
| 2. The owner tries to leave | - Rejected and nothing changes |
| 3. The person is no longer a current user of the organization, for example they already left | - Rejected, the same way as any other request for an organization the person does not belong to |

#### Requirements

1. Any admin or user may leave. The owner may not.
2. Leaving archives the membership, exactly like being removed: it is kept as history, is never listed or used again, and cannot be brought back. The person's own account is untouched.
3. The person loses access to the organization from their next request on.

#### Request / Response / Outcome

**Request**

The request names the organization. It has no other fields.

**Response**

Response is empty.

**Outcome**

- The person no longer belongs to the organization.
- On any refusal nothing changes.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The requesting user is the owner - The organization is archived |
| 500 | `INTERNAL_SERVER_ERROR` | - The person is not a current user of the organization - Unexpected error |

### 7. Owner Archives the Organization

**Who can reach this step: the owner of the organization only.**

- The owner retires an organization the business no longer uses.
- From then on nobody, the owner included, can see or use it.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. Owner archives the organization | - The organization becomes archived - It disappears from every user's sign-in list, the owner's included - Every later request naming it is refused as not allowed, whoever sends it - Its details, customer book and catalogue are kept |
| 2. An admin or user tries to archive the organization | - Rejected and nothing changes |
| 3. Someone checks or picks the archived organization's slug | - It stays taken forever; no new or existing organization can take it |
| 4. Owner wants the organization back | - Not possible. Archiving cannot be undone |
| 5. Owner archives an organization that is already archived | - Refused as not allowed, like any other request naming an archived organization |

#### Requirements

1. Only the owner may archive the organization.
2. Archiving is permanent. Nothing about the organization is deleted.
3. After archiving nobody can see or use the organization: it is left out of every sign-in list, and every request naming it is refused as not allowed, the owner's included.
4. An archived organization's slug stays reserved forever.

#### Request / Response / Outcome

**Request**

The request names the organization. It has no other fields.

**Response**

Response is empty.

**Outcome**

- The organization is archived for good, and none of its users can reach it any more.
- Its data is kept, and its slug stays taken.
- On any refusal nothing changes.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The requesting user is not the owner - The organization is already archived |
| 500 | `INTERNAL_SERVER_ERROR` | - The person is not a current user of the organization - Unexpected error |

{% include abbreviations.md %}
