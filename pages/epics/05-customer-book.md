---
title: Customer Book
---

# Customer Book

### Overview

Every organization keeps a book of the people and companies it trades with. It is the organization's own address book, and it is where future orders will point.

Customers can be added, browsed, opened, updated, and archived. Users can also extract customer candidates from images or files.

### Related / Out of scope

- **Related** — [Organization Onboarding]({{ site.baseurl }}{% link epics/04-organization-onboarding.md %}). An organization must exist first, and every request here names which organization it is for.
- **Out of scope** — Who may belong to an organization and what each role means. That is set up with the organization itself.
- **Out of scope** — Checking an image's or file's candidates against customers already stored in the book. The only duplicate check made when reading an image, PDF, CSV file, or Excel file is between candidates found within that same image or file.
- **Not built yet** — Orders. Agreed in [Sales Order Management]({{ site.baseurl }}{% link epics/10-sales-order-management.md %}) (issue 672): an order points at an active customer, and a business's order may name one of its active contacts. Orders keep the customer's details as entered on the order, and whether the customer is a person or a business as copied from the book, so renaming or archiving a customer never changes them. Nothing places or records an order yet.
- **Not built yet** — Invoicing. A customer's tax ID and VAT (Value Added Tax) ID are recorded for future invoices, but nothing issues an invoice yet. Still open for invoicing: a legal name separate from the display name, a registered office address, the country as a fixed code rather than free text, VAT rates, and checking a VAT ID against the European Union's VIES (VAT Information Exchange System) service (user decision, issue 607).
- **Not built yet** — Search and paging. The list can be narrowed to an explicit set of customer identifiers, but it still returns all matching active customers in one go, sorted by name.
- **Not built yet** — Using the customer's language. Every customer carries one language, English, Greek or Russian (functional rule 7), but nothing in the product uses it yet. Business contacts get no language.

### Requirements across the epic

Every request in this epic names the organization it applies to, and only touches that organization's book. Nothing here can see another organization's customers.

#### Functional

1. A customer is either a **person** or a **business**, chosen when they are added and fixed for good. There is no converting one into the other.
2. Only businesses have **contacts** — the individual people you deal with inside that company. A contact is never itself a customer and can never be the target of an order.
3. A customer's name must be unique among that organization's active customers **of the same kind**. A person and a business may share a name, and archiving a customer frees their name for reuse.
4. Customers and business contacts are **archived**, never deleted. Archiving either one is permanent.
5. A customer may have any number of email addresses and phone numbers. Each business contact has at most one email address and one phone number, and no address.
6. A customer has no address, exactly one address marked as both shipping and billing, or exactly two addresses, one shipping and one billing in either order. Whenever addresses are sent, anything else is rejected: three or more, two of the same type, a single shipping-only or billing-only address, or a both-purposes address alongside another.
7. Every customer, person or business, has exactly one language: English, Greek or Russian (see **Customer language** below). It is English unless another one is chosen. Business contacts have no language. *Before this round, customers had no language (nothing is stored live yet; user decision).*
8. A business contact's full name must be unique among that business's active contacts, compared exactly as written, with capital letters counting, so `Maria Georgiou` and `maria georgiou` are different names. Contacts at different businesses may share a name, and archiving a contact frees its name. *Before issue 607, a business could have any number of contacts with the same full name (user decision).*

#### Non-functional

1. Every request needs a signed-in person who has finished personal onboarding, and who belongs to the organization named in the request.
2. Reading is open to any user of the organization. Adding, changing, archiving and managing contacts are limited to owners and admins.
3. When a request contains several problems at once, all of them are reported together rather than one at a time, and each is tied to the exact entry that caused it — including the position of a contact inside a business — by its [field path]({{ site.baseurl }}{% link error-responses.md %}#field-paths).
4. Adding several customers at once is all-or-nothing. If any one of them fails, none of them are stored.
5. A missing, invalid, or expired access token is refused with the same error code used everywhere else in the product for a rejected access token.

### User flow

Unlike the earlier epics, these steps are not a single journey. They are the stages of a customer's life in the book, and each stands on its own.

1. [User Adds a Customer](#1-user-adds-a-customer)
2. [User Browses the Customer Book](#2-user-browses-the-customer-book)
3. [User Opens a Customer](#3-user-opens-a-customer)
4. [User Updates a Customer](#4-user-updates-a-customer)
5. [User Manages a Business's Contacts](#5-user-manages-a-businesss-contacts)
6. [User Archives a Customer](#6-user-archives-a-customer)
7. [User Checks Whether a Customer Name Is Free](#7-user-checks-whether-a-customer-name-is-free)
8. [User Extracts Customers from an Image or File](#8-user-extracts-customers-from-an-image-or-file)

### Prerequisites

**Which organization** — every request names the organization whose book it is touching, and the person must belong to it.

**Roles** — what an organization user may do here:

| **Role** | **May read** | **May add, change, archive** |
| --- | --- | --- |
| Owner | Yes | Yes |
| Admin | Yes | Yes |
| User | Yes | No |

**Customer status** — a customer is `Active` or `Archived`. New customers start active. Archiving is one-way.

**Business contact status** — a contact is `Active` or `Archived`. New contacts start active. Archiving is one-way; archived contacts keep their details.

**Default contact details** — email and phone lists may be left empty. When a list has entries, exactly one of them must be marked as the default. Addresses have no default.

**Address type** — every address is marked as shipping, billing, or both. Both (`ShippingAndBilling`) means one address serves both purposes. Functional rule 6 says which combinations are allowed.

**Customer language** — A customer's language is written as its two-letter lowercase code from [ISO 639-1](https://www.iso.org/standard/74575.html) (International Organization for Standardization, the international list of language codes). Only these three are accepted, exactly as written; other capitalisation, such as `EN`, is rejected (user decision):

| **Language** | **Value** |
| --- | --- |
| English | `en` |
| Greek | `el` |
| Russian | `ru` |

### 1. User Adds a Customer

**Who can reach this step: an owner or admin of the organization.**

- User chooses whether they are adding a person or a business.
- User fills in the name and whatever contact details and addresses they have.
- For a business they may also record the people they deal with there.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. User adds a person | - Stored as a person, active - May carry a tax ID and a VAT ID - Name must not match another active person in this organization |
| 2. User adds a business | - Stored as a business, active - May carry a tax ID and a VAT ID - Any contacts given are saved with it, all or nothing |
| 3. User adds several customers at once | - All are stored together or none are |
| 4. User adds a customer whose name is already taken by an active customer of the same kind | - Rejected as a conflict, naming what clashed - A person and a business may share a name; only same-kind clashes are refused |
| 5. User gives two contacts at the same business the same email or phone number | - Accepted - Contacts may share email and phone values, leave them blank, or have neither |
| 6. User submits several bad entries at once | - Every problem is reported together - Each is tied to the entry that caused it, including which contact inside which business (non-functional rule 3) |
| 7. User leaves the contact lists empty | - Accepted. The customer simply has no recorded contact details |
| 8. Someone with the ordinary user role tries to add a customer | - Rejected. Reading is open to everyone; changing is not |
| 9. User adds a customer with one address for both shipping and billing, or a shipping address and a billing address, where each address has at least one non-empty text field | - Every address is stored with its type - None is marked as a default - An empty list is accepted; the customer simply has no recorded address |
| 10. User gives an address with some text fields missing, but at least one field has content | - Accepted - The address is stored with the content that was supplied |
| 11. User gives an address whose text fields are all empty, with a type other than shipping, billing, or both, or any other combination of addresses | - Rejected and nothing is stored |
| 12. User chooses the customer's language | - Stored as given: `en`, `el` or `ru` |
| 13. User leaves the language out | - Stored as English (`en`) |
| 14. User gives any other language value, such as `fr`, `EN` or `en-GB` | - Rejected and nothing is stored |
| 15. User gives a person or a business a tax ID, a VAT ID, or both, in any country's format, such as `12345678L` and `CY12345678L` | - Each is stored as given, separately - Neither is checked for a format or for being unique |
| 16. User gives two contacts at the same business the same full name | - Rejected as a conflict and nothing is stored (functional rule 8) - Names that differ only in capital letters are different - Contacts at different businesses, including in one batch, may share a name - *Before issue 607, both contacts were stored* |

#### Requirements

1. A name is required. Everything else — contact details, addresses, tax ID, VAT ID, contacts — is optional.
2. A tax ID and a VAT ID may each be recorded for a person or a business. They are separate, free-text values: neither is checked for a format, such as a Cyprus one, nor for being unique. *Before issue 607, only a business could have a tax ID, and there was no VAT ID (user decision).*
3. When email or phone lists are given, every entry must be valid and exactly one must be marked as the default.
4. A name must be unique among active customers of the same kind within the organization.
5. Contacts at the same business may share email addresses and phone numbers, whether they are active or archived.
6. Adding several customers at once succeeds completely or not at all.
7. Every address text field is optional. Missing or null values are absent. Supplied values must contain 1–255 characters with no leading or trailing whitespace; empty or whitespace-only values are rejected for that field. An address must contain at least one non-empty text field, its type is required, and together the addresses must be an allowed combination (functional rule 6).
8. The language is optional, and must be exactly `en`, `el` or `ru` when given; other capitalisation and regional forms such as `en-GB` are rejected. Left out, it is English (`en`). This holds for one person, one business, and every customer in a mixed batch.
9. The contacts given with a business must have different full names (functional rule 8); a clash is a conflict, like a taken customer name. *(Issue 607.)*

#### Request / Response / Outcome

A customer can be added one at a time or as a mixed batch of people and businesses. The three forms carry the same two shapes — the mixed batch wraps them in lists:

| **What the user is adding** | **What is sent** |
| --- | --- |
| One person | One `CustomerBookIndividualPostRequest` |
| One business | One `CustomerBookBusinessPostRequest` |
| A mixed batch | `CustomerBookIndividualPostRequest[]` and `CustomerBookBusinessPostRequest[]` together |

The person and business forms are distinct. A person has a full name and no contacts; a business has a business name and may have contacts. Both may have a tax ID and a VAT ID.

**Request — CustomerBookIndividualPostRequest**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Full Name | `String` | 1–255 characters, trimmed | ✅ | The person's name |
| Emails | `CustomerEmailEntry[]` | Empty by default | ❌ | Contact email addresses. See **CustomerEmailEntry** below |
| Phone Numbers | `CustomerPhoneNumberEntry[]` | Empty by default | ❌ | Contact numbers. See **CustomerPhoneNumberEntry** below |
| Addresses | `CustomerAddressEntry[]` | Empty by default; otherwise one `ShippingAndBilling` entry, or one `Shipping` and one `Billing` entry | ❌ | Where they are. See **CustomerAddressEntry** below |
| Language | `Language` | `en`, `el` or `ru`; `en` by default | ❌ | The customer's language. |
| Tax ID | `String` | 1–255 characters, trimmed | ❌ | The person's tax identification number, such as a Cyprus tax identification code |
| VAT ID | `String` | 1–255 characters, trimmed | ❌ | The person's VAT registration number, such as `CY12345678L` |

**Request — CustomerBookBusinessPostRequest**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Business Name | `String` | 1–255 characters, trimmed | ✅ | The company's name |
| Emails | `CustomerEmailEntry[]` | Empty by default | ❌ | Contact email addresses. See **CustomerEmailEntry** below |
| Phone Numbers | `CustomerPhoneNumberEntry[]` | Empty by default | ❌ | Contact numbers. See **CustomerPhoneNumberEntry** below |
| Tax ID | `String` | 1–255 characters, trimmed | ❌ | The company's tax identification number, such as a Cyprus tax identification code |
| VAT ID | `String` | 1–255 characters, trimmed | ❌ | The company's VAT registration number, such as `CY12345678L` |
| Customer Business Contacts | `CustomerBusinessContactInsert[]` | Empty by default | ❌ | People inside the business. See **CustomerBusinessContactInsert** below |
| Addresses | `CustomerAddressEntry[]` | Empty by default; otherwise one `ShippingAndBilling` entry, or one `Shipping` and one `Billing` entry | ❌ | Where they are. See **CustomerAddressEntry** below |
| Language | `Language` | `en`, `el` or `ru`; `en` by default | ❌ | The business's language. |

The shapes used above and throughout this epic:

**CustomerEmailEntry**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Email | `String` | Standardised by [RFC 5322](https://www.rfc-editor.org/rfc/rfc5322) & [RFC 6854](https://www.rfc-editor.org/rfc/rfc6854); max 255 characters | ✅ | One contact email address |
| Is Default | `Boolean` | Exactly one entry in the list must be true | ✅ | Marks the email address to use by default |

**CustomerPhoneNumberEntry**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Phone Number | `PhoneNumberRequest` | — | ✅ | One contact number. See **PhoneNumberRequest** below |
| Is Default | `Boolean` | Exactly one entry in the list must be true | ✅ | Marks the number to use by default |

**PhoneNumberRequest**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Phone National Number | `String` | 1–255 characters, trimmed; must be a real number for its country | ✅ | The number without its country code |
| Phone Country Code | `String` | 1–255 characters, trimmed; must be a real country dialling code | ✅ | The country dialling code |

**CustomerAddressEntry**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Address | `AddressRequest` | — | ✅ | Where it is. See **AddressRequest** below |
| Address Type | `AddressType` | `Shipping`, `Billing` or `ShippingAndBilling` | ✅ | What the address is used for. `ShippingAndBilling` means one address serves both |

**AddressRequest**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Address Line 1 | `String` | 1–255 characters, no leading or trailing whitespace when present | ❌ | Street address |
| Address Line 2 | `String` | 1–255 characters, no leading or trailing whitespace when present | ❌ | Street address, continued |
| City | `String` | 1–255 characters, no leading or trailing whitespace when present | ❌ |  |
| Postal Code | `String` | 1–255 characters, no leading or trailing whitespace when present | ❌ |  |
| Country | `String` | 1–255 characters, no leading or trailing whitespace when present | ❌ | Free text, as the person types it |

**CustomerBusinessContactInsert**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Full Name | `String` | 1–255 characters, trimmed | ✅ | The contact's name |
| Role | `String` | 1–255 characters, trimmed | ❌ | What they do there |
| Email | `String` | Standardised by [RFC 5322](https://www.rfc-editor.org/rfc/rfc5322) & [RFC 6854](https://www.rfc-editor.org/rfc/rfc6854); max 255 characters | ❌ |  |
| Phone Number | `PhoneNumberRequest` | — | ❌ |  |

**Response**

Adding one person or one business returns only the new customer's identifier. A mixed batch returns only the new customer identifiers, with individuals first and businesses second, preserving the order within each input list. To get a business's contact identifiers, open its business details.

**Response — one individual**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Customer ID | `UUID` | Canonical 36-character form | ✅ | The new customer's identifier |

**Response — one business**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Customer ID | `UUID` | Canonical 36-character form | ✅ | The new customer's identifier |

**Response — a mixed batch**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Customer IDs | `UUID[]` | Individuals first, then businesses; order within each list is preserved | ✅ | Identifiers of the new customers; may be empty |

**Outcome**

- The customer is stored as active, fixed as either a person or a business.
- The customer is stored with the language given, or English when none was given.
- For a business, any contacts given are stored along with it.
- For a batch, every customer in it is stored together, or none is.
- On any refusal nothing at all is stored.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - One or more fields are invalid, reported together - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request - A language other than `en`, `el` or `ru`, including `EN` or `en-GB`; rejected before other field errors are reported |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The person's role does not allow changes - The organization is archived |
| 409 | `CONFLICT_ERROR` | - A customer of this kind already has that name - Two contacts given with one business have the same full name |
| 500 | `INTERNAL_SERVER_ERROR` | - The person does not belong to the organization - Unexpected error |

### 2. User Browses the Customer Book

**Who can reach this step: any user of the organization.**

- User opens the customer book and sees everyone currently in it.
- User may provide a set of customer identifiers to see only those customers.
- The list is sorted by name, ignoring capitalisation.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. User opens the customer book | - Every active customer in the organization is returned - Each entry says whether it is a person or a business - Sorted by name, ignoring capitalisation |
| 2. The organization has archived customers | - Archived customers do not appear - There is no way to list them again - See [gap 3](#3-archiving-is-final-and-archived-customers-cannot-be-found-again) |
| 3. The organization has no customers yet | - An empty list is returned |
| 4. User supplies customer identifiers | - Matching active customers are returned once each - Missing, archived, or other-organization identifiers are omitted without an error |
| 5. User supplies no identifiers or an empty list | - Every active customer is returned |

#### Requirements

1. Any user of the organization may read the customer book, whatever their role.
2. The list contains only active customers.
3. Each entry carries enough to show a row and open it: the identifier, the name, and whether it is a person or a business.
4. The list is sorted by name, ignoring capitalisation.
5. An optional identifier list narrows the result. An omitted or empty list means all active customers.

#### Request / Response / Outcome

**Request**

The request names the organization and may include an identifier list. There is no text search or paging.

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Customer IDs | `UUID[]` | Empty by default | ❌ | Return only these active customers; missing, archived, or foreign identifiers are omitted |

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Customers | `CustomerSummary[]` | Sorted by name, ignoring capitalisation | ✅ | The book. See **CustomerSummary** below |

**CustomerSummary**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Customer ID | `UUID` | Canonical 36-character form | ✅ | Identifies the customer, used to open them |
| Name | `String` | — | ✅ | The person's or business's name |
| Customer Type | `CustomerType` | `Individual` or `Business` | ✅ | Which kind, so the right screen can be opened |

**Outcome**

Nothing changes. This step only reads.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The organization is archived |
| 500 | `INTERNAL_SERVER_ERROR` | - The person does not belong to the organization - Unexpected error |

### 3. User Opens a Customer

**Who can reach this step: any user of the organization.**

- User picks a customer from the book.
- The summary says whether the customer is a person or a business, and the app uses that kind to choose the matching details request.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. User opens an existing individual or business | - Their full details are returned, including customer contact details, every address with its type, and the tax ID and VAT ID when recorded - A business also includes its active business contacts - The app chooses the individual or business details request using the kind shown in the summary |
| 2. User opens a customer that has been archived | - Their details are unavailable, just like a customer that is missing |
| 3. User opens a customer that does not exist | - Reported as a server error rather than "not found" — see [gap 1](#1-looking-up-an-unavailable-customer-is-reported-as-a-server-error) |

#### Requirements

1. The app opens an individual or business through its matching details request, using the kind shown in the customer summary.
2. Archived customers cannot be opened. Their customer and contact details remain stored.
3. A business read includes active contacts and omits archived contacts. An individual read has no business contacts.
4. Both reads always return the customer's language.

#### Request / Response / Outcome

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Customer ID | `UUID` | Canonical 36-character form | ✅ | Which customer to open |

The app uses the customer's kind from the summary to choose the matching individual or business details request. Each response contains only the fields for that kind. A business includes active contacts; archived contacts are omitted.

**Response — Individual**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Customer ID | `UUID` | Canonical 36-character form | ✅ | Identifies the customer |
| Full Name | `String` | — | ✅ | The person's name |
| Emails | `CustomerEmailEntry[]` | May be empty | ✅ | Every recorded email address, each marked default or not |
| Phone Numbers | `CustomerPhoneNumberEntry[]` | May be empty | ✅ | Every recorded number, each marked default or not |
| Addresses | `CustomerAddressEntry[]` | May be empty | ✅ | Every recorded address, each with its type |
| Language | `Language` | `en`, `el` or `ru` | ✅ | The customer's language. |
| Tax ID | `String` | — | ❌ | Present when recorded |
| VAT ID | `String` | — | ❌ | Present when recorded |

**Response — Business**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Customer ID | `UUID` | Canonical 36-character form | ✅ | Identifies the customer |
| Business Name | `String` | — | ✅ | The company's name |
| Emails | `CustomerEmailEntry[]` | May be empty | ✅ | Every recorded email address, each marked default or not |
| Tax ID | `String` | — | ❌ | Present when recorded |
| VAT ID | `String` | — | ❌ | Present when recorded |
| Phone Numbers | `CustomerPhoneNumberEntry[]` | May be empty | ✅ | Every recorded number, each marked default or not |
| Addresses | `CustomerAddressEntry[]` | May be empty | ✅ | Every recorded address, each with its type |
| Language | `Language` | `en`, `el` or `ru` | ✅ | The business's language. |
| Customer Business Contacts | `CustomerBusinessContact[]` | May be empty; active contacts only | ✅ | Active business contacts; archived contacts are omitted |

**CustomerBusinessContact**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Customer Business Contact ID | `UUID` | Canonical 36-character form | ✅ | The contact's identifier, used for later updates or archiving |
| Full Name | `String` | — | ✅ | The contact's name |
| Role | `String` | — | ❌ | Present only if recorded |
| Email | `String` | — | ❌ | Present only if recorded |
| Phone Number | `PhoneNumberRequest` | — | ❌ | Present only if recorded |

**Outcome**

Nothing changes. This step only reads.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The organization is archived |
| 500 | `INTERNAL_SERVER_ERROR` | - No available customer of that kind with that identifier - The person does not belong to the organization - Unexpected error |

### 4. User Updates a Customer

**Who can reach this step: an owner or admin of the organization.**

- User opens a customer and changes their details.
- For a business, the same change may insert, update, or archive its contacts.
- The kind of customer can never be changed — only their details.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. User changes an active customer's details | - The change is saved - Omitted email, phone, and address lists stay unchanged - An explicit empty list (`[]`) clears that detail - A non-empty list validates and replaces the whole detail - Single fields left out are left as they were - A null tax ID or VAT ID clears it - Supplied names, tax IDs and VAT IDs replace them; names cannot be cleared |
| 2. User renames a customer to a name another active customer of the same kind already has | - Rejected as a conflict |
| 3. User changes a customer that has been archived | - Nothing happens, and the change is reported as successful - See [gap 2](#2-changes-to-an-archived-customer-are-silently-discarded) |
| 4. User changes a customer that does not exist | - Nothing happens, and it is reported as successful |
| 5. Someone with the ordinary user role tries to make a change | - Rejected |
| 6. User replaces an address with some text fields missing, but at least one field has content | - Accepted - The partial address is stored |
| 7. User replaces an address whose text fields are all empty | - Rejected and nothing is stored |
| 8. User changes a business and its contacts together | - Customer fields and all contact changes are applied atomically |
| 9. A contact to update is missing, archived, or belongs to another business | - The whole change is rejected and nothing is stored |
| 10. A contact to archive is missing, archived, or belongs to another business | - Nothing changes for that contact and the request still succeeds |
| 11. User changes a missing or archived business | - Nothing happens, and the change is reported as successful |
| 12. A contact ID is repeated in either list, or appears in both update and archive lists | - Rejected with a validation error before any change is stored |
| 13. User changes a customer's language, or leaves it out | - A supplied `en`, `el` or `ru` replaces it - Left out, it stays as it was - It cannot be cleared, and any other value is rejected with nothing stored |
| 14. User adds or renames a business contact to a full name another active contact at that business already has, or gives two contacts in the same change the same name | - Rejected as a conflict and nothing is stored (functional rule 8) - Archived contacts do not count - *Before issue 607, the change was stored* |
| 15. In one change, user archives or renames a contact and gives its old name to another contact, such as archiving the old `Maria Georgiou` while adding a new one, or renaming `John` to `Jon` and `Jon` to `John` | - Accepted, because only the result of the whole change counts - Rejected as a conflict only when two active contacts of that business still share a name afterwards - *Issue 607, user decision* |

#### Requirements

1. Only active customers can be changed. The kind is fixed at creation and never changes.
2. Email, phone, and address lists are nonnullable and replaced entirely when supplied, rather than merged. Leaving a list out keeps it, an explicit empty list (`[]`) clears it, and a non-empty list validates and replaces it.
3. Names are optional replacement fields: leaving one out keeps the current name, and a name cannot be cleared. The tax ID and the VAT ID, for a person or a business, are nullable: leaving one out keeps the current value, null clears it, and a supplied value replaces it. *Before issue 607, only a business had a tax ID, and there was no VAT ID (user decision).*
4. A rename must still leave the name unique among active customers of the same kind.
5. Address text fields are optional, but every address must contain at least one non-empty text field; an address with all five fields empty is rejected.
6. Business contact changes are part of the business update and are atomic with its other fields. Contacts not named in a list remain unchanged.
7. New contacts are active. An update changes only the fields supplied; an archive is permanent and keeps the contact's details.
8. A missing, archived, or foreign contact referenced for update rejects the whole business update. A missing, archived, or foreign contact named for archive is ignored, matching the catalogue's update and archive behavior.
9. Contact IDs must be unique within each list and across the update and archive lists. Duplicate or overlapping IDs are rejected before any write.
10. The language is an optional replacement field for both kinds, like the name: leaving it out keeps it, a supplied `en`, `el` or `ru` replaces it, and it can never be cleared.
11. A business's active contacts must have different full names once the whole change is applied (functional rule 8). Within one business update, a name freed by archiving or renaming one contact may be given to another contact in the same change; a clash that remains afterwards, including one between two contacts in the change, is rejected as a conflict. Only one business is updated at a time; adding several customers at once frees no name, so a clash there is always a conflict. *(Issue 607, user decision.)*

#### Request / Response / Outcome

There are two ways to update, one per kind, and the customer identifier is part of the request path. Updating a person through the business form finds nothing, and changes nothing.

**Request — updating a person**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Full Name | `String` | 1–255 characters, trimmed; cannot be cleared | ❌ | Replacement name; leave out to keep the current name |
| Emails | `CustomerEmailEntry[]` | Nonnullable; omitted keeps; empty clears; non-empty replaces the whole list | ❌ | Send the complete set, not just additions |
| Phone Numbers | `CustomerPhoneNumberEntry[]` | Nonnullable; omitted keeps; empty clears; non-empty replaces the whole list | ❌ | Send the complete set, not just additions |
| Addresses | `CustomerAddressEntry[]` | Nonnullable; omitted keeps; empty clears; non-empty replaces the whole list; when non-empty, one `ShippingAndBilling` entry, or one `Shipping` and one `Billing` entry | ❌ | Send the complete set, not just additions |
| Language | `Language` | `en`, `el` or `ru`; cannot be cleared | ❌ | Replacement language; leave out to keep the current one. |
| Tax ID | `String` | 1–255 characters, trimmed; explicit null clears it | ❌ | Replacement tax ID; leave out to keep the current value |
| VAT ID | `String` | 1–255 characters, trimmed; explicit null clears it | ❌ | Replacement VAT ID; leave out to keep the current value |

**Request — updating a business**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Business Name | `String` | 1–255 characters, trimmed; cannot be cleared | ❌ | Replacement name; leave out to keep the current name |
| Emails | `CustomerEmailEntry[]` | Nonnullable; omitted keeps; empty clears; non-empty replaces the whole list | ❌ | Send the complete set, not just additions |
| Tax ID | `String` | 1–255 characters, trimmed; explicit null clears it | ❌ | Replacement tax ID; leave out to keep the current value |
| VAT ID | `String` | 1–255 characters, trimmed; explicit null clears it | ❌ | Replacement VAT ID; leave out to keep the current value |
| Phone Numbers | `CustomerPhoneNumberEntry[]` | Nonnullable; omitted keeps; empty clears; non-empty replaces the whole list | ❌ | Send the complete set, not just additions |
| Addresses | `CustomerAddressEntry[]` | Nonnullable; omitted keeps; empty clears; non-empty replaces the whole list; when non-empty, one `ShippingAndBilling` entry, or one `Shipping` and one `Billing` entry | ❌ | Send the complete set, not just additions |
| Language | `Language` | `en`, `el` or `ru`; cannot be cleared | ❌ | Replacement language; leave out to keep the current one. |
| Customer Business Contacts Insert | `CustomerBusinessContactInsert[]` | Empty by default | ❌ | Contacts to add as active contacts |
| Customer Business Contacts Update | `CustomerBusinessContactUpdate[]` | Empty by default | ❌ | Existing contacts to change |
| Customer Business Contacts Archive | `CustomerBusinessContactArchive[]` | Empty by default | ❌ | Existing contacts to archive permanently |

The customer identifier is supplied in the path for both forms. Individual updates have no contact lists. Business updates apply all three contact lists together with the business fields.

**CustomerBusinessContactUpdate**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Customer Business Contact ID | `UUID` | Canonical 36-character form | ✅ | Which existing contact to change |
| Full Name | `String` | 1–255 characters, trimmed | ❌ | Replacement name; omitted means unchanged |
| Role | `String` | 1–255 characters, trimmed | ❌ | Replacement role; null clears it |
| Email | `String` | Standardised email; max 255 characters | ❌ | Replacement email; null clears it |
| Phone Number | `PhoneNumberRequest` | A real number for its country | ❌ | Replacement phone; null clears it |

**CustomerBusinessContactArchive**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Customer Business Contact ID | `UUID` | Canonical 36-character form | ✅ | Identifies one contact to archive |

**Response**

Response is empty. A successful change answers with nothing but a success status — and so does a change that quietly did nothing, which is what makes [gap 2](#2-changes-to-an-archived-customer-are-silently-discarded) hard to notice.

**Outcome**

- For an active customer the details are replaced as described and nothing else changes.
- For an active business, contact inserts, updates, and archives are applied with the customer fields in one atomic change.
- For an archived or missing customer nothing is stored, and the answer is the same as success.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - One or more fields are invalid - A contact ID is duplicated or appears in both the update and archive lists - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request - A language other than `en`, `el` or `ru`, including `EN` or `en-GB`; rejected before other field errors are reported |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The person's role does not allow changes - The organization is archived |
| 409 | `CONFLICT_ERROR` | - An active customer of this kind already has that name - An active contact at this business already has that full name, or two contacts in the change share it |
| 500 | `INTERNAL_SERVER_ERROR` | - The person does not belong to the organization - A contact named for update is missing, archived, or belongs to another business - Unexpected error |

### 5. User Manages a Business's Contacts

**Who can reach this step: an owner or admin of the organization.**

- User manages the people they deal with inside a business as part of that business's update.
- Only businesses have contacts.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. User adds contacts to an active business | - The contacts are appended to the ones already there - Existing contacts are untouched |
| 2. User adds a contact whose email or phone number another contact at that business already has | - Accepted - Contacts may share email and phone values |
| 3. User adds a contact with no email and no phone number | - Accepted. Any number of contacts may have neither |
| 4. User changes an existing contact | - Only the supplied fields change - Fields left out stay as they were |
| 5. User archives contacts | - The named contacts become archived permanently and keep their details |
| 6. User updates a contact that is missing, archived, or belongs to another business | - The whole business update is rejected and no change is stored |
| 7. User archives a contact that is missing, archived, or belongs to another business | - Nothing changes for that contact and the request still succeeds |
| 8. User manages contacts on an archived or missing business | - Nothing happens, and it is reported as successful - See [gap 2](#2-changes-to-an-archived-customer-are-silently-discarded) |
| 9. A contact ID is repeated in either list, or appears in both update and archive lists | - Rejected with a validation error before any change is stored |
| 10. User adds or renames a contact to a full name another active contact at that business already has, or gives two contacts in the same change the same name | - Rejected as a conflict and no change is stored (functional rule 8) - A name used only by archived contacts is free - Names that differ only in capital letters are different - *Before issue 607, the change was stored* |
| 11. In one change, user archives or renames a contact and gives its old name to another contact | - Accepted, because only the result of the whole change counts (step 4 requirement 11) - *Issue 607, user decision* |

#### Requirements

1. Contacts belong to a business and are added to it, never created on their own.
2. Adding appends. It never replaces the contacts already recorded.
3. Contacts at the same business may share email addresses and phone numbers, whether they are active or archived. Contacts with neither are always allowed.
4. Updating a contact changes only supplied fields. Archiving a contact is permanent and keeps its details.
5. All contact changes and business-field changes in one update are applied atomically.
6. Archiving a business keeps its contacts and their states.
7. Contact IDs are unique within each list and across the update and archive lists.
8. A business's active contacts have different full names (functional rule 8). *(Issue 607.)*

#### Request / Response / Outcome

All contact lists are part of the business update described in [step 4](#4-user-updates-a-customer). They are optional and default to empty.

**Request** — inserting contacts

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Customer Business Contacts Insert | `CustomerBusinessContactInsert[]` | Empty by default | ❌ | The people to add as active contacts. Same shape as when adding a business, [described in step 1](#1-user-adds-a-customer) |

**Request** — updating contacts

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Customer Business Contacts Update | `CustomerBusinessContactUpdate[]` | Empty by default | ❌ | Existing contacts to change. See **CustomerBusinessContactUpdate** in step 4 |

**Request** — archiving contacts

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Customer Business Contacts Archive | `CustomerBusinessContactArchive[]` | Empty by default | ❌ | Which contacts to archive permanently. See **CustomerBusinessContactArchive** in step 4 |

**Response**

Response is empty.

**Outcome**

- Adding stores the new contacts alongside the existing ones.
- Updating changes the named active contacts and leaves all other contacts untouched.
- Archiving keeps the named contacts but removes them from active-contact use.
- If the business is archived or missing, nothing is stored or changed and the answer still reports success.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - One or more contacts are invalid - A contact ID is duplicated or appears in both the update and archive lists - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request - A language other than `en`, `el` or `ru`, including `EN` or `en-GB`; rejected before other field errors are reported |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The person's role does not allow changes - The organization is archived |
| 409 | `CONFLICT_ERROR` | - An active contact at this business already has that full name, or two contacts in the change share it |
| 500 | `INTERNAL_SERVER_ERROR` | - The person does not belong to the organization - A contact named for update is missing, archived, or belongs to another business - Unexpected error |

### 6. User Archives a Customer

**Who can reach this step: an owner or admin of the organization.**

- User retires a customer they no longer trade with.
- The customer leaves the book but their record is kept.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. User archives an active customer | - The customer becomes archived - They disappear from the customer book - Their contacts are kept - Their name becomes free for a new active customer of the same kind |
| 2. User archives a customer that is already archived, or does not exist | - Nothing happens, and it is reported as successful |
| 3. User wants an archived customer back | - Not possible. There is no way to reverse archiving - See [gap 3](#3-archiving-is-final-and-archived-customers-cannot-be-found-again) |

#### Requirements

1. Archiving works the same for a person and a business.
2. An archived customer and its contacts are kept in full but cannot be opened through customer details.
3. Archiving frees the name for reuse by a new active customer of the same kind.
4. Archiving cannot be undone.

#### Request / Response / Outcome

**Request**

The customer identifier is supplied in the request path. There is no request body.

**Response**

Response is empty, whether the customer was archived just now, was already archived, or never existed.

**Outcome**

- An active customer becomes archived and leaves the book. Their record and contacts are kept.
- Their name is released, so a new active customer of the same kind may take it.
- An already-archived or missing customer is left exactly as it was.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The person's role does not allow changes - The organization is archived |
| 500 | `INTERNAL_SERVER_ERROR` | - The person does not belong to the organization - Unexpected error |

### 7. User Checks Whether a Customer Name Is Free

**Who can reach this step: any user of the organization.**

- Before adding or renaming a customer, the user may check whether the name is available for that kind of customer.
- While updating a business, the user may also use the same check to ask whether a contact's full name is free among that business's active contacts, on its own or together with the customer's name. *(Issue 607, user decision.)*
- The check reserves nothing. A later add or update can still lose a race and return a conflict.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. User checks a name that no active customer of that kind uses | - The name is reported as free |
| 2. User checks a name used by an active customer of the same kind | - The name is reported as taken |
| 3. A customer of the other kind uses the name | - The name is still reported as free |
| 4. Only archived customers use the name | - The name is reported as free |
| 5. User checks the current name while updating that customer | - The current customer is ignored, so the name is reported as free unless another active customer of the same kind uses it |
| 6. User sends neither a name nor a contact full name, sends a name without the customer kind, or supplies an invalid name | - The request is rejected with a validation error - When neither a name nor a contact full name is sent, both are named - *Before issue 607, the name and kind were always required* |
| 7. User supplies an unknown customer kind | - The request is rejected while the request is read |
| 8. User checks a contact's full name, naming the business, and another active contact there has exactly that name | - The contact name is reported as taken - Capital letters count, so `maria georgiou` is free when only `Maria Georgiou` is taken |
| 9. Only archived contacts of that business, or contacts of other businesses, have the contact name | - The contact name is reported as free |
| 10. User checks a contact's current name while renaming that contact, giving the contact's identifier | - That contact is ignored, so the contact name is reported as free unless another active contact of the business has it |
| 11. The customer identifier matches no active business of this organization: missing, archived, a person, or another organization's | - The contact name is reported as free - The request is not rejected |
| 12. User sends a contact full name without the customer identifier, or an invalid contact full name | - The request is rejected with a validation error |
| 13. User sends a customer kind without a name, or a contact identifier without a contact full name | - The request is rejected with a validation error naming the field sent on its own |
| 14. User checks a business's name and one of its contact names together while updating that business | - Each is answered separately: the name check ignores the business itself, and the contact check compares against that business's active contacts |

#### Requirements

1. The check uses the same active, same-kind uniqueness rule as adding and updating.
2. A person and a business may have the same name.
3. Archived customers do not reserve names.
4. An optional customer identifier excludes that customer from the check, for use while updating.
5. The check does not reserve the name or change stored data.
6. The same check also answers for a contact's full name, using the contact-name rule of adding and updating (functional rule 8): exact match, capital letters counting, among the active contacts of the business named by the customer identifier. *(Issue 607, user decision.)*
7. At least one of the name and the contact full name must be sent; when neither is, both are named in the validation response. The kind is required whenever a name is sent. Each result is returned only when its own value was sent. *Before issue 607, the name and customer kind were always required and the name result was always returned.*
8. The customer identifier means the customer being updated: it is left out of the name check, as today, and it names the business for the contact check, where it is required. An optional contact identifier leaves that contact out of the contact check, for use while renaming it. A customer kind sent without a name, or a contact identifier sent without a contact full name, is rejected with a validation error naming that field. A customer identifier sent with only a name stays valid.
9. A new business that is not saved yet has no stored contacts, so there is nothing to check; clashes inside the form are the app's to spot. Both checks look only at what is saved: a name being freed and reused within the same unsaved change can show as taken, while saving that change is accepted ([step 4](#4-user-updates-a-customer) requirement 11).

#### Request / Response / Outcome

**Request**

The contact-name fields were added in issue 607.

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Name | `String` | 1–255 characters, trimmed. Required unless Business Contact Full Name is sent (always required before issue 607) | ❌ | The person or business name to check |
| Customer Type | `CustomerType` | `Individual` or `Business`. Required whenever Name is sent and rejected without Name (always required before issue 607) | ❌ | Which kind of customer to check |
| Customer ID | `UUID` | Canonical 36-character form; required when Business Contact Full Name is sent | ❌ | The customer being renamed, which the name check ignores; for the contact check, the business whose active contacts are compared |
| Business Contact Full Name | `String` | 1–255 characters, trimmed; comparison counts capital letters | ❌ | A contact's full name to check at the business |
| Customer Business Contact ID | `UUID` | Canonical 36-character form; rejected without Business Contact Full Name | ❌ | The contact being renamed, which the contact check ignores |

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Is Name Unique | `Boolean` | Present only when a name was sent (always present before issue 607) | ❌ | Whether an active customer of this kind already uses the name |
| Is Business Contact Full Name Unique | `Boolean` | Present only when a contact full name was sent | ❌ | Whether the contact name is free among the business's active contacts |

**Outcome**

Nothing changes and the check reserves nothing.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request - The customer kind is not `Individual` or `Business` |
| 400 | `VALIDATION_ERROR` | - Neither a name nor a contact full name was sent, with both named; a name was sent without the customer kind; a customer kind was sent without a name; a contact full name was sent without the customer identifier; a contact identifier was sent without a contact full name; or the name or contact full name is invalid - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The organization is archived |
| 500 | `INTERNAL_SERVER_ERROR` | - The person does not belong to the organization - Unexpected error |

### 8. User Extracts Customers from an Image or File

**Status: available.** The rules below for how the AI reads an image or file, including copying text exactly as printed (scenarios 43–45 and requirement 32), and combines a spreadsheet's general notes, have so far been checked only against a stand-in for the AI service, not the real one; until they are, treat them as intended behaviour. A file without a label row loses its first customer ([gap 6](#6-a-file-without-a-label-row-skips-its-first-customer)).

**Processing message limited to reading the upload.** Scenario 42 and the processing-message parts of scenarios 28–29 and requirements 4, 19, 21, 22, 24 and 33 are shipped as instructions to the AI. Whether the real AI service follows them has not yet been checked; until a manual check confirms it, treat them as intended behaviour. Requirement 33's processing-message rule has been checked once, on a two-customer file: asked to make every customer Russian, the AI gave both Russian, with no note. One small check does not show it holds every time.

**Who can reach this step: an owner or admin of the organization.**

- User already keeps a customer list somewhere else — on paper or in a spreadsheet — and wants it in the book without retyping it.
- There are four ways in: an image of something on paper (a business card, a printed grid, a handwritten note), a PDF (typed or scanned), a CSV file, or an Excel file (`.xls` or `.xlsx`).
- The user may add a short message to guide how the image or file is read.
- An AI model reads the image or file.
- The user gets back candidate people and businesses to look over, each saying which of its details were worked out, are missing, or are duplicated, marked when it needs attention, and carrying its own notes, plus processing notes on how many entries were found versus turned into candidates and general notes about the source.
- Nothing is stored. Candidates the user wants to keep are added the normal way, in [step 1](#1-user-adds-a-customer).

This step helps a business move its existing customer list into the product quickly, with as little retyping as possible.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. User sends an image, PDF, CSV file or Excel file with several clear entries | - Each comes back as a candidate person or business, whichever the AI judges it to be |
| 2. An entry has a name, but other details are unclear or missing | - Still a candidate, with a short note saying what was unclear - Optional details that the source simply does not show never mark it as needing attention |
| 3. An entry has content, but no readable name, no email a name can be worked out from, and no usable customer detail; text that is crossed out, struck through, scribbled over or wiped counts as removed by the writer, and a smudged or cut-off detail is not usable either | - Not a candidate, but counted as missed - Its row number appears in the unidentified-rows info note; for an image, this is the AI's best estimate of its position (requirement 5) - No general extraction note is written about it. *Before the notes change, an image or PDF could also get a general note about it (user decision).* |
| 4. An entry has no readable name at all, but an email a name can be worked out from | - For a person or a business contact, an email that looks like a person's name, such as `john.smith@example.com`, gives the name; never a role mailbox like `info@…` - For a business, one of its own emails on a company domain, such as `orders@acme-tools.com`, gives `Acme Tools`; never free email providers such as Gmail, Outlook, Hotmail, Yahoo or iCloud, and never a contact's email - The name is listed as an inferred field, the AI notes how it was worked out, and the candidate is not marked as needing attention - Never when any part of the name was readable, unless the processing message asks for it (scenario 28) - Only when the part before the @ splits into plausible name parts, so `ap.dse@…` gives no name. *Before this round, that was left to the AI's judgement (user decision).* |
| 5. Two candidates of the same kind in the same image or file share exactly the same name, as written when adding a customer (capital letters count) | - Both are marked as needing attention, each listing its name as a duplicate field - They are not merged - A person and a business with the same name are not duplicates - Candidates without a name are never duplicates - Never compared with customers already in the book |
| 6. Some entries could not be turned into candidates | - The first info note shows how many entries were processed out of the total, such as `Processed 3 of 4 entries` |
| 7. The image or file has nothing recognizable as a customer | - No candidates, and the first info note reads `Processed 0 of 0 entries`, or `Processed 0 of <n> entries` when the source has empty or unidentified rows - Not an error - The general extraction notes hold the fixed note `AI could not detect relevant customer data in this <source>.`, where `<source>` names the kind of upload. *Before this round, this wording was only an example (user decision).* |
| 8. The file's name is missing, malformed, has an unsupported extension, or does not match the actual content | - Rejected with `400 BAD_REQUEST_ERROR` - The file is never sent to the AI - Content that is recognisably another type, such as a photo named `.pdf`, is rejected - Content that matches no recognisable type, named `.pdf`, is sent to the AI as a PDF and fails as in scenario 41 |
| 9. The file cannot really be read as a CSV or Excel file, or is larger than 20 MB | - Rejected with a server error |
| 10. The AI service has a temporary failure that does not clear | - A server error and no candidates |
| 11. The AI service rejects the request or sends back something unusable | - A server error |
| 12. Someone with the ordinary user role tries this step | - Rejected, the same as adding a customer |
| 13. User reads the same image or file again | - Allowed freely; nothing is ever stored |
| 14. The source shows a contact person for a business | - The business candidate includes that contact only when it is on the business's own entry or row, under a clear contact label or grouping, or, in a spreadsheet, on a following row with no name of its own that only adds contact details - An uncertain link is noted - A separate entry with its own name is never made a contact just because it shares the company name - A detail on the business's own line, card heading or row, such as an email on its own company domain, the main phone or the address, stays with the business; a detail next to or under the contact's name, or an email named after the contact, goes to the contact; when it is unclear, the business keeps it, and a readable phone is never dropped for this reason |
| 15. User uploads an Excel workbook with several sheets | - Only the first sheet is read; the others are never mentioned |
| 16. User uploads a legacy `.xls` file | - Read the same way as `.xlsx` |
| 17. A spreadsheet row is completely blank | - Never a candidate, but counted in the total of the first info note - Its row number appears in the empty-rows info note, such as `Empty rows (1) at [6]` |
| 18. User uploads a spreadsheet with a very large number of rows | - Every row is read, in groups (requirement 14) - Row numbers and duplicate-name checks still refer to the whole file - General notes that say the same thing are combined (requirement 22) |
| 19. User sends a supported file whose name matches it | - Accepted and read - The name's extension is matched ignoring capitalisation |
| 20. An entry has one address with at least one non-empty text field | - It comes back as both shipping and billing (`ShippingAndBilling`), whatever the source says (requirement 16) - Missing or unclear fields are noted |
| 21. An address has some text fields missing, but at least one field has content | - The partial address is returned with a note saying what was missing or unclear - A missing part is noted as `<Parts> is missing` or `<Parts> are missing`, listing the parts in the order street, city, postal code, country, such as `Street, city and postal code are missing`; an unclear part gets `<Detail> partly unclear, please check` - The rest of the read carries on. *Before this round, the AI worded these notes freely, such as `Address is incomplete` (user decision to use these sentences, with "missing", not "not shown").* |
| 22. The source shows an address, but all five of its text fields are empty or unreadable | - That address is left out, and the AI notes it with `Empty address was left out`, or `Empty addresses were left out` for more than one. *Before this round, the AI worded this note freely (user decision).* - The candidate is still returned and is not marked as needing attention - If no address has any non-empty text field, the candidate's address list is empty - Empty address cells, or no address at all, are simply absent |
| 23. An entry has two or more distinct addresses with at least one non-empty text field | - The first two are kept, one shipping and one billing (requirement 16) - Each address left out gets its own note, such as `Address left out: 12 Main Street` - None of this marks the candidate as needing attention |
| 24. The same address appears more than once for one customer | - Identical addresses are merged before requirement 16 picks and types them - Addresses belonging to different customers are not merged |
| 25. The source shows a phone number, for a customer or a contact | - A code and number that together can be real, a real country code with a digit count possible for it, are kept - A code and number that together cannot be real are left out entirely, with the note `Phone number left out, not a real number` on the owner, and the candidate is not marked: the first group is not a real country code, such as `+563 30 626382`, `+808`, `+877`, `+87` or `+6 741`, or the digit count is impossible for the code, such as 16 digits given `+357`; only the length is judged, never the area code - A number with no code gets a code worked out from context, or guessed when the clues disagree, listed as an inferred field (requirement 19); when no code can be worked out, the number is kept with no code and the note `Country code is missing`, the code is listed as missing, and the candidate is marked as needing attention - A code with no number is left out, with the note `Phone number is missing` - A phone number whose number itself cannot be read is left out with `Phone number could not be fully read`, and the candidate is not marked (user decisions). *Before the reading-consistency rounds, a number with no `+` or `00` was kept without a code when no country was plausible, and a non-country prefix had no rule. In round 1, a non-country prefix kept all its digits with the note `Phone country code could not be determined`. In round 2, a number with no `+` or `00` always got a code, and a code alone had no rule.* |
| 26. The source shows an email, for a customer or a contact, that cannot be read | - That email is left out with the note `Email could not be fully read` (before this round worded freely, such as `An email address could not be read`; user decision) - The rest of the entry is kept, and the candidate is not marked as needing attention |
| 27. A business shows a contact with no readable name, and no email that looks like a person's name | - If the contact has a readable role, email or phone number (a readable national number is enough, even without a country code), it stays in the list without a name - The contact's name is listed as a missing field with the contact's position, and the business is marked as needing attention - With none of those, there is no contact and no note |
| 28. User supplies a processing message | - Only instructions about reading this upload into customer candidates are followed (requirement 24) - They take priority over the default reading rules, within the limits of requirement 24 - The notes never mention what the message changed - It may, for example, split one row into several customers, or complete a missing last name from the entry's email as an inferred field - A detail it asks to leave out is meant to count as absent, not missing; today a dropped country code or name is still reported missing ([gap 7](#7-a-detail-dropped-on-request-is-still-reported-missing)) |
| 29. The message is empty, whitespace-only, ambiguous, or conflicts with the source | - An empty message is treated as no message - Otherwise it is applied as far as the source supports; anything it could not settle is left to the default reading rules and not mentioned in the notes - The request is not rejected only for being ambiguous |
| 30. The processing message is longer than 2,000 characters after trimming | - Rejected with `400 BAD_REQUEST_ERROR` - The file is never sent to the AI |
| 31. A candidate has several email addresses or phone numbers | - The first in each list is marked as the default - When the source clearly marks one as the main one, it is listed first and so becomes the default; otherwise the source order decides |
| 32. An entry has no readable name and no email a name can be worked out from, but has at least one usable customer detail, such as a phone number with a readable national number even without a country code | - It comes back as a candidate without a name, as the person or business the AI judges it to be - Its name is listed as a missing field, and it is marked as needing attention - It counts as processed |
| 33. An entry shows only a name | - It comes back as a candidate with no other details, marked by the usual rules - Unless it is clearly a section heading that groups the entries below it - When unsure, it is kept with a note |
| 34. The source has titles, the uploader's own letterhead, slogans or taglines, dates, column label lines, repeated labels, totals, page numbers or footers | - None of these is an entry: not counted, and in neither row note - The AI notes each one in the general extraction notes, worded `Left out row <n>, <kind> "<text>", <beside>` for a spreadsheet and `Left out <kind> "<text>", <beside>` for an image or PDF, such as `Left out row 7, heading "WHOLESALE CLIENTS", nothing beside it` - `<kind>` is heading, title, column labels, total, date, page number, footer or letterhead, and `<beside>` is `nothing beside it` or what was seen beside it, such as `contact details beside it` - Column labels quote only the first label, such as `Left out row 17, column labels "Product", nothing beside it`; every other kind quotes the whole line exactly as printed (user decision) - A line with several cells, other than column labels, quotes all of them, joined by ", ", as for a spreadsheet row (user decision) - A row whose other cells name columns is column labels, not a heading - "Beside" means other printed content on the same row outside the quote; quoted cells are never beside it. *Before this round, neither was defined (user decision).* - That join is only for the cells of a table row: when a title and a date, or other pieces that are not table cells, share one printed row, each gets its own note with its own kind, naming the other as beside it, such as `Left out title "Customers", date beside it` and then `Left out date "12/03/25", title beside it` (user decision) - When no listed kind fits, the note has no kind word, `Left out row <n>, "<line>", <beside>` for a spreadsheet and `Left out "<line>", <beside>` for an image or PDF, and the AI never invents a kind; a slogan or tagline is such a line, with one note per printed line, quoted whole (user decision) - These notes come in source order (requirement 22). *Before the notes change, the AI chose the wording, and its examples differed, such as `Left out heading "WHOLESALE CLIENTS", nothing beside it` for an image (user decision).* |
| 35. A file column, or a kind of detail in an image, has no matching customer field, such as a balance, comment, birthday or loyalty tier | - Left out, and noted once in the general extraction notes, not per row or candidate; a file column is worded `The <label> column was not used` - In an image or PDF, each kind of unused detail belonging to an entry gets one note, `<Kind> were not used`, where `<Kind>` is one of Websites, Comments, Callback reminders, Balances, Birthdays, Loyalty tiers or Customer types (labels such as client or partner on a person; a business contact's role stays a real field) (user decision); the AI uses its own words only when no kind fits - A slogan or tagline is not such a detail: it is a left-out line with its own note (scenario 34) - Columns that are completely empty are skipped. *Before the notes change, the column wording was only an example. Before round 2, unused details in an image were worded freely. In round 2, the list was Websites, Comments, Callback reminders and Roles (user decisions).* |
| 36. A CSV or Excel file's first row looks like a customer rather than column labels | - It is used only to understand the columns - It is not read as a customer and not counted - One general note says the first row looked like data and was skipped, so the user can add that customer by hand - See [gap 6](#6-a-file-without-a-label-row-skips-its-first-customer) |
| 37. A phone number's country code is written with it, such as `+357` or `00357`, or in its own dialling-code column | - The country code counts as read, not inferred |
| 38. An entry's name is in another language, or its kind is not stated | - Names are kept as written, never translated - It is a business when it shows a legal form such as Ltd or ООО, a company or brand name, an email on its own company domain, or a contact who is someone else; otherwise a personal name is a person - A tax or VAT number, a contact that only repeats the entry's own name, a "Name / Company" heading, or the kind of source never decides it - A person's tax and VAT numbers are kept like a business's (requirement 31) |
| 39. The processing message makes entries give several candidates, such as "for each entry create 2 candidates" | - Each such entry still counts once as processed - A second info note, such as `Candidates created 440`, gives the number of candidates - That note is left out when every processed entry gave exactly one candidate |
| 40. User sends a PDF, typed or scanned, including one laid out as a table | - It is read like an image, as one whole document, so a customer or contact that continues onto the next page stays with its entry - Positions are counted top to bottom through all pages, starting at 1: the 3rd entry on page 2, after 20 entries on page 1, is at 23 - It never has empty rows, its first line is never skipped as a label row, and its general notes are never combined - The processing message applies as for an image |
| 41. User sends a PDF that is password-protected, damaged, or too long for the AI service (roughly 100 pages), or whose read runs out of time | - The page count is not checked and the PDF is not opened before it is sent - The AI service cannot read it, and the request fails with a server error and no candidates, the same as any other AI failure |
| 42. The processing message, or part of it, is not about reading this upload, such as a general question, a request for an opinion or a story, a request to reveal the AI's instructions, or abusive or hateful content | - That part is ignored; any part about reading the upload is still applied - The upload is extracted normally, and nothing in the response answers, repeats or quotes the ignored part - The general extraction notes contain the fixed note `Unrelated processing message instructions were ignored`, once - The request is not rejected - An upload with nothing recognizable as a customer still gives no candidates and its nothing-found note (scenario 7), alongside the fixed note |
| 43. A name, contact name, role, address detail, tax ID or VAT ID is clearly printed but looks misspelt | - It is returned exactly as printed, never corrected - A short note says it may be misspelled in the source, such as `Name may be misspelled in the source` - No correction is suggested - The candidate is not marked as needing attention |
| 44. Part of a name, contact name, role, address detail, tax ID or VAT ID cannot be made out | - Only the characters that can be seen are returned, never a different or more likely word - A short note names the unclear detail, such as `Name partly unclear, please check` - No other reading is suggested - The candidate is not marked as needing attention |
| 45. Text uses curly or straight quotes, capital letters, accents, abbreviations, punctuation or a particular alphabet | - All of it is kept exactly as printed - Only spaces at the start and end are removed, text printed over several lines is joined with one space, and repeated spaces inside the text become one - A word split across lines with a hyphen at the line end is joined without a space and keeps the hyphen - Separate first-name and last-name columns are joined with one space |
| 46. The source states an entry's language as English, Greek or Russian, such as a Language column or `speaks Greek`, including a regional form such as `en-GB`, `en-US`, `en-CY`, `el-CY` or `ru-RU` | - The candidate gets that language as read, a regional form counting as its base language (`en-GB` gives `en`) - No note |
| 47. The source does not state the language, and the candidate's own name has Greek letters and no Cyrillic, or Cyrillic letters and no Greek, such as `Γιώργος Παπαδόπουλος` or `ООО Ромашка` | - Greek (`el`) or Russian (`ru`), from the name's alphabet - The note `Language taken from the name` - Never listed as an inferred field and never marks the candidate |
| 48. The source does not state the language, and the name is in Latin letters, mixes Greek and Cyrillic, or is absent, such as `Andreas Georgiou` or a candidate without a name | - English (`en`) - The note `Language set to English by default` - Never listed as an inferred field and never marks the candidate - Nothing else is used as a clue: not the address, email, phone code or contacts' names (user decision) |
| 49. The source states a language other than English, Greek or Russian, such as French, `de` or `uk` | - English (`en`), without looking at the name - The note `Language <language> not supported, English used`, where `<language>` is the language's English name, such as `Language German not supported, English used` for `de` or `Language Ukrainian not supported, English used` for `uk`; when the AI cannot tell which language the value means, it writes the value as printed - Not listed as an inferred field and never marks the candidate |
| 50. A person's or business's entry shows a tax number, a VAT number, or both, such as `TIC: 12345678L` and `VAT No: CY12345678L` | - The label or column, matched to our field names, alone decides: a VAT label gives the VAT ID, a tax label gives the tax ID - The value's shape never decides, so `Tax ID: CY10203040X` is a tax ID - Each is copied exactly as printed (requirement 32) - A number labelled only as tax or only as VAT goes into that field only - A number whose label does not say which, or with no label, goes into both, so `Tax/VAT: 10012345A` gives tax ID `10012345A` and VAT ID `10012345A`, unless the processing message says otherwise |
| 51. Two contacts of the same business candidate have exactly the same full name, as written when adding a customer (capital letters count) | - Each contact's name is listed as a duplicate field, with its position, and the business is marked as needing attention - They are not merged - Contacts without a name are never duplicates - Contacts of different business candidates are never compared - Never compared with contacts already in the book - *Before issue 607, contacts were never duplicates (user decision)* |

#### Requirements

1. Every candidate carries the same details as a person or business added in [step 1](#1-user-adds-a-customer), whatever the source, plus its inferred, missing and duplicate fields, whether it needs attention, and its own extraction notes, and the AI decides which kind each entry is.
2. A candidate's name, and any contact's name, may be absent but is never empty when returned, and every other returned detail follows its field rule from step 1, or the whole read fails with a server error. Which addresses are returned is set out in requirement 15.
3. Whether a phone number is real for its country, and whether an email meets the full email standard, is only checked by the system when a candidate is actually added, although the AI already leaves out a phone number that plainly cannot be real (requirement 19; user decision); until then an email is returned as read, not lower-cased. A candidate's addresses are always an allowed combination (functional rule 6), because the system sets their number and types (requirement 16). The first email and the first phone number in each of a candidate's lists are marked as the default by the system, so the exactly-one-default rule never fails.
4. When no name at all can be read, a name may be worked out from an email, listed as an inferred field, noted by the AI, and counted as an ordinary candidate that does not need attention: a person's or a contact's name from an email that plainly looks like a person's name, which means the part before the @ splits into plausible name parts (so `ap.dse` does not; user decision), never a role mailbox or a meaningless address; a business's own name from the company domain of one of its own emails, never a free email provider, a meaningless or generic domain, or a contact's email. Never when any part of the name was readable, unless the processing message asks for it (requirement 24); a name worked out at the message's request is listed as inferred but gets no note (requirement 21).
5. An entry is one original customer row of a file, or one visible entry of an image, and counts once as processed when it gives at least one candidate, with or without a name. The info notes are, in order, `Processed <processed> of <total> entries`, then `Candidates created <count>` only when the candidates differ from the processed entries, then `Empty rows (<count>) at [<rows>]` and `Unidentified rows (<count>) at [<rows>]` only when they have rows, using the row numbers the person sees in their own file (the label row is row 1). The total is processed plus empty plus unidentified entries, so a file with 347 rows below the label row, one of them empty, reads `Processed 346 of 347 entries`. An image has no empty rows, and its row positions are the AI's top-to-bottom estimate, starting at 1. A PDF is treated as an image: it has no empty rows, and its positions are the AI's estimate counted straight through all its pages. An unidentified row has content but no readable name or usable customer detail, or, in an image, is an entry too unclear to return.
6. Candidates of the same kind whose names are exactly the same, with capital letters counting as they do when a customer is added, are each marked as needing attention across the whole image or file, but never compared with customers already in the book. Only candidates with a name are compared. Within one business candidate, contacts whose full names are exactly the same, with capital letters counting as they do when a business is added (functional rule 8), are each listed as duplicates and mark the business; only contacts with a name are compared, and never with contacts of another candidate or already in the book. *The contact part was added in issue 607.*
7. Only PNG, JPEG or WEBP images, PDFs, and files genuinely readable as CSV or Excel (`.xls` or `.xlsx`) are accepted, up to 20 MB, with no limit on the number of rows. Typed and scanned PDFs are both read, always in the same way as an image. A PDF's pages are not counted or checked: one the AI service cannot read fails the request with a server error.
8. The file's name is required, 1–255 trimmed characters, and must end in `.png`, `.jpg`, `.jpeg`, `.webp`, `.pdf`, `.csv`, `.xls` or `.xlsx` matching the actual file, ignoring capitalisation, or the request is rejected with `400 BAD_REQUEST_ERROR` and the file is never sent to the AI. When the content matches no recognisable type, a `.pdf` name is trusted and the AI service decides (scenario 41).
9. Nothing is ever kept — no customer, no contact, and no copy of the image or file — and a candidate only becomes a customer once added through [step 1](#1-user-adds-a-customer).
10. A business candidate includes a contact only when it is on the business's own entry or row, under a clear contact label or grouping, or, in a spreadsheet, on a following row with no name of its own that only adds contact details. An uncertain link is noted, and a separate named entry is never made a contact because it shares the company name.
11. Only the first sheet of an Excel workbook is read.
12. A completely blank spreadsheet row is never a candidate, but it counts towards the total in the first info note and its row number appears in the empty-rows info note.
13. When the AI service cannot be reached, or its answer cannot be used, the read ends with a server error and no candidates.
14. Large spreadsheets are read in groups of up to 100 rows, up to 4 groups at a time, and if any group fails the whole read fails with no partial candidates.
15. An address is returned when at least one of its five text fields has content, even if it is partial, with a note for missing or unclear fields; an address whose five fields are all blank is left out, and a candidate with none left keeps an empty address list.
16. The AI marks each address as shipping or billing as best it can, and the system keeps the first two non-empty ones: one alone is `ShippingAndBilling`; two stay as marked when they are one `Shipping` and one `Billing`, in either order, and otherwise the first becomes `Shipping` and the second `Billing`. Each address left out gets one note, `Address left out: <value>`, using its first non-empty field of address line 1, address line 2, city, postal code and country, in that order; setting a type adds no note.
17. Every candidate lists its inferred fields (worked out rather than read), its missing fields (absent), and its duplicate fields (its name matches another candidate of the same kind in the same upload, or a contact's name matches another contact of the same business candidate), each as a path to that value in the candidate, listed under **FieldInfo** below. The client uses each path to mark the matching input red (missing or duplicate) or yellow (inferred).
18. A candidate needs attention when it has any missing or duplicate field: its name is missing (requirement 26) or duplicated (requirement 6), a contact's name is missing or duplicated (requirement 6), or a phone number, its own or a contact's, has no country code. Inferred fields never mark a candidate.
19. A country code written with the number, such as `+357` or `00357`, or in its own dialling-code column, counts as read, and the phone is kept when code and number together can be real. A number with no code gets one worked out from context, listed as an inferred field; when none can be worked out, it is kept with no code and the note `Country code is missing`, and a code with no number is left out with `Phone number is missing` (scenario 25; user decision). When the clues agree, the note is `Country code taken from <source>`, always worded "Country code", never "Phone country code". A basis from the entry itself, such as its own address or the number's own format, is noted on the customer, in pictures and PDFs as in spreadsheets; only a basis shared by the whole source, `the country used across the <source>`, is written once in the general notes, and a candidate gets its own basis note only when its basis differs from that shared note (user decision). *In round 2, a number with no `+` or `00` always got a code, and in pictures and PDFs an address basis could be noted once at top level.* When the clues conflict, the AI still gives its most plausible code, trusting the number's length and format and the country used across the source or the processing message over the address, with the note `Country code <code> guessed, the address is in <country>`, such as `Country code +357 guessed, the address is in Greece`. A number that plainly cannot be real, because its first group is not a real country code or its digit count is impossible for its code, is left out entirely with the note `Phone number left out, not a real number` (scenario 25; user decision). A code worked out from the processing message is listed as inferred but gets no basis note (requirement 21). *Before this round, a number was kept without a code when no country was plausible, a non-country prefix had no rule, and the notes were worded freely, such as `Country code +357 guessed, but the city is in Greece`. In the first reading-consistency round, a non-country prefix kept all its digits with the note `Phone country code could not be determined`, and basis notes were repeated on each candidate (user decisions).*
20. A detail that cannot be read is left out and noted, and never marks a candidate: an unreadable email, a phone number whose number cannot be read, or an address whose five text fields are all empty. An email, phone number, tax ID or VAT ID is returned only when every character can be read clearly; if any part is smudged, overwritten, hidden by glare, cut off or uncertain, it is left out with a note such as `Phone number could not be fully read`, never returned in part, because a partial value would fail validation later. Details the source does not show, such as empty cells or columns, are simply absent. Partial addresses and addresses left out because only two are kept never mark a candidate either. A detail left out at the processing message's request is meant to be absent rather than missing, but today a dropped country code or name is still reported missing ([gap 7](#7-a-detail-dropped-on-request-is-still-reported-missing)).
21. Each candidate's extraction notes are the AI's short observations, such as `Email could not be fully read`, plus one system note per address left out, in this order: about the candidate, about its addresses, the left-out address notes, then about each contact; they are never de-duplicated. Every note the AI writes, here and in the general extraction notes, has at most ten words, one point (in a left-out line note, the quoted text does not count toward the ten words, while the words around it stay within them; user decision), plain everyday words and no semicolon, such as `Country code taken from the other numbers`. No note, on a candidate or in the general extraction notes, ever mentions the processing message, quotes it, answers it, or says what it changed, apart from the one fixed note in requirement 24.

    These notes are fixed sentences that the AI uses exactly, never reworded:
    - an unreadable detail: `<Detail> could not be fully read`, such as `Phone number could not be fully read`;
    - a partly unclear detail: `<Detail> partly unclear, please check`;
    - a value that looks misspelt: `<Detail> may be misspelled in the source`, such as `Name may be misspelled in the source`;
    - a partial address: `<Parts> is missing` or `<Parts> are missing`, parts in the order street, city, postal code, country (scenario 21);
    - empty addresses: `Empty address was left out` or `Empty addresses were left out` (scenario 22);
    - a phone number that cannot be real: `Phone number left out, not a real number` (scenario 25; user decision);
    - a phone number with no code that cannot be worked out: `Country code is missing`; a code with no number: `Phone number is missing` (scenario 25; user decision);
    - an inferred name or country code: `<Field> taken from <source>`, such as `Name taken from the email`, where a phone code's field is always `Country code` and `<source>` is one of the address, the other numbers, the email, the number or the country used across the file, picture or PDF, and the AI uses its own words only when none fits (user decision);
    - an unused kind of detail belonging to an entry in an image or PDF: `<Kind> were not used`, with `<Kind>` one of Websites, Comments, Callback reminders, Balances, Birthdays, Loyalty tiers or Customer types (scenario 35; user decision);
    - a guessed country code that conflicts with the address: `Country code <code> guessed, the address is in <country>` (requirement 19; user decision);
    - a value longer than 255 characters: `<Detail> was too long and was cut` (requirement 32; user decision);
    - an unclear link between a contact and a business: `Contact link to this business is unclear` (requirement 10; user decision);
    - a language worked out from the name: `Language taken from the name`; a language defaulted to English: `Language set to English by default`; a stated language that is not supported: `Language <language> not supported, English used`, with the language's English name, or the value as printed when it cannot be told (requirement 33; user decision);
    - nothing found: `AI could not detect relevant customer data in this <source>.` (scenario 7);
    - a left-out line (scenario 34), an unused column (requirement 29) and the ignored-message note (requirement 24), as before.

    Any other observation stays in the AI's own short words. *Before this round, most of these were examples worded freely, such as `Country code +357 added, based on the other numbers` (user decision).*
22. The general extraction notes are the AI's comments about the source as a whole, plus the fixed ignored-message note when requirement 24 calls for it, which appears once. By default they come in this order of kinds:
    1. the note that the first row looked like data and was skipped (requirement 30);
    2. how the labels were read;
    3. left-out lines (scenario 34), in source order: a spreadsheet by row number, smallest first; an image or PDF row by row, top to bottom, page by page, and at the same height the left before the right. Tables side by side are read separately: each table's row is its own line, never joined with the next table's (user decision). Customers and entries in tables side by side are read one table at a time, the left table first, each top to bottom; the row-by-row order is only for left-out notes (user decision). *Before this round, an image was read top to bottom, finishing each column before the next;*
    4. unused columns, in column order, and unused kinds of detail in an image (requirement 29);
    5. shared assumptions, such as one country code for the whole source;
    6. the note that no relevant customer data was detected;
    7. the fixed ignored-message note.

    This order is a strong default: the AI may depart from it when the source calls for it. For a spreadsheet read in two or more groups, notes that say the same thing are combined into one, every other note is kept exactly as written, and the combined list follows the same order of kinds, then source order. If combining fails, each group's notes come back unchanged, so a note may repeat, and the read still succeeds. An image's or a PDF's general notes are never combined, because the whole source is read at once. *Before the notes change, the AI chose the order of the general notes, and combining kept each note in the order it first appeared (user decision).*
23. An optional processing message is 1–2,000 characters after trimming; an empty or whitespace-only message counts as none, and a longer one is rejected with `400 BAD_REQUEST_ERROR` before the file is sent to the AI.
24. Only instructions about how to read this upload into customer candidates are followed: which entries to include, skip, split or group, what columns, labels or details mean, default country codes, and how to fill fields from what the source shows. Anything else, such as a question, a request for an opinion, story or other writing, a request to reveal the AI's instructions, or abusive or hateful content, is ignored; the rest of the message is still applied, the upload is extracted normally, the request is not rejected, and the general extraction notes contain the fixed note `Unrelated processing message instructions were ignored`, once. Instructions inside the source itself are never followed. The followed instructions apply to the whole upload and every spreadsheet group, and may change anything about how the source is read, taking priority over the default reading rules, including how details are worked out and how unreadable details are handled. Three things stay fixed: every result still fits the response's rules, and a request that cannot fit is applied as far as possible without a note; it never adds details the source does not support; and the system still works out the counts, the duplicate and missing fields and needs-attention, so the message cannot hide missing or unclear data. An entry it asks to skip is counted nowhere, not even as unidentified; a detail it asks to leave out is covered by requirement 20. It is never stored or returned.
25. When the source clearly marks one email address or phone number as the main one, the AI lists it first, so it becomes the default; otherwise each list keeps the source order.
26. When no name can be read or worked out from an email, the AI is asked to still return the entry as a candidate, without a name, if it has at least one usable customer detail: a readable email, a phone number with a readable national number (a country code is not needed), an address with at least one non-empty text field, a tax ID, a VAT ID, or a contact. It is asked to keep a contact without a name only if the contact has a readable role, email or phone number, where a phone number with a readable national number counts even without a country code; otherwise there is no contact and no note.
27. An entry with only a name is a candidate with no other details, unless it is clearly a section heading that groups the entries below it; when unsure, it is kept with a note.
28. Titles, the uploader's own letterhead, slogans and taglines, dates, column label lines, repeated labels, totals, page numbers and footers are not entries: they are not counted, appear in neither row note, and the AI notes each one in the general extraction notes, in the wording of scenario 34. A line repeated on every page of a PDF is noted once.
29. A file column, or a kind of detail in an image, with no matching customer field is left out and noted once in the general extraction notes, never per row or candidate; a file column is worded `The <label> column was not used`, and a kind of detail belonging to an entry in an image or PDF `<Kind> were not used`, with `<Kind>` one of Websites, Comments, Callback reminders, Balances, Birthdays, Loyalty tiers or Customer types (scenario 35; user decision). A slogan or tagline is a left-out line instead (requirement 28). Columns that are completely empty are skipped.
30. A CSV or Excel file's first row is always treated as the label row. When it looks like a customer instead, it is used only to understand the columns, is not read as a customer or counted, and gets one general note saying it looked like data and was skipped, so the user can add that customer by hand ([gap 6](#6-a-file-without-a-label-row-skips-its-first-customer)). A PDF has no label row, so its first line is read like any other.
31. Names are kept as written, never translated or corrected (requirement 32). An entry is a business when it shows a legal form in any language (such as Ltd, GmbH, ООО or ΕΠΕ), a company or brand name rather than a personal name, an email on its own company domain, or a contact person who is someone other than the entry itself; otherwise a personal name is a person. A tax or VAT number, a contact that only repeats the entry's own name, a heading that allows both such as "Name / Company", and the kind of source never decide it, so every AI setting makes the same choice. A person and a business both keep their tax and VAT numbers. The source's own label or column is first matched to our field names, and only that decides the field: a number labelled as VAT, such as VAT, VAT No, ΦΠΑ or НДС, is the VAT ID; a number labelled as tax, such as Tax ID, TIC, ΑΦΤ, ΑΦΜ or ИНН, is the tax ID. The value itself never decides the field, so `Tax ID: CY12345678L` is a tax ID, and it is copied exactly as printed, never adding or removing a prefix such as `CY` (requirement 32). A number with a tax-only or VAT-only label goes into that field only. A number whose label does not say which, such as `Tax/VAT: 10012345A`, or that has no label, goes into both fields with the same value, copied exactly as printed, with no note, unless the processing message says otherwise (requirement 24; user decision). Such a value follows each field's own rules, so one that cannot be fully read is left out of both with the two notes `Tax ID could not be fully read` and `VAT ID could not be fully read`, and one longer than 255 characters is cut in both with `Tax ID was too long and was cut` and `VAT ID was too long and was cut`. *Before issue 607, a person's tax number was left out with the note `Tax number shown but not kept`, and there was no VAT ID (user decision).*
32. Free-text details are copied exactly as printed, from every source: a person's or business's name, a contact's name and role, the five address text fields, the tax ID and the VAT ID. They are never corrected, completed, expanded, translated, re-cased, re-punctuated or re-quoted, and never replaced with a more likely word; only spaces at the start and end are removed, commas, semicolons and full stops that only separate or end the text are dropped (so `закупки.` gives `закупки`, while the full stop in an abbreviation such as `г.` stays), text printed over several lines is joined with one space, and repeated spaces inside the text become one. Punctuation that is not printed is never added, so `Evia Flowers Ltd` stays `Evia Flowers Ltd`. Address text is the one other exception: it is split into its fields, following the common convention, with Cyprus, the main market for now, in mind. Line 1 is the street with its number, as printed, such as `Makariou Avenue 25`, or a PO box such as `Τ.Θ. 12345`; an area or district name printed together with the street stays in line 1 with it, in printed order, so `Βιομηχανική Περιοχή, Οδός 3, Μονάδα Β` gives line 1 `Βιομηχανική Περιοχή, Οδός 3` and line 2 `Μονάδα Β` (user decision); line 2 holds only a building name and the units inside it, such as `Kennedy Business Centre, 2nd floor, Office 201`, even when printed on the same line as the street, and is empty when there is none; the postcode, city and country go in their own fields, so `1065 Nicosia` gives postcode `1065` and city `Nicosia`, and a city is never translated. A State, Region, Province or County column is never the city: the city stays empty and that column gets the not-used note (requirement 29; user decision). The same punctuation rule applies where the text is split into fields, so `London E8 3RT, UK.` gives city `London` and country `UK`, `Лиговский пр., 52, офис 14,` gives line 1 `Лиговский пр., 52` and line 2 `офис 14`, and `г. Казань,` gives the city `г. Казань`; everything else stays as printed. A word split across lines with a hyphen at the line end is joined without a space and keeps the hyphen, so `Extra-` and `virgin` give `Extra-virgin`. Separate first-name and last-name columns are still joined into one name with one space, each part copied exactly. A value longer than 255 characters keeps its first 255 characters exactly as printed, with a short note such as `Address was too long and was cut`, so the read never fails. A clearly printed value that looks misspelt is kept as printed, with a short note that it may be misspelled in the source. When part of a value cannot be made out, only the visible characters are returned, with a short note naming the unclear detail. Neither note suggests another reading, and neither marks the candidate as needing attention (requirement 18). Text is copied character by character: it is never changed to a known word, place or brand; accents are never added or removed; each character keeps its printed alphabet, and a look-alike letter follows the letters around it; codes are copied digit by digit, never adding a digit or dropping one that can be read. When unsure, the AI returns what it can see with the partly-unclear note, and text cut off at the edge always gets that note. *Before this round, only the copy-as-printed rule above was stated (user decision).* Emails and phone numbers keep their own rules (requirements 3, 19 and 20), and a name worked out from an email (requirement 4) is unaffected. A processing message may ask for any rewording that uses only what the source shows, such as spelling, capital letters, expanded abbreviations or translation; it is applied without a note (requirements 21 and 24).
33. Every candidate, person or business, has exactly one language, `en`, `el` or `ru`; business contacts have none. It is decided in this order:
    1. a language the processing message sets is used, with no note (requirement 21); one it cannot meet, such as French, is left to the rules below, with no note about the message (requirement 24);
    2. a language the source states for the entry is used as read, with no note, and a regional form such as `en-GB`, `el-CY` or `ru-RU` counts as its base language (user decision); a stated language other than the three gives English with the note `Language <language> not supported, English used`, where `<language>` is its English name, such as `German` for `de`, or the value as printed when the AI cannot tell which language it means (user decision);
    3. otherwise only the alphabet of the candidate's own name decides: Greek letters and no Cyrillic give Greek with the note `Language taken from the name`, Cyrillic letters and no Greek give Russian with the same note;
    4. anything else, including Latin letters, both alphabets, or no name, gives English with the note `Language set to English by default`.

    No other clue is used, such as the address, email, phone code or a contact's name (user decision). The language is never listed as an inferred, missing or duplicate field, and never marks a candidate as needing attention (user decision). If the AI returns no language, the candidate is English, without a note (user decision).

#### Request / Response / Outcome

One upload carries whichever of the four the user has — an image, a PDF, a CSV file, or an Excel file — in the same request shape; the server works out which it was sent.

**Request**

The body is the image or file itself, as with every other upload in this product. The organization travels in a header, since the body carries the file. The file's name is a required header; its extension must match the actual file, and it is never stored. The processing message is an optional header and is never stored either.

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Organization ID | `UUID` | Canonical 36-character form | ✅ | Which organization's book this is for. Travels in the request's header |
| File | Binary | PNG, JPEG or WEBP; PDF; or genuinely readable as CSV or Excel (`.xls` or `.xlsx`); up to 20 MB | ✅ | The image or file to read, sent as the request body |
| File Name | `String` | 1–255 characters, trimmed; supported extension (`.png`, `.jpg`, `.jpeg`, `.webp`, `.pdf`, `.csv`, `.xls` or `.xlsx`) matching the actual format, ignoring letter case | ✅ | The file's name, sent as a header. It is never stored |
| Processing Message | `String` | 1–2,000 characters after trimming; empty or whitespace-only counts as none | ❌ | Optional instructions for reading the uploaded source, which take priority over the default reading rules; anything not about reading the upload is ignored (requirement 24). Sent as a header. It is never stored |

**Response — `CustomerBookFileAiExtractPostResponse`**

In this response, a list with nothing in it is left out rather than sent empty, so a client treats a missing list as empty. That is why those lists are marked not required below.

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Individual Candidates | `CustomerIndividualCandidate[]` | Left out when empty | ❌ | Recognized people, in whatever order the source listed them |
| Business Candidates | `CustomerBusinessCandidate[]` | Left out when empty | ❌ | Recognized businesses, in whatever order the source listed them |
| Info Notes | `String[]` | Always starts with the processed-of-total summary; a candidates-created count only when it differs from the processed entries; empty-row and unidentified-row summaries only when they have rows | ✅ | Processing summaries for this source |
| Extraction Notes | `String[]` | Left out when empty; plain strings, one point each, no bullet prefix | ❌ | The AI's general comments about the source, including when no customer data could be detected, plus the fixed ignored-message note when it applies (requirement 24); for a spreadsheet read in two or more groups, notes that say the same thing are combined into one, but may repeat if combining fails (requirement 22) |

**CustomerIndividualCandidate**

The details follow the same field rules as **CustomerBookIndividualPostRequest** ([step 1](#1-user-adds-a-customer)). The checks in requirement 3 are left until the candidate is added.

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Full Name | `String` | 1–255 characters, trimmed | ❌ | The person's name, as read or worked out from an email; absent when not readable, which marks the candidate |
| Emails | `CustomerEmailEntry[]` | Left out when empty; the first entry is the default | ❌ | Readable email addresses; one that cannot be read is left out and noted |
| Phone Numbers | `CustomerPhoneNumberEntryCandidate[]` | Left out when empty; the first entry is the default | ❌ | Phone numbers as read. See **CustomerPhoneNumberEntryCandidate** below |
| Addresses | `CustomerAddressEntry[]` | Left out when empty; otherwise one `ShippingAndBilling` entry, or one `Shipping` and one `Billing` entry | ❌ | Addresses as read, at most two, each with its type |
| Language | `Language` | `en`, `el` or `ru` | ✅ | The person's language, as stated, from the name's alphabet, or English (requirement 33). |
| Tax ID | `String` | 1–255 characters, trimmed | ❌ | The person's tax identification number, when readable (requirement 31) |
| VAT ID | `String` | 1–255 characters, trimmed | ❌ | The person's VAT registration number, when readable (requirement 31) |
| Inferred Fields | `FieldInfo[]` | Left out when empty | ❌ | Details worked out rather than read. See **FieldInfo** below |
| Missing Fields | `FieldInfo[]` | Left out when empty | ❌ | Details that are absent and must be supplied before adding |
| Duplicate Fields | `FieldInfo[]` | Left out when empty | ❌ | Details that match another candidate of the same kind in the same upload |
| Needs Attention | `Boolean` | True exactly when Missing Fields or Duplicate Fields is non-empty | ✅ | Whether the user must fix something before adding |
| Extraction Notes | `String[]` | Left out when empty; plain strings, one point each, no bullet prefix | ❌ | The AI's own observations about the person, then about each of its addresses, then a note for each address left out |

**FieldInfo**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Path | `String` | A JSON Pointer ([RFC 6901](https://www.rfc-editor.org/rfc/rfc6901)) from the candidate object, with 0-based list positions; one of `/fullName`, `/businessName`, `/phoneNumbers/{i}/phoneNumber/phoneCountryCode`, `/customerBusinessContacts/{i}/fullName`, `/customerBusinessContacts/{i}/phoneNumber/phoneCountryCode` | ✅ | The exact value in the candidate this is about, such as `/phoneNumbers/1/phoneNumber/phoneCountryCode` for the second phone's country code |

**CustomerPhoneNumberEntryCandidate**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Phone Number | `CustomerPhoneNumberCandidate` | — | ✅ | One phone number. See **CustomerPhoneNumberCandidate** below |
| Is Default | `Boolean` | True for the first entry in the list only | ✅ | Marks the number to use by default |

**CustomerPhoneNumberCandidate**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Phone National Number | `String` | 1–255 characters, trimmed | ✅ | The number without its country code |
| Phone Country Code | `String` | 1–255 characters, trimmed | ❌ | The country dialling code, as read, or worked out or guessed from context; absent only when no code can be worked out (note `Country code is missing`), which marks the candidate |

**CustomerBusinessCandidate**

The details follow the same field rules as **CustomerBookBusinessPostRequest** ([step 1](#1-user-adds-a-customer)), handled the same way as **CustomerIndividualCandidate**.

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Business Name | `String` | 1–255 characters, trimmed | ❌ | The company's name, as read or worked out from its email domain; absent when not readable, which marks the candidate |
| Emails | `CustomerEmailEntry[]` | Left out when empty; the first entry is the default | ❌ | Readable email addresses; one that cannot be read is left out and noted |
| Tax ID | `String` | 1–255 characters, trimmed | ❌ | The company's tax identification number, when readable (requirement 31) |
| VAT ID | `String` | 1–255 characters, trimmed | ❌ | The company's VAT registration number, when readable (requirement 31) |
| Phone Numbers | `CustomerPhoneNumberEntryCandidate[]` | Left out when empty; the first entry is the default | ❌ | Phone numbers as read |
| Addresses | `CustomerAddressEntry[]` | Left out when empty; otherwise one `ShippingAndBilling` entry, or one `Shipping` and one `Billing` entry | ❌ | Addresses as read, at most two, each with its type |
| Language | `Language` | `en`, `el` or `ru` | ✅ | The business's language, as stated, from the business name's alphabet, or English (requirement 33). |
| Customer Business Contacts | `CustomerBusinessContactCandidate[]` | Left out when empty; best-effort | ❌ | People inside the business, when the source identifies them. See **CustomerBusinessContactCandidate** below |
| Inferred Fields | `FieldInfo[]` | Left out when empty | ❌ | Details of the business or its contacts worked out rather than read. See **FieldInfo** above |
| Missing Fields | `FieldInfo[]` | Left out when empty | ❌ | Details of the business or its contacts that are absent and must be supplied before adding |
| Duplicate Fields | `FieldInfo[]` | Left out when empty | ❌ | Details that match another business candidate in the same upload, or a contact's name that matches another contact of this business |
| Needs Attention | `Boolean` | True exactly when Missing Fields or Duplicate Fields is non-empty | ✅ | Whether the user must fix something before adding |
| Extraction Notes | `String[]` | Left out when empty; plain strings, one point each, no bullet prefix | ❌ | The AI's own observations about the business, then about each of its addresses, then a note for each address left out, then the AI's observations about each contact |

**CustomerBusinessContactCandidate**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Full Name | `String` | 1–255 characters, trimmed | ❌ | The contact's name, as read or worked out from an email; absent when not readable, which marks the business |
| Role | `String` | 1–255 characters, trimmed | ❌ | What they do there, when readable |
| Email | `String` | Shaped like `name@domain.tld`, with no spaces; max 255 characters; the full email standard is checked only when added (requirement 3) | ❌ | The contact's email, when readable; one that cannot be read is left out and noted |
| Phone Number | `CustomerPhoneNumberCandidate` | — | ❌ | The contact's phone number, when its number is readable; its country code may be absent, which marks the business |

Examples: `Processed 12 of 16 entries`, `Empty rows (2) at [3, 5]`, and `Unidentified rows (2) at [7, 11]` are separate info notes; one row reads `Empty rows (1) at [6]` or `Unidentified rows (1) at [7]`. When the processing message turns 346 entries into 440 candidates, the notes read `Processed 346 of 347 entries`, `Candidates created 440` and `Empty rows (1) at [6]`. An image with 3 candidates and two entries it could not read reads `Processed 3 of 5 entries` and `Unidentified rows (2) at [4, 9]`. `The image is cropped` belongs in the general extraction notes, and `An email address could not be read` in a candidate's extraction notes, as does `Address left out: 12 Main Street` for a third address with line 1 `12 Main Street` and city `Nicosia`, or `Address left out: Nicosia` for one with only a city. A business whose name matches another business candidate lists `/businessName` as a duplicate field; a business whose first and third contacts are both `Maria Georgiou` lists `/customerBusinessContacts/0/fullName` and `/customerBusinessContacts/2/fullName` as duplicate fields (not built yet), while `Maria Georgiou` and `maria georgiou` are not duplicates; a person without a name lists `/fullName` as a missing field; a business whose second contact has no name lists `/customerBusinessContacts/1/fullName` as a missing field; a person whose first phone number's country code was worked out from their address lists `/phoneNumbers/0/phoneNumber/phoneCountryCode` as an inferred field, and so does a person whose 8-digit number `96334221` was given `+357` even though their city is `Θεσσαλονίκη`, with a note saying the code is a guess that does not match the city. Only missing and duplicate fields mark a candidate as needing attention; inferred fields and notes never do.

**Outcome**

- Nothing is stored: no customer, no contact, no processing message, and no copy of the image or file. The response is not remembered either.
- The image or file is read by an outside AI service and not kept afterwards.
- A missing, malformed or mismatched file name, or a processing message over 2,000 characters, stops the request before the file is sent to the AI.
- Each candidate shows which of its details were worked out, which are missing (a name, a contact's name, or a phone country code), and whether its name, or a contact's name, is duplicated, so the user can fix it first, and its notes explain anything that was left out. An entry with usable details but no readable name still comes back, without a name, for the user to complete.
- Using a candidate means adding it through [step 1](#1-user-adds-a-customer), like anything typed in by hand, where every check is made.
- The first info note shows when entries were missed — say `Processed 3 of 4 entries` — and the row notes point straight to them; for an image or PDF the positions are the AI's best estimate. A `Candidates created` note appears only when the number of candidates differs from the entries processed.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `BAD_REQUEST_ERROR` | - The organization id header is missing - The required file name header is missing or malformed - The filename extension is missing, unsupported, or does not match the actual file, including a file that is not a supported image, PDF, CSV or Excel file - The processing message is longer than 2,000 characters after trimming |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The person's role does not allow this - The organization is archived |
| 500 | `INTERNAL_SERVER_ERROR` | - The upload could not be read, or is larger than 20 MB - The file is not genuinely readable as a CSV or Excel file - The person does not belong to the organization - The AI service could not be reached, or sent back something that could not be used, including a PDF it cannot read because it is password-protected, damaged or too long, or because its content is not a PDF - Unexpected error |

### Known gaps and open questions

Everything above describes what the product does today. Nothing in this section exists yet; each one needs a product answer before it can be built.

#### 1. Looking up an unavailable customer is reported as a server error

Opening a customer that does not exist, has been archived, or asking for a person through the business screen, comes back as a server error rather than "not found".

These are ordinary cases: a stale link, a bookmark to something since archived, or simply the wrong screen for that kind of customer. The person is told the product is broken.

This is the same shape as [Organization Onboarding gap 3]({{ site.baseurl }}{% link epics/04-organization-onboarding.md %}#3-not-belonging-to-an-organization-is-reported-as-a-server-error), which applies here too: on every step, naming an organization the person does not belong to is a server error. The two should be answered together.

**To decide:** whether a missing or wrong-kind customer should be a plain "not found".

#### 2. Changes to an archived customer are silently discarded

Changing an archived customer, or adding and removing its contacts, does nothing at all — and reports success. The same happens for a customer that does not exist.

Nothing distinguishes "saved" from "quietly ignored". Someone who already has a customer's screen open when a colleague archives it can submit a change and see it accepted, then find it gone.

The reasoning is that archiving already achieves what the edit wanted. That holds for archiving something twice; it does not hold for someone typing a new phone number into a form.

**To decide:** whether editing an archived customer should say so. The customer can no longer be opened after archiving, but a screen already open may still be submitted.

#### 3. Archiving is final, and archived customers cannot be found again

Archiving cannot be undone, the customer book lists only current customers, and archived customer details cannot be opened. There is no way to browse or search archived ones. Customer and contact details remain stored.

Together that means an accidental archive is unrecoverable in practice: the stored record cannot be reached through the product.

**To decide:** whether archiving can be reversed, and whether archived customers should be listable. If reversing is allowed, restoring a customer whose name has since been taken by a new active one needs an answer.

#### 4. Nothing prevents a contact being attached to a person

Contacts belong to businesses, but only the product's own screens and requests keep it that way; the stored data itself would accept a contact on a person.

Nothing today creates such a record, but a future change or a direct data fix could leave a person carrying contacts no screen would ever show.

**To decide:** whether the rule should be enforced where the data is kept, rather than only in the code path that happens to write it.

#### 5. Nothing limits how often an image or file can be read

[Extracting customers from an image or file](#8-user-extracts-customers-from-an-image-or-file) can be used as often as an owner or admin likes, with no limit per person, per organization, or overall. Each read goes to an outside AI service, which costs money, so nothing stops it being used far more than the migration it is meant for needs.

**To decide:** whether a limit is needed, and if so what it should be.

#### 6. A file without a label row skips its first customer

When [extracting customers from a file](#8-user-extracts-customers-from-an-image-or-file), the first row is always treated as the label row. In a file without labels, that first customer is skipped with a note.

The user has to add that customer by hand.

**To decide:** whether files without a label row should be detected, so the first customer is read.

#### 7. A detail dropped on request is still reported missing

When [extracting customers](#8-user-extracts-customers-from-an-image-or-file) with a processing message that asks for phone country codes to be left out, each number comes back without its code but is still listed as missing, and the candidate is marked as needing attention. A name, or a contact's name, that the message asks to leave out is treated the same way. Scenario 28 and requirements 20 and 24 intend such a detail to count as absent, so it would not mark the candidate.

Every such candidate then looks as though it needs fixing, and it cannot be added until the user supplies the very detail they asked to drop.

**To decide:** whether a detail dropped on request should stop counting as missing, and if so how the system should tell it apart from one that could not be read.

#### 8. Unreadable request values lack the bad-request code

A request value that cannot be read at all is refused with status 400 before any check runs, but without the `BAD_REQUEST_ERROR` code. Examples are a malformed customer or contact identifier, a value outside its fixed list such as an unknown customer kind, language or address type, a missing required field, and a wrongly typed value. Its body comes from the request reader, so a client looking for that code will not find it. A malformed organization identifier is reported as a server error (500) instead. A missing organization identifier correctly returns `BAD_REQUEST_ERROR`.

This applies to every step in this epic except the extraction ([step 8](#8-user-extracts-customers-from-an-image-or-file)), which returns `BAD_REQUEST_ERROR` as described. The error tables above still name `BAD_REQUEST_ERROR` for these values, such as an unknown language or customer kind. A later product-wide fix will correct them row by row. The same holds in [Catalogue gap 15]({{ site.baseurl }}{% link epics/06-catalogue.md %}#15-unreadable-request-values-lack-the-bad-request-code). This was worked out from the request-reading library's code and has not been observed over HTTP.

**Deferred:** a later product-wide fix will make these responses carry `BAD_REQUEST_ERROR` and correct the error tables row by row.

{% include abbreviations.md %}
