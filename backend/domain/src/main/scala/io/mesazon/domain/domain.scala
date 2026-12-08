package io.mesazon.domain

import io.github.iltotore.iron.RefinedType
import io.github.iltotore.iron.constraint.all.*

import java.util.UUID
import scala.util.control.Exception.allCatch

type NonEmptyTrimmedLowerCase = Trimmed & LettersLowerCase & MinLength[1] & MaxLength[255]
type NonEmptyTrimmed          = Trimmed & MinLength[1] & MaxLength[255]
type NonEmptyTrimmedMessage   = Trimmed & MinLength[1] & MaxLength[2000]
type NonEmptyTrimmedUnsafe    = Trimmed & MinLength[1]
type NonEmpty                 = MinLength[1] & MaxLength[1000]

type PasswordPredicate =
  Match["^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[@$!%#*^,?)(&._-])[A-Za-z\\d@$!%#*^,?)(&._-]{8,72}$"]
type SlugPredicate                   = Match["^[a-z0-9]+(?:-[a-z0-9]+)*$"] & MaxLength[63]
type EmailPredicate                  = Match["^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$"] & MaxLength[255]
type OtpPredicate                    = Match["^[A-Z0-9]{6}$"]
type SalesOrderNumberPrefixPredicate = Match["^[A-Z0-9]{1,6}$"]
type SalesOrderNumberPredicate       = Match["^[0-9]{10}$"]
type WahaIDPredicate                 = NonEmptyTrimmedLowerCase & EndWith["@c.us"]
type WahaGroupIDPredicate            = NonEmptyTrimmedLowerCase & EndWith["@g.us"]
type WahaUserIDPredicate             = NonEmptyTrimmedLowerCase & EndWith["@lid"]
type WhatsappIDPredicate             = NonEmptyTrimmedLowerCase & EndWith["@s.whatsapp.net"]

trait RefinedTypeUUID extends RefinedType[UUID, Pure] {
  def eitherFromString(s: String): Either[String, T] =
    allCatch.either(apply(UUID.fromString(s))).left.map(error => s"Invalid UUID format error: [${error.getMessage}]")
}

/** Evidence that refined newtypes `T` and `U` share the same base type and constraint. */
sealed trait SameRefinement[T, U]

object SameRefinement {
  given sameRefinement[T, U, A, C](using
      mt: RefinedType.Mirror[T] { type BaseType = A; type ConstraintType = C },
      mu: RefinedType.Mirror[U] { type BaseType = A; type ConstraintType = C },
  ): SameRefinement[T, U] = new SameRefinement[T, U] {}
}

// Safely converts between refined newtypes sharing the same base type and constraint, with no runtime check.
extension [T](value: T) def to[U](using SameRefinement[T, U]): U = value.asInstanceOf[U]
