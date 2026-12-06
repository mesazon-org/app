# Functional JDBC (Doobie)

Reusable functional JDBC rules. Related: [schema](postgres.md), [repository](../features/flow/04-repository.md), [database runtime](../project/database-runtime.md), [newtypes](iron.md), [Scala](scala.md).

## Fragment composition

- Parameterize/bind every value with `${…}`; never concatenate it into SQL or identifier splices.
- Raw identifier splices (`Fragment.const`) accept only trusted config-owned schema/table/column names, never a value. Besides injection, a value in `Fragment.const` changes the SQL text per call, so pgjdbc's per-connection prepared-statement cache (keyed by SQL text) never reuses the statement; bound values keep the text identical (user decision, issue 607).
- A parameterized fragment reused by several methods of one Queries class (a shared `WHERE`) is a `private def fr…(params): Fragment` that binds its params with `${…}`, so it stays stable SQL text; see [repository queries](../features/flow/04-repository.md#queries).
- Use fragment combinators for dynamic `WHERE`/`SET`/`ORDER BY`/non-empty `IN`.
- Compose table reference from schema + separator + table fragments.

## Reusable field list + positional row codec

- One column-list fragment per table/query shape within a Queries class; reuse for all `SELECT`/`INSERT`. Exception: `AuthorizationQueries` keeps its own lists for the user and organization tables and does not depend on another Queries class's fragments (user decision, issue 607). Update statements use no `RETURNING`; the repository reads the row back only where a caller truly needs it (issue 607, matching Catalogue). An update returns the affected count (`.update.run`, `TranzactIO[Int]`) only where the repository decides on it; otherwise it is `.update.run.void` and a missing row is a silent no-op ([repository inputs](../features/flow/04-repository.md#rows-and-repository-inputs)).
- A parent-with-children read is one join decoded through a private joined-row case class and grouped inside the query method; see [repository queries](../features/flow/04-repository.md#queries).
- Whole-row codecs are positional: row declaration order must equal column-list/schema order or values silently misbind.
- A typed subset view over a shared/discriminated table binds fields explicitly; never use whole-row positional codec.

## Codec derivation for domain types

- Derive newtype codecs generically from the underlying representation; only a new base needs a codec.
- Derive enums generically from case names, matching enum-as-text.
- Document/semi-structured columns need explicitly named codecs beside the owning queries; anonymous same-shape codecs may collide/shadow.
- Keep the refinement library's codec-integration import in derivation scope; missing it may appear as a low-level macro failure/stack overflow.
- A refined newtype used as a jsonb `Map` key needs a hand-written `JsonKeyCodec`, not macro derivation; see [refined newtypes as jsoniter map keys](iron.md#refined-newtypes-as-jsoniter-map-keys).
- A field-less enum used as a field inside a stored JSON record is stored as the plain case-name string, `"addressType": "Shipping"`, like an enum column (user decision, issue 607). jsoniter `JsonCodecMaker.make` would encode it as `{"type": "<Case>"}`. So scope a named `JsonCodecMaker.makeWithoutDiscriminator` codec to the enum beside the owning queries (`addressTypeCodec` in `queries/queries.scala`); the record's codec picks it up.

### Sum types stored as JSON (user decision, issue 607)

Every enum or sealed-trait ADT stored as a value of its own (the whole `jsonb` column, or a list element, such as `UserOtpData`) has a discriminator field `type` holding the case name, its fields beside it: `{"type": "PhoneNumberChange", "phoneNumber": {...}}`. Never use the wrapper-object encoding (`{"PhoneNumberChange": {...}}`), and never leave the case implicit. The only plain-string case is a field-less enum used as a field inside a record (previous bullet).

- **Codec.** Give it a named codec beside the owning queries, with the discriminator stated explicitly rather than relying on the macro default: `private given userOtpDataCodec: JsonValueCodec[UserOtpData] = JsonCodecMaker.make(CodecMakerConfig.withDiscriminatorFieldName(Some("type")))`, then `private given userOtpDataMeta: Meta[UserOtpData] = jsonbMeta` (`UserOtpQueries`).
  - Never set `withDiscriminatorFieldName(None)`; that produces the wrapper-object encoding.
  - Keep the Iron jsoniter import in scope.
- **Names.** The stored case name is the Scala case name. Renaming a case changes stored data, so it needs the same care as renaming a column.
- **Proof.** The repository spec pins the stored shape, not only the round-trip.
  - Read the raw column through a `…Testing` query (`SELECT data::text …`, e.g. `UserOtpQueries.getAllUserOtpDataJsonTesting`).
  - Assert the exact JSON for each case, including its `type`.
  - Then assert that reading the row back gives the same value.
- **Why.** The row says what it holds. A person can read it in `psql`. A query can filter on it (`data->>'type' = 'PhoneNumberChange'`). Adding a new case never changes how existing rows are read.

## Building dynamic queries

- Dynamic `SET` = non-empty mandatory assignments + flattened optional assignments; no mutable/string builder.
- Multiple values use `IN`, not `OR` equality chains.
- Row locks (`FOR UPDATE` / `FOR NO KEY UPDATE`): one query per locked set, never an `OR` of different sets; a lock that checks a condition puts the identity being checked and the condition in its `WHERE` and returns `Option`, so the database answers the check under the lock instead of the caller comparing a fetched row; several locks in one transaction follow a fixed documented order so no two operations lock the same rows in opposite orders.
- A yes/no existence question (a uniqueness check) returns `Boolean` from `SELECT NOT EXISTS (SELECT 1 FROM … WHERE …)` read as a single value, with optional exclusions added through an optional-`WHERE` combinator; never fetch rows and test them in the caller, which also exposes who holds the value (user decision, issue 607; [repository queries](../features/flow/04-repository.md#queries)).
- Upsert declares its conflict target and uses `DO UPDATE` with explicit assignments (including attempted-insert values) or `DO NOTHING`; no racy pre-check.
- A counter that gates behaviour is never read and then written in two unlocked statements. It is one repository call in one transaction, made atomic by a row lock: a lock-and-read upsert (`ON CONFLICT … DO UPDATE SET <col> = t.<col> RETURNING …`) followed by the increment, when the previous value is needed (PostgreSQL 17.5 has no `RETURNING OLD`). Proof is a parallel repository test with distinct generated values ([repository proof](../features/flow/04-repository.md#required-proof-real-postgresql); user decision, issue 607).

## Effect integration

- Every terminal query stays inside the transactional effect wrapper.
- One atomic unit = one effect sequence passed to one transaction boundary.
- Map failures at the repository boundary; query layer returns native effects.
- Map unique conflicts by structured SQL state + constraint name, never parsed message text. Both `23505` (unique violation) and `23P01` (exclusion violation, raised by the deferrable uniqueness rules in [PostgreSQL](postgres.md#keys-constraints-indexes)) are uniqueness conflicts (user decision 1a, issue 607).
- A write judged on its end result orders its statements so that every step that frees a value runs before or in the same statement as every step that takes one: archive, then update, then insert (`CustomerBookRepository.updateCustomerBusiness`, reordered to this in issue 607; Catalogue's item update is already update, then insert). With a constraint checked when each statement ends, no intermediate state can clash unless the end result does (user decision 1a, issue 607).

## Connection/pool wiring

- Pool is scoped/acquire-release.
- Route structured query success/execution/processing events into project logging; never default stdout.

## Testing

- Test harness may expose arbitrary transactional query execution; production code never uses it.
- Tests may use a non-pooling datasource.
