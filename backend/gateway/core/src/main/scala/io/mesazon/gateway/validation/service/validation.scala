package io.mesazon.gateway.validation.service

import cats.Show
import cats.data.*
import cats.syntax.all.*
import io.mesazon.domain.gateway.ServiceError.BadRequestError.InvalidFieldError
import io.mesazon.domain.gateway.{FieldInfo, ServiceError}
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

/** Prefixes every error's path with the given property names and list positions. Only the new segments are escaped; the
  * already-escaped child path is appended unchanged, so a finished path is never escaped twice.
  */
private[validation] def prependPathSegments[A](
    pathSegments: (String | Int)*
)(validated: ValidatedNec[InvalidFieldError, A]): ValidatedNec[InvalidFieldError, A] =
  validated.leftMap(
    _.map(invalidFieldError =>
      invalidFieldError.copy(fieldInfo =
        FieldInfo(FieldInfo.fromPathSegments(pathSegments*).path + invalidFieldError.fieldInfo.path)
      )
    )
  )

/** Validates every entry of the list property `fieldName` and prefixes each entry's errors with `fieldName/<index>`,
  * keeping the entry's own inner paths.
  */
private[validation] def validateAll[A, B](
    fieldName: String,
    items: List[A],
)(validate: A => UIO[ValidatedNec[InvalidFieldError, B]]): UIO[ValidatedNec[InvalidFieldError, List[B]]] =
  ZIO
    .foreach(items.zipWithIndex) { case (item, index) =>
      validate(item).map(prependPathSegments(fieldName, index))
    }
    .map(_.sequence)

/** [[validateAll]] for a list that must not be empty: an empty list fails once at `/<fieldName>`. */
private[validation] def validateAllNonEmpty[A, B](
    fieldName: String,
    items: List[A],
)(validate: A => UIO[ValidatedNec[InvalidFieldError, B]]): UIO[ValidatedNec[InvalidFieldError, NonEmptyChunk[B]]] =
  validateAll(fieldName, items)(validate).map(
    _.andThen(validatedItems =>
      NonEmptyChunk
        .fromIterableOption(validatedItems)
        .toValidNec(
          InvalidFieldError(
            FieldInfo.fromPathSegments(fieldName),
            s"At least one entry must be provided in $fieldName",
            Seq.empty,
          )
        )
    )
  )

private[validation] def validateSingleDefault[A](
    fieldName: String,
    items: List[A],
)(isDefault: A => Boolean): ValidatedNec[InvalidFieldError, List[A]] =
  if (items.nonEmpty && items.count(isDefault) != 1)
    InvalidFieldError(
      FieldInfo.fromPathSegments(fieldName),
      "Exactly one entry must be marked as default",
      Seq.empty,
    ).invalidNec
  else items.validNec

private[validation] def validateRequiredField[A: Show, T](
    fieldName: String,
    value: A,
    constructor: A => Either[String, T],
): ValidatedNec[InvalidFieldError, T] =
  constructor(value).left
    .map(errorMessage => InvalidFieldError(FieldInfo.fromPathSegments(fieldName), errorMessage, Seq(value.show)))
    .toValidatedNec

private[validation] def validateRequiredFieldSensitive[A, T](
    fieldName: String,
    value: A,
    constructor: A => Either[String, T],
): ValidatedNec[InvalidFieldError, T] =
  constructor(value).left
    .map(errorMessage =>
      InvalidFieldError(FieldInfo.fromPathSegments(fieldName), errorMessage, Seq(SensitiveValueRedacted))
    )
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
          .map(errorMessage =>
            InvalidFieldError(FieldInfo.fromPathSegments(fieldName), errorMessage, values.map(_.show))
          )
          .getOrElse(InvalidFieldError(FieldInfo.fromPathSegments(fieldName), "Unexpected error", values.map(_.show)))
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
    .map(errorMessage =>
      InvalidFieldError(FieldInfo.fromPathSegments(fieldName), errorMessage, value.map(_.show).toList)
    )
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
