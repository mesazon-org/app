# Slice 4 — Repository

Use after schema migration. Add persistence-only domain types, Row/Queries/Repository code, codecs, config, layer definitions, and real-Postgres tests. Read [PostgreSQL](../../standards/postgres.md), [Doobie](../../standards/doobie.md), [Scala](../../standards/scala.md), and [Chimney](../../standards/chimney.md).

Flow: `Service → Repository (ZIO boundary) → Queries (SQL) → PostgreSQL`. Services never see Doobie, `TranzactIO`, Queries, or Smithy request types at the repository boundary.

## Files and names

| Layer | File/type | Rule |
|---|---|---|
| Row | `repository/domain/<Entity>Row.scala` | Fields use persisted/domain concept names without an `Opt` suffix; nullable fields use `Option`. Non-table projections also end `Row`. |
| Queries | `repository/queries/<Repository>Queries.scala`, one class per repository owning all of its tables, named after the repository without `Repository` (`CatalogueQueries`, `CustomerBookQueries`, `OrganizationManagementQueries`, `UserDetailsQueries`) | `final class`; verb + the Row it reads or writes, as `CatalogueQueries` and `OrganizationManagementQueries` do (`insertCatalogueItemRow`, `getOrganizationUserRowsByUserIDs`, `lockOrganizationUserRowsByUserIDs`, `archiveOrganizationDetailsRow`, `isUniqueOrganizationSlug`); plural for many, `All` for all rows, `Testing` for test-only reads. Older single-table classes keep their shorter names (`UserDetailsQueries.getUserDetails`). |
| Repository | `repository/<Entity>Repository.scala`, named after the feature or service it serves (`AuthorizationRepository` for `AuthorizationService`, never after a technical layer such as `MiddlewareRepository`; user decision, issue 607) | Trait `<Entity>Repository`; private `<Entity>RepositoryImpl`; methods are a CRUD verb (`get`, `insert`, `update`, `archive`, `isUnique`) + the entity changed and `By<Selector>` where needed, never a business verb (`updateOrganizationOwner`, not `transferOrganizationOwnership`; `archiveCatalogueItem`). A lookup that can serve several IDs is plural and takes a `NonEmptyChunk` (`getOrganizationUsers`, `getCatalogueItemSummaries`); callers with one ID pass `NonEmptyChunk.single`, and no single-ID twin is added. |

Use project acronyms (`UserID`, `OtpID`, `IDGenerator`, `JwtService`, `WahaClient`) and state suffixes (`otpNew`, `rowUpdated`). Repository `Row` and repository-owned `...Input` fields mirror persisted/domain names and omit `Opt`; local values, method parameters, update parameters, and optional results retain the suffix (`emailRawOpt`, `taxIDOptUpdate`, `userOtpRowOpt`). Repository result bindings retain the exact row shape and cardinality: `userDetailsRow`, `userDetailsRows`, `userDetailsRowUpdatedOpt`.

Repository and service parameters are named after the domain concept they hold (`organizationID`, `userID`, `customerID`), never after the request's actor or a generic role (no actor or target suffix on an ID, no "caller" concept). Two IDs of the same concept are qualified by their role in the stored data (`userIDOwner`, `userIDOwnerNew`), per [Scala naming](../../standards/scala.md). Do not pass the acting user to a repository method unless the user agreed it for a concrete need (there is no audit table yet; issue 607): `CatalogueRepository.updateCatalogueItem(organizationID, catalogueItemID, …)` takes no acting user.

`Impl` exists only to distinguish the concrete implementation from its trait; never name a trait `...Impl` or use a bare `...Implementation`. Domain concepts are named directly (`OtpType`, `TokenType`, `OrganizationUserRole`), never after storage representation (`...String`, `...Column`).

## Rows and repository inputs

- Row field order must equal the shared SQL field fragment: whole-row `Read`/`Write` is positional. Migration nullability must equal `Option` usage.
- Coupled nullable columns that form one jointly optional domain value use one field around a composite value with mandatory members, not parallel `Option` fields. Repository `Row` and repository-owned `...Input` fields have no `Opt` suffix; operational update parameters retain their normal `Opt` suffix. Keep the columns adjacent, flatten the same option for writes/updates, and use the composite product codec for reads.
- A persisted Row contains generated ID and audit fields; it is not an insert input.
- Repeated/`jsonb` fields use repository-owned `...Input` elements, never Smithy `...Request` types.
- Default repository inputs are flat parameters with full domain names. Do not pass API/Smithy request models.
- Define `<Entity><Operation>Input` (concept first: `OrganizationUserUpdateInput`, `OrganizationUserArchiveInput`; list parameters `organizationUserUpdateInputs`) in the repository companion only for a batch element or repeated/nested child (user decision, issue 607). Catalogue and Customer Book follow it too since the input-naming slice (issue 607; `CatalogueItemInsertInput`, `CustomerBusinessContactUpdateInput`); never add an operation-first name. It has no generated ID/audit fields. Singular and batch operations reuse the same element input; single-only update/remove operations remain flat.
- The service maps validated request → input following the [Chimney standard](../../standards/chimney.md).
- Extend the existing method for a table rather than adding a parallel one for the same rows (issue 607: details and user changes are both `updateOrganization`).
- Data another repository owns is read through that repository by the service, not joined in from this feature's queries (issue 607: user names and emails come from `UserDetailsRepository.getUserDetailsByUserIDs`).
- Repository returns domain values, never Smithy or Doobie types: resource inserts return generated domain IDs (one ID or a collection); reads return `Option[Row]` or `List[Row]`, and updates return `Unit`, like `CatalogueRepository.updateCatalogueItem` (user decision, issue 607). Update queries use no `RETURNING`; they return the affected count (`TranzactIO[Int]`) only where the repository decides on it, such as Catalogue's missing-parent no-op. Keep insert Rows/internal row pairs inside persistence; do not return them solely to echo created details. Follow [ID-only resource create responses](../../standards/smithy.md#resource-create-responses), with any product-required exception documented in the feature.

## Queries

```scala
private val frSchema = Fragment.const(config.schema)
private val frFoo    = Fragment.const(config.fooTable)
private val frTable  = frSchema ++ fr0"." ++ frFoo
```

- Never hard-code identifiers. Reuse one `frFooFields` column fragment for every select/insert/returning within a Queries class; it defines Row order. The one exception: `AuthorizationQueries` keeps its own lists for the user and organization tables instead of importing another feature's fragments (user decision, issue 607; see below).
- Import Doobie core/implicits/postgres implicits/fragments and Tranzactio Doobie. Remember: `fr` adds a leading space; `fr0` does not.
- Methods return `TranzactIO[...]`; terminal SQL runs inside `tzio`.
- Use Doobie combinators (`whereAnd`, `set`, `orderBy`, `in`) and `NonEmptyList`. Results use `.query[Row].option|unique|to[List]`; updates use `.update.run[.void]`.
- Whole-row values use `fr0"(" ++ fr"$row" ++ fr0")"` through `insertRowWith`/`insertRowsWith`. Typed views over shared `customer` bind fields explicitly; positional whole-row writes are invalid.
- Dynamic updates always set `updated_at`, then append flattened `...OptUpdate` assignments.
- When insert IDs are generated by the repository, insert queries return `TranzactIO[Unit]` through `.update.run.void`; omit SQL `RETURNING` and follow-up reads solely to return those IDs. The repository yields its generated IDs after the transaction succeeds.
- Bulk IDs use `in(..., NonEmptyList[ID])`. Upserts state the conflict target and use `EXCLUDED` assignments or `DO NOTHING`.
- Customer archive state uses `isArchived: Boolean` / `is_archived` in both typed Rows and all explicit projections, before audit fields. Bind Boolean values without enum casts; active queries use `is_archived = false`, and archive sets it to `true` without deleting rows or contacts.
- Each Queries class exposes `val live = ZLayer.derive[...]`.
- A read fetches everything it owns in one join, not several round trips. It decodes through a private `<Parent>With<Child>JoinedRow(parentRow, childRow: Option[ChildRow])` case class in the queries companion and groups the rows inside the query method, returning `Option[<Parent>With<Children>Row]`; the repository only maps errors (`CustomerBookQueries.getCustomerBusinessWithContactsRow`, `OrganizationManagementQueries.getOrganizationWithUsersRow`). A flat projection selects the projection Row directly (`CustomerSummaryRow`, `OrganizationAndUserDetailsRow`).
- Result order is decided in the query's `ORDER BY`, never by the caller: a read whose order the response exposes ends with an explicit `ORDER BY` and its repository test inserts rows out of order to prove it. Use only an order the epic or the user stated; never invent one (issue 607: Organization Management users are in user ID order; nobody asked for "owner first, then by name").
- Locking queries: one per purpose, named after exactly what it locks (`lockCatalogueItemRow`, `lockOrganizationUserRowOwner`, `lockOrganizationUserRowsByUserIDs`); never a combined `OR` lock whose result callers must filter. A lock that checks a condition is keyed by the identity being checked and returns `None` when the condition fails, never fetched first and compared afterwards: `lockOrganizationUserRowOwner(organizationID, userID)` locks that user's row only if it is the current owner (user decision, issue 607). A change between two parties takes both IDs and locks both rows in the same transaction (`updateOrganizationOwner(organizationID, userIDOwner, userIDOwnerNew)`). When one transaction takes several locks it follows the feature's documented fixed order (Organization Management: the owner row first when the operation needs it, then the named users in `user_id` order, then the organization row).
- A query method is named after the repository method it serves plus `Row(s)`: `getCatalogueItemWithVariants` ↔ `getCatalogueItemWithVariantsRow`, `getUserOrganizations` ↔ `getUserOrganizationRows`; checks keep the same name in both (`isUniqueCatalogueItemName`, `isUniqueOrganizationSlug`).

## Codecs

Shared givens live in `repository/queries/queries.scala`:

- Iron: generic `Read`/`Write`/`Get`/`Put`/`Meta` via `RefinedType.Mirror`; add one only for a new base representation.
- Enum: `Get.deriveEnumString`/`Put.deriveEnumString` (case name stored as text).
- JSONB: `jsonbMeta[A]` uses jsoniter `JsonValueCodec[A]` and `Meta.Advanced.other[PGobject]("jsonb")`.

Every `Meta[List[X]]` is explicitly named; its element type exactly matches the Row field. Feature-owned JSONB codecs live in its Queries class (a codec that several Queries classes need, such as the organization entry lists, lives in the shared `repository/queries/queries.scala`), import repository companion inputs, and import `io.github.iltotore.iron.jsoniter.given`. Missing the Iron import may appear as a macro `StackOverflowError`.

When changing the transactor, pool, SQL logging, or database test-client runtime, also read [Database runtime](../../project/database-runtime.md).

## Repository boundary

- Authorization reads go through `AuthorizationRepository`/`AuthorizationQueries`, never a feature's repository ([Authentication](../../project/authentication.md#authorization-reads); user decision, issue 607). A feature's repository and queries read and write only that feature's tables. `AuthorizationQueries` is the one exception: in production it only reads, joining the user and organization tables for the access check, and nothing else may call those reads; its test-only `insertUserOrganizationRowsTesting` writes the same three tables and is called only by acceptance specs (user decision, issue 607). It keeps its own column lists for `user_details`, `organization_details` and `organization_user` (user decision, issue 607), so it depends on no other feature's Queries class; keep each list in the table's schema order, which is also the Row order.
- Before writing or reviewing a repository, compare it side by side with `CatalogueRepository`/`CustomerBookRepository` (structure, helpers, error mapping, naming) and keep it consistent unless the user agreed a difference.
- Dependencies: database `ServiceOps[Transactor[Task]]`, Queries, `TimeProvider`, and `IDGenerator`.
- One atomic operation is one `for`-comprehension inside one `database.transactionOrWiden`. State whether a batch is all-or-nothing or per-item; do not create accidental transaction boundaries.
- Generate UUIDv7 IDs and timestamps in the repository, never with DB defaults. Use one `instantNow` per operation for insert `CreatedAt`/`UpdatedAt` and mutation `UpdatedAt`.
- Refine generated IDs and fail with `UnexpectedError` if construction fails, inside one private `generate<Entity>ID: IO[ServiceError, <Entity>ID]` helper per ID type (`CatalogueRepository.generateCatalogueItemID`); never inline the generate-refine-fail chain.
- Private helpers (ID generators, row builders, the unique-constraint message function) sit below every `override` in the `…Impl` class, as in `CatalogueRepository`.
- Error messages use the same verb as the method: `insertCatalogueItem` → "Failed to insert catalogue item with ID: […]", `updateOrganization` → "Failed to update organization …".
- For batches, pair each generated ID with its input inside one `ZIO.foreach` using a named tuple. Derive rows/results from those pairs; never generate an ID list then `zip`, and do not access pair positions.
- For methods that structurally cannot trigger a unique-constraint violation (pure SELECTs, DELETEs, and status-only UPDATEs), map `DbException` directly to `InternalServerError.RepositoryError(message, underlying)`.
- For methods that can trigger a unique constraint (INSERTs, and UPDATEs of a field backed by a real or partial unique constraint), map errors through the shared `catchUniqueConstraintViolation` helper. A `PSQLException` with state `23505`/`UNIQUE_VIOLATION` maps by constraint name to `ConflictError.UniqueConstraintViolation` (409), retaining the underlying exception. Never race-prone pre-check a uniqueness constraint. One exception: when the product asks for an early answer at a step that writes nothing to the constrained table, a plain read may give it, and the constraint still decides at the later write; the feature doc records it (issue 607: User Management answers `409` when a phone-number change is requested, from `UserDetailsRepository.isUniqueUserPhoneNumber` returning `false`, and the service fails with the existing `ConflictError.UniqueConstraintViolation`, carrying the same client message as the constraint mapping and an `IllegalStateException` for the log only, which never names the holding account; `uq_user_details_phone_number` decides at confirm).
- Ensure the Smithy operation declares `Conflict`; otherwise the conflict may render as 500.
- The constraint-name walk and generic-to-`ServiceError` mapping are shared, not per-repository: `repository/repository.scala` (mirrors the existing `service/service.scala` package-level-helpers file) owns `findUniqueConstraintViolated` (recursive `PSQLException`/`23505` cause-chain walker) and `catchUniqueConstraintViolation(errorMessage: String, uniqueConstraintViolationMessage: PartialFunction[String, String])(throwable: Throwable): ServiceError`, which applies the one shared generic-fallback message (`"A unique constraint was violated: [$constraint]"`) via `.applyOrElse` for any constraint name the caller's partial function doesn't cover. A repository with named unique constraints defines only its own `PartialFunction[String, String]` literal (named-constraint cases, no wildcard) mapping to its friendly messages, and calls the shared `catchUniqueConstraintViolation` — it never redefines the walker, the dispatcher, or the fallback text locally.
- Repository layer: `ZLayer.derive[FooRepositoryImpl].project[FooRepository](identity)`. Repository specs provide Queries/repository with the transactor, clock, and ID generator; Slice 5 adds them to the full application graph.
- Table config stays in lockstep: `RepositoryConfig` field + `allTableNames`, core `application.conf`, gateway-it `application.conf`, migration, Row, Queries, Repository, and layer graph.

## Required proof: real PostgreSQL

Every production query and repository method added or changed in this PR is tested in `gateway/core/.../it/<Entity>RepositorySpec`; every DB constraint gets its own isolated test. `…Testing` query methods are test-only and get no tests of their own (user decision, issue 607). They sit on the production Queries class under its `// Testing` comment, never on the repository trait (user decision). Keep their signatures simple: a single-row overload that delegates to a `List` overload holding the SQL, and no `NonEmptyList` in the signature (user decision); readback ones support assertions in the production behavior tests, and seeding ones such as `AuthorizationQueries.insertUserOrganizationRowsTesting` are covered by the acceptance specs that use them. Never mock/H2 the database.

Harness:

- Extend `ZWordSpecBase, RepositoryArbitraries, DockerComposeBase`.
- `src/test/resources/compose/repository.yaml` starts PostgreSQL plus one-shot Flyway. `backend/schemas/local/postgres/init.sql` supplies schema/role and `TRUNCATE`; add only new role/grant needs.
- Check every configured table in `beforeAll` and reset every touched table in `beforeEach`. For new specs, iterate `repositoryConfig.allTableNames` for `checkIfTableExists` and pass them all to one `truncateTable(schema, repositoryConfig.allTableNames*)` call; the config already omits empty table names. Do not assume a primary-table check validates its children or that `TRUNCATE ... CASCADE` reaches every table the spec uses. Existing specs may keep explicit calls when they cover the complete fixture state.
- `PostgreSQLTestClient.live` exposes `databaseLive`; `executeQuery` arranges/reads via Queries outside the repository under test.
- Repository specs still on `TestContext` use `PostgreSQLTestClient.live`, backed by `PGSimpleDataSource` (no pool to release; the scoped Hikari `liveScoped` is for gateway-it, see [Database runtime](../../project/database-runtime.md)); it reuses production `DbContext`, runs `executeQuery(ConnectionIO|TranzactIO)` through `transactionOrDie`, and resolves the Testcontainers `postgres:5432` mapping with `PostgreSQLTestClientConfig.from`.
- Repository specs use the `withContext` for-comprehension style ([Scala tests](../../standards/scala.md#for-comprehension-style)): a spec-private `Context` case class (config, `postgresClient`, Queries, the repository under test) built from layers in `withContext` with `PostgreSQLTestClient.liveScoped` (one Hikari pool per call, closed when it ends; [Database runtime](../../project/database-runtime.md)), which `beforeAll`/`beforeEach` also use for the table check and reset; `AuthorizationRepositorySpec` is the reference (user decision, issue 607). The repository's `Database` comes from the test client's own `postgresClient.databaseLive` (`ZLayer.service[PostgreSQLTestClient].flatMap(_.get.databaseLive)`), never a hand-written layer. Time values such as `instantNow` are generated per test as the first bindings inside the for (`instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)`), only in tests that use them, never put in `Context` (user decision, issue 607). Specs not yet migrated keep the `TestContext` and `.zioValue` rules below until an agreed slice moves them.
- Each test uses a fresh `TestContext` with container-derived config, Queries/repository layers, and fresh mocked `TimeProvider`/`IDGenerator`. Batch expectations cover one call per item in order.
- Use `CustomerBookRepositorySpec` as the canonical repository-spec layout. `TestContext` contains only typed shared values, configuration, clients, layers, and mocks; never put arrangement, expectation, query, or fixture helper methods in it. Repeat those operations inside each test so the complete scenario is locally readable and isolated. `TestContext` fields may use established concise infrastructure aliases such as `postgresClient`; this is the only exception to naming bindings after their complete model/type.
- Blank lines and single-use reads follow the `.zioValue` style in [Scala formatting](../../standards/scala.md#formatting).
- Phrase each `should` description in domain language as a plain observable outcome beginning with the repository action (`insert ...`, `update ...`, `return ...`, `fail ...`); never start with `successfully`. Failures read `fail with a <ErrorType> when …, <what was left unchanged>` (`CustomerBookRepositorySpec`: "fail with a UniqueConstraintViolation when the full name already exists, rolling back the customer row"), and the test asserts that exact error type. Uniqueness checks read `return true/false when …`. Avoid implementation-oriented or compressed adjective phrases such as `create a tenant-scoped ... with absent ...`.
- Generate complete domain inputs and Rows with `arbitrarySample[ExactType]`, then use `.copy(...)` only for fields the scenario must correlate or force, such as tenant, duplicate name, status, optional presence, or expected audit values. Do not hand-build Rows/inputs, call newtype `assume`, or hide fixture construction behind helpers.
- When two expected models intentionally share most fields, sample/build the first expected model and derive the second with `firstExpected.copy(...)`, changing only the fields that differ. Immediately assert every scenario-defining relationship through the expected models themselves—for example organization/item IDs differ while names are equal—rather than asserting the detached source bindings.
- Format multi-line repository/query calls as one method chain and use named arguments for optional update parameters. Bindings use exact model names followed by state/cardinality suffixes (`catalogueItemRowExpected`, `catalogueItemRowUpdatedOpt`), matching production naming; only `TestContext` infrastructure fields use the concise-alias exception above.
- A clearable field (`Option[Option[T]]`) is tested for all three meanings, each stated in the test: `None` keeps, `Some(None)` clears, `Some(Some(v))` replaces; arbitraries generate the full `Option[Option[T]]`.
- Seed parent rows before children that reference them by foreign key (for example an `organization_details` row before its `organization_user` rows, issue 607).
- Add Row/input arbitraries to `RepositoryArbitraries`. Explicitly define `Arbitrary[List[Input]]` before any Row/input that uses it and encode list invariants there.

For each method:

1. Arrange directly through Queries or the repository create path.
2. Act through the repository.
3. Read back and compare whole Rows, including exact injected IDs/timestamps.
4. Cover happy, missing (`None`/empty), every unique/foreign/check constraint behavior, and error message/type/underlying exception.
5. On failure assert no losing row; for multi-statement operations prove rollback of earlier writes.
6. Trigger one constraint at a time and use fresh arbitrary data per test.
7. Add a direct database guard for invariants enforced by service code rather than a DB constraint.

Run:

```sh
sbt "gateway-core/testOnly *<Entity>RepositorySpec"
```

Update the feature doc with schema/config/files, transaction/constraint decisions, and test coverage.
