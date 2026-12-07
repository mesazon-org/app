# Slice 2 — Validation

Use after the endpoint contract/models exist. Add validated request domain models, newtypes, feature arbitraries, validators, and validator unit tests. Read [Iron](../../standards/iron.md), [Scala tests](../../standards/scala.md#tests), [Chimney](../../standards/chimney.md), and the chosen transport standard: [Smithy names](../../standards/smithy.md#names) or [Tapir](../../standards/tapir.md).

Validation is the only boundary where untrusted transport primitives become refined domain values. It returns one 400 `ValidationError` containing every invalid field; never fail fast.

Validators check supplied values unchanged. Do not trim, normalize, or filter invalid values into absence before field refinement. `trimAndFilterNonEmpty` is permitted only inside `validateAddressHasAtLeastOneFieldNonEmpty`, to check whether at least one address field contains non-whitespace text; its temporary results must never replace the supplied values passed to field validation. An optional field accepts `None`, but a supplied empty, whitespace-only, or untrimmed string fails that field's refinement and retains the original value in the error. Keep any explicitly agreed normalization in a separately named preprocessing step before validation.

## Domain placement

- Request/entry case classes: `backend/domain/.../gateway/<Feature>.scala`, named after the transport request structure (exact Smithy request name on Smithy routes).
- Every refined newtype lives in shared `Newtypes.scala` and is imported through `io.mesazon.domain.gateway.*`; reusable concepts stay in the common section and feature-owned concepts are grouped under `// <Feature>`. Never create a per-feature newtype file.
- A case class, enum, or model used beyond one request gets its own type-named file.
- Add here any newtype/model needed by validation, including one later shared with the repository. Slice 4 adds only persistence-specific Row/input/projection types.

## Domain modeling

- Name reusable value concepts without a feature prefix (`PriceAmount`, `Currency`, `Price`, `ImageOriginalS3BucketKey`, `ImageNormalizedS3BucketKey`, `ImageOriginalFileName`, `ImageAsset`).
- When a shared value shape has a distinct feature meaning, wrap it in an owner-specific `Pure` newtype named for the owning entity (`CatalogueItemVariantPrice`, `CatalogueItemImageAsset`).
- Represent coupled optional fields as one `Option` around a composite case class whose members are mandatory. Never expose parallel `Option` fields that permit half-present domain values.

## Arbitraries

Keep feature values out of generic arbitrary traits:

- Shared refined-base generators such as exact `BigDecimal :| Pure` live in `IronRefinedTypeArbitraries`; feature arbitraries reuse them through their newtypes instead of redefining ranges.
- Shared domain case-class generators such as `Price` and `ImageAsset` live in `GatewayArbitraries`; repository-only traits contain only repository Rows/inputs and persistence-specific enums. A valid canonical `Price` is correlated: choose the typed `Currency` through the shared `arbCurrency`, then generate a realistically bounded non-negative amount respecting its `decimalPoints`. The current supported currencies use exactly two stored decimal places. Never derive `Price` with independent `Gen.resultOf` fields.
- `<Feature>DomainArbitraries` in test-kit extends `GatewayArbitraries`; define one explicitly named `given arb<ExactTypeName>` per domain case class. Use `Arbitrary(Gen.resultOf(Type.apply))` when existing field givens independently produce valid instances; write a custom generator only for correlations, normalization, bounds, or cross-field invariants.
- Smithy route: `<Feature>SmithyArbitraries` in gateway-core test utils extends the domain trait plus `IronRefinedTypeTransformer`. Derive every Smithy arbitrary from the domain arbitrary following the [Chimney standard](../../standards/chimney.md), including its rules for Iron refined products and explicit transformers.
- Tapir route: derive the typed endpoint-input arbitrary from the same domain arbitrary beside the endpoint tests; the domain generator remains the source of valid data.
- Smithy given names append `Smithy` to avoid inherited collisions.
- Never use anonymous givens: singular/plural synthesized names can shadow and produce misleading `RefinedType.Mirror` failures.
- List arbitraries include the empty case and default to a bounded size of `0..50`; use a smaller explicit maximum when nesting, encoded request size, or dependency cost requires it.

One domain generator is the source of valid values and enables the validator round-trip test.

## Shared validation tools

Reuse `validation/service/validation.scala`.

### Field paths (issue 607: built)

Every validation failure is one `InvalidFieldError(fieldInfo: FieldInfo, errorMessage: String, invalidValues: Seq[String])`. `fieldInfo` is the shared domain `FieldInfo(path)` that the AI upload previews use ([AI extraction: structured field reporting](../../standards/ai-extraction.md#structured-field-reporting)): a JSON Pointer ([RFC 6901](https://www.rfc-editor.org/rfc/rfc6901)) to the exact failing value, from the top of the request, with 0-based list positions. `HttpErrorHandler` sends each one as `smithy.InvalidField(path)` in `ValidationError.invalidFields` (the Smithy shape is named `InvalidField`, not `FieldInfo`, and the member `invalidFields`, not `fields`; user corrections, issue 607), in accumulation order; `errorMessage` and `invalidValues` stay in the log only ([Security, Information leakage 4](../../standards/security.md#information-leakage)). The contract is [Error responses](../../../pages/error-responses.md#field-paths). Built in issue 607 (before it, the error carried `fieldName: String` plus `index: Int`, and the response sent plain names in `fields`).

- **Build a path only from segments, escape once.** A path is built with `FieldInfo.fromPathSegments(segments*)`, which escapes `~` as `~0` and `/` as `~1` in each property segment. A parent prefix is added to a finished error with `prependPathSegments(segments*)`, which escapes only the new segments and concatenates the already-escaped child path. Never build a pointer with string interpolation, and never pass a finished `path` back into `fromPathSegments` (that turns `~1` into `~01`).
- **Each validator reports relative to the value it was given.** A domain validator reports from the object it validates: `EmailValidator` gives `/email`; `PhoneNumberDomainValidator` gives `/phoneCountryCode` and `/phoneNationalNumber` (relative to the `PhoneNumberRequest`, so every caller prefixes `phoneNumber`); `PriceValidator` gives `/amount` (the caller prefixes `price`); `AddressValidator.validateAddressEntries` gives `/addresses`, `/addresses/{i}/address` and `/addresses/{i}/address/<part>`. A request validator prefixes each nested result with the request's own property names, so the final path starts at the top of the request.
- **Segments are the names on the wire.** Use the JSON property name the client sends: the `@jsonName` when a member has one (the WhatsApp webhook's `_data`, `Info`, `PushName`), the `@httpQuery` name for a query value, which becomes a top-level path (`/name`, `/sku`, `/slug`, `/customerType`). Sign in's two Basic-credentials values are top-level too (`/email`, `/password`).
- **A rule about a whole list or entry points at it**: a default rule at `/emails` or `/phoneNumbers`, the address-type combination at `/addresses`, an entry with no address text at `/addresses/{i}/address`, an empty required list at `/variants` or `/catalogueItems`. A rule about one value points at that value, including a uniqueness rule on an ID inside an entry: `/usersUpdate/{i}/userID`, `/customerBusinessContactsUpdate/{i}/customerBusinessContactID`, `/customerBusinessContactsArchive/{i}/customerBusinessContactID`; a bare ID in a list of IDs is the entry itself, `/usersArchive/{i}`.
- **A map entry is named by its key.** A catalogue variant attribute points at `/variants/{i}/attributes/<escaped name>` whether the name or the value is wrong, so a pair with both wrong reports that path twice. This is the one path that carries request text ([Security exception](../../standards/security.md#information-leakage)). An empty name gives the valid pointer `/variants/{i}/attributes/` (key `""`).
- **A value derived from several request values points at their nearest common parent.** The WhatsApp webhook's sender-derived `userID`, `userAccountID`, `whatsAppPhoneNumber`, `chatID` and phone number come from `payload.from`, `_data.Info.Sender` and `_data.Info.SenderAlt`, so they point at `/payload`; `WahaPhoneNumberDomainValidator` reports at the root (`FieldInfo("")`) and `WahaServiceValidator` prefixes `payload`. The webhook operation does not declare `ValidationError`, so smithy4s turns it into a `500` on the wire (read in smithy4s 0.19.13 `HttpUnaryServerCodecs.throwableEncoders`, not exercised by a test); the paths reach the log only. The user decided to keep that `500` for now (issue 607; declaring `ValidationError` on the webhook is a separate follow-up). The webhook validator has no unit spec (user decision, issue 607: "ignore waha" spec); `WahaPhoneNumberDomainValidatorSpec` proves the root `FieldInfo("")`.
- **Service-level validation errors** use top-level paths of the request member they judge: the ownership handover to yourself `/userID`, User Management's own phone number `/phoneNumber`.
- **Tapir uploads never send fields.** `FileScanner`'s `ValidationError`s go through `errorResponseHandlerTapir`, which answers `BAD_REQUEST_ERROR`; its `FieldInfo` (`/fileNameDeclared`) is a log label only.
- Order is unchanged: entries come out in accumulation order, one per problem; nothing is collapsed and nothing is de-duplicated.

### Helpers

- `validateRequiredField` / `validateOptionalField` / `validateNullableField`: pure newtype construction. `fieldName` is the property name; the error's path is `FieldInfo.fromPathSegments(fieldName)`, relative to the enclosing object.
- `validateRequiredFieldSensitive`: the same as `validateRequiredField` for a secret (a password, a passcode or a token). A rejected value is recorded as `Seq("<redacted>")`, never the raw input; the path and the reason stay, so the `ValidationError` that `HttpErrorHandler` logs at WARN never contains the secret (issue 607, user answer 21a). It takes no `Show`. Use it for every `password`, `otp` and token field: sign in, onboarding password and passcode, forgot-password passcode and reset password, sign-up passcode, User Management's phone-change and archive passcodes, the forgot-password `resetPasswordToken` and the token refresh `refreshToken` (user answer 22a). The response body carries paths only.
- `toValidatedRequestIO`: accumulated `ValidatedNec` → typed `ValidationError`.
- `validateAll(fieldName, items)`: validates every entry and prefixes each entry's errors with `fieldName/<index>`, keeping the entry's own inner paths (nested lists keep their own indexes: `/catalogueItems/2/variants/0/sellingUnit/quantity/value`). `fieldName` is the list's own (plural) property name.
- `validateAllNonEmpty(fieldName, items)`: `validateAll`, then converts a valid non-empty result to `NonEmptyChunk`; an empty list fails once at `/<fieldName>` with `At least one entry must be provided in <fieldName>`. There is no collapsing helper: a failed entry reports every inner problem at its own path.
- `prependPathSegments(segments*)(validated)`: prefixes every error in a `ValidatedNec` with the given property names and indexes. Use it where a nested object is validated by a validator that reports relative to that object (`phoneNumber`, `price`, `sellingUnit` then `quantity`/`perUnit`/`unitSize`, `attributes`, the webhook's `payload`).
- `validateSingleDefault(fieldName, items)`: a non-empty defaultable list must have exactly one default, reported at `/<fieldName>`; chain after item validation with `.andThen`, so it runs only when every entry is valid.

Use concrete reusable domain validators such as `EmailValidator`, `PhoneNumberDomainValidator`, or `PriceValidator` for effectful/non-trivial fields, then wrap the result in the feature newtype. Do not make new domain validators extend the legacy generic `DomainValidator`; keep their concrete `validate` API. Shared helpers are `private[validation]`. New features use one feature request validator; legacy `ServiceValidator`/`DomainValidator` remains only for untouched old code (`WahaServiceValidator` is the last user).

## Feature validator

File: `validation/service/<Feature>RequestValidator.scala`.

- One public function per fallible request: `validated<TransportRequestName>(transportRequest): IO[ServiceError.BadRequestError.ValidationError, DomainRequest]`.
- Do not create a validator when wire decoding already guarantees the entire request (for example UUID-only input); construct its newtypes in the service.
- Bind Smithy inputs as `<fullRequestName>Smithy`; qualify Tapir inputs equivalently. Bind validated values as the plain domain request name.
- Compose fields in declaration order with `ValidatedNec` + `mapN`; clients must receive all errors in stable field order.
- Put every constructor argument in the tuple, in the target's declaration order, and finish with `.mapN(Target.apply)`. When one submitted member feeds two composites, finish with a `mapN` lambda that builds both (user answer 1a, issue 607: `CustomerBookRequestValidator.validatedCustomerBookUniquenessGetRequest`, the `CustomerBookUniquenessGet` validator, where `customerID` feeds both `CustomerNameUniquenessCheck` and `CustomerBusinessContactFullNameUniquenessCheck`). Wrap an infallible value in `Validated.validNec(...)` rather than capturing it in a lambda; enum conversion follows the [Chimney enum standard](../../standards/chimney.md#enums) (see `validation/domain/AddressValidator.scala`).
- `fieldName` exactly equals the property name on the wire (the Smithy member, or its `@jsonName`/`@httpQuery` name), list wrappers included: pass the plural list property (`variants`, `catalogueItems`, `customerIndividuals`), never a singular item concept. See [Field paths](#field-paths-issue-607-built).
- When a new request requires at least one of several optional fields, validate each supplied field first. If all are absent, return one `InvalidFieldError` for each participating field in declaration order, at its own top-level path (`/name`, `/sku`) and with an empty submitted-value list. Do not invent a combined field name such as `nameOrSku`. Supplied invalid values keep their own field errors.
- A member that only has meaning together with another member is refused when sent without it: one `InvalidFieldError` on the member sent on its own, never a silent ignore (standing user rule, issue 607: a request the frontend should not send is refused, not treated as a no-op). Examples (issue 607): Customer Book's `customerType` without `name`, `customerBusinessContactID` without `businessContactFullName`, and `customerID` missing when `businessContactFullName` is sent; Catalogue's `label` without `catalogueItemID`. Run these per-field rules before an at-least-one rule, which runs only when they pass. Exception: Catalogue's built uniqueness check still ignores `catalogueItemID` or `catalogueItemVariantID` sent without the value it applies to ([Catalogue endpoints](../catalogue.md#endpoints)). That predates this rule and is not in issue 607's scope; change it only when the user asks.
- Singular, batch, and combined requests reuse private per-item/per-field validation; never duplicate field lists.
- A batch error names the exact failing value inside the failed element: `validateAll("catalogueItems", …)` prefixes `/catalogueItems/<index>` to the element's own paths. Preserve the source index and return no error for valid elements between failures.
- For an optional composite, validate mandatory inner members in declaration order, prefix their errors with the outer property (`prependPathSegments`), then wrap the valid case class in its contextual newtype.
- Monetary validation uses `PriceValidator` with the typed `Currency` enum. Catalogue accepts exact uppercase `EUR`/`USD`/`GBP` through closed Smithy enums. Amounts must be non-negative with at most 12 integer digits. For non-zero amounts, check widened `precision - scale` before normalization so compact extreme exponents cannot cause unbounded allocation; zero bypasses that representation-derived bound. `Currency.decimalPoints = Some(n)` rejects supplied scales above `n` and pads lower scales to exactly `n` without rounding; `None` preserves the supplied amount without a scale restriction. The current three currencies use `Some(2)`. The request validator wraps the validated `Price` in `CatalogueItemVariantPrice`; see [Catalogue validation](../catalogue.md#validation).
- Pure fields use required/optional helpers with `.either`; effectful fields use domain validators.
- Expose `val live = ZLayer.derive[...]`; Slice 5 wires it into the service graph.

## Required proof: two tests per public function

File: `unit/validation/service/<Feature>RequestValidatorSpec.scala`; extend `ZWordSpecBase` and the chosen transport's feature arbitraries.

1. **Success round-trip:** sample the domain request, transform to the transport request, validate, assert the original domain value.
2. **Failure accumulation:** sample a valid transport request, replace all targeted fields with invalid values, and assert the exact ordered `List[InvalidFieldError]`, each with its full `FieldInfo` path from the top of the request, nested list positions included.

**Path proof (issue 607, user decision 1a review).**

- **Non-zero positions.** For every list a reported path goes through, at least one unit test asserts a path at a non-zero position of that list, and where lists nest, at least one test has non-zero positions at more than one level at once (`/catalogueItems/2/variants/1/sku`, `/customerBusinesses/1/customerBusinessContacts/2/email`). Index-0-only coverage cannot tell a correct prefix from a missing or swapped one. This applies to each request validator that adds its own list prefix, even when a sibling feature proves the same shape (Organization Management's `phoneNumbers` needs its own non-zero case; Customer Book's does not cover it).
- **Literal expected paths.** Write every expected path as a literal string, `FieldInfo("/variants/1/sku")` (acceptance: `smithy.InvalidField(path = "/variants/1/sku")`). Never build an expected path with interpolation, a test helper that takes a list name or index, or `FieldInfo.fromPathSegments`: the test must be an oracle independent of the code under test, and a reviewer must be able to read every path.
- **Scan after scripted rewrites.** When expectations are rewritten by a script or generated in bulk, list every expected path in the changed tests and check each is a well-formed pointer before handing in (for example `grep -rhoE 'FieldInfo\("[^"]*"\)|path = "[^"]*"'` and reject anything with spaces outside an attribute name, `=`, or a doubled segment). A bulk rewrite in issue 607 produced `/phoneNumber/phoneCountryCode phoneNationalNumber=/phoneNumber/phoneNationalNumber`, which only user review caught.

The accumulation test exists to prove one thing: every field that can fail is collected and reported together, in order. Make each fallible field fail once in that single test, and stop there.

For an at-least-one-of-fields rule, assert that an all-absent request returns a separate error for every participating field in declaration order. The Catalogue uniqueness request is the reference case: absent `name` and `sku` produce two errors, not a `nameOrSku` error.

Never re-test a validator that already has its own spec. When a request validator delegates to a shared domain validator (`EmailValidator`, `PhoneNumberDomainValidator`, `AddressValidator`, `PriceValidator`), that validator's edge cases — bad parts, allowed combinations, formats, boundaries — are proven once in `unit/validation/domain/<Validator>Spec.scala`. The request validator spec does not repeat them and adds no separate "reject when …" test for a delegated rule. For a delegated field, the accumulation test carries one dummy invalid value, written by hand (for addresses: a single `ShippingAndBilling` entry with `city = ""`), just to show the delegated errors are accumulated with the others. The round-trip test already proves the wiring.

Use fresh `arbitrarySample` data per test; no shared valid fixtures. Sampling is not free: never generate a batch/list wrapper and then replace its entire expensive collection. In that case, sample the single element model once, derive scenario variants with `.copy(...)`, and construct the one-field wrapper directly from the controlled list. Sample the complete batch only when the generator/round-trip itself is under proof. Add extra cases for list/default/nested behavior when the two required cases cannot prove them.

Run:

```sh
sbt "gateway-core/testOnly *<Feature>RequestValidatorSpec"
```

Update the feature doc with request types, validation rules, and unit coverage.
