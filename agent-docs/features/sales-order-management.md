# Sales Order Management

Organization-scoped sales orders: settings per organization, placing, finding, opening, updating (details, lines and status) and archiving orders. Product contract: [Sales Order Management epic](../../pages/epics/10-sales-order-management.md). Issue 672.

**Status**

Nothing a user can reach is built yet. This doc records the agreed design (issue 672, stage 3, plus the Lead-stage answers below). Each slice updates its row.

| Slice | Done | Remaining |
|---|---|---|
| Endpoints | Lead slice 1: the seven operations and their shapes declared in Smithy (codegen runs); not wired into `HttpApp` | Wiring (Lead slice 6) |
| Validation | Lead slice 1: newtypes, domain requests and enums, `SalesOrderStatusUnchangedError`, `PaginationConfig`, both arbitraries traits; `SalesOrderManagementRequestValidator` and `SearchText` as stubs that die; `SalesOrderManagementRequestValidatorSpec` (29 tests) and `SearchTextSpec` (5 tests) red | Validator and `SearchText` bodies (Lead slice 2) |
| Schema | — | Three tables, indexes, `pg_trgm` |
| Repository | — | `SalesOrderManagementRepository`, `SalesOrderManagementQueries` |
| Service | — | `SalesOrderManagementService`, wiring, functional and acceptance specs |

## Scope

Owns `sales_order_settings`, `sales_order`, `sales_order_line`. Links to Customer Book (`customer`, `customer_business_contact`) and Catalogue (`catalogue_item`, `catalogue_item_variant`) by foreign key only; never reads or writes their tables in its own queries.

Excludes, by user decision (issue 672), each recorded in the epic's "Not built yet":

- **Drafts and AI upload (later round).** An upload (image, PDF, CSV, Excel) saves a draft at once with whatever the AI found. A draft is a separate record, not a status; it may lack any detail, but every present detail follows its normal rule. Completing a draft applies every place-order rule and creates a `Submitted` order, which only then gets its number. Discarding archives it for good; drafts never expire; they are listed oldest first without paging. The AI receives the organization's active catalogue items and variants, and every active customer's name, phone numbers and emails, plus each active business contact's name and phone number. Typed orders never become drafts. Open: suggesting a new item or customer alongside a draft. `SalesOrderSource` already exists so these orders will be told apart.
- WhatsApp orders, projections, a change history (audit trail), holidays and closures, VAT/invoicing, reordering, confirmations, printing/export, discounts, payment status, partial deliveries, stock, multi-order placement, restoring an archived order.

## Decisions (issue 672)

User answers, round 1 and follow-up (numbers are the question labels):

| # | Decision |
|---|---|
| 1a | Keyword search uses one hidden `search_text` column per order, normalized in Scala, with one `pg_trgm` GIN index |
| 6b | Copied-value rules (selling unit, single address, unit price) are duplicated in this feature's validator; shared validators and Catalogue are untouched |
| 7a | Foreign keys with `on delete restrict` to customer, contact, item and variant. This repository's queries touch only the three `sales_order*` tables; link checks go through the existing Customer Book and Catalogue repositories. Repository tests may seed parent rows through those features' insert queries ([exception](flow/04-repository.md#required-proof-real-postgresql)) |
| 8b | Lines removed by an update are deleted |
| 9a | Status changes through the order `PUT`; no status endpoint. Tables `sales_order_settings`, `sales_order`, `sales_order_line`. The other defaults are listed in their sections below |
| 10a | The customer type is copied by the server from the customer book; the app does not send it |
| 11 | The order date is required when placing an order |
| 12a | Lines keep the order they were entered, through a stored position |
| 13a | `pg_trgm` is created in `mesazon-tf-do` ([Terraform](../project/terraform.md#database-extensions)) |
| 14a | Superseded (Lead slice 1): first by "Order offset", now by "No order time zone" below; an order does not copy the settings time zone |
| 15a | The order date's lower bound is the fixed instant `1987-01-01T00:00:00Z` |
| 16a | Default currency and time zone are required on every settings save |
| 17 + same status a | One `PUT` changes any fields and/or the status, in any status; `Cancelled` orders are not frozen. Sending the order's current status is `400 BAD_REQUEST_ERROR` |
| 18a | The list is `POST …/summary/search` with a JSON body (path-verb exception in [Smithy](../standards/smithy.md#resource-paths)) |
| 19a | Numbered pages with a total count; no cursor tokens |
| 21a | Paths `/sales-order-management/sales-order/…`, operations `SalesOrderManagementSalesOrder…` |
| Rename | Feature, epic, service, types and docs are "Sales Order Management" / `SalesOrder…` |
| Archived | Archived orders open read-only: `GET` by ID returns them; every update is refused with `403 FORBIDDEN_ERROR`. The search request's optional `isArchived` lists non-archived orders when missing or `false`, archived ones when `true`. A missing or other-organization order stays `500`. Archive itself is unchanged |
| 22b | The opened order and every `SalesOrderSummary` list row carry a required `isArchived: Boolean` |
| Customer copy (Lead round 2, 1a without tax ID and language) | The order keeps the customer as today: ID, name, VAT ID, one email, one phone, and the server-copied type. The app sends `SalesOrderCustomerInsert`; the opened order returns `SalesOrderCustomer` with `customerType` inside `customer`. No tax ID or language |
| Page size (Lead round 1, 2a) | `PaginationConfig` is passed to the validator's constructor; the validator fills in the default page size and refuses one above the maximum |
| Time zone types (Lead round 2, 3a) | Newtypes over `java.time` types, not text plus a predicate: `SalesOrderSettingsTimeZone` over `ZoneId`. The order's `SalesOrderTimeZoneOffset` over `ZoneOffset` is withdrawn with "Order offset" |
| Working days as a set (user, Lead slice 1, 1b) | `Weekdays` is a `@uniqueItems` list, generated by smithy4s as `Set[Weekday]`. A day sent twice is dropped while the request is read and the save is accepted (`204`). This is an explicit user exception, for this member only, to the rule that a request the app should not send is refused; the general rule is unchanged. An empty set is still refused at `/workingDays`. The settings response may list five or more days in any order (a Scala `Set` keeps insertion order only up to four items), so the app sorts them for display |
| Order offset (Lead round 3, 1a, 2c, 3a; PO follow-up 1b, 2; Lead slice 1, 1a) | Superseded by "No order time zone" below. It held: the order stored the offset its dates were sent with (`time_zone_offset`, returned as `timeZoneOffset`, a fixed offset rather than a region); dates sent together had to carry the same offset, otherwise `VALIDATION_ERROR` at `/scheduledDeliveryDate` (PO follow-up 2); an update sending one date gave the order that date's offset (PO follow-up 1b) |
| No order time zone (user, Lead slice 1 research round, 1b) | An order keeps no time zone. Its dates are stored in UTC only; the app shows them in the settings' zone or the device's, and a user cannot give one order a different zone. The app still sends every date with an offset (`Z` or `±hh:mm`), which is converted to UTC on read and not kept. `time_zone_offset`, `timeZoneOffset` and the same-offset rule are removed. Research behind it: commerce APIs (Amazon SP-API, Stripe, Salesforce, Odoo, Square, Shopify) store order instants in UTC only and keep the zone on the shop, account or user; calendar APIs keep a per-record IANA zone. Settings keep their required region name (`SalesOrderSettingsTimeZone`) |

## Endpoints

Service `SalesOrderManagementService` (`smithy/SalesOrderManagementService.smithy`, `smithy/domain/SalesOrderManagement.smithy`): `@simpleRestJson`, `@httpBearerAuth`, `@completedOnboardStage`; every operation mixes `OrganizationScopedInput`. Reads allow `Owner`/`Admin`/`User`; writes allow `Owner`/`Admin`. Missing header `400`, disallowed role `403`, no membership `500`, archived organization `403` (middleware).

| Method | Path | Operation | Success | Errors |
|---|---|---|---|---|
| PUT | `/sales-order-management/settings` | `SalesOrderManagementSettingsPut` | 204 | BadRequest, ValidationError, Unauthorized, Forbidden, InternalServerError |
| GET | `/sales-order-management/settings` | `SalesOrderManagementSettingsGet` | 200 | BadRequest, Unauthorized, Forbidden, InternalServerError |
| POST | `/sales-order-management/sales-order` | `SalesOrderManagementSalesOrderPost` | 200 `salesOrderID`, `orderNumber`, `orderNumberPrefix` | BadRequest, ValidationError, Unauthorized, Forbidden, InternalServerError |
| POST | `/sales-order-management/sales-order/summary/search` | `SalesOrderManagementSalesOrderSummarySearchPost` | 200 `salesOrders`, `totalCount` | BadRequest, ValidationError, Unauthorized, Forbidden, InternalServerError |
| GET | `/sales-order-management/sales-order/{salesOrderID}` | `SalesOrderManagementSalesOrderGet` | 200 | BadRequest, Unauthorized, Forbidden, InternalServerError |
| PUT | `/sales-order-management/sales-order/{salesOrderID}` | `SalesOrderManagementSalesOrderPut` | 204 | BadRequest, ValidationError, Unauthorized, Forbidden, InternalServerError |
| PUT | `/sales-order-management/sales-order/{salesOrderID}/archive` | `SalesOrderManagementSalesOrderArchivePut` | 204 | BadRequest, Unauthorized, Forbidden, InternalServerError |

No operation declares `Conflict`: the only unique rule (order number) is resolved by retry. The search operation is a `POST` because its body carries the sort object; it reads only. The create response returns `orderNumber` and `orderNumberPrefix` besides the ID: a product-required exception to [ID-only create responses](../standards/smithy.md#resource-create-responses).

### Shapes

Time members the server returns, and the search windows, are `Timestamp` with `@timestampFormat("date-time")` ([Smithy: time values](../standards/smithy.md#time-values)); the windows are read as instants and their offsets are not kept. The order's `orderDate` and `scheduledDeliveryDate` are `Timestamp` with `@timestampFormat("date-time")` in every request and response; the offset the app sends is converted to UTC on read and not kept ("No order time zone"). Reused: `Currency` (`Catalogue.smithy`), `CustomerType`, `PhoneNumberRequest`, `AddressRequest`, `CatalogueItemVariantSaleUnit`. New ownerless shapes in `Gateway.smithy`: `enum Weekday { Monday … Sunday }`, `@uniqueItems list Weekdays` (generated `Set[Weekday]`), `enum SortDirection { Ascending Descending }`. New feature enums: `SalesOrderStatus { Submitted Completed Cancelled }`, `SalesOrderSource { Typed }`, `SalesOrderSortField { OrderDate Status Value ScheduledDeliveryDate }`.

| Shape | Members |
|---|---|
| `SalesOrderManagementSettingsPutRequest` | `@required defaultCurrency`, `@required timeZone: String`, `@nullable orderNumberPrefix: String`, `@nullable defaultScheduledDeliveryDays: Integer`, `@nullable workingDays: Weekdays` (no `@default`: omitted keeps, `null` clears, a set replaces; `[]` is invalid; a repeated day is dropped while reading) |
| `SalesOrderManagementSettingsGetResponse` | all five optional; all absent before the first save |
| `SalesOrderCustomerInsert` (request) | `@required customerID`, `@required name`, `vatID`, `email`, `phoneNumber: PhoneNumberRequest` |
| `SalesOrderCustomer` (response) | the `SalesOrderCustomerInsert` members plus `@required customerType` (copied by the server, 10a) |
| `SalesOrderContact` (request and response) | `@required customerBusinessContactID`, `@required fullName`, `email`, `phoneNumber` |
| `SalesOrderLineInsert` | `@required catalogueItemID`, `@required catalogueItemVariantID`, `@required itemName`, `variantLabel`, `sku`, `@required sellingUnit`, `@required quantity: BigDecimal`, `@required unitPrice: BigDecimal` |
| `SalesOrderLineUpdate` | `@required salesOrderLineID`, `catalogueItemID`, `catalogueItemVariantID`, `itemName`, `@nullable variantLabel`, `@nullable sku`, `sellingUnit`, `quantity`, `unitPrice` |
| `SalesOrderLine` | `salesOrderLineID`, item and variant IDs, `itemName`, `variantLabel`, `sku`, `sellingUnit`, `quantity`, `unitPrice`, `lineValue` |
| `SalesOrderManagementSalesOrderPostRequest` | `@required customer`, `contact`, `@required currency`, `@required orderDate`, `scheduledDeliveryDate`, `deliveryAddress`, `billingAddress`, `customerReference`, `notes`, `@default([]) lines: SalesOrderLinesInsert` |
| `SalesOrderManagementSalesOrderPutRequest` | `status`, `customer`, `@nullable contact`, `currency`, `orderDate`, `@nullable scheduledDeliveryDate`, `@nullable deliveryAddress`, `@nullable billingAddress`, `@nullable customerReference`, `@nullable notes`, `@default([])` `linesInsert`, `linesUpdate`, `linesRemove: SalesOrderLineIDs` |
| `SalesOrderManagementSalesOrderGetResponse` | `salesOrderID`, `orderNumber`, `orderNumberPrefix`, `status`, `statusChangedAt`, `submittedAt`, `source`, `customer: SalesOrderCustomer`, `contact`, `currency`, `orderDate`, `scheduledDeliveryDate`, both addresses, `customerReference`, `notes`, `lines`, `total`, `@required isArchived: Boolean` (22b); archived orders included |
| `SalesOrderManagementSalesOrderSummarySearchPostRequest` | `keyword`, `customerID`, `@default([]) statuses`, `orderDateFrom`, `orderDateTo`, `scheduledDeliveryDateFrom`, `scheduledDeliveryDateTo`, `sort: SalesOrderSort { @required sortBy, @required direction }`, `@required page: Integer`, `pageSize: Integer`, `isArchived: Boolean` (missing or `false`: non-archived orders; `true`: archived orders) |
| `SalesOrderSummary` | `salesOrderID`, `orderNumber`, `orderNumberPrefix`, `customerName`, `status`, `orderDate`, `scheduledDeliveryDate`, `currency`, `total`, `@required isArchived: Boolean` (22b; equal to the request's `isArchived`, `false` when it is missing) |

`orderNumber` on the wire is the stored ten digits only (`1234567890`), and `orderNumberPrefix` is the prefix the order was issued with (`ACME`), omitted when it had none. The server does no display formatting: the app builds `#ACME-123-4567890` or `#123-4567890` (user correction, Lead slice 1; [Smithy: response values](../standards/smithy.md#response-values)). Storage and keyword search are unchanged: `search_text` still holds the hyphenated and plain forms below. PO aligns the epic tables with these member names.

Decoding (before the handler; body per [Catalogue known issue 18](catalogue.md#known-issues-edge-cases-and-larger-follow-ups)): a missing `@required` member, an unknown enum, a malformed UUID, a timestamp without `Z` or `±hh:mm` (checked in smithy4s 0.19.13 `Timestamp.parseDateTime`), and any list over 1,024 entries (smithy4s default) are refused with status 400 without the `BAD_REQUEST_ERROR` code ([Catalogue gap 15](../../pages/epics/06-catalogue.md#15-unreadable-request-values-lack-the-bad-request-code)).

## Domain and validation

Newtypes in `Newtypes.scala` under `// Sales Order Management`, each owner-named ([Iron](../standards/iron.md#use)); copied fields reuse the matching refinement, not the Customer Book or Catalogue newtype:

- IDs: `SalesOrderID`, `SalesOrderLineID`.
- Settings: `SalesOrderSettingsTimeZone` over `java.time.ZoneId` (the validator accepts only a region ID listed by `java.time.ZoneId.getAvailableZoneIds`; `+02:00` and `UTC+02:00` fail, `/timeZone`); `SalesOrderSettingsOrderNumberPrefix` and the order's `SalesOrderNumberPrefix` (`^[A-Z0-9]{1,6}$`), `SalesOrderSettingsDefaultScheduledDeliveryDays` (0–30), `Weekday` enum with `given Order[Weekday]` by enum order; working days are `cats.data.NonEmptySet[Weekday]`.
- Order: `SalesOrderNumber` (`^[0-9]{10}$`), `SalesOrderDate`, `SalesOrderScheduledDeliveryDate`, `SalesOrderStatusChangedAt` (Instant), `SalesOrderCustomerName`, `SalesOrderCustomerVatID`, `SalesOrderCustomerEmail`, `SalesOrderCustomerPhoneNumber` (`Pure[PhoneNumber]`), `SalesOrderContactFullName`, `SalesOrderContactEmail`, `SalesOrderContactPhoneNumber`, `SalesOrderDeliveryAddress`/`SalesOrderBillingAddress` (`Pure[Address]`), `SalesOrderCustomerReference` (1–255), `SalesOrderNotes` (1–2,000, `NonEmptyTrimmedMessage`), `SalesOrderTotal`.
- Line: `SalesOrderLineItemName`, `SalesOrderLineVariantLabel`, `SalesOrderLineSku`, `SalesOrderLineSellingUnit` (`Pure[CatalogueItemVariantSaleUnit]`, the catalogue composite wrapped like `CustomerPhoneNumber` wraps `PhoneNumber`), `SalesOrderLineQuantity` (`0 < q ≤ 99999`), `SalesOrderLineUnitPrice`, `SalesOrderLineValue`, `SalesOrderLinePosition` (positive Int).
- List: `SalesOrderSearchKeyword` (1–255 trimmed); ownerless `Page` (≥ 1) and `PageSize` (≥ 1; the maximum is config, checked by the validator).

`SalesOrderManagementRequestValidator` (one public method per request, all errors accumulated in member order):

- **Settings PUT:** currency mapped; time zone, prefix, days through their newtypes; `workingDays` `[]` → `/workingDays`; a non-empty set becomes a `NonEmptySet` (repeats never reach the validator, see the working-days decision).
- **Place:** customer (`/customer/name`, `/customer/vatID`, `/customer/email`, `/customer/phoneNumber/phoneCountryCode|phoneNationalNumber`), contact (`/contact/...`), addresses (`/deliveryAddress` when no part has text, `/deliveryAddress/<part>`), reference, notes, order date, lines (`/lines` when empty, `/lines/{i}/<member>`).
- **Order date:** takes `instantNow` from the service (`TimeProvider`): before `1987-01-01T00:00:00Z` or after `instantNow` → `/orderDate`. No settings read (15a). Scheduled delivery date: any instant.
- **Dates:** each date arrives with an offset and is read as a UTC instant; a date without an offset is refused while the request is read (400, [Catalogue known issue 18](catalogue.md#known-issues-edge-cases-and-larger-follow-ups)). The validator keeps no offset.
- **Quantity:** `> 0`, `≤ 99999`, scale `≤ 5` (checked before the range, O(1) on extreme exponents) → `/lines/{i}/quantity`.
- **Unit price:** the `PriceValidator` amount algorithm copied (6b): non-negative, widened `precision - scale ≤ 12` for non-zero amounts before any normalization, scale `≤ 2`, padded to exactly 2; fixed at 2 decimals for every currency (9a item 5) → `/lines/{i}/unitPrice`.
- **Selling unit:** the Catalogue rules copied (6b) → `/lines/{i}/sellingUnit/quantity/value`, `/perUnit/value`, `/unitSize/value`.
- **Single address:** the per-part rules of `AddressValidator` copied (6b): every supplied part 1–255 trimmed, at least one part with text.
- **Update:** as place for each sent member, plus `linesInsert/{i}`, `linesUpdate/{i}`; a repeated `salesOrderLineID` in `linesUpdate` → `/linesUpdate/{i}/salesOrderLineID`; a repeated ID in `linesRemove` → `/linesRemove/{i}`; an ID in both lists → `/linesRemove/{i}`; `catalogueItemID` without `catalogueItemVariantID` → `/linesUpdate/{i}/catalogueItemID` (a variant alone re-points within the stored item).
- **Search:** `isArchived` needs no validation; keyword; each window `From > To` → `/orderDateFrom` or `/scheduledDeliveryDateFrom`; `page`; `pageSize` above the configured maximum → `/pageSize`; repeated statuses accepted.

Validators check values unchanged; no trimming or normalization.

## Schema

`V2025.05.27__init.sql` is extended in place (pre-release, 9a item 13); recreate local compose volumes (Flyway checksum). The migration starts this feature's block with `create extension if not exists pg_trgm with schema public;` (a no-op where the extension exists; `local/postgres/init.sql` creates it as the bootstrap superuser, `mesazon-tf-do` in deployed databases).

| Table | Columns / constraints |
|---|---|
| `sales_order_settings` | PK `organization_id`; `default_currency text not null`, `time_zone text not null`, `order_number_prefix text`, `default_scheduled_delivery_days integer`, `working_days jsonb` (array of case names), `created_at`, `updated_at` |
| `sales_order` | PK `(organization_id, sales_order_id)`; `order_number text not null` with `chk_sales_order_order_number` (`~ '^[0-9]{10}$'`); `order_number_prefix text`; `status`, `status_changed_at`, `source`; `customer_id`, `customer_type`, `customer_name`, `customer_vat_id`, `customer_email`, `customer_phone_region|country_code|national_number|number_e164`; `customer_business_contact_id`, `contact_full_name`, `contact_email`, `contact_phone_*` (four); `currency`; `order_date timestamptz not null`; `scheduled_delivery_date timestamptz`; `delivery_address jsonb`, `billing_address jsonb`; `customer_reference`, `notes`; `total_amount numeric not null`; `search_text text not null`; `is_archived boolean not null`; `created_at`, `updated_at` |
| `sales_order_line` | PK `(organization_id, sales_order_line_id)`; `sales_order_id`, `position integer not null`, `catalogue_item_id`, `catalogue_item_variant_id`, `item_name`, `variant_label`, `sku`, `selling_unit jsonb`, `quantity numeric`, `unit_price numeric`, `line_value numeric`, `created_at`, `updated_at`; `uq_sales_order_line_position (organization_id, sales_order_id, position)` (also the read index) |

- `uq_sales_order_order_number`: `unique (organization_id, order_number)` over every row, archived included, so a number is never reused within the organization whatever the prefix.
- `chk_sales_order_contact`: contact ID and contact full name present together; the phone column groups are jointly optional like `customer_business_contact`.
- Foreign keys, all `on delete restrict`: `(organization_id, customer_id)` → `customer`; `(organization_id, customer_id, customer_business_contact_id)` → `customer_business_contact` (null contact is not checked; a present one must belong to that customer); line → `sales_order`, `catalogue_item`, `catalogue_item_variant`.
- Status, source, currency, customer type: text (case names), no native enums. The settings time zone is stored as its region ID text (`ZoneId.getId`).
- `RepositoryConfig.salesOrderSettingsTable`, `salesOrderTable`, `salesOrderLineTable` + `allTableNames`; both `application.conf` copies.

Indexes (`idx_sales_order_<purpose>`). A list is always either the non-archived or the archived orders (`isArchived`), so the btree indexes are not partial and `is_archived` follows `organization_id` in each key as an equality column; both lists use them: `(organization_id, is_archived, order_date)`, `(organization_id, is_archived, <status rank>)`, `(organization_id, is_archived, total_amount)`, `(organization_id, is_archived, scheduled_delivery_date asc nulls last)` and a `desc nulls last` twin (a backward scan would give nulls first), `(organization_id, is_archived, customer_id, order_date)`, and `idx_sales_order_search_text using gin (search_text public.gin_trgm_ops)` over every order. The status rank is one shared SQL fragment, identical in the index and every query: `case status when 'Submitted' then 1 when 'Completed' then 2 when 'Cancelled' then 3 end`; the status filter uses the same expression.

## Repository and transactions

`SalesOrderManagementRepository` (dependencies: database, `SalesOrderManagementQueries`, `TimeProvider`, `IDGenerator`, `SalesOrderNumberGenerator`, `SalesOrderManagementConfig`). One `transactionOrWiden` per method, one `instantNow` per operation.

- `upsertSalesOrderSettings(organizationID, defaultCurrency, timeZone, orderNumberPrefixOptUpdate, defaultScheduledDeliveryDaysOptUpdate, workingDaysOptUpdate)`: one `INSERT … ON CONFLICT (organization_id) DO UPDATE`, setting currency, time zone, `updated_at` and only the optional columns that were sent; on first insert an omitted optional is `NULL`. Two first saves at once both succeed, last write wins.
- `getSalesOrderSettings(organizationID)`: `Option[SalesOrderSettingsRow]`.
- `insertSalesOrder(organizationID, salesOrderInsertInput)`: generates the ID, then up to `order-number-max-attempts` times draws a number and runs `INSERT … ON CONFLICT (organization_id, order_number) DO NOTHING`; 1 row → continue, 0 → draw again; exhausted → `UnexpectedError` (500). Never catch `23505` inside the transaction (it aborts it). Then inserts lines with positions 1..n in request order, each `line_value = (quantity × unit_price).setScale(2, HALF_UP)`, `total_amount` their sum, `status = Submitted`, `status_changed_at = created_at`, `source = Typed`. Returns `(salesOrderID, orderNumber)`. A refusal stores nothing and uses no number.
- `getSalesOrder(organizationID, salesOrderID)`: one join, lines `ORDER BY position`; `Option[SalesOrderWithLinesRow]`, whose order row includes `is_archived` (22b). Archived orders are returned (read-only open); missing or other-organization → `None`.
- `getSalesOrderSummaries(…filters, isArchived, sort, page, pageSize)`: `(List[SalesOrderSummaryRow], Long)`; `SalesOrderSummaryRow` selects `is_archived` (22b); `is_archived = <isArchived, false when missing>` always. Separate `count(*)` with the same `WHERE` (a window count returns nothing on a page past the end). `OFFSET (page − 1) × pageSize` computed as `Long`. `ORDER BY <key> <direction>`, scheduled delivery always `NULLS LAST`, then `created_at DESC, sales_order_id DESC` in both directions (epic: on a tie the most recently saved first). Default sort: `order_date DESC`.
- `updateSalesOrder(organizationID, salesOrderID, statusOptUpdate, customer…OptUpdate, contactOptUpdate, …, salesOrderLineInsertInputs, salesOrderLineUpdateInputs, salesOrderLineRemoveIDs)`, in order:
  1. lock the order row `FOR UPDATE` by organization and ID (archived included, so archived and missing differ); none → `UnexpectedError` 500; archived → `ForbiddenError.InvalidAction` (`403`), nothing changed;
  2. `statusOptUpdate` equal to the stored status → `BadRequestError` (new case, `400 BAD_REQUEST_ERROR`);
  3. read the order's lines; every update ID must be one of them, else `UnexpectedError` 500 and rollback; unknown remove IDs are ignored;
  4. no line would remain → `ValidationError` at `/linesRemove`;
  5. delete removed lines, update changed lines (merge), insert new lines at `max(position) + 1 …` in request order;
  6. recompute every line value touched, `total_amount` and `search_text` from the final lines and header; write the header (`status_changed_at` only when the status changes); one `updated_at`. An update with nothing to change still advances `updated_at` (9a item 15).
- `archiveSalesOrder(organizationID, salesOrderID)`: `UPDATE … SET is_archived = true, updated_at WHERE … AND is_archived = false`; missing or already archived is a no-op.

Codecs: addresses use a named `Address` jsoniter codec in `SalesOrderManagementQueries`; working days a named codec storing the set as a JSON array of plain case names in enum order (`makeWithoutDiscriminator`, [Doobie](../standards/doobie.md)); the selling-unit codec moves from `CatalogueQueries` to the shared `queries.scala` so both tables store the identical shape ([repository guide](flow/04-repository.md#codecs); behavior-preserving for Catalogue).

### Search text and keyword

`utils/SearchText.normalize(text)`: Unicode NFKD, remove marks (`\p{M}`), `toLowerCase(Locale.ROOT)`, fold `ς` to `σ`. `search_text` joins, with the separator `U+001F`, the normalized order-number forms `<prefix>-123-4567890` and `<prefix>1234567890` (prefix omitted when absent), customer name, contact name, the reference, the notes, and every line's item name, label and SKU. Keyword matching: `k1 = normalize(keyword without a leading '#')`, `k2 = normalize(keyword without any '#' or '-')`; `search_text LIKE '%k1%' OR search_text LIKE '%k2%'` (`k2` only when different), `%`, `_`, `\` escaped; an alternative that is empty after normalization is dropped (otherwise `LIKE '%%'` would match every order); when both are empty (the keyword `#`), no order matches and the page is empty with a total of 0. Changing `normalize` later needs a one-off rebuild of stored `search_text`.

## Service

`SalesOrderManagementService` (`.local` / `.observed` / `.live`); dependencies: the validator, `SalesOrderManagementRepository`, `CustomerBookRepository`, `CatalogueRepository`, `TimeProvider`, `PaginationConfig`.

- **Settings PUT:** validate → upsert. **GET:** read; `None` → `200` with every field absent.
- **Place:** validate (with `instantNow`) → `getSalesOrderSettings`; none → `403 InvalidAction` → link checks → `insertSalesOrder` with the settings' prefix → `200` with the ID, the bare number and that prefix (omitted when none).
- **Link checks** (functional rule 4; gap 1 keeps unavailable links at `500`):
  - customer: `CustomerBookRepository.getCustomerSummaries(organizationID, List(customerID))`; absent → `500 UnexpectedError`; its `customerType` is copied onto the order (10a);
  - contact: `getCustomerBusiness(organizationID, customerID)` must return the business with this contact among its active contacts, else `500` (covers a contact on an individual);
  - lines: `CatalogueRepository.getCatalogueItemSummaries(organizationID, distinct item IDs)`; an item absent, or a variant not under that item → `500`; otherwise an item or variant not `Active` → `403 InvalidAction`. All `500` cases are judged before any `403`.
- **Update:** validate → `getSalesOrder` (none → `500`; archived → `403 InvalidAction` before any link check, and again under the lock) → decide what changed against that read: the customer is checked only when its ID differs (a same-ID customer replaces the copied details unchecked, keeping the stored type); a sent contact is checked when its ID differs or the customer changed; when the customer changes and the contact is left out, the stored contact is checked against the new customer (`500` if it is not its active contact); a line is checked when inserted or when its item or variant ID differs from the stored one → `updateSalesOrder`.
- **Search:** validate (page size default and maximum from `PaginationConfig`) → `getSalesOrderSummaries` with `isArchived.getOrElse(false)`.
- **Get:** archived orders are returned like any other, with `isArchived = true` (22b); `None` (missing or other organization) → `500 UnexpectedError`. **Archive:** forwards; `204`.
- Error messages name IDs, never list positions.

Config: `pagination { default-page-size = 20, max-page-size = 100 }` (`PaginationConfig`, product-wide; env `PAGINATION_DEFAULT_PAGE_SIZE`, `PAGINATION_MAX_PAGE_SIZE`); `sales-order-management { order-number-max-attempts = 5 }` (`SalesOrderManagementConfig`, env `SALES_ORDER_MANAGEMENT_ORDER_NUMBER_MAX_ATTEMPTS`). `SalesOrderNumberGenerator` (`utils/`): ten uniform random digits, leading zeros kept, from ZIO's ordinary `Random` (not a secret; [Scala](../standards/scala.md#code)).

### Races (Security, Concurrency 4)

- Order number clash: resolved by `ON CONFLICT DO NOTHING` and a new draw; exhaustion `500`.
- Two updates, or an update and an archive, of one order: serialized by the row lock; a loser sees the winner's result (an update after an archive gets `403`).
- Two parallel removals that would empty an order: decided under the lock; the second gets `400 /linesRemove`.
- Same status sent twice in parallel: first `204`, second `400`.
- Accepted (user, 9a item 11): a customer, contact, item or variant archived or deactivated at the instant an order is placed or updated may still be linked; an update decides "changed" from the order read before its transaction, so a concurrent edit of the customer or a line can be undone without a re-check; settings saved concurrently: last write wins.

## Key files and config (planned)

Contract: `SalesOrderManagementService.smithy`, `domain/SalesOrderManagement.smithy`, `domain/Gateway.smithy`. Domain: `domain.scala` (`SalesOrderNumberPrefixPredicate`, `SalesOrderNumberPredicate`), `Newtypes.scala`, `SalesOrderManagement.scala`, `SalesOrderStatus.scala`, `SalesOrderSource.scala`, `SalesOrderSortField.scala`, `SortDirection.scala`, `Weekday.scala`, `ServiceError.scala`. Validation: `validation/service/SalesOrderManagementRequestValidator.scala`. Persistence: `repository/domain/SalesOrder*Row.scala`, `repository/queries/SalesOrderManagementQueries.scala`, `repository/SalesOrderManagementRepository.scala`, `repository/queries/queries.scala`. Service: `service/SalesOrderManagementService.scala`, `utils/SearchText.scala`, `utils/SalesOrderNumberGenerator.scala`, `transform/transform.scala` (`Timestamp` ↔ `Instant`; `Instant` → `Timestamp` is generic over `Instant` subtypes so Iron's Chimney bridge reaches `Instant`-based newtypes). Config: `RepositoryConfig`, `PaginationConfig` (`config/PaginationConfig.scala`, added in Lead slice 1; its `application.conf` entries come in slice 3), `SalesOrderManagementConfig`, both `application.conf`. Schema: `V2025.05.27__init.sql`, `local/postgres/init.sql`.

## Tests (planned)

- Unit: `SalesOrderManagementRequestValidatorSpec` (round trip and one accumulation test per public method, literal paths, non-zero positions for `lines`, `linesInsert`, `linesUpdate`, `linesRemove`; a day repeated in a JSON body read through `SmithyJson.read` and kept once; duplicate and overlap rules; the copied quantity, unit-price, selling-unit and address rules with their boundaries, since they have no shared spec here); `SearchTextSpec` (`φετα`/`Φέτα`, `OLIV`, final sigma, empty after normalization).
- Integration: `SalesOrderManagementRepositorySpec`, every method; the order-number constraint including archived rows; a clash then a fresh number and exhaustion (mocked generator); each foreign key; contact check constraint; insert positions and values; update steps 1–6 with rollback, `/linesRemove`, same status, archived `403`; `getSalesOrder` returning an archived order with `is_archived = true` and an active one with `false`; summary rows carrying `is_archived` equal to the filter; every filter including `isArchived` missing/false/true, both directions of every sort, nulls last, ties, page past the end with the right total, keyword forms (`#`, prefix, dash, Greek, accents, `%` and `_` literal), archived and other-organization rows; a `pg_indexes` assertion for each named index. Parent rows seeded through `CustomerBookQueries` and `CatalogueQueries` inserts.
- Functional: `SalesOrderManagementServiceSpec`, every branch above (settings absent, each link `500`, `403` inactive, customer-type copy, update change detection, defaults from `PaginationConfig`, `isArchived` mapped onto the get response and summary rows).
- Acceptance: `SalesOrderManagementApiSpec`, each endpoint's matrix and the middleware section (seven endpoints; the role gate on the four writes); `isArchived` is `false` on a placed order and `true` after archiving, both when opened and in the archived list (22b).
- Manual: `EXPLAIN (ANALYZE)` of each list sort and filter on about 20,000 orders, recorded here (9a item 12).
