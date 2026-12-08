---
title: Sales Order Management
---

# Sales Order Management

### Overview

An organization records the sales orders its customers place: who ordered, which catalogue items, how many, at what price, and when they should be delivered. Below, "order" always means a sales order. Owners and admins place orders, correct them, move them through their statuses and archive them. Everyone in the organization can find an order by searching, filtering and sorting a paged list. Each organization keeps a few order settings that the app uses to fill in new orders.

**Status: agreed for issue 672, not built yet.** Every step below is agreed behaviour that nothing in the product does yet.

### Related / Out of scope

- **Related** — [Customer Book]({{ site.baseurl }}{% link epics/05-customer-book.md %}). Every order points at one of its customers, and a business's order may name one of its contacts.
- **Related** — [Catalogue]({{ site.baseurl }}{% link epics/06-catalogue.md %}). Every order line points at one of its items and variants.
- **Related** — [Organization Management]({{ site.baseurl }}{% link epics/08-organization-management.md %}). Its roles decide who may do what here, and an archived organization's orders can no longer be reached.
- **Out of scope** — Keeping customers and catalogue items up to date. The app uses the customer book and the catalogue to fill in the order form, and changing them never changes an order.
- **Not built yet** — Draft orders and file upload. Agreed for a later round (issue 672):
  - Uploading an image, PDF, CSV file or Excel file saves a **draft** straight away, holding whatever the AI found.
  - A draft is a separate record, not an order status. It may lack any detail, but every detail it has follows its normal rule.
  - Completing a draft applies every rule of [placing an order](#3-user-places-an-order) and turns it into a `Submitted` order. Only then does it get its order number.
  - Discarding a draft archives it for good; drafts never expire on their own.
  - Drafts are listed oldest first, without paging.
  - To link the draft, the AI receives the organization's active catalogue items and variants and every active customer's name, phone numbers and emails, plus each active business contact's name and phone number.
  - Typed orders never become drafts.
  - Still to discuss: suggesting that an item not in the catalogue, or a new customer, be added alongside the draft.
- **Not built yet** — Orders received through WhatsApp. A later epic will turn messages into drafts. Orders already carry a source, so these orders will be told apart.
- **Not built yet** — Monthly projections, per customer and for all customers. They are deferred, and what they show is not yet decided.
- **Not built yet** — A full history of who changed what on an order. It will be a separate epic. Today an order keeps only when it was placed, its status, and when that status last changed.
- **Not built yet** — Public holidays and closure dates in the order settings.
- **Not built yet** — VAT (Value Added Tax) on orders, and invoicing. An order's value has no VAT split.
- **Not built yet** — Reordering, sending an order confirmation to the customer, printing or exporting an order, discounts, payment status, partial deliveries, taking ordered quantities off stock, placing several orders at once, and restoring an archived order.

### Requirements across the epic

Every request names the organization it applies to, and only touches that organization's orders and settings.

#### Functional

1. Every order is for one customer from the customer book. An order for a business may also name one of that business's contacts; an order for a person never names a contact.
2. An order has at least one line. Each line points at one catalogue item and one of its variants. One order can hold several different variants, and the same variant may appear on several lines, each with its own quantity and price. Lines keep the order in which they were entered.
3. The app fills in the customer's and the items' details from the customer book and the catalogue, and the user may change any of them before saving. The order stores those details exactly as sent: it does not check them against the customer book or the catalogue, and later changes there never change an order. The customer details kept are its name, VAT ID, one email and one phone number; no tax ID and no language are kept. The one exception is whether the customer is a person or a business, which the server copies from the customer book whenever the customer is set or changed.
4. What the order points at is checked whenever it is set:
   - the customer must be an active customer of the organization;
   - a contact must be an active contact of that business;
   - each line's variant must be a non-archived, `Active` variant of that line's item, and the item must be non-archived and `Active`.
5. A line's value is its quantity times its unit price, rounded half-up to whole cents. An order's total is the sum of its line values. Every order is in one currency, `EUR`, `USD` or `GBP`; nothing is ever converted.
6. Every order gets a random [order number](#prerequisites) when it is placed. It never changes, and it is never reused within the organization, not even by archived orders.
7. An order is `Submitted`, `Completed` or `Cancelled`. Any status may be changed to any other, together with any other change, and the order records when its status last changed.
8. An order can be archived in any status, and archiving cannot be undone. An archived order can no longer be updated, its status included, but it can still be found in the order list through the archived filter and opened read-only.
9. The app sends every date and time with its time-zone offset, such as `2026-12-08T14:30:00+02:00`, and the app shows them in the device's own time zone. The server stores every time in universal time, and every date and time it returns is in universal time, written with `Z`.
10. Every order keeps one time-zone offset: the one its dates were sent with, such as `+02:00`. All dates sent in one request must carry the same offset, or the request is refused. An order never copies the organization's time-zone setting: the app uses the setting to fill in a new order, and the user may give one order a different offset. An update that sends dates replaces the order's offset with theirs, even when it sends only one of them; a stored date that is not sent keeps its moment and is shown in the new offset.
11. No order can be placed until the organization's [order settings](#prerequisites) have been saved.

#### Non-functional

1. Every request needs a signed-in person who has finished personal onboarding and belongs to the organization named in the request. A missing, invalid or expired access token is refused with the error used everywhere else in the product.
2. Reading is open to every user of the organization. Saving settings, placing, updating (including the status) and archiving orders are limited to owners and admins.
3. When a request has several problems, all of them are reported together, each tied to the exact field that caused it by its [field path]({{ site.baseurl }}{% link error-responses.md %}#field-paths).
4. The order list is paged. A page holds 20 orders unless the app asks for another size, and never more than 100. Both numbers are one configuration for the whole product, set by the team rather than by each organization.
5. Every filter and sort of the order list stays quick as an organization's orders grow.

### User flow

These are separate operations on an organization's orders, not one journey.

1. [Owner or Admin Saves the Order Settings](#1-owner-or-admin-saves-the-order-settings)
2. [User Reads the Order Settings](#2-user-reads-the-order-settings)
3. [User Places an Order](#3-user-places-an-order)
4. [User Browses and Searches Orders](#4-user-browses-and-searches-orders)
5. [User Opens an Order](#5-user-opens-an-order)
6. [User Updates an Order or Its Status](#6-user-updates-an-order-or-its-status)
7. [User Archives an Order](#7-user-archives-an-order)

### Prerequisites

**Roles** — what an organization user may do here:

| **Role** | **Read orders and settings** | **Save settings, place, update, change status, archive** |
| --- | --- | --- |
| Owner | Yes | Yes |
| Admin | Yes | Yes |
| User | Yes | No |

**Order status** — every order has exactly one. A typed order starts `Submitted`.

| **Status** | **Meaning** |
| --- | --- |
| `Submitted` | Placed and waiting to be fulfilled |
| `Completed` | Fulfilled |
| `Cancelled` | Called off. It can still be updated, and its status changed |

Sorting by status follows this order: `Submitted`, `Completed`, `Cancelled`.

**Order source** — how an order came in. Today every order is `Typed`, entered by hand in the app. Draft orders from file uploads and WhatsApp will add other sources.

**Order number** — ten random digits, such as `1234567890`. When the organization has an order number prefix, the order keeps the prefix it was given when placed, such as `ACME`. The server returns the ten digits and the prefix separately, and the app formats them for people: `#` in front, then the prefix and a dash when there is one, then the digits in a group of three and a group of seven, such as `#123-4567890` or `#ACME-123-4567890`. The ten digits alone are unique within the organization, whatever the prefix.

**Order date** — when the order was placed, as the business sees it. It is required. The app fills in the current time, and the user may change it to an earlier time, but no earlier than 1 January 1987 at midnight universal time, and never later than the moment the request is handled. It is separate from the moment the order was actually saved, which the order also keeps.

**Order settings** — one set per organization, used by the app to fill in new orders. Changing a setting never changes an order already placed.

| **Setting** | **What it does** |
| --- | --- |
| Default currency | Fills in a new order's currency. The order may use another currency. Required |
| Time zone | The organization's region time zone, such as `Europe/Nicosia`; an offset such as `+02:00` is refused. It decides where the organization's day begins, and the app uses it to fill in a new order's dates. Orders do not copy it. Required |
| Order number prefix | Optional. Put into the number of every order placed from now on |
| Default scheduled delivery days | Optional, 0 to 30. How many working days ahead the app fills in a new order's scheduled delivery date |
| Working days | Optional. The weekdays the business delivers on. When not set, every day is a working day |

**Filling in the scheduled delivery date** — the app does this, not the server; the server stores whatever date is sent. With default scheduled delivery days set, the app counts that many working days, starting from the day after the order. With 0 it uses today, or the next working day when today is not one. With working days Monday to Friday and 2 days, an order on Thursday is scheduled for Monday. The user may change or clear the date. The AI may use the same rule later.

### 1. Owner or Admin Saves the Order Settings

**Who can reach this step: an owner or admin of the organization.**

- Every save names the default currency and the time zone.
- The other settings are optional, and are kept when left out.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. The organization saves its settings for the first time | - The default currency and the time zone are required - The other settings are optional |
| 2. Settings are already saved and are saved again | - The default currency and the time zone are required again and replace the saved ones - Other settings left out stay as they are; an explicit null clears one; a value replaces it |
| 3. The prefix is changed or cleared | - Orders placed from now on use the new prefix, or none - Orders already placed keep the number they were given |
| 4. The default currency or the time zone is changed | - The app fills in new orders with the new value - Existing orders keep their currency and their time-zone offset |
| 5. The default currency or the time zone is missing | - Refused while the request is read, before any check, with status 400 but no product code ([gap 2](#2-unreadable-request-values-lack-the-bad-request-code)) - Nothing is stored |
| 6. Default scheduled delivery days outside 0 to 30, a prefix with lowercase letters or other characters, a weekday listed twice, an empty working-days list, an unknown time zone, or an offset such as `+02:00` instead of a region time zone | - Rejected and nothing is stored |
| 7. Someone with the ordinary user role tries to save | - Rejected |

#### Requirements

1. The default currency and the time zone are required on every save.
2. The other settings follow the product's usual update rules: left out keeps a setting, an explicit null clears it, and a value replaces it.
3. A setting change affects only orders placed afterwards.

#### Request / Response / Outcome

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Default Currency | `Currency` | `EUR`, `USD` or `GBP` in exact uppercase form | ✅ | Fills in a new order's currency |
| Time Zone | `String` | A standard region time-zone name, such as `Europe/Nicosia`; an offset such as `+02:00` is refused | ✅ | Where the organization's day begins; used by the app to fill in new orders |
| Order Number Prefix | `String` | 1–6 characters, uppercase letters A–Z and digits only; left out keeps it; explicit null clears it | ❌ | Put into the number of orders placed from now on |
| Default Scheduled Delivery Days | `Integer` | 0 to 30; left out keeps it; explicit null clears it | ❌ | Working days ahead for a new order's scheduled delivery date |
| Working Days | `Weekday[]` | `Monday` to `Sunday`; at least one; no day twice; left out keeps it; explicit null clears it | ❌ | The days the business delivers on |

**Response**

Response is empty.

**Outcome**

- The settings are stored, and the organization can now place orders.
- Orders already placed are unchanged.
- On any refusal nothing is stored.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - One or more settings are invalid - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request |
| 400 | — | Refused while the request is read, before any check, with the reader's own response rather than a product code ([gap 2](#2-unreadable-request-values-lack-the-bad-request-code)): - The default currency or the time zone is missing - An unknown currency or weekday - A wrongly typed value, or a body that is not JSON - A list longer than 1,024 entries |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The person's role does not allow changes - The organization is archived |
| 500 | `INTERNAL_SERVER_ERROR` | - The person does not belong to the organization - Unexpected error |

### 2. User Reads the Order Settings

**Who can reach this step: any user of the organization.**

- The app reads the settings to fill in a new order.
- If no settings are saved yet, the app asks an owner or admin to save them.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. Settings are saved | - Every saved setting is returned |
| 2. No settings are saved yet | - Nothing is returned, so the app knows to ask for them - Not an error |

#### Requirements

1. Any user of the organization may read the settings.

#### Request / Response / Outcome

**Request**

The request names the organization. It has no other fields.

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Default Currency | `Currency` | Absent only when no settings are saved yet | ❌ | Fills in a new order's currency |
| Time Zone | `String` | Absent only when no settings are saved yet | ❌ | Where the organization's day begins |
| Order Number Prefix | `String` | Present only when set | ❌ | Put into new order numbers |
| Default Scheduled Delivery Days | `Integer` | Present only when set | ❌ | Working days ahead for a new order's scheduled delivery date |
| Working Days | `Weekday[]` | Present only when set | ❌ | The days the business delivers on |

**Outcome**

Nothing changes. This step only reads.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The organization is archived |
| 500 | `INTERNAL_SERVER_ERROR` | - The person does not belong to the organization - Unexpected error |

### 3. User Places an Order

**Who can reach this step: an owner or admin of the organization.**

- User picks a customer, and for a business optionally a contact. The app fills in their details.
- User adds lines from the catalogue. The app fills in each item's details and price, and the user may change them.
- The app fills in the currency, the order date and the scheduled delivery date from the settings, and the user may change them.
- The order is saved as `Submitted`, with source `Typed`, and gets its order number.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. User places an order for an active customer with one or more lines | - Stored as `Submitted`, source `Typed` - Gets a new random order number, with the current prefix if one is set - Keeps the time-zone offset its dates were sent with - Records the moment it was saved, which is also when its status last changed |
| 2. User changes a filled-in value, such as the customer's name, an item's name, a selling unit or a price | - Stored exactly as sent - Never compared with the customer book or the catalogue |
| 3. The order is saved | - Whether the customer is a person or a business is copied from the customer book, not sent by the app - The customer's tax ID and language are not kept |
| 4. A variant has no catalogue price | - Can be ordered once the user types in a price |
| 5. The same variant appears on two lines, for example at two prices | - Accepted. Each line keeps its own quantity and price |
| 6. The order names a business contact | - The contact must be an active contact of that business - The order shows the customer's name next to the contact's |
| 7. The customer is not an active customer of the organization, or the contact is not an active contact of that business, including a contact on an order for a person | - Rejected and nothing is stored - Reported as a server error ([gap 1](#1-an-unavailable-order-or-link-is-reported-as-a-server-error)) |
| 8. A line's variant or item is missing, archived, from another organization, or the variant does not belong to that item | - Rejected and nothing is stored - Reported as a server error ([gap 1](#1-an-unavailable-order-or-link-is-reported-as-a-server-error)) |
| 9. A line's variant or its item is not `Active`, including a variant that became `Inactive` or `OutOfStock` after the form was opened | - Rejected as not allowed and nothing is stored |
| 10. The order date is before 1 January 1987 at midnight universal time, or later than now | - Rejected with a validation error |
| 11. The order date, or any other required field, is missing | - Refused while the request is read, before any check, with status 400 but no product code ([gap 2](#2-unreadable-request-values-lack-the-bad-request-code)) - Nothing is stored |
| 12. The scheduled delivery date is in the past, or before the order date | - Accepted. Any date is allowed |
| 13. The order has an empty list of lines | - Rejected with a validation error |
| 14. The organization has not saved its order settings | - Rejected as not allowed |
| 15. The order is in a currency other than the default | - Accepted |
| 16. Someone with the ordinary user role tries to place an order | - Rejected |
| 17. Several fields are invalid | - Every problem is reported together, each tied to its field and, for a line, its position |
| 18. The scheduled delivery date carries a different offset from the order date, such as `+03:00` against `+02:00` | - Rejected with a validation error at the scheduled delivery date |
| 19. The user picks a different time zone for this one order than the organization's setting | - Accepted. The order keeps the offset its dates carry |

#### Requirements

1. The customer, its name, the currency, the order date and at least one line are required. Everything else is optional.
2. Every line needs its item, its variant, the item name, the selling unit, a quantity and a unit price. Lines are kept in the order they were sent.
3. A quantity is above 0 and at most 99,999, with up to 5 decimal places.
4. Every copied value follows the same rule as the matching field in the customer book or the catalogue.
5. The links in functional rule 4 are checked. The copied values are never compared with what they point at.
6. Every date sent must carry the same time-zone offset, and the order keeps that offset. The organization's time-zone setting is never copied onto the order.

#### Request / Response / Outcome

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Customer | `SalesOrderCustomerInsert` | — | ✅ | Who the order is for. See **SalesOrderCustomerInsert** below |
| Contact | `SalesOrderContact` | Only for a business customer | ❌ | The business contact who placed it. See **SalesOrderContact** below |
| Currency | `Currency` | `EUR`, `USD` or `GBP` in exact uppercase form | ✅ | The currency of every price on the order |
| Order Date | `Timestamp` | A date and time with its time-zone offset, such as `2026-12-08T14:30:00+02:00`; not before 1 January 1987 at midnight universal time; not later than now | ✅ | When the order was placed, as the business sees it. Its offset becomes the order's offset |
| Scheduled Delivery Date | `Timestamp` | A date and time with its time-zone offset, the same offset as the order date; any date | ❌ | When the order should be delivered |
| Delivery Address | `AddressRequest` | Each part 1–255 characters with no leading or trailing whitespace; at least one part | ❌ | Where to deliver. Shape as in [Customer Book]({{ site.baseurl }}{% link epics/05-customer-book.md %}#1-user-adds-a-customer) |
| Billing Address | `AddressRequest` | Same as Delivery Address | ❌ | Where to bill |
| Customer Reference | `String` | 1–255 characters, trimmed | ❌ | The customer's own number for the order, such as their purchase order number |
| Notes | `String` | 1–2,000 characters, trimmed | ❌ | Anything else about the order |
| Lines | `SalesOrderLineInsert[]` | At least one; kept in the order sent | ✅ | What is ordered. See **SalesOrderLineInsert** below |

**SalesOrderCustomerInsert**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Customer ID | `UUID` | Canonical 36-character form; an active customer of the organization | ✅ | The customer the order points at |
| Name | `String` | 1–255 characters, trimmed | ✅ | The customer's name as shown on the order |
| VAT ID | `String` | 1–255 characters, trimmed | ❌ | The customer's VAT registration number |
| Email | `String` | Standardised by [RFC 5322](https://www.rfc-editor.org/rfc/rfc5322) & [RFC 6854](https://www.rfc-editor.org/rfc/rfc6854); max 255 characters | ❌ | The customer's email address |
| Phone Number | `PhoneNumberRequest` | A real number for its country | ❌ | The customer's phone number. Shape as in [Customer Book]({{ site.baseurl }}{% link epics/05-customer-book.md %}#1-user-adds-a-customer) |

**SalesOrderContact**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Customer Business Contact ID | `UUID` | Canonical 36-character form; an active contact of the order's business | ✅ | The contact the order points at |
| Full Name | `String` | 1–255 characters, trimmed | ✅ | The contact's name as shown on the order |
| Email | `String` | Standardised by RFC 5322 & RFC 6854; max 255 characters | ❌ | The contact's email address |
| Phone Number | `PhoneNumberRequest` | A real number for its country | ❌ | The contact's phone number |

**SalesOrderLineInsert**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Catalogue Item ID | `UUID` | Canonical 36-character form; a non-archived, `Active` item of the organization | ✅ | The item the line points at |
| Catalogue Item Variant ID | `UUID` | Canonical 36-character form; a non-archived, `Active` variant of that item | ✅ | The variant the line points at |
| Item Name | `String` | 1–255 characters, trimmed | ✅ | The item's name as shown on the order |
| Variant Label | `String` | 1–255 characters, trimmed | ❌ | The variant's label as shown on the order |
| SKU | `String` | 1–255 characters, trimmed | ❌ | The variant's stock code as shown on the order |
| Selling Unit | `CatalogueItemVariantSaleUnit` | As in [Catalogue]({{ site.baseurl }}{% link epics/06-catalogue.md %}#1-user-adds-an-item) | ✅ | What one unit of this line is |
| Quantity | `BigDecimal` | Above 0, at most 99,999; up to 5 decimal places | ✅ | How many selling units are ordered |
| Unit Price | `BigDecimal` | Non-negative; at most 12 integer digits; 0–2 decimal places on input; stored with exactly 2 | ✅ | The price of one selling unit, in the order's currency |

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Sales Order ID | `UUID` | Canonical 36-character form | ✅ | Identifies the new order |
| Order Number | `String` | Exactly ten digits, such as `1234567890` | ✅ | The number people use for the order; the app formats it as set out in [Order number](#prerequisites) |
| Order Number Prefix | `String` | 1–6 uppercase letters A–Z and digits, such as `ACME`; present only when the order has one | ❌ | The prefix the order was given when placed |

**Outcome**

- The order is stored as `Submitted` with source `Typed`, its order number, the time-zone offset its dates carry, whether the customer is a person or a business, and the moment it was saved.
- Its total is the sum of its line values.
- On any refusal nothing is stored and no number is used up.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - One or more fields are invalid, reported together - An empty list of lines - The order date is before 1 January 1987 or in the future - The scheduled delivery date's offset differs from the order date's - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request |
| 400 | — | Refused while the request is read, before any check, with the reader's own response rather than a product code ([gap 2](#2-unreadable-request-values-lack-the-bad-request-code)): - A required field is missing: the customer, its identifier or name, the currency, the order date, the lines, a contact's identifier or full name, or a line's item identifier, variant identifier, item name, selling unit, quantity or unit price - An unknown currency or selling unit - A malformed identifier - A date and time sent without its time-zone offset - A wrongly typed value, or a body that is not JSON - A list longer than 1,024 entries |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The person's role does not allow changes - The organization is archived - The order settings have not been saved - A line's variant or item is not `Active` |
| 500 | `INTERNAL_SERVER_ERROR` | - The customer, contact, item or variant is missing, archived, from another organization, or does not belong together - The person does not belong to the organization - Unexpected error |

### 4. User Browses and Searches Orders

**Who can reach this step: any user of the organization.**

- User sees the organization's orders a page at a time.
- User may search by keyword and filter by customer, status, order date and scheduled delivery date, all at once.
- User may sort by order date, status, value or scheduled delivery date, either way round.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. User opens the order list with no filters | - Every non-archived order, newest order date first - The orders on the requested page, plus how many orders match in total |
| 2. User asks for archived orders | - Only archived orders, with every other filter, sort and paging rule unchanged |
| 3. User searches by keyword | - An order matches when the keyword is any part of its order number, customer name, contact name, an item name, a variant label, a SKU, the customer reference or the notes, as stored on the order - Capital letters and accents are ignored, so `φετα` finds `Φέτα` and `OLIV` finds `Olive Oil` |
| 4. User searches for an order number | - Found with or without the `#`, the prefix or the dash, so `1234567890`, `123-4567890` and `ACME-123-4567890` all find the order numbered `1234567890` with the prefix `ACME`, which the app shows as `#ACME-123-4567890` |
| 5. User filters by customer | - Only that customer's orders, including orders placed before the customer was renamed or archived |
| 6. User filters by one or more statuses | - Only orders in those statuses |
| 7. User gives an order-date window or a scheduled-delivery window, with either end left open | - Only orders whose date falls in the window - Both ends are included, so an order at exactly the start or the end matches - Orders with no scheduled delivery date never match a scheduled-delivery window |
| 8. User combines a keyword and several filters | - Only orders matching all of them |
| 9. User sorts by status | - Lifecycle order, `Submitted`, `Completed`, `Cancelled`, or the reverse |
| 10. User sorts by value | - By the order total's amount, whatever the currency, with no conversion |
| 11. User sorts by scheduled delivery date and some orders have none | - Orders without a scheduled delivery date come last, in both directions |
| 12. Two orders tie on the chosen sort | - The one saved most recently comes first |
| 13. Nothing matches | - An empty page and a total of 0 |
| 14. A page size above 100, a page below 1, a keyword longer than 255 characters, or a window whose start is after its end | - Rejected with a validation error |

#### Requirements

1. Any user of the organization may browse and search.
2. All filters are optional, and every filter given must match.
3. With no sort chosen, the newest order date comes first. Every sort can run either way. Sorting by scheduled delivery date puts orders without one last, in both directions.
4. A date window includes both its start and its end.
5. Pages hold 20 orders unless the app asks for another size between 1 and 100.
6. The list shows non-archived orders, or only archived ones when the archived filter asks for them.

#### Request / Response / Outcome

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Is Archived | `Boolean` | Left out or `false`: only non-archived orders; `true`: only archived orders | ❌ | Whether to list archived orders |
| Keyword | `String` | 1–255 characters, trimmed | ❌ | Text to search for (scenarios 3 and 4) |
| Customer ID | `UUID` | Canonical 36-character form | ❌ | Only this customer's orders |
| Statuses | `SalesOrderStatus[]` | `Submitted`, `Completed` or `Cancelled`; empty by default | ❌ | Only orders in these statuses; empty means all |
| Order Date From | `Timestamp` | A date and time with its time-zone offset; not after Order Date To | ❌ | Start of the order-date window |
| Order Date To | `Timestamp` | A date and time with its time-zone offset | ❌ | End of the order-date window |
| Scheduled Delivery Date From | `Timestamp` | A date and time with its time-zone offset; not after Scheduled Delivery Date To | ❌ | Start of the scheduled-delivery window |
| Scheduled Delivery Date To | `Timestamp` | A date and time with its time-zone offset | ❌ | End of the scheduled-delivery window |
| Sort | `SalesOrderSort` | — | ❌ | How to sort. Left out, newest order date first. See **SalesOrderSort** below |
| Page | `Integer` | 1 or more; 1 is the first page | ✅ | Which page to return |
| Page Size | `Integer` | 1 to 100; 20 when left out | ❌ | How many orders per page |

**SalesOrderSort**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Sort By | `SalesOrderSortField` | `OrderDate`, `Status`, `Value` or `ScheduledDeliveryDate` | ✅ | What to sort on |
| Direction | `SortDirection` | `Ascending` or `Descending` | ✅ | Which way round |

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Sales Orders | `SalesOrderSummary[]` | At most the page size; may be empty | ✅ | The orders on this page. See **SalesOrderSummary** below |
| Total Count | `Long` | 0 or more | ✅ | How many orders match, across all pages |

**SalesOrderSummary**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Sales Order ID | `UUID` | Canonical 36-character form | ✅ | Used to open the order |
| Order Number | `String` | Exactly ten digits, such as `1234567890` | ✅ | The app formats it as set out in [Order number](#prerequisites) |
| Order Number Prefix | `String` | 1–6 uppercase letters A–Z and digits, such as `ACME`; present only when the order has one | ❌ | The prefix the order was given when placed |
| Customer Name | `String` | — | ✅ | As stored on the order |
| Status | `SalesOrderStatus` | `Submitted`, `Completed` or `Cancelled` | ✅ | The order's status |
| Is Archived | `Boolean` | — | ✅ | Whether the order is archived |
| Order Date | `Timestamp` | — | ✅ | When the order was placed |
| Scheduled Delivery Date | `Timestamp` | Present only when set | ❌ | When it should be delivered |
| Currency | `Currency` | `EUR`, `USD` or `GBP` | ✅ | The order's currency |
| Total | `BigDecimal` | Exactly 2 decimal places | ✅ | The sum of the line values |

**Outcome**

Nothing changes. This step only reads.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - The keyword, page or page size is invalid, or a window's start is after its end - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request |
| 400 | — | Refused while the request is read, before any check, with the reader's own response rather than a product code ([gap 2](#2-unreadable-request-values-lack-the-bad-request-code)): - The page is missing - A sort is sent without its field or direction - An unknown status, sort field or direction - A malformed customer identifier - A date and time sent without its time-zone offset - A wrongly typed value, or a body that is not JSON - A list longer than 1,024 entries |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The organization is archived |
| 500 | `INTERNAL_SERVER_ERROR` | - The person does not belong to the organization - Unexpected error |

### 5. User Opens an Order

**Who can reach this step: any user of the organization.**

- User picks an order from the list and sees everything stored on it.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. User opens an order | - Every stored detail, every line with its value, the total, the status, when the status last changed, when the order was saved, its source and its time-zone offset - Every date and time is returned in universal time, written with `Z`; the offset is returned beside them |
| 2. The order's lines were added, changed and removed over time | - Lines appear in the order they were entered - Lines added later come last - A changed line keeps its place - Removed lines are gone |
| 3. The customer or an item was renamed or archived after the order was placed | - The order still shows what was stored on it |
| 4. The order does not exist, or belongs to another organization | - Reported as a server error ([gap 1](#1-an-unavailable-order-or-link-is-reported-as-a-server-error)) |
| 5. The order is archived | - It opens read-only, like any other order - Every change to it is refused ([step 6](#6-user-updates-an-order-or-its-status)) |

#### Requirements

1. Any user of the organization may open an order, archived or not.
2. Lines are listed in the order they were entered.

#### Request / Response / Outcome

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Sales Order ID | `UUID` | Canonical 36-character form | ✅ | Which order to open |

**Response**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Sales Order ID | `UUID` | Canonical 36-character form | ✅ | Identifies the order |
| Order Number | `String` | Exactly ten digits, such as `1234567890` | ✅ | The app formats it as set out in [Order number](#prerequisites) |
| Order Number Prefix | `String` | 1–6 uppercase letters A–Z and digits, such as `ACME`; present only when the order has one | ❌ | The prefix the order was given when placed |
| Status | `SalesOrderStatus` | `Submitted`, `Completed` or `Cancelled` | ✅ | The order's status |
| Is Archived | `Boolean` | — | ✅ | Whether the order is archived; an archived order is read-only |
| Status Changed At | `Timestamp` | — | ✅ | When the status last changed |
| Submitted At | `Timestamp` | — | ✅ | When the order was saved |
| Source | `SalesOrderSource` | `Typed` | ✅ | How the order came in |
| Time Zone Offset | `String` | An offset such as `+02:00`, or `Z` for universal time | ✅ | The offset the order's dates were sent with |
| Customer | `SalesOrderCustomer` | — | ✅ | As stored on the order. See **SalesOrderCustomer** below |
| Contact | `SalesOrderContact` | Present only when set | ❌ | As stored on the order |
| Currency | `Currency` | `EUR`, `USD` or `GBP` | ✅ | The order's currency |
| Order Date | `Timestamp` | — | ✅ | When the order was placed |
| Scheduled Delivery Date | `Timestamp` | Present only when set | ❌ | When it should be delivered |
| Delivery Address | `AddressRequest` | Present only when set | ❌ | Where to deliver |
| Billing Address | `AddressRequest` | Present only when set | ❌ | Where to bill |
| Customer Reference | `String` | Present only when set | ❌ | The customer's own number for the order |
| Notes | `String` | Present only when set | ❌ | Anything else about the order |
| Lines | `SalesOrderLine[]` | At least one; in the order entered | ✅ | What is ordered. See **SalesOrderLine** below |
| Total | `BigDecimal` | Exactly 2 decimal places | ✅ | The sum of the line values |

**SalesOrderCustomer**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Customer ID | `UUID` | Canonical 36-character form | ✅ | The customer the order points at |
| Customer Type | `CustomerType` | `Individual` or `Business` | ✅ | Whether the customer is a person or a business, as copied from the customer book |
| Name | `String` | — | ✅ | As stored on the order |
| VAT ID | `String` | Present only when set | ❌ | As stored on the order |
| Email | `String` | Present only when set | ❌ | As stored on the order |
| Phone Number | `PhoneNumberRequest` | Present only when set | ❌ | As stored on the order |

**SalesOrderLine**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Sales Order Line ID | `UUID` | Canonical 36-character form | ✅ | Identifies the line, used to change or remove it |
| Catalogue Item ID | `UUID` | Canonical 36-character form | ✅ | The item the line points at |
| Catalogue Item Variant ID | `UUID` | Canonical 36-character form | ✅ | The variant the line points at |
| Item Name | `String` | — | ✅ | As stored on the order |
| Variant Label | `String` | Present only when set | ❌ | As stored on the order |
| SKU | `String` | Present only when set | ❌ | As stored on the order |
| Selling Unit | `CatalogueItemVariantSaleUnit` | — | ✅ | As stored on the order |
| Quantity | `BigDecimal` | — | ✅ | How many selling units |
| Unit Price | `BigDecimal` | Exactly 2 decimal places | ✅ | The price of one selling unit |
| Line Value | `BigDecimal` | Exactly 2 decimal places | ✅ | Quantity times unit price, rounded half-up to cents |

**Outcome**

Nothing changes. This step only reads.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request |
| 400 | — | Refused while the request is read, before any check, with the reader's own response rather than a product code ([gap 2](#2-unreadable-request-values-lack-the-bad-request-code)): - A malformed order identifier |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The organization is archived |
| 500 | `INTERNAL_SERVER_ERROR` | - The order is missing or from another organization - The person does not belong to the organization - Unexpected error |

### 6. User Updates an Order or Its Status

**Who can reach this step: an owner or admin of the organization.**

- User opens an order in any status and changes any of its details, including the customer, the currency and the status.
- Lines can be added, changed or removed in the same update.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. User changes details of an order, in any status | - The change is saved - Fields left out stay as they were - An explicit null clears an optional field - A value replaces it |
| 2. User changes the status, alone or with other changes | - Any status can follow any other - When the status last changed is recorded |
| 3. User moves a `Cancelled` order back to `Submitted` or `Completed`, or edits it while it stays `Cancelled` | - Allowed |
| 4. User sends the status the order already has | - Rejected and nothing changes |
| 5. User changes the customer | - The new customer must be an active customer of the organization - Whether it is a person or a business is copied again from the customer book into the order's customer details - The customer's tax ID and language are not kept - A contact must then be cleared or replaced by an active contact of the new customer |
| 6. The order's customer or contact was archived after it was placed, and the update does not change them | - Accepted. They are not checked again |
| 7. User adds a line, or points a line at a different item or variant | - That line is checked as when placing an order |
| 8. A line the update does not touch points at a variant that has since become `Inactive`, `OutOfStock` or archived | - Kept as it is, and the update is accepted |
| 9. User adds, changes and removes lines | - New lines come after the existing ones, in the order sent - A changed line keeps its place - Removed lines are deleted - At least one line must remain, or the update is rejected - Removing a line that is not on the order changes nothing |
| 10. User changes the currency | - Accepted. The prices sent are stored as they are, in the new currency |
| 11. User changes the order date | - The same rules as placing an order: not before 1 January 1987 at midnight universal time, not in the future |
| 12. A line to change is not on the order | - The whole update is rejected and nothing is stored - Reported as a server error ([gap 1](#1-an-unavailable-order-or-link-is-reported-as-a-server-error)) |
| 13. A line ID appears twice, or in both the change and remove lists | - Rejected with a validation error before anything is stored |
| 14. The order is archived | - Rejected as not allowed and nothing is stored, the status included |
| 15. The order does not exist, or belongs to another organization | - Rejected and nothing is stored - Reported as a server error ([gap 1](#1-an-unavailable-order-or-link-is-reported-as-a-server-error)) |
| 16. Someone with the ordinary user role tries to update | - Rejected |
| 17. User sends the order date and the scheduled delivery date with a new offset, the same on both, such as `+03:00` on an order kept at `+02:00` | - Accepted. The order now keeps the new offset |
| 18. The order date and the scheduled delivery date sent in one update carry different offsets | - Rejected with a validation error at the scheduled delivery date and nothing is stored |
| 19. The update sends only one date, with an offset different from the order's current one, and the order already holds the other date | - Accepted. The order now keeps the new offset - The date not sent keeps its stored moment and is shown in the new offset, for example 14:00 at `+02:00` is shown as 15:00 at `+03:00` |

#### Requirements

1. Any order that is not archived can be updated, in every detail and in its status, whatever its status. An archived order cannot be updated at all.
2. The customer and contact are checked only when the update changes them. Lines are checked only when they are added or pointed at a different item or variant.
3. A status sent must differ from the current one. Any status can follow any other.
4. The order number, the source and the moment the order was saved never change. The order's time-zone offset changes only to the offset carried by the dates an update sends; all dates sent in one update must carry the same offset.
5. The whole update is saved together, or nothing is saved.

#### Request / Response / Outcome

The order identifier is part of the request path.

**Request**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Status | `SalesOrderStatus` | `Submitted`, `Completed` or `Cancelled`; not the current status; cannot be cleared | ❌ | The new status |
| Customer | `SalesOrderCustomerInsert` | Replaces every customer detail when sent | ❌ | The customer, as in [step 3](#3-user-places-an-order) |
| Contact | `SalesOrderContact` | Explicit null clears it | ❌ | The business contact, as in step 3 |
| Currency | `Currency` | `EUR`, `USD` or `GBP`; cannot be cleared | ❌ | Replacement currency |
| Order Date | `Timestamp` | Rules as in step 3; cannot be cleared | ❌ | Replacement order date. Its offset becomes the order's offset |
| Scheduled Delivery Date | `Timestamp` | Any date; the same offset as the order date when both are sent; explicit null clears it | ❌ | Replacement scheduled delivery date. When sent without the order date, its offset becomes the order's offset |
| Delivery Address | `AddressRequest` | Rules as in step 3; explicit null clears it | ❌ | Replacement delivery address |
| Billing Address | `AddressRequest` | Rules as in step 3; explicit null clears it | ❌ | Replacement billing address |
| Customer Reference | `String` | 1–255 characters, trimmed; explicit null clears it | ❌ | Replacement customer reference |
| Notes | `String` | 1–2,000 characters, trimmed; explicit null clears it | ❌ | Replacement notes |
| Lines Insert | `SalesOrderLineInsert[]` | Empty by default; added after the existing lines, in the order sent | ❌ | Lines to add, as in step 3 |
| Lines Update | `SalesOrderLineUpdate[]` | Empty by default | ❌ | Lines to change. See **SalesOrderLineUpdate** below |
| Lines Remove | `UUID[]` | Sales order line IDs; empty by default | ❌ | Lines to remove |

**SalesOrderLineUpdate**

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| Sales Order Line ID | `UUID` | Canonical 36-character form; a line of this order | ✅ | Which line to change |
| Catalogue Item ID | `UUID` | Rules as in **SalesOrderLineInsert**; sent together with the variant | ❌ | Point the line at another item |
| Catalogue Item Variant ID | `UUID` | Rules as in **SalesOrderLineInsert** | ❌ | Point the line at another variant |
| Item Name | `String` | 1–255 characters, trimmed; cannot be cleared | ❌ | Replacement item name |
| Variant Label | `String` | 1–255 characters, trimmed; explicit null clears it | ❌ | Replacement label |
| SKU | `String` | 1–255 characters, trimmed; explicit null clears it | ❌ | Replacement stock code |
| Selling Unit | `CatalogueItemVariantSaleUnit` | As in Catalogue; cannot be cleared | ❌ | Replacement selling unit |
| Quantity | `BigDecimal` | Above 0, at most 99,999; up to 5 decimal places | ❌ | Replacement quantity |
| Unit Price | `BigDecimal` | As in **SalesOrderLineInsert** | ❌ | Replacement unit price |

**Response**

Response is empty.

**Outcome**

- The order's details, status and lines are changed together, and its total follows its lines.
- When dates are sent, the order keeps the offset they carry.
- When the status changes, the order records when.
- On any refusal nothing is stored.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `VALIDATION_ERROR` | - One or more fields are invalid, reported together - No line would remain - A line ID is repeated, or appears in both the change and remove lists - The order date is before 1 January 1987 or in the future - The scheduled delivery date sent carries a different offset from the order date sent - The failing fields are listed as set out in [Error responses]({{ site.baseurl }}{% link error-responses.md %}#validation-errors) |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request - The order already has the status sent |
| 400 | — | Refused while the request is read, before any check, with the reader's own response rather than a product code ([gap 2](#2-unreadable-request-values-lack-the-bad-request-code)): - A required field inside a sent customer, contact or line is missing, such as a line's identifier - An unknown status, currency or selling unit - A malformed identifier, in the path or the body - A date and time sent without its time-zone offset - A wrongly typed value, or a body that is not JSON - A list longer than 1,024 entries |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The person's role does not allow changes - The organization is archived - The order is archived - A new or re-pointed line's variant or item is not `Active` |
| 500 | `INTERNAL_SERVER_ERROR` | - The order is missing or from another organization - A line to change is not on the order - A new customer, contact, item or variant is missing, archived, from another organization, or does not belong together - The person does not belong to the organization - Unexpected error |

### 7. User Archives an Order

**Who can reach this step: an owner or admin of the organization.**

- User retires an order, in any status.
- The order leaves the default order list, but can still be found with the archived filter.

#### Business Scenarios

| **Scenarios** | **Requirements** |
| --- | --- |
| 1. User archives an order, whatever its status | - It becomes archived and leaves the default order list - It is listed only when the archived filter asks for archived orders - It can no longer be updated, its status included - Its order number is never used again |
| 2. User archives an order that is already archived, or does not exist | - Nothing happens, and it is reported as successful |
| 3. User wants an archived order back | - Not possible. Archiving cannot be undone |
| 4. Someone with the ordinary user role tries to archive | - Rejected |

#### Requirements

1. Any order can be archived, whatever its status.
2. Archiving is permanent. The order's details are kept.

#### Request / Response / Outcome

**Request**

The order identifier is part of the request path. There is no request body.

**Response**

Response is empty, whether the order was archived just now, was already archived, or never existed.

**Outcome**

- The order is archived for good. It is listed only through the archived filter, can still be opened read-only, and can never be updated again.
- An already archived or missing order is left as it was.

#### Http Error Responses

| **Http Code** | **Code** | **Description** |
| --- | --- | --- |
| 400 | `BAD_REQUEST_ERROR` | - The organization was not named on the request |
| 400 | — | Refused while the request is read, before any check, with the reader's own response rather than a product code ([gap 2](#2-unreadable-request-values-lack-the-bad-request-code)): - A malformed order identifier |
| 401 | `UNAUTHORIZED_ERROR` | - The access token is missing, invalid, or has expired |
| 403 | `FORBIDDEN_ERROR` | - Personal onboarding is not finished - The person's role does not allow changes - The organization is archived |
| 500 | `INTERNAL_SERVER_ERROR` | - The person does not belong to the organization - Unexpected error |

### Known gaps and open questions

Everything above is agreed but not built yet. Nothing in this section is decided; each one needs a product answer.

#### 1. An unavailable order or link is reported as a server error

Opening or updating an order that is missing or from another organization is reported as a server error. So is a customer, contact, item or variant on an order that is missing, archived, from another organization, or does not belong together. These are ordinary cases, such as a stale screen, and the person is told the product is broken.

This is the same choice as [Customer Book gap 1]({{ site.baseurl }}{% link epics/05-customer-book.md %}#1-looking-up-an-unavailable-customer-is-reported-as-a-server-error), kept the same here on purpose (user decision, issue 672). The two should be answered together.

**To decide:** whether these should be a plain "not found", across the product.

#### 2. Unreadable request values lack the bad-request code

[Catalogue gap 15]({{ site.baseurl }}{% link epics/06-catalogue.md %}#15-unreadable-request-values-lack-the-bad-request-code) applies here too: a missing required field, a value outside its fixed list, a malformed identifier, a date and time without its offset, a wrongly typed value or a list over 1,024 entries is refused with status 400 but without the `BAD_REQUEST_ERROR` code, and a malformed organization identifier is a server error.

**Deferred:** the same later product-wide fix.

{% include abbreviations.md %}
