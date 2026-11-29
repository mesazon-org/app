# Functional JDBC (Doobie)

Reusable functional JDBC rules. Related: [schema](postgres.md), [repository](../features/flow/04-repository.md), [database runtime](../project/database-runtime.md), [newtypes](iron.md), [Scala](scala.md).

## Fragment composition

- Parameterize/bind every value; never concatenate it into SQL or identifier splices.
- Raw identifier splices accept only trusted config-owned schema/table/column names.
- Use fragment combinators for dynamic `WHERE`/`SET`/`ORDER BY`/non-empty `IN`.
- Compose table reference from schema + separator + table fragments.

## Reusable field list + positional row codec

- One column-list fragment per table/query shape within a Queries class; reuse for all `SELECT`/`INSERT`. Exception: `AuthorizationQueries` keeps its own lists for the user and organization tables and does not depend on another Queries class's fragments (user decision, issue 607). Update statements use no `RETURNING`; the repository reads the row back only where a caller truly needs it (issue 607, matching Catalogue).
- A parent-with-children read is one join decoded through a private joined-row case class and grouped inside the query method; see [repository queries](../features/flow/04-repository.md#queries).
- Whole-row codecs are positional: row declaration order must equal column-list/schema order or values silently misbind.
- A typed subset view over a shared/discriminated table binds fields explicitly; never use whole-row positional codec.

## Codec derivation for domain types

- Derive newtype codecs generically from the underlying representation; only a new base needs a codec.
- Derive enums generically from case names, matching enum-as-text.
- Document/semi-structured columns need explicitly named codecs beside the owning queries; anonymous same-shape codecs may collide/shadow.
- Keep the refinement library's codec-integration import in derivation scope; missing it may appear as a low-level macro failure/stack overflow.
- A refined newtype used as a jsonb `Map` key needs a hand-written `JsonKeyCodec`, not macro derivation; see [refined newtypes as jsoniter map keys](iron.md#refined-newtypes-as-jsoniter-map-keys).
- jsoniter `JsonCodecMaker.make` encodes a Scala 3 enum case inside a jsonb document as `{"type": "<Case>"}` by default (discriminator field). To store the plain case-name string, scope a named `JsonCodecMaker.makeWithoutDiscriminator` codec to the enum beside the owning queries (e.g. `addressTypeCodec` in `queries/queries.scala`); the list codec picks it up.

## Building dynamic queries

- Dynamic `SET` = non-empty mandatory assignments + flattened optional assignments; no mutable/string builder.
- Multiple values use `IN`, not `OR` equality chains.
- Row locks (`FOR UPDATE` / `FOR NO KEY UPDATE`): one query per locked set, never an `OR` of different sets; a lock that checks a condition puts the identity being checked and the condition in its `WHERE` and returns `Option`, so the database answers the check under the lock instead of the caller comparing a fetched row; several locks in one transaction follow a fixed documented order so no two operations lock the same rows in opposite orders.
- Upsert declares its conflict target and uses `DO UPDATE` with explicit assignments (including attempted-insert values) or `DO NOTHING`; no racy pre-check.

## Effect integration

- Every terminal query stays inside the transactional effect wrapper.
- One atomic unit = one effect sequence passed to one transaction boundary.
- Map failures at the repository boundary; query layer returns native effects.
- Map unique conflicts by structured SQL state + constraint name, never parsed message text.

## Connection/pool wiring

- Pool is scoped/acquire-release.
- Route structured query success/execution/processing events into project logging; never default stdout.

## Testing

- Test harness may expose arbitrary transactional query execution; production code never uses it.
- Tests may use a non-pooling datasource.
