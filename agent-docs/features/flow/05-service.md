# Slice 5 — Service implementation

Combine the endpoint, validation, schema, and repository layers into the working service. Add orchestration, endpoint implementation/wiring, functional tests, and black-box acceptance tests. Read [Scala](../../standards/scala.md), [Chimney](../../standards/chimney.md), the feature doc, and the preceding applicable flow guides.

## Implementation boundary

- `service/<Feature>Service.scala` implements the generated Smithy service; a Tapir feature supplies its handler/security wiring through its endpoint module.
- Normal authenticated handler flow: `AuthState.get → validate → map domain request to repository input → repository/client calls → map Rows/domain values to Smithy response`.
- Resource-create handlers map repository domain IDs directly into [ID-only create responses](../../standards/smithy.md#resource-create-responses): one required ID for a single insert, a required ID list for a batch. Preserve the feature's batch ordering and empty-input policy. Retrieve full stored details and child IDs through detail GETs rather than extra reads inside the create handler.
- The service keeps the order the repository returns; it never re-sorts, groups into a new order or moves a row first (issue 607, user decision). When it joins two reads it follows the order of the one the response lists.
- Don't add defensive checks for states the product flow rules out beyond the ones the user agreed (issue 607: everyone in an organization has finished onboarding, so the organization read checks only the agreed missing-details and missing-full-name cases). When a type forces a branch the flow cannot reach (an `Option`, a `NonEmptyChunk`), fail it with `500 UnexpectedError` and list its message in the feature doc for the user to agree; never invent a fallback.
- Fail fast: refuse a malformed request (a missing required header, an invalid body) before any database read or external call.
- A request the frontend should never send (for example, issue 607: an admin naming another admin in the role list, even with the role that admin already has) is refused with `403`/`400`, never accepted as a no-op. Such a request comes from a wrong frontend version or is sent by hand, and both are prohibited. Agents decide this way without asking the user (user decision, issue 607).
- List positions (`index`, `zipWithIndex`) appear only in validator `400` errors (`InvalidFieldError` `index`), which the client sees. Service `403`/`500` messages are only logged; they name the entity (its ID), never its position in a request list (user decision, issue 607).
- Auth/role/onboard checks belong to middleware/security declarations and `AuthState`, not hand-written credential checks in handlers. For auth machinery changes read [Authentication](../../project/authentication.md).
- Use `.local` for the raw `ServiceTask` implementation. `.observed` translates/logs `ServiceError` as Smithy errors; `.live` is production wiring.
- Wire the service, validator, repository/queries, clients, and generated routes into the application graph. Preserve exact organization scoping and `OptUpdate` semantics.
- Every declared contract error must map to the intended HTTP status. Missing referenced rows follow existing feature policy; record non-obvious behavior in the feature doc.

## Functional tests: one service, dependencies mocked

Follow [Functional testing](../../project/functional-testing.md), the single source of truth for functional-test boundary, harness/setup, structure/naming, expectation/sequencing rules, config/time pinning, coverage expectations (including which branches count as "service-owned" versus behavior that only lives inside a mocked dependency), review, and verification.

## Acceptance tests: real app over HTTP

Follow [Acceptance testing](../../project/acceptance-testing.md), the single source of truth for acceptance structure, endpoint matrices, middleware cases, naming/layout, harness wiring, clients/codecs, assertions, review, and verification.

The service slice is complete only when every endpoint's applicable acceptance matrix passes against the real gateway and dependencies. Update the feature doc with exact completed and remaining cases; never remove or falsely complete its status.

If the feature added an external dependency, credential, or required env var (a new bucket, third-party API key, etc.), also update terraform in this PR — see [Terraform](../../project/terraform.md).
