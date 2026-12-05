package io.mesazon.gateway.validation.service

import cats.Show
import cats.data.*
import cats.syntax.all.*
import io.mesazon.domain.gateway.ServiceError
import io.mesazon.domain.gateway.ServiceError.BadRequestError.InvalidFieldError
import smithy4s.Nullable
import zio.*

import scala.util.chaining.scalaUtilChainingOps

private inline val SensitiveValueRedacted = "<redacted>"

private[validation] def toValidatedRequestIO[B](
    validatedFields: UIO[ValidatedNec[InvalidFieldError, B]]
): IO[ServiceError.BadRequestError.ValidationError, B] =
  validatedFields
    .flatMap(validated => ZIO.fromEither(validated.toEither))
    .mapError(_.toNonEmptyList.toList)
    .mapError(ServiceError.BadRequestError.ValidationError.apply)

private[validation] def validateAll[A, B](
    items: List[A]
)(validate: A => UIO[ValidatedNec[InvalidFieldError, B]]): UIO[ValidatedNec[InvalidFieldError, List[B]]] =
  ZIO
    .foreach(items.zipWithIndex) { case (item, index) =>
      validate(item).map(_.leftMap(_.map(_.copy(index = index))))
    }
    .map(_.sequence)

/** Like [[validateAll]] but for lists of composite items whose own validation may already carry indexed errors (e.g. a
  * batch of customers each holding email/phone lists). Re-indexing the inner errors with the outer position would be
  * misleading, so instead each failed item collapses into a single error on the list's `fieldName`: the message carries
  * the item's invalid fields (inner indexes intact) and `index` points at the failed item in this list.
  */
private[validation] def validateAllNested[A, B](
    fieldName: String,
    items: List[A],
)(validate: A => UIO[ValidatedNec[InvalidFieldError, B]]): UIO[ValidatedNec[InvalidFieldError, List[B]]] =
  ZIO
    .foreach(items.zipWithIndex) { case (item, index) =>
      validate(item).map(
        _.leftMap(invalidFields =>
          NonEmptyChain(
            InvalidFieldError(
              fieldName,
              s"Failed with invalid fields ${invalidFields.toNonEmptyList.toList.mkString("[", ", ", "]")}",
              Seq.empty,
              index = index,
            )
          )
        )
      )
    }
    .map(_.sequence)

private[validation] def validateNonEmptyNested[A, B](
    fieldName: String,
    items: List[A],
)(validate: A => UIO[ValidatedNec[InvalidFieldError, B]]): UIO[ValidatedNec[InvalidFieldError, NonEmptyChunk[B]]] =
  validateAllNested(fieldName, items)(validate).map(
    _.andThen(validatedItems =>
      NonEmptyChunk
        .fromIterableOption(validatedItems)
        .toValidNec(InvalidFieldError(fieldName, s"At least one $fieldName must be provided", Seq.empty))
    )
  )

private[validation] def validateSingleDefault[A](
    fieldName: String,
    items: List[A],
)(isDefault: A => Boolean): ValidatedNec[InvalidFieldError, List[A]] =
  if (items.nonEmpty && items.count(isDefault) != 1)
    InvalidFieldError(fieldName, "Exactly one entry must be marked as default", Seq.empty).invalidNec
  else items.validNec

private[validation] def validateRequiredField[A: Show, T](
    fieldName: String,
    value: A,
    constructor: A => Either[String, T],
): ValidatedNec[InvalidFieldError, T] =
  constructor(value).left
    .map(errorMessage => InvalidFieldError(fieldName, errorMessage, Seq(value.show)))
    .toValidatedNec

private[validation] def validateRequiredFieldSensitive[A, T](
    fieldName: String,
    value: A,
    constructor: A => Either[String, T],
): ValidatedNec[InvalidFieldError, T] =
  constructor(value).left
    .map(errorMessage => InvalidFieldError(fieldName, errorMessage, Seq(SensitiveValueRedacted)))
    .toValidatedNec

private[validation] def validateRequiredFields[A: Show, T](
    fieldName: String,
    values: Seq[A],
    constructor: A => Either[String, T],
): ValidatedNec[InvalidFieldError, T] =
  values.partitionMap(constructor).pipe { case (errors, validated) =>
    validated.headOption
      .toRight(
        errors.headOption
          .map(errorMessage => InvalidFieldError(fieldName, errorMessage, values.map(_.show)))
          .getOrElse(InvalidFieldError(fieldName, "Unexpected error", values.map(_.show)))
      )
      .toValidatedNec
  }

private[validation] def validateOptionalField[A: Show, T](
    fieldName: String,
    value: Option[A],
    constructor: A => Either[String, T],
): ValidatedNec[InvalidFieldError, Option[T]] =
  value
    .traverse(constructor)
    .left
    .map(errorMessage => InvalidFieldError(fieldName, errorMessage, value.map(_.show).toList))
    .toValidatedNec

private[validation] def validateOptionalFields[A: Show, T](
    fieldName: String,
    values: Seq[Option[A]],
    constructor: A => Either[String, T],
): ValidatedNec[InvalidFieldError, Option[T]] = values
  .partitionMap(_.traverse(constructor))
  .pipe { case (errors, validated) =>
    validated.headOption
      .toRight(
        errors.headOption
          .map(errorMessage => InvalidFieldError(fieldName, errorMessage, values.map(_.show)))
          .getOrElse(InvalidFieldError(fieldName, "Unexpected error", values.map(_.show)))
      )
  }
  .toValidatedNec

private[validation] def validateNullableField[A: Show, T](
    fieldName: String,
    valueRaw: Option[Nullable[A]],
    constructor: A => Either[String, T],
): ValidatedNec[InvalidFieldError, Option[Option[T]]] =
  valueRaw match {
    case None        => none[Option[T]].validNec
    case Some(value) => validateOptionalField(fieldName, value.toOption, constructor).map(_.some)
  }
