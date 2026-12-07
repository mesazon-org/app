---
title: Error responses
---

# Error responses

### Overview

When a request is refused, the app gets back a short error body. Each epic lists, step by step, which errors can happen and why. This page describes the body those errors share, and how a rejected form tells the app exactly which fields to fix: each failing field is named by its path, in the same way the upload previews already report fields.

### Related / Out of scope

- **Related** — The upload previews in [Customer Book]({{ site.baseurl }}{% link epics/05-customer-book.md %}#8-user-extracts-customers-from-an-image-or-file) and [Catalogue]({{ site.baseurl }}{% link epics/06-catalogue.md %}#10-user-extracts-catalogue-items-from-an-image-or-file) name fields with the same kind of path, in their missing, inferred and duplicate field lists.
- **Out of scope** — A request the server cannot read at all, such as an unknown currency, a missing required value or a malformed identifier, is refused as a bad request and names no field (user decision, issue 607). See [Catalogue gap 15]({{ site.baseurl }}{% link epics/06-catalogue.md %}#15-unreadable-request-values-lack-the-bad-request-code) for those refusals.
- **Out of scope** — The upload steps never return a validation error. Their refusals are bad requests with no field list (user decision, issue 607).

### Every error

Every error the product sends carries a code and a message.

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| `code` | `String` | One of the codes in each step's error table, such as `VALIDATION_ERROR` or `CONFLICT_ERROR` | ✅ | What went wrong, for the app to act on |
| `message` | `String` | A fixed sentence for each code, such as `Validation error`; for `CONFLICT_ERROR`, a fixed sentence saying what clashed | ✅ | A short summary of the refusal |

### Validation errors

A form with one or more invalid fields is refused with status 400 and the code `VALIDATION_ERROR`. Every problem in the request is reported together, one entry per problem, in a fixed order. An entry says where the problem is; it never repeats the value that was sent or the reason it failed.

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| `code` | `String` | Always `VALIDATION_ERROR` | ✅ | The form had invalid fields |
| `message` | `String` | Always `Validation error` | ✅ | A short summary |
| `invalidFields` | `InvalidField[]` | One entry per problem, in a fixed order | ✅ | The fields that failed. See **InvalidField** below |

**InvalidField**

The same shape as the upload previews' `FieldInfo` entries, so one reader handles both.

| **Field Name** | **Type** | **Constraint** | **Required** | **Description** |
| --- | --- | --- | --- | --- |
| `path` | `String` | A JSON Pointer ([RFC 6901](https://www.rfc-editor.org/rfc/rfc6901)) from the top of the request, with list positions counted from 0; a `~` in a name is written `~0` and a `/` is written `~1` | ✅ | The exact value in the request that failed, such as `/variants/1/sku` for the second variant's SKU |

*Before issue 607, the error listed plain field names in `fields`, with no position inside a list. That list was replaced, not kept alongside (user decision).*

### Field paths

1. A path names the exact value that failed. It starts at the top of the request and steps down through each field and list position, using the request's own field names.
2. A rule about a whole list or a whole entry points at that list or entry. Two emails marked as default point at `/emails`. An address with every text field empty points at that entry's address, `/addresses/0/address`. An item with no variants points at `/variants`.
3. A value sent in the web address, such as the name in a uniqueness check, or in the sign-in header, the email and password, is written as if it were at the top of the request: `/name`, `/email`, `/password`.
4. A catalogue variant attribute is named by its own name, whether the name or the value is wrong: `{"Colour": ""}` on the second variant points at `/variants/1/attributes/Colour`, and an empty attribute name gives `/variants/1/attributes/`. This is the one path that repeats text the app sent.
5. One entry per problem, in a fixed order. When one value breaks two rules, its path appears twice.
6. Only `VALIDATION_ERROR` carries paths, and every step that can return it uses them.

| **The request** | **`invalidFields`** |
| --- | --- |
| Adding an item with an empty name and a bad SKU on the second variant | `[{"path": "/name"}, {"path": "/variants/1/sku"}]` |
| Adding a batch where the third item's first variant has a bad quantity | `[{"path": "/catalogueItems/2/variants/0/sellingUnit/quantity/value"}]` |
| Adding a customer whose second email is invalid | `[{"path": "/emails/1/email"}]` |
| Adding a customer whose first phone number is not a real number for its country | `[{"path": "/phoneNumbers/0/phoneNumber/phoneNationalNumber"}]` |
| Adding a customer with two emails marked as default | `[{"path": "/emails"}]` |
| Adding a batch where the second business's third contact has an invalid email | `[{"path": "/customerBusinesses/1/customerBusinessContacts/2/email"}]` |
| Checking a catalogue name, SKU or label with none supplied | `[{"path": "/name"}, {"path": "/sku"}, {"path": "/label"}]` |
| Removing the same user twice, listed third the second time | `[{"path": "/usersArchive/2"}]` |

{% include abbreviations.md %}
