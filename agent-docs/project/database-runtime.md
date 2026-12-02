# Database runtime changes

For transactor, datasource/pool, SQL logging, or shared DB test-client changes, read [Doobie](../standards/doobie.md) and this file. Feature SQL/repositories use [Repository](../features/flow/04-repository.md).

Runtime: Doobie `1.0.0-RC13` (`doobie-core`, Hikari, PostgreSQL) plus Tranzactio `6.0.0` (`tranzactio-doobie`) for ZIO.

Production `PostgresTransactor`:

- Allocate `HikariDataSource` in `ZLayer.scoped`/`ZIO.acquireRelease`.
- Configure `DatabaseConfig(name, driver, host, port, username, password, threadPoolSize)`.
- Release with blocking `close`.
- Construct `DbContext(logHandler)`, then `Database.fromDatasource`.
- `LogHandler[Task]`: `Success` → structured debug; `ExecFailure`/`ProcessingFailure` → structured error including cause/Java stack. Never print SQL events to stdout.
- The handler logs only each event's SQL text (`sql`), `label` and timings (`exec`, and `processing` where the event has it). It never logs the bound parameter values (`params`) and never interpolates the whole event, whose `toString` includes them: parameters carry passcodes and password hashes ([Security: logging](../standards/security.md#logging); user answer 1a, issue 607 end review). A failure's cause is still logged; PostgreSQL's own error detail can name a constraint's key values (such as an email for `uq_user_details_email`), which is accepted personal data.

Test `PostgreSQLTestClient`:

- Two layers, both reusing production `DbContext`/`Database.fromDatasource` construction:
  - `live`: plain `PGSimpleDataSource`, nothing to release; kept only for gateway-core repository specs still on `TestContext` (not yet migrated to `withContext`).
  - `liveScoped`: `HikariDataSource` (pool `postgresql-test-client`, `maximumPoolSize` 3, `minimumIdle` 0) acquired with `ZIO.acquireRelease` and closed with blocking `close()` when the scope ends; used by gateway-it through `GatewayItContext.live` and by every spec migrated to the `withContext` style (user decision, issue 607; `AuthorizationRepositorySpec` first), so each `withContext` call opens one pool, reuses it for the whole test, and closes it when the call ends.
  - Caution: the pool caps a test at 3 concurrent transactions, so a race test needing more than 3 parallel transactions would queue on the pool instead of racing. Today's race tests (`OrganizationManagementRepositorySpec`, `CatalogueRepositorySpec`) run their 50 iterations one after another with 2 parallel calls each, so they fit. `UserActionAttemptRepositorySpec` is not affected: it still uses `live` (no pool, one connection per transaction), so its 10 parallel `getAndIncreaseUserActionAttempt` calls really run at once and all contend for the same row lock; its assertion (each number once) holds however they interleave.
- History: an unscoped Hikari pool built per `.provide` was never closed and leaked; `live` moved to `PGSimpleDataSource`, and `liveScoped` now closes its pool on release. Never add an unscoped pool.
- `checkIfTableExists`; `truncateTable(schema, tables*)` sends one `TRUNCATE TABLE schema.t1, schema.t2, ... CASCADE` from trusted `Fragment.const` names (empty varargs is a caller bug, not guarded); `executeQuery(ConnectionIO|TranzactIO)` uses `transactionOrDie`.
- Testcontainers exposes `postgres:5432`; `PostgreSQLTestClientConfig.from` resolves mapped host/port.

Exercise lifecycle, config, logging branches, and test-client operations affected by the change.
