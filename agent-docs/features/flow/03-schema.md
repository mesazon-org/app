# Slice 3 — Database schema

Read [PostgreSQL](../../standards/postgres.md). This slice owns DDL/config; Row/Queries/Repository belong to Slice 4, which may share the same PR.

## Mesazon schema

`backend/schemas/`:

- `migrations/V<version>__<name>.sql`;
- `local/postgres/init.sql`: local schema + `flyway`, `local_user`, `local_test_user` roles/grants;
- `local/flyway/flyway.config`: `validateMigrationNaming=true`;
- `Dockerfile`: Flyway image, migrations copied to `/flyway/sql`, `CMD ["clean", "migrate"]`.

`terraform/dev/gateway-flyway/` runs the image as one-shot `app-job`; `FLYWAY_LOCATIONS=/flyway/sql`, `FLYWAY_SCHEMAS=<gateway schema>`. `clean`/`clean-on-validation-error` are dev-only.

Current pre-release migration is `V2025.05.27__init.sql`; extend it only while nothing using it has shipped. Afterwards add an append-only dated migration. Same-day example: `V2026.07.09.1__...sql`. Match the init file's lowercase DDL style.

## Types and lifecycle

- `IDGenerator` creates UUIDv7 IDs in application code.
- `TimeProvider.instantNow` supplies `CreatedAt`/`UpdatedAt`; no DB time defaults.
- Enum-as-text examples: `onboard_stage`, `organization_stage`, `user_role`, `otp_type`, `token_type`, `action_attempt_type`.
- Phone value: `phone_region`, `phone_country_code`, `phone_national_number`, `phone_number_e164`.
- Atomic multi-value contacts: `emails`, `phone_numbers`, `addresses` as `jsonb` (on `organization_details` and `customer`; enums inside, such as `addressType`, are stored as case-name strings).
- Customer and business-contact archive state uses an application-set `is_archived boolean not null` with no database default. `organization_user` (issue 607; build status in [Organization Management](../organization-management.md#status)) follows the same rule and gains a surrogate `organization_user_id`, so an archived membership is kept and a later one is a new row; see [Organization Management](../organization-management.md#memberships-and-schema). Native-enum exceptions: Catalogue item/variant statuses use `catalogue_item_status` (`Active`/`Inactive`) and `catalogue_item_variant_status` (`Active`/`Inactive`/`OutOfStock`). Catalogue archives through a separate `is_archived` flag; all business statuses remain usable while it is false. See [Catalogue schema](../catalogue.md#schema-and-codecs). Archive records rather than hard-deleting them.
- `user_details` (issue 607, User Management slice 4) gains `is_archived boolean not null`. Its phone uniqueness becomes the partial index `uq_user_details_phone_number … where is_archived = false`, so an archived account frees its number. Its email constraint is named `uq_user_details_email` and stays global, so an archived email is reserved forever. See [User Management](../user-management.md#archive-put-user-managementuserarchive).
- `customer_type`: `Individual` or `Business`, all customer data on `customer`.
  - Individual: `name` full name, optional `tax_id` and `vat_id`.
  - Business: `name` company, optional `tax_id` and `vat_id` (issue 607; see [Customer Book](../customer-book.md#tax-id-and-vat-id)).
  - `customer_business_contact` is not a customer/order target and has no business status; it archives through `is_archived`, with key `(organization_id, customer_id, customer_business_contact_id)` and tenant-scoped FK.
  - Active name constraint: `uq_customer_name`, tenant/type scoped.
  - Contact email and phone values may repeat; they have no uniqueness constraint. A contact's full name is unique among its business's active contacts through the deferrable exclusion constraint `uq_customer_business_contact_full_name` (issue 607; see [Customer Book](../customer-book.md#unique-contact-full-names-issue-607)). Catalogue variant labels have `uq_catalogue_item_variant_label` the same way, and `uq_catalogue_item_variant_sku` is one too since issue 607's final slice (formerly a partial unique index of the same name and predicate) ([Catalogue](../catalogue.md#unique-variant-labels-and-end-result-updates-issue-607)).

Feature-specific lifecycle details belong in the feature doc, not here.

## Configuration

Adding a table updates:

1. migration;
2. `RepositoryConfig`: `<entity>Table` + `allTableNames`;
3. `backend/gateway/core/src/main/resources/application.conf`;
4. `backend/gateway/it/src/test/resources/application.conf`;
5. local/deployed role provisioning if new grants are required.

Both configs use the `repository` block and `<entity>-table = "..."`. The acceptance copy is mandatory.

## Required proof

- Start the real repository Postgres/Flyway compose stack; migration must finish successfully.
- Add a schema smoke assertion using `PostgreSQLTestClient.checkIfTableExists` for every new table. If the PR introduces a named constraint/index whose exact definition is critical, assert it via `pg_catalog`/`information_schema`.
- No query tests belong here because no query exists yet; every query and constraint behavior is tested in [Slice 4](04-repository.md).
- Update the feature doc's schema status, tables, constraints, lifecycle, config, and remaining work.
