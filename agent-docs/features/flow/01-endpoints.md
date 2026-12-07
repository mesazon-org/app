# Slice 1 — Endpoints and transport models

Declare endpoints and transport models before implementation. Default: [Smithy](../../standards/smithy.md). Use [Tapir](../../standards/tapir.md) + [Mesazon alternate HTTP](../../project/alternate-http.md) only when Smithy cannot express the transport (currently streaming upload). This slice covers the contract; validation, schema, repository, and service work belong to their subsequent slices, which may share one PR.

## Smithy files

- Shapes: `backend/gateway/core/src/main/smithy/`; generated Scala package: `io.mesazon.gateway.smithy`.
- Namespace: `io.mesazon.gateway.smithy`.
- Service file `$version: "2"`; domain file `$version: "2.0"`.
- Mirrored domain↔Smithy enums keep identical `UpperCamelCase` cases; implementation follows the [Chimney enum standard](../../standards/chimney.md#enums).

For Tapir, define the typed endpoint inputs/outputs/errors and OpenAPI metadata in the feature endpoint file following [Alternate HTTP](../../project/alternate-http.md). The endpoint remains unwired until Slice 5.

## Smithy contract values

- IDs: `alloy#UUID` with `use alloy#UUID`, member `<entity>ID`.
- Protocol: `@simpleRestJson` with `use alloy#simpleRestJson`.
- Service auth: `@httpBearerAuth` for access-token endpoints, `@httpBasicAuth` for credentials, none for public; never both.
- Completed-onboarding service: `@completedOnboardStage` plus sole service doc `/// **Required Onboard Stage:** COMPLETED`.
- Body: `input := { @required @httpPayload request: <Operation>Request }`.
- Path values: addressed-resource IDs are `@required @httpLabel` on every method per [Resource paths](../../standards/smithy.md#resource-paths); legacy verb-first contracts label only GET/bodyless paths.
- Success: `200` with output; `204` without output.
- Trait order: role/custom traits, then `@http` immediately above `operation`.
- Swagger gate markers are literal:
  - `/// **Required Onboard Stage:** [...]`
  - `/// **Required Organization User Roles:** [...]`

## Organization scope

Every scoped Smithy operation mixes `OrganizationScopedInput` from `domain/Gateway.smithy`; it owns required `@httpHeader("X-Organization-ID") organizationID: UUID`. Tapir uses the same typed header as a security input. Never put organization ID in body/URI or redeclare the header.

Pair it with `@organizationUserRolesAllowed(roles: [...])`; values are quoted and mirror `OrganizationUserRole`:

| Operation | Roles |
|---|---|
| Read (`GET`) | `Owner`, `Admin`, `User` |
| Mutation | `Owner`, `Admin` |
| Delete organization | `Owner` |

Keep the role marker identical to the trait. Missing organization header → `400`; disallowed role → `403`; absent membership → `500`.

An operation that must work before the caller has any organization (organization creation; Organization Management's public slug check, issue 607) omits both the mixin and the role trait; it is gated only by bearer auth and completed onboarding. Never make the header optional.

Tapir mirrors stage/role markers: global stage marker in each file-service endpoints object's OpenAPI `Info` (for example `CatalogueFileServiceEndpoints.openApiDocs`); roles via `requiredOrganizationRolesDescription(roles)` using the enforced list.

## Smithy errors

Base: `ValidationError`, `Unauthorized`, `InternalServerError`. `ValidationError` lists the failing fields in `invalidFields` (user correction, issue 607; plain names in `fields` before it), typed `list InvalidFields { member: InvalidField }` with `structure InvalidField { @required path: String }` in `HttpErrors.smithy` (named `InvalidField`, not `FieldInfo`, on the wire contract; the domain type stays `FieldInfo`; user correction, issue 607), one JSON Pointer per problem ([Validation: field paths](02-validation.md#field-paths-issue-607-built)). An operation that does not list `ValidationError` cannot send it: smithy4s answers `500` (the WhatsApp webhook, kept that way by user decision in issue 607; a follow-up may declare it). Add `BadRequest`, `Forbidden`, `Conflict`, `ServiceUnavailable` when the declared flow can produce them.

Canonical order: `BadRequest`(400), `ValidationError`(400), `Unauthorized`(401), `Forbidden`(403), `Conflict`(409), `TooManyRequests`(429), `InternalServerError`(500), `ServiceUnavailable`(503). Same-status ties alphabetical.

`Forbidden` is required for `@organizationUserRolesAllowed`, `@completedOnboardStage`, or in-handler `verifyOnboardStage`. Any `ServiceError` addition/status change updates every affected operation in the same PR.

Tapir endpoints use the project `TapirServerError` model and parity rules from [Alternate HTTP](../../project/alternate-http.md).

## Required proof

1. Create/update the mandatory [feature doc](README.md#feature-doc-mandatory-in-pr-1), including endpoint/auth/stage/role table and slice status.
2. Smithy: run `sbt smithy4sCodegen`; Tapir: compile the typed endpoint and generated OpenAPI/docs definition.
3. Run the affected module compile.
4. Confirm every transport model needed by validation exists, generated Smithy types are qualified, and contract/domain names can remain identical in Slice 2.

No acceptance test is required yet: there is no runnable handler. Acceptance coverage is mandatory in [Slice 5](05-service.md).
