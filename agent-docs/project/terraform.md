# Terraform

Read when a feature adds/changes an external dependency (S3/Spaces bucket, third-party credential, new env var, new service) and before considering any feature's service slice complete.

## This repo vs. `mesazon-tf-do`

This repo's `terraform/` provisions **this app's own** resources only (the gateway app, its Spaces keys, its Flyway job). Shared/foundational infra — DNS zones, the container registry, database clusters, and anything else multiple services or repos depend on — lives in the separate `mesazon-tf-do` repo instead, so a destroy/rebuild cycle here can never take out infra other things depend on.

If a future ask here would add a resource that outlives or is shared beyond this one app (a new DNS zone, a shared DB cluster, a registry, an org-wide credential), say so before implementing it and suggest `mesazon-tf-do` instead.

## Layout

- `terraform/dev/<service>/` — one environment config per deployed component (`gateway`, `gateway-flyway`): `locals.tf` (raw + resolved resource names), `variables.tf` (`TF_VAR_*`-fed inputs, secrets marked `sensitive = true`), `providers.tf` (DigitalOcean provider, S3-compatible remote state backend), `app.tf` (data sources for existing infra, resources this config owns, the module call).
- Naming: build every resolved value, including hostnames, from `local.environment`/`local.region` — never hardcode `dev`. E.g. `app_domain = "${local.environment}-api.${local.dns_zone}"`.
- `terraform/modules/app-service` (long-running app, e.g. `gateway_core_app`) and `terraform/modules/app-job` (one-shot job, e.g. Flyway) — reusable DigitalOcean App Platform wrappers. Both take `env_vars`/`secret_vars` maps and emit them as `digitalocean_app` `env` blocks (`type = "GENERAL"` vs `"SECRET"`).

## Health checks

`modules/app-service` probes the health server on `health_port` (8082, internal); 8081 is the internal server and must not be probed.

- **Readiness:** `health_check` on `/readiness`, 20 s delay + 10 s × 5 failures = 70 s, sized for the ~44 s JVM cold start ([known issue](../known-issues.md#digitalocean-deploy-fails-readiness-with-connection-refused-despite-a-healthy-app)).
- **Liveness:** `liveness_health_check` on `/liveness` (no dependency checks): delay 60 s, period 15 s, timeout 5 s, success 1, failure 3, so the earliest restart is about 90 s. Keep liveness slower than readiness whenever either changes.
- `liveness_health_check` needs DigitalOcean provider ≥ 2.91.0, enforced by the module's `>= 2.91.0, < 3.0.0` constraint.

## Adding a new external dependency (e.g. a bucket)

Mirror the existing `organization_logos_bucket` / `organization_media_bucket` pair in `terraform/dev/gateway/{locals,app}.tf`. All three steps are required — the first two alone provision the infra but never connect it to the app:

1. `locals.tf`: add a `<name>_raw` and resolved `<name>` (`"${raw}-${region}-${environment}"`).
2. `app.tf`: add a `data "digitalocean_spaces_bucket" "<name>"` (the bucket itself is provisioned out-of-band, not by this config) and a `resource "digitalocean_spaces_key" "<name>"` granting the app's app-service module access.
3. `app.tf`, inside the `module "gateway_core_app"` block: wire the data/resource attributes into `env_vars` (`..._URI`, `..._REGION`, `..._BUCKET`, and `..._USE_MOCK = "false"`) and `secret_vars` (`..._ACCESS_KEY_ID`, `..._SECRET_ACCESS_KEY`).

Step 3's env var names must match **exactly** what `application.conf` reads via `${?ENV_VAR}` — check the Scala config class/`application.conf` block for the feature (e.g. `s3-client-organization-media` → `S3_CLIENT_ORGANIZATION_MEDIA_*`). A missing or misnamed var doesn't fail the deploy: the app silently falls back to its `application.conf` default (often `use-mock = true`), so the feature ships to `dev` quietly running against a mock instead of the real dependency.

## Database extensions

PostgreSQL extensions are created by an administrator, never by the app's Flyway user ([PostgreSQL: extensions](../standards/postgres.md#extensions)). For deployed databases that is `mesazon-tf-do`, which owns the clusters and databases (user decision 13a, issue 672), with the community `postgresql` Terraform provider (`postgresql_extension`) and the `doadmin` login. Its network access to the cluster is not verified from this repo; if it cannot connect, the fallback is a one-off `create extension <name>;` as `doadmin` per database, recorded in that repo.

| Extension | Needed by | Created by |
|---|---|---|
| `pg_trgm` | Sales Order Management keyword search (issue 672) | `local/postgres/init.sql` locally and in tests; `mesazon-tf-do` in every deployed database, before the first deploy of the migration that uses it |

The migration's `create extension if not exists pg_trgm with schema public;` is then a no-op. If the extension is missing, that migration fails and the deploy stops.

## CI/CD

- `pipeline-tf-ci.yml`: any PR/push touching `terraform/**` or `.github/**` runs `job-tf-fmt` (`terraform fmt -check -recursive`) — fails the build on unformatted files.
- `pipeline-gateway-ci.yml`: every PR/push runs `job-tf-plan` against `terraform/dev/gateway` and posts the plan as a PR comment — this is where an incomplete wiring becomes visible (no planned change for the new env vars). On push to `main`, `job-tf-apply` runs after, applying to the real `dev` DigitalOcean environment automatically — no manual apply step.

Always run `terraform fmt -recursive` from the repo root after editing any `.tf` file, before committing.

## Custom domains

The `mesazon.site` zone is created and owned in `mesazon-tf-do`, not here. This repo only declares hostnames against it — it never owns a `digitalocean_record`.

1. The zone must already exist in `mesazon-tf-do` — without it DO's nameservers answer REFUSED for `mesazon.site`.
2. The app declares the hostname via the `app-service` module's `domains` variable with `zone = "mesazon.site"`. That `zone` field makes App Platform create the record *and* the certificate. Never add a matching `digitalocean_record`.
3. `type = "PRIMARY"` marks the app's one canonical hostname.

No way to pin a pre-issued certificate — the `domain` block has no `certificate` field, so cert lifecycle = app lifecycle.

Never add CAA records to the zone unless they list both `letsencrypt.org` and `pki.goog`, or cert issuance fails.

## Feature-completion check

Before marking a feature's service slice (PR 5, see [Service](../features/flow/05-service.md)) complete, check whether it introduced anything terraform must provision or wire: a new bucket/external credential, a new required env var, a new service/module. If so, terraform must be updated in the same PR — verify by reading the PR's `job-tf-plan` comment and confirming it plans the expected new/changed resources, not "No changes."
