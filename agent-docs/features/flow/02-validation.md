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

Reuse `validation/service/validation.scala`:

- `validateRequiredField` / `validateOptionalField`: pure newtype construction.
- `validateRequiredFieldSensitive`: the same as `validateRequiredField` for a secret (a password, a passcode or a token). A rejected value is recorded as `Seq("<redacted>")`, never the raw input; the field name and the reason stay, so the `ValidationError` that `HttpErrorHandler` logs at WARN never contains the secret (issue 607, user answer 21a). It takes no `Show`. Use it for every `password`, `otp` and token field: sign in, onboarding password and passcode, forgot-password passcode and reset password, sign-up passcode, User Management's phone-change and archive passcodes, the forgot-password `resetPasswordToken` and the token refresh `refreshToken` (user answer 22a). The response body is unchanged: the Smithy `ValidationError` carries field names only.
- `toValidatedRequestIO`: accumulated `ValidatedNec` → typed `ValidationError`.
- `validateAll`: validates a flat list and stamps failures with item `index`.
- `validateAllNested`: collapses a composite item's errors under the outer field while preserving inner indexes.
- `validateNonEmptyNested`: applies `validateAllNested` and converts a valid non-empty result to `NonEmptyChunk`; an empty input fails on the supplied singular field name with `At least one <fieldName> must be provided`.
- `validateSingleDefault`: a non-empty defaultable list must have exactly one default; chain after item validation with `.andThen`.

Use concrete reusable domain validators such as `EmailValidator`, `PhoneNumberDomainValidator`, or `PriceValidator` for effectful/non-trivial fields, then wrap the result in the feature newtype. Do not make new domain validators extend the legacy generic `DomainValidator`; keep their concrete `validate` API. Shared helpers are `private[validation]`. New features use one feature request validator; legacy `ServiceValidator`/`DomainValidator` remains only for untouched old code (`WahaServiceValidator` is the last user).

## Feature validator

File: `validation/service/<Feature>RequestValidator.scala`.

- One public function per fallible request: `validated<TransportRequestName>(transportRequest): IO[ServiceError.BadRequestError.ValidationError, DomainRequest]`.
- Do not create a validator when wire decoding already guarantees the entire request (for example UUID-only input); construct its newtypes in the service.
- Bind Smithy inputs as `<fullRequestName>Smithy`; qualify Tapir inputs equivalently. Bind validated values as the plain domain request name.
- Compose fields in declaration order with `ValidatedNec` + `mapN`; clients must receive all errors in stable field order.
- Put every constructor argument in the tuple, in the target's declaration order, and finish with `.mapN(Target.apply)`. When one submitted member feeds two composites, finish with a `mapN` lambda that builds both (user answer 1a, issue 607: `CustomerBookRequestValidator.validatedCustomerBookUniquenessGetRequest`, the `CustomerBookUniquenessGet` validator, where `customerID` feeds both `CustomerNameUniquenessCheck` and `CustomerBusinessContactFullNameUniquenessCheck`). Wrap an infallible value in `Validated.validNec(...)` rather than capturing it in a lambda; enum conversion follows the [Chimney enum standard](../../standards/chimney.md#enums) (see `validation/domain/AddressValidator.scala`).
- `fieldName` exactly equals the Smithy member, except a `validateAllNested` batch wrapper uses the singular item concept because the error represents one indexed element.
- When a new request requires at least one of several optional fields, validate each supplied field first. If all are absent, return one `InvalidFieldError` for each participating field in declaration order, using its own transport member name and an empty submitted-value list. Do not invent a combined field name such as `nameOrSku`. Supplied invalid values keep their own field errors.
- A member that only has meaning together with another member is refused when sent without it: one `InvalidFieldError` on the member sent on its own, never a silent ignore (standing user rule, issue 607: a request the frontend should not send is refused, not treated as a no-op). Examples (issue 607): Customer Book's `customerType` without `name`, `customerBusinessContactID` without `businessContactFullName`, and `customerID` missing when `businessContactFullName` is sent; Catalogue's `label` without `catalogueItemID`. Run these per-field rules before an at-least-one rule, which runs only when they pass. Exception: Catalogue's built uniqueness check still ignores `catalogueItemID` or `catalogueItemVariantID` sent without the value it applies to ([Catalogue endpoints](../catalogue.md#endpoints)). That predates this rule and is not in issue 607's scope; change it only when the user asks.
- Singular, batch, and combined requests reuse private per-item/per-field validation; never duplicate field lists.
- A batch error identifies one failed element, so pass the singular item concept to `validateAllNested` (for example `catalogueItem`, not the plural request member `catalogueItems`). Preserve the source index and return no error for valid elements between failures.
- For an optional composite, validate mandatory inner members in declaration order, accumulate their errors under the outer field, then wrap the valid case class in its contextual newtype.
- Monetary validation uses `PriceValidator` with the typed `Currency` enum. Catalogue accepts exact uppercase `EUR`/`USD`/`GBP` through closed Smithy enums. Amounts must be non-negative with at most 12 integer digits. For non-zero amounts, check widened `precision - scale` before normalization so compact extreme exponents cannot cause unbounded allocation; zero bypasses that representation-derived bound. `Currency.decimalPoints = Some(n)` rejects supplied scales above `n` and pads lower scales to exactly `n` without rounding; `None` preserves the supplied amount without a scale restriction. The current three currencies use `Some(2)`. The request validator wraps the validated `Price` in `CatalogueItemVariantPrice`; see [Catalogue validation](../catalogue.md#validation).
- Pure fields use required/optional helpers with `.either`; effectful fields use domain validators.
- Expose `val live = ZLayer.derive[...]`; Slice 5 wires it into the service graph.

## Required proof: two tests per public function

File: `unit/validation/service/<Feature>RequestValidatorSpec.scala`; extend `ZWordSpecBase` and the chosen transport's feature arbitraries.

1. **Success round-trip:** sample the domain request, transform to the transport request, validate, assert the original domain value.
2. **Failure accumulation:** sample a valid transport request, replace all targeted fields with invalid values, and assert the exact ordered `List[InvalidFieldError]`, including nested indexes.

The accumulation test exists to prove one thing: every field that can fail is collected and reported together, in order. Make each fallible field fail once in that single test, and stop there.

For an at-least-one-of-fields rule, assert that an all-absent request returns a separate error for every participating field in declaration order. The Catalogue uniqueness request is the reference case: absent `name` and `sku` produce two errors, not a `nameOrSku` error.

Never re-test a validator that already has its own spec. When a request validator delegates to a shared domain validator (`EmailValidator`, `PhoneNumberDomainValidator`, `AddressValidator`, `PriceValidator`), that validator's edge cases — bad parts, allowed combinations, formats, boundaries — are proven once in `unit/validation/domain/<Validator>Spec.scala`. The request validator spec does not repeat them and adds no separate "reject when …" test for a delegated rule. For a delegated field, the accumulation test carries one dummy invalid value, written by hand (for addresses: a single `ShippingAndBilling` entry with `city = ""`), just to show the delegated errors are accumulated with the others. The round-trip test already proves the wiring.

Use fresh `arbitrarySample` data per test; no shared valid fixtures. Sampling is not free: never generate a batch/list wrapper and then replace its entire expensive collection. In that case, sample the single element model once, derive scenario variants with `.copy(...)`, and construct the one-field wrapper directly from the controlled list. Sample the complete batch only when the generator/round-trip itself is under proof. Add extra cases for list/default/nested behavior when the two required cases cannot prove them.

Run:

```sh
sbt "gateway-core/testOnly *<Feature>RequestValidatorSpec"
```

Update the feature doc with request types, validation rules, and unit coverage.
