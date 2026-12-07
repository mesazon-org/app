package io.mesazon.gateway.unit.validation.service

import io.github.iltotore.iron.chimney.given
import io.mesazon.domain.gateway.*
import io.mesazon.domain.gateway.ServiceError.BadRequestError.InvalidFieldError
import io.mesazon.gateway.smithy
import io.mesazon.gateway.transform.given
import io.mesazon.gateway.utils.CatalogueSmithyArbitraries
import io.mesazon.gateway.validation.domain.PriceValidator
import io.mesazon.gateway.validation.service.CatalogueRequestValidator
import io.mesazon.testkit.base.ZWordSpecBase
import io.scalaland.chimney.dsl.*
import smithy4s.Nullable
import zio.*

class CatalogueRequestValidatorSpec extends ZWordSpecBase, CatalogueSmithyArbitraries {

  private val invalidTextMessage =
    "Should not have leading or trailing whitespaces & Should have a minimum length of 1 & Should have a maximum length of 255"

  private val validator = ZIO
    .service[CatalogueRequestValidator]
    .provide(
      CatalogueRequestValidator.live,
      PriceValidator.live,
    )
    .zioValue

  private def validatedSaleUnit(
      requestSmithy: smithy.CatalogueItemPostRequest,
      saleUnitSmithy: smithy.CatalogueItemVariantSaleUnit,
  ): CatalogueItemVariantSaleUnit =
    validator
      .validatedCatalogueItemPostRequest(
        requestSmithy.copy(variants = List(requestSmithy.variants.head.copy(sellingUnit = saleUnitSmithy)))
      )
      .zioValue
      .variants
      .head
      .sellingUnit

  "CatalogueRequestValidator" should {
    "validatedCatalogueItemPostRequest" should {
      "return a validated item with its variants" in {
        val request = arbitrarySample[CatalogueItemPostRequest]

        validator
          .validatedCatalogueItemPostRequest(request.transformInto[smithy.CatalogueItemPostRequest])
          .zioValue shouldBe request
      }

      "preserve every quantity unit with optional selling-unit parts absent" in {
        val requestSmithy = arbitrarySample[smithy.CatalogueItemPostRequest]
        val unitsSmithy   = smithy.CatalogueItemVariantUnit.values
        val saleUnits     = unitsSmithy.map(unitSmithy =>
          validatedSaleUnit(
            requestSmithy,
            smithy.CatalogueItemVariantSaleUnit(
              smithy.CatalogueItemVariantQuantity(BigDecimal(1), unitSmithy),
              None,
              None,
            ),
          )
        )

        saleUnits.map(_.quantity.unit.toString) shouldBe unitsSmithy.map(_.stringValue)
        saleUnits.map(_.quantity.unit).toSet shouldBe CatalogueItemVariantUnit.values.toSet
        saleUnits.forall(saleUnit => saleUnit.perUnit.isEmpty && saleUnit.unitSize.isEmpty) shouldBe true
      }

      "map every permitted per-unit and unit-size enum case" in {
        val requestSmithy = arbitrarySample[smithy.CatalogueItemPostRequest]
        val perUnits      = smithy.CatalogueItemVariantUnitPerUnit.values
        val unitSizes     = smithy.CatalogueItemVariantUnitUnitSize.values

        val perUnitResults = perUnits.map(unit =>
          validatedSaleUnit(
            requestSmithy,
            smithy.CatalogueItemVariantSaleUnit(
              smithy.CatalogueItemVariantQuantity(BigDecimal(1), smithy.CatalogueItemVariantUnit.Pack),
              Some(smithy.CatalogueItemVariantPerUnit(BigDecimal(2), unit)),
              None,
            ),
          ).perUnit.value.unit
        )
        val unitSizeResults = unitSizes.map(unit =>
          validatedSaleUnit(
            requestSmithy,
            smithy.CatalogueItemVariantSaleUnit(
              smithy.CatalogueItemVariantQuantity(BigDecimal(1), smithy.CatalogueItemVariantUnit.Piece),
              None,
              Some(smithy.CatalogueItemVariantUnitSize(BigDecimal(3), unit)),
            ),
          ).unitSize.value.unit
        )

        perUnitResults shouldBe CatalogueItemVariantUnit.PerUnit.values.toList
        unitSizeResults shouldBe CatalogueItemVariantUnit.UnitSize.values.toList
      }

      "preserve selling-unit bounds and every supplied decimal place" in {
        val requestSmithy = arbitrarySample[smithy.CatalogueItemPostRequest]
        val smallest      = BigDecimal("0.00000000000000000001")
        val largest       = BigDecimal("99999.0000")
        val result        = validatedSaleUnit(
          requestSmithy,
          smithy.CatalogueItemVariantSaleUnit(
            smithy.CatalogueItemVariantQuantity(smallest, smithy.CatalogueItemVariantUnit.Piece),
            Some(smithy.CatalogueItemVariantPerUnit(largest, smithy.CatalogueItemVariantUnitPerUnit.Bottle)),
            Some(smithy.CatalogueItemVariantUnitSize(smallest, smithy.CatalogueItemVariantUnitUnitSize.Litre)),
          ),
        )

        result.quantity.value.value.scale shouldBe smallest.scale
        result.perUnit.value.value.value.scale shouldBe largest.scale
        result.unitSize.value.value.value.scale shouldBe smallest.scale
        result.quantity.value.value shouldBe smallest
        result.perUnit.value.value.value shouldBe largest
        result.unitSize.value.value.value shouldBe smallest
      }

      "fail with a ValidationError for invalid selling-unit values in field order" in {
        val requestSmithy  = arbitrarySample[smithy.CatalogueItemPostRequest]
        val quantity       = BigDecimal(0)
        val perUnit        = BigDecimal("-0.1")
        val unitSize       = BigDecimal("99999.0001")
        val saleUnitSmithy = smithy.CatalogueItemVariantSaleUnit(
          smithy.CatalogueItemVariantQuantity(quantity, smithy.CatalogueItemVariantUnit.Box),
          Some(smithy.CatalogueItemVariantPerUnit(perUnit, smithy.CatalogueItemVariantUnitPerUnit.Bag)),
          Some(smithy.CatalogueItemVariantUnitSize(unitSize, smithy.CatalogueItemVariantUnitUnitSize.Gram)),
        )

        validator
          .validatedCatalogueItemPostRequest(
            requestSmithy.copy(variants = List(requestSmithy.variants.head.copy(sellingUnit = saleUnitSmithy)))
          )
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          List(
            InvalidFieldError(
              FieldInfo("/variants/0/sellingUnit/quantity/value"),
              CatalogueItemVariantQuantityValue.either(quantity).left.value,
              List(quantity.toString),
            ),
            InvalidFieldError(
              FieldInfo("/variants/0/sellingUnit/perUnit/value"),
              CatalogueItemVariantPerUnitValue.either(perUnit).left.value,
              List(perUnit.toString),
            ),
            InvalidFieldError(
              FieldInfo("/variants/0/sellingUnit/unitSize/value"),
              CatalogueItemVariantUnitSizeValue.either(unitSize).left.value,
              List(unitSize.toString),
            ),
          )
        )
      }

      "fail with a ValidationError containing item and variant fields in declaration order" in {
        val invalidPriceAmount = BigDecimal("-1")
        val variant            = arbitrarySample[smithy.CatalogueItemVariantInsert].copy(
          sku = Some(""),
          label = Some(""),
          description = Some(""),
          attributes = Map("" -> ""),
          price = Some(smithy.CatalogueItemVariantPrice(invalidPriceAmount, smithy.Currency.EUR)),
          sellingUnit = smithy.CatalogueItemVariantSaleUnit(
            smithy.CatalogueItemVariantQuantity(BigDecimal(0), smithy.CatalogueItemVariantUnit.Piece),
            Some(
              smithy.CatalogueItemVariantPerUnit(
                BigDecimal(100000),
                smithy.CatalogueItemVariantUnitPerUnit.Bag,
              )
            ),
            Some(
              smithy.CatalogueItemVariantUnitSize(
                BigDecimal(0),
                smithy.CatalogueItemVariantUnitUnitSize.Gram,
              )
            ),
          ),
        )
        val requestSmithy = smithy.CatalogueItemPostRequest(
          name = "",
          description = Some(""),
          variants = List(variant),
        )

        validator.validatedCatalogueItemPostRequest(requestSmithy).zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            List(
              InvalidFieldError(FieldInfo("/name"), invalidTextMessage, List("")),
              InvalidFieldError(FieldInfo("/description"), invalidTextMessage, List("")),
              InvalidFieldError(FieldInfo("/variants/0/sku"), invalidTextMessage, List("")),
              InvalidFieldError(FieldInfo("/variants/0/label"), invalidTextMessage, List("")),
              InvalidFieldError(FieldInfo("/variants/0/description"), invalidTextMessage, List("")),
              InvalidFieldError(FieldInfo("/variants/0/attributes/"), invalidTextMessage, List("")),
              InvalidFieldError(FieldInfo("/variants/0/attributes/"), invalidTextMessage, List("")),
              InvalidFieldError(FieldInfo("/variants/0/price/amount"), "Amount must be non-negative", List("-1")),
              InvalidFieldError(
                FieldInfo("/variants/0/sellingUnit/quantity/value"),
                CatalogueItemVariantQuantityValue.either(BigDecimal(0)).left.value,
                List("0"),
              ),
              InvalidFieldError(
                FieldInfo("/variants/0/sellingUnit/perUnit/value"),
                CatalogueItemVariantPerUnitValue.either(BigDecimal(100000)).left.value,
                List("100000"),
              ),
              InvalidFieldError(
                FieldInfo("/variants/0/sellingUnit/unitSize/value"),
                CatalogueItemVariantUnitSizeValue.either(BigDecimal(0)).left.value,
                List("0"),
              ),
            )
          )
      }

      "report an attribute by its escaped name when its value is invalid" in {
        val variant = arbitrarySample[smithy.CatalogueItemVariantInsert].copy(attributes = Map("a/b~c" -> ""))
        val request = arbitrarySample[smithy.CatalogueItemPostRequest].copy(variants = List(variant))

        validator.validatedCatalogueItemPostRequest(request).zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            List(InvalidFieldError(FieldInfo("/variants/0/attributes/a~1b~0c"), invalidTextMessage, List("")))
          )
      }

      "report an attribute path twice when both its name and its value are invalid" in {
        val attributeNameInvalid = " Colour"
        val variant              =
          arbitrarySample[smithy.CatalogueItemVariantInsert].copy(attributes = Map(attributeNameInvalid -> ""))
        val request = arbitrarySample[smithy.CatalogueItemPostRequest].copy(variants = List(variant))

        validator.validatedCatalogueItemPostRequest(request).zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            List(
              InvalidFieldError(
                FieldInfo("/variants/0/attributes/ Colour"),
                invalidTextMessage,
                List(attributeNameInvalid),
              ),
              InvalidFieldError(FieldInfo("/variants/0/attributes/ Colour"), invalidTextMessage, List("")),
            )
          )
      }

      "report /name and /variants/1/sku when adding an item with an empty name and a bad SKU on the second variant" in {
        val variants = List(
          arbitrarySample[smithy.CatalogueItemVariantInsert],
          arbitrarySample[smithy.CatalogueItemVariantInsert].copy(sku = Some("")),
        )
        val request = arbitrarySample[smithy.CatalogueItemPostRequest].copy(name = "", variants = variants)

        validator.validatedCatalogueItemPostRequest(request).zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            List(
              InvalidFieldError(FieldInfo("/name"), invalidTextMessage, List("")),
              InvalidFieldError(FieldInfo("/variants/1/sku"), invalidTextMessage, List("")),
            )
          )
      }

      "report /variants/1/attributes/Colour when the second variant's Colour attribute has an empty value" in {
        val variants = List(
          arbitrarySample[smithy.CatalogueItemVariantInsert],
          arbitrarySample[smithy.CatalogueItemVariantInsert].copy(attributes = Map("Colour" -> "")),
        )
        val request = arbitrarySample[smithy.CatalogueItemPostRequest].copy(variants = variants)

        validator.validatedCatalogueItemPostRequest(request).zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            List(InvalidFieldError(FieldInfo("/variants/1/attributes/Colour"), invalidTextMessage, List("")))
          )
      }

      "fail with a ValidationError when an item has no variants" in {
        val request = arbitrarySample[smithy.CatalogueItemPostRequest].copy(variants = Nil)

        validator.validatedCatalogueItemPostRequest(request).zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            List(
              InvalidFieldError(FieldInfo("/variants"), "At least one entry must be provided in variants", Seq.empty)
            )
          )
      }
    }

    "validatedCatalogueItemBatchPostRequest" should {
      "return validated items" in {
        val request = arbitrarySample[CatalogueItemBatchPostRequest]

        validator
          .validatedCatalogueItemBatchPostRequest(request.transformInto[smithy.CatalogueItemBatchPostRequest])
          .zioValue shouldBe request
      }

      "fail with a ValidationError when the batch has no catalogue items" in {
        validator
          .validatedCatalogueItemBatchPostRequest(smithy.CatalogueItemBatchPostRequest(Nil))
          .zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            List(
              InvalidFieldError(
                FieldInfo("/catalogueItems"),
                "At least one entry must be provided in catalogueItems",
                Seq.empty,
              )
            )
          )
      }

      "report /catalogueItems/2/variants/0/sellingUnit/quantity/value when adding a batch where the third item's first variant has a bad quantity" in {
        val validItem      = arbitrarySample[smithy.CatalogueItemPostRequest]
        val variantInvalid = validItem.variants.head.copy(sellingUnit =
          validItem.variants.head.sellingUnit
            .copy(quantity = validItem.variants.head.sellingUnit.quantity.copy(value = BigDecimal(0)))
        )
        val request = smithy.CatalogueItemBatchPostRequest(
          List(validItem, validItem, validItem.copy(variants = List(variantInvalid)))
        )

        validator.validatedCatalogueItemBatchPostRequest(request).zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            List(
              InvalidFieldError(
                FieldInfo("/catalogueItems/2/variants/0/sellingUnit/quantity/value"),
                CatalogueItemVariantQuantityValue.either(BigDecimal(0)).left.value,
                List("0"),
              )
            )
          )
      }

      "report /catalogueItems/2/variants/1/sku when the third item's second variant has a bad SKU" in {
        val validItem = arbitrarySample[smithy.CatalogueItemPostRequest]
        val variants  = List(
          arbitrarySample[smithy.CatalogueItemVariantInsert],
          arbitrarySample[smithy.CatalogueItemVariantInsert].copy(sku = Some("")),
        )
        val request = smithy.CatalogueItemBatchPostRequest(
          List(validItem, validItem, validItem.copy(variants = variants))
        )

        validator.validatedCatalogueItemBatchPostRequest(request).zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            List(InvalidFieldError(FieldInfo("/catalogueItems/2/variants/1/sku"), invalidTextMessage, List("")))
          )
      }

      "fail with a ValidationError preserving item and variant indexes" in {
        val validItem      = arbitrarySample[smithy.CatalogueItemPostRequest]
        val invalidName    = validItem.copy(name = "")
        val invalidVariant = validItem.copy(variants = List(validItem.variants.head.copy(sku = Some(""))))
        val request        = smithy.CatalogueItemBatchPostRequest(
          List(validItem, invalidName, validItem, invalidVariant)
        )

        validator.validatedCatalogueItemBatchPostRequest(request).zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            List(
              InvalidFieldError(FieldInfo("/catalogueItems/1/name"), invalidTextMessage, List("")),
              InvalidFieldError(FieldInfo("/catalogueItems/3/variants/0/sku"), invalidTextMessage, List("")),
            )
          )
      }
    }

    "validatedCatalogueItemPutRequest" should {
      "return a validated update with an empty insert list" in {
        val request = arbitrarySample[CatalogueItemPutRequest].copy(variantsInsert = Nil)

        validator
          .validatedCatalogueItemPutRequest(request.transformInto[smithy.CatalogueItemPutRequest])
          .zioValue shouldBe request
      }

      "preserve nullable keep, clear, and replace values" in {
        val update = arbitrarySample[CatalogueItemVariantUpdate].copy(
          sku = None,
          label = Some(None),
          description = Some(Some(CatalogueItemVariantDescription.assume("replacement"))),
          price = Some(None),
        )
        val request = smithy.CatalogueItemPutRequest(
          name = None,
          description = Some(Nullable.Null),
          variantsUpdate = List(update.transformInto[smithy.CatalogueItemVariantUpdate]),
          variantsInsert = Nil,
        )

        val validated = validator.validatedCatalogueItemPutRequest(request).zioValue

        validated.description shouldBe Some(None)
        validated.variantsUpdate.head.sku shouldBe None
        validated.variantsUpdate.head.label shouldBe Some(None)
        validated.variantsUpdate.head.description shouldBe update.description
        validated.variantsUpdate.head.price shouldBe Some(None)
      }

      "accept every item and variant business status" in {
        val variant = arbitrarySample[smithy.CatalogueItemVariantUpdate]

        CatalogueItemStatus.values.foreach { status =>
          val request = smithy.CatalogueItemPutRequest(status = Some(status.transformInto[smithy.CatalogueItemStatus]))

          validator.validatedCatalogueItemPutRequest(request).zioValue.status shouldBe Some(status)
        }

        CatalogueItemVariantStatus.values.foreach { status =>
          val request = smithy.CatalogueItemPutRequest(
            name = None,
            description = None,
            variantsUpdate = List(variant.copy(status = Some(status.transformInto[smithy.CatalogueItemVariantStatus]))),
            variantsInsert = Nil,
          )

          validator.validatedCatalogueItemPutRequest(request).zioValue.variantsUpdate.head.status shouldBe Some(status)
        }
      }

      "report /variantsUpdate/1/sku and /variantsInsert/1/sku when the second updated and second inserted variants have bad SKUs" in {
        val request = smithy.CatalogueItemPutRequest(
          variantsUpdate = List(
            arbitrarySample[smithy.CatalogueItemVariantUpdate],
            arbitrarySample[smithy.CatalogueItemVariantUpdate].copy(sku = Some(Nullable.Value(""))),
          ),
          variantsInsert = List(
            arbitrarySample[smithy.CatalogueItemVariantInsert],
            arbitrarySample[smithy.CatalogueItemVariantInsert].copy(sku = Some("")),
          ),
        )

        validator.validatedCatalogueItemPutRequest(request).zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            List(
              InvalidFieldError(FieldInfo("/variantsUpdate/1/sku"), invalidTextMessage, List("")),
              InvalidFieldError(FieldInfo("/variantsInsert/1/sku"), invalidTextMessage, List("")),
            )
          )
      }

      "fail with a ValidationError containing every fallible update field" in {
        val variant = arbitrarySample[smithy.CatalogueItemVariantUpdate].copy(
          sku = Some(Nullable.Value("")),
          label = Some(Nullable.Value("")),
          description = Some(Nullable.Value("")),
          attributes = Some(Map("" -> "")),
          price = Some(Nullable.Value(smithy.CatalogueItemVariantPrice(BigDecimal("-1"), smithy.Currency.USD))),
          sellingUnit = Some(
            smithy.CatalogueItemVariantSaleUnit(
              smithy.CatalogueItemVariantQuantity(BigDecimal(0), smithy.CatalogueItemVariantUnit.Box),
              None,
              None,
            )
          ),
          status = None,
        )
        val request = smithy.CatalogueItemPutRequest(
          name = Some(""),
          description = Some(Nullable.Value("")),
          variantsUpdate = List(variant),
          variantsInsert = List(arbitrarySample[smithy.CatalogueItemVariantInsert].copy(sku = Some(""))),
        )

        validator.validatedCatalogueItemPutRequest(request).zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            List(
              InvalidFieldError(FieldInfo("/name"), invalidTextMessage, List("")),
              InvalidFieldError(FieldInfo("/description"), invalidTextMessage, List("")),
              InvalidFieldError(FieldInfo("/variantsUpdate/0/sku"), invalidTextMessage, List("")),
              InvalidFieldError(FieldInfo("/variantsUpdate/0/label"), invalidTextMessage, List("")),
              InvalidFieldError(FieldInfo("/variantsUpdate/0/description"), invalidTextMessage, List("")),
              InvalidFieldError(FieldInfo("/variantsUpdate/0/attributes/"), invalidTextMessage, List("")),
              InvalidFieldError(FieldInfo("/variantsUpdate/0/attributes/"), invalidTextMessage, List("")),
              InvalidFieldError(FieldInfo("/variantsUpdate/0/price/amount"), "Amount must be non-negative", List("-1")),
              InvalidFieldError(
                FieldInfo("/variantsUpdate/0/sellingUnit/quantity/value"),
                CatalogueItemVariantQuantityValue.either(BigDecimal(0)).left.value,
                List("0"),
              ),
              InvalidFieldError(FieldInfo("/variantsInsert/0/sku"), invalidTextMessage, List("")),
            )
          )
      }

    }

    "validatedCatalogueItemUniquenessGetRequest" should {
      "return a validated name, SKU or label uniqueness request" in {
        val request = arbitrarySample[CatalogueItemUniquenessGetRequest]
        val input   = smithy.CatalogueItemUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          name = request.name.map(_.value),
          sku = request.sku.map(_.value),
          label = request.label.map(_.value),
          catalogueItemID = request.catalogueItemID.map(_.value),
          catalogueItemVariantID = request.catalogueItemVariantID.map(_.value),
        )

        validator.validatedCatalogueItemUniquenessGetRequest(input).zioValue shouldBe request
      }

      "keep a supplied item ID and variant ID in their own fields" in {
        val catalogueItemID                   = arbitrarySample[CatalogueItemID]
        val catalogueItemVariantID            = arbitrarySample[CatalogueItemVariantID]
        val catalogueItemUniquenessGetRequest = arbitrarySample[CatalogueItemUniquenessGetRequest].copy(
          catalogueItemID = Some(catalogueItemID),
          catalogueItemVariantID = Some(catalogueItemVariantID),
        )
        val catalogueItemUniquenessGetInputSmithy = smithy.CatalogueItemUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          name = catalogueItemUniquenessGetRequest.name.map(_.value),
          sku = catalogueItemUniquenessGetRequest.sku.map(_.value),
          label = catalogueItemUniquenessGetRequest.label.map(_.value),
          catalogueItemID = Some(catalogueItemID.value),
          catalogueItemVariantID = Some(catalogueItemVariantID.value),
        )

        catalogueItemID.value shouldNot equal(catalogueItemVariantID.value)

        validator
          .validatedCatalogueItemUniquenessGetRequest(catalogueItemUniquenessGetInputSmithy)
          .zioValue shouldBe catalogueItemUniquenessGetRequest
      }

      "return a validated label uniqueness request with its item ID and variant ID" in {
        val catalogueItemVariantLabel         = arbitrarySample[CatalogueItemVariantLabel]
        val catalogueItemID                   = arbitrarySample[CatalogueItemID]
        val catalogueItemVariantID            = arbitrarySample[CatalogueItemVariantID]
        val catalogueItemUniquenessGetRequest = CatalogueItemUniquenessGetRequest(
          name = None,
          sku = None,
          label = Some(catalogueItemVariantLabel),
          catalogueItemID = Some(catalogueItemID),
          catalogueItemVariantID = Some(catalogueItemVariantID),
        )
        val catalogueItemUniquenessGetInputSmithy = smithy.CatalogueItemUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          label = Some(catalogueItemVariantLabel.value),
          catalogueItemID = Some(catalogueItemID.value),
          catalogueItemVariantID = Some(catalogueItemVariantID.value),
        )

        validator
          .validatedCatalogueItemUniquenessGetRequest(catalogueItemUniquenessGetInputSmithy)
          .zioValue shouldBe catalogueItemUniquenessGetRequest
      }

      "fail with a ValidationError for invalid supplied name and SKU" in {
        val organizationID = arbitrarySample[OrganizationID].value

        validator
          .validatedCatalogueItemUniquenessGetRequest(
            smithy.CatalogueItemUniquenessGetInput(organizationID, Some(""), Some(""))
          )
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          List(
            InvalidFieldError(FieldInfo("/name"), invalidTextMessage, List("")),
            InvalidFieldError(FieldInfo("/sku"), invalidTextMessage, List("")),
          )
        )
      }

      "fail with a ValidationError for only the invalid supplied name when item and variant IDs accompany it" in {
        val catalogueItemUniquenessGetInputSmithy = smithy.CatalogueItemUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          name = Some(""),
          sku = None,
          catalogueItemID = Some(arbitrarySample[CatalogueItemID].value),
          catalogueItemVariantID = Some(arbitrarySample[CatalogueItemVariantID].value),
        )

        validator
          .validatedCatalogueItemUniquenessGetRequest(catalogueItemUniquenessGetInputSmithy)
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          List(
            InvalidFieldError(FieldInfo("/name"), invalidTextMessage, List(""))
          )
        )
      }

      "fail with a ValidationError naming the item ID when a label is supplied without it" in {
        val catalogueItemUniquenessGetInputSmithy = smithy.CatalogueItemUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          label = Some(arbitrarySample[CatalogueItemVariantLabel].value),
          catalogueItemVariantID = Some(arbitrarySample[CatalogueItemVariantID].value),
        )

        validator
          .validatedCatalogueItemUniquenessGetRequest(catalogueItemUniquenessGetInputSmithy)
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          List(
            InvalidFieldError(
              FieldInfo("/catalogueItemID"),
              "Catalogue item ID must be provided when a label is provided",
              Seq.empty,
            )
          )
        )
      }

      "fail with a ValidationError for an invalid supplied label followed by the missing item ID" in {
        val catalogueItemUniquenessGetInputSmithy = smithy.CatalogueItemUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          label = Some(""),
        )

        validator
          .validatedCatalogueItemUniquenessGetRequest(catalogueItemUniquenessGetInputSmithy)
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          List(
            InvalidFieldError(FieldInfo("/label"), invalidTextMessage, List("")),
            InvalidFieldError(
              FieldInfo("/catalogueItemID"),
              "Catalogue item ID must be provided when a label is provided",
              Seq.empty,
            ),
          )
        )
      }

      "fail with a ValidationError naming name, SKU and label when none of them is supplied" in {
        val organizationID = arbitrarySample[OrganizationID].value

        validator
          .validatedCatalogueItemUniquenessGetRequest(
            smithy.CatalogueItemUniquenessGetInput(organizationID, None, None)
          )
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          List(
            InvalidFieldError(FieldInfo("/name"), "At least one of name, sku or label must be provided", Seq.empty),
            InvalidFieldError(FieldInfo("/sku"), "At least one of name, sku or label must be provided", Seq.empty),
            InvalidFieldError(FieldInfo("/label"), "At least one of name, sku or label must be provided", Seq.empty),
          )
        )
      }

      "fail with a ValidationError naming name, SKU and label when only item and variant IDs are supplied" in {
        val catalogueItemUniquenessGetInputSmithy = smithy.CatalogueItemUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          name = None,
          sku = None,
          catalogueItemID = Some(arbitrarySample[CatalogueItemID].value),
          catalogueItemVariantID = Some(arbitrarySample[CatalogueItemVariantID].value),
        )

        validator
          .validatedCatalogueItemUniquenessGetRequest(catalogueItemUniquenessGetInputSmithy)
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          List(
            InvalidFieldError(FieldInfo("/name"), "At least one of name, sku or label must be provided", Seq.empty),
            InvalidFieldError(FieldInfo("/sku"), "At least one of name, sku or label must be provided", Seq.empty),
            InvalidFieldError(FieldInfo("/label"), "At least one of name, sku or label must be provided", Seq.empty),
          )
        )
      }
    }
  }
}
