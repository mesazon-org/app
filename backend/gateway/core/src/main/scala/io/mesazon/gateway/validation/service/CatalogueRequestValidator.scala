package io.mesazon.gateway.validation.service

import cats.data.{NonEmptyChain, ValidatedNec}
import cats.syntax.all.*
import io.mesazon.domain.gateway.*
import io.mesazon.domain.gateway.ServiceError.BadRequestError.InvalidFieldError
import io.mesazon.gateway.smithy
import io.mesazon.gateway.validation.domain.PriceValidator
import io.scalaland.chimney.dsl.*
import smithy4s.Nullable
import zio.*

final class CatalogueRequestValidator(
    priceValidator: PriceValidator
) {
  private def validateAttributes(
      attributesRaw: Map[String, String]
  ): ValidatedNec[
    InvalidFieldError,
    Map[CatalogueItemVariantAttributeName, CatalogueItemVariantAttributeValue],
  ] =
    prependPathSegments("attributes")(
      attributesRaw.toList.traverse { case (nameRaw, valueRaw) =>
        (
          validateRequiredField(nameRaw, nameRaw, CatalogueItemVariantAttributeName.either),
          validateRequiredField(nameRaw, valueRaw, CatalogueItemVariantAttributeValue.either),
        ).mapN((_, _))
      }
    )
      .map(_.toMap)

  private def validatePrice(
      priceSmithy: smithy.CatalogueItemVariantPrice
  ): UIO[ValidatedNec[InvalidFieldError, CatalogueItemVariantPrice]] =
    priceValidator
      .validate((amountRaw = priceSmithy.amount, currency = priceSmithy.currency.transformInto[Currency]))
      .map(prependPathSegments("price")(_).map(CatalogueItemVariantPrice.apply))

  private def validateOptionalPrice(
      priceSmithy: Option[smithy.CatalogueItemVariantPrice]
  ): UIO[ValidatedNec[InvalidFieldError, Option[CatalogueItemVariantPrice]]] =
    priceSmithy match {
      case None        => ZIO.succeed(none[CatalogueItemVariantPrice].validNec)
      case Some(price) => validatePrice(price).map(_.map(_.some))
    }

  private def validateNullablePrice(
      priceSmithy: Option[Nullable[smithy.CatalogueItemVariantPrice]]
  ): UIO[ValidatedNec[InvalidFieldError, Option[Option[CatalogueItemVariantPrice]]]] =
    priceSmithy match {
      case None                        => ZIO.succeed(none[Option[CatalogueItemVariantPrice]].validNec)
      case Some(Nullable.Null)         => ZIO.succeed(none[CatalogueItemVariantPrice].some.validNec)
      case Some(Nullable.Value(price)) => validatePrice(price).map(_.map(_.some.some))
    }

  private def validateSaleUnit(
      saleUnitSmithy: smithy.CatalogueItemVariantSaleUnit
  ): ValidatedNec[InvalidFieldError, CatalogueItemVariantSaleUnit] =
    prependPathSegments("sellingUnit")(
      (
        prependPathSegments("quantity")(
          validateRequiredField(
            "value",
            saleUnitSmithy.quantity.value,
            CatalogueItemVariantQuantityValue.either,
          )
        ).map(value =>
          CatalogueItemVariantQuantity(
            value,
            saleUnitSmithy.quantity.unit.transformInto[CatalogueItemVariantUnit],
          )
        ),
        saleUnitSmithy.perUnit.traverse(perUnitSmithy =>
          prependPathSegments("perUnit")(
            validateRequiredField(
              "value",
              perUnitSmithy.value,
              CatalogueItemVariantPerUnitValue.either,
            )
          ).map(value =>
            CatalogueItemVariantPerUnit(
              value,
              perUnitSmithy.unit.transformInto[CatalogueItemVariantUnit.PerUnit],
            )
          )
        ),
        saleUnitSmithy.unitSize.traverse(unitSizeSmithy =>
          prependPathSegments("unitSize")(
            validateRequiredField(
              "value",
              unitSizeSmithy.value,
              CatalogueItemVariantUnitSizeValue.either,
            )
          ).map(value =>
            CatalogueItemVariantUnitSize(
              value,
              unitSizeSmithy.unit.transformInto[CatalogueItemVariantUnit.UnitSize],
            )
          )
        ),
      ).mapN(CatalogueItemVariantSaleUnit.apply)
    )

  private def validateVariantInsert(
      variantSmithy: smithy.CatalogueItemVariantInsert
  ): UIO[ValidatedNec[InvalidFieldError, CatalogueItemVariantInsert]] =
    validateOptionalPrice(variantSmithy.price).map(price =>
      (
        validateOptionalField("sku", variantSmithy.sku, CatalogueItemVariantSku.either),
        validateOptionalField("label", variantSmithy.label, CatalogueItemVariantLabel.either),
        validateOptionalField("description", variantSmithy.description, CatalogueItemVariantDescription.either),
        validateAttributes(variantSmithy.attributes),
        price,
        validateSaleUnit(variantSmithy.sellingUnit),
      ).mapN(CatalogueItemVariantInsert.apply)
    )

  private def validateItemPost(
      requestSmithy: smithy.CatalogueItemPostRequest
  ): UIO[ValidatedNec[InvalidFieldError, CatalogueItemPostRequest]] =
    validateAllNonEmpty("variants", requestSmithy.variants)(validateVariantInsert).map(variants =>
      (
        validateRequiredField("name", requestSmithy.name, CatalogueItemName.either),
        validateOptionalField("description", requestSmithy.description, CatalogueItemDescription.either),
        variants,
      ).mapN(CatalogueItemPostRequest.apply)
    )

  private def validateVariantUpdate(
      variantSmithy: smithy.CatalogueItemVariantUpdate
  ): UIO[ValidatedNec[InvalidFieldError, CatalogueItemVariantUpdate]] =
    validateNullablePrice(variantSmithy.price).map(price =>
      (
        CatalogueItemVariantID(variantSmithy.catalogueItemVariantID).validNec,
        validateNullableField("sku", variantSmithy.sku, CatalogueItemVariantSku.either),
        validateNullableField("label", variantSmithy.label, CatalogueItemVariantLabel.either),
        validateNullableField("description", variantSmithy.description, CatalogueItemVariantDescription.either),
        variantSmithy.attributes.traverse(validateAttributes),
        price,
        variantSmithy.sellingUnit.traverse(validateSaleUnit),
        variantSmithy.status.map(_.transformInto[CatalogueItemVariantStatus]).validNec,
      ).mapN(CatalogueItemVariantUpdate.apply)
    )

  def validatedCatalogueItemPostRequest(
      requestSmithy: smithy.CatalogueItemPostRequest
  ): IO[ServiceError.BadRequestError.ValidationError, CatalogueItemPostRequest] =
    toValidatedRequestIO(validateItemPost(requestSmithy))

  def validatedCatalogueItemBatchPostRequest(
      requestSmithy: smithy.CatalogueItemBatchPostRequest
  ): IO[ServiceError.BadRequestError.ValidationError, CatalogueItemBatchPostRequest] =
    toValidatedRequestIO(
      validateAllNonEmpty("catalogueItems", requestSmithy.catalogueItems)(validateItemPost)
        .map(_.map(CatalogueItemBatchPostRequest.apply))
    )

  def validatedCatalogueItemPutRequest(
      requestSmithy: smithy.CatalogueItemPutRequest
  ): IO[ServiceError.BadRequestError.ValidationError, CatalogueItemPutRequest] =
    toValidatedRequestIO(
      for {
        variantsUpdate <- validateAll("variantsUpdate", requestSmithy.variantsUpdate)(validateVariantUpdate)
        variantsInsert <- validateAll("variantsInsert", requestSmithy.variantsInsert)(validateVariantInsert)
      } yield (
        validateOptionalField("name", requestSmithy.name, CatalogueItemName.either),
        validateNullableField("description", requestSmithy.description, CatalogueItemDescription.either),
        requestSmithy.status.map(_.transformInto[CatalogueItemStatus]).validNec,
        variantsUpdate,
        variantsInsert,
      ).mapN(CatalogueItemPutRequest.apply)
    )

  def validatedCatalogueItemUniquenessGetRequest(
      inputSmithy: smithy.CatalogueItemUniquenessGetInput
  ): IO[ServiceError.BadRequestError.ValidationError, CatalogueItemUniquenessGetRequest] =
    toValidatedRequestIO(
      ZIO.succeed(
        (
          validateOptionalField("name", inputSmithy.name, CatalogueItemName.either),
          validateOptionalField("sku", inputSmithy.sku, CatalogueItemVariantSku.either),
          validateOptionalField("label", inputSmithy.label, CatalogueItemVariantLabel.either),
          (inputSmithy.label, inputSmithy.catalogueItemID) match {
            case (Some(_), None) =>
              InvalidFieldError(
                FieldInfo.fromPathSegments("catalogueItemID"),
                "Catalogue item ID must be provided when a label is provided",
                Seq.empty,
              ).invalidNec
            case (_, catalogueItemIDOpt) => catalogueItemIDOpt.map(CatalogueItemID.apply).validNec
          },
          inputSmithy.catalogueItemVariantID.map(CatalogueItemVariantID.apply).validNec,
        ).mapN(CatalogueItemUniquenessGetRequest.apply).andThen { request =>
          if (request.name.nonEmpty || request.sku.nonEmpty || request.label.nonEmpty) request.validNec
          else
            NonEmptyChain
              .of(
                InvalidFieldError(
                  FieldInfo.fromPathSegments("name"),
                  "At least one of name, sku or label must be provided",
                  Seq.empty,
                ),
                InvalidFieldError(
                  FieldInfo.fromPathSegments("sku"),
                  "At least one of name, sku or label must be provided",
                  Seq.empty,
                ),
                InvalidFieldError(
                  FieldInfo.fromPathSegments("label"),
                  "At least one of name, sku or label must be provided",
                  Seq.empty,
                ),
              )
              .invalid
        }
      )
    )
}

object CatalogueRequestValidator {

  val live = ZLayer.derive[CatalogueRequestValidator]
}
