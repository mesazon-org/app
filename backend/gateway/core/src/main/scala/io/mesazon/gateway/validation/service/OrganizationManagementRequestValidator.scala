package io.mesazon.gateway.validation.service

import cats.data.ValidatedNec
import cats.syntax.all.*
import io.mesazon.domain.gateway.*
import io.mesazon.domain.gateway.ServiceError.BadRequestError.InvalidFieldError
import io.mesazon.gateway.smithy
import io.mesazon.gateway.validation.domain.*
import io.scalaland.chimney.dsl.*
import zio.*

import java.util.UUID

final class OrganizationManagementRequestValidator(
    emailValidator: EmailValidator,
    phoneNumberDomainValidator: PhoneNumberDomainValidator,
    addressValidator: AddressValidator,
) {

  def validatedOrganizationManagementOrganizationPostRequest(
      organizationManagementOrganizationPostRequestSmithy: smithy.OrganizationManagementOrganizationPostRequest
  ): IO[ServiceError.BadRequestError.ValidationError, OrganizationManagementOrganizationPostRequest] =
    toValidatedRequestIO(
      validateOrganizationManagementOrganizationPost(organizationManagementOrganizationPostRequestSmithy)
    )

  def validatedOrganizationManagementOrganizationPutRequest(
      organizationManagementOrganizationPutRequestSmithy: smithy.OrganizationManagementOrganizationPutRequest,
      userID: UserID,
  ): IO[ServiceError.BadRequestError.ValidationError, OrganizationManagementOrganizationPutRequest] =
    toValidatedRequestIO(
      validateOrganizationManagementOrganizationPut(organizationManagementOrganizationPutRequestSmithy, userID)
    )

  def validatedOrganizationManagementOrganizationUniquenessGetRequest(
      organizationManagementOrganizationUniquenessGetInputSmithy: smithy.OrganizationManagementOrganizationUniquenessGetInput
  ): IO[ServiceError.BadRequestError.ValidationError, OrganizationManagementOrganizationUniquenessGetRequest] =
    toValidatedRequestIO(
      ZIO.succeed(
        validateOrganizationSlugRequired(organizationManagementOrganizationUniquenessGetInputSmithy.slug)
          .map(OrganizationManagementOrganizationUniquenessGetRequest.apply)
      )
    )

  def validatedOrganizationManagementPublicOrganizationUniquenessGetRequest(
      organizationManagementPublicOrganizationUniquenessGetInputSmithy: smithy.OrganizationManagementPublicOrganizationUniquenessGetInput
  ): IO[ServiceError.BadRequestError.ValidationError, OrganizationManagementPublicOrganizationUniquenessGetRequest] =
    toValidatedRequestIO(
      ZIO.succeed(
        validateOrganizationSlugRequired(organizationManagementPublicOrganizationUniquenessGetInputSmithy.slug)
          .map(OrganizationManagementPublicOrganizationUniquenessGetRequest.apply)
      )
    )

  private def validateOrganizationManagementOrganizationPost(
      organizationManagementOrganizationPostRequestSmithy: smithy.OrganizationManagementOrganizationPostRequest
  ): UIO[ValidatedNec[InvalidFieldError, OrganizationManagementOrganizationPostRequest]] =
    validateOrganizationEmailEntries(organizationManagementOrganizationPostRequestSmithy.emails)
      .zip(validateOrganizationPhoneNumberEntries(organizationManagementOrganizationPostRequestSmithy.phoneNumbers))
      .zip(validateOrganizationAddressEntries(organizationManagementOrganizationPostRequestSmithy.addresses))
      .map((emailsValidated, phoneNumbersValidated, addressesValidated) =>
        (
          validateRequiredField(
            "name",
            organizationManagementOrganizationPostRequestSmithy.name,
            OrganizationName.either,
          ),
          validateRequiredField(
            "slug",
            organizationManagementOrganizationPostRequestSmithy.slug,
            OrganizationSlug.either,
          ),
          validateOptionalField(
            "tagline",
            organizationManagementOrganizationPostRequestSmithy.tagline,
            OrganizationTagline.either,
          ),
          emailsValidated,
          phoneNumbersValidated,
          addressesValidated,
          validateOptionalField(
            "registrationNumber",
            organizationManagementOrganizationPostRequestSmithy.registrationNumber,
            OrganizationRegistrationNumber.either,
          ),
          validateOptionalField(
            "taxID",
            organizationManagementOrganizationPostRequestSmithy.taxID,
            OrganizationTaxID.either,
          ),
          validateOptionalField(
            "vatID",
            organizationManagementOrganizationPostRequestSmithy.vatID,
            OrganizationVatID.either,
          ),
        ).mapN(OrganizationManagementOrganizationPostRequest.apply)
      )

  private def validateOrganizationManagementOrganizationPut(
      organizationManagementOrganizationPutRequestSmithy: smithy.OrganizationManagementOrganizationPutRequest,
      userID: UserID,
  ): UIO[ValidatedNec[InvalidFieldError, OrganizationManagementOrganizationPutRequest]] =
    validateOptionalOrganizationEntries(organizationManagementOrganizationPutRequestSmithy.emails)(
      validateOrganizationEmailEntries
    )
      .zip(
        validateOptionalOrganizationEntries(organizationManagementOrganizationPutRequestSmithy.phoneNumbers)(
          validateOrganizationPhoneNumberEntries
        )
      )
      .zip(
        validateOptionalOrganizationEntries(organizationManagementOrganizationPutRequestSmithy.addresses)(
          validateOrganizationAddressEntries
        )
      )
      .map((emailsValidated, phoneNumbersValidated, addressesValidated) =>
        (
          validateOptionalField(
            "name",
            organizationManagementOrganizationPutRequestSmithy.name,
            OrganizationName.either,
          ),
          validateOptionalField(
            "slug",
            organizationManagementOrganizationPutRequestSmithy.slug,
            OrganizationSlug.either,
          ),
          validateNullableField(
            "tagline",
            organizationManagementOrganizationPutRequestSmithy.tagline,
            OrganizationTagline.either,
          ),
          emailsValidated,
          phoneNumbersValidated,
          addressesValidated,
          validateNullableField(
            "registrationNumber",
            organizationManagementOrganizationPutRequestSmithy.registrationNumber,
            OrganizationRegistrationNumber.either,
          ),
          validateNullableField(
            "taxID",
            organizationManagementOrganizationPutRequestSmithy.taxID,
            OrganizationTaxID.either,
          ),
          validateNullableField(
            "vatID",
            organizationManagementOrganizationPutRequestSmithy.vatID,
            OrganizationVatID.either,
          ),
          validateOrganizationUserUpdates(organizationManagementOrganizationPutRequestSmithy.usersUpdate),
          validateUsersArchive(organizationManagementOrganizationPutRequestSmithy.usersArchive, userID),
        ).mapN(OrganizationManagementOrganizationPutRequest.apply)
      )

  private def validateOptionalOrganizationEntries[A, B](
      organizationEntriesSmithyOpt: Option[List[A]]
  )(
      validateOrganizationEntries: List[A] => UIO[ValidatedNec[InvalidFieldError, List[B]]]
  ): UIO[ValidatedNec[InvalidFieldError, Option[List[B]]]] =
    ZIO.foreach(organizationEntriesSmithyOpt)(validateOrganizationEntries).map(_.sequence)

  private def validateOrganizationUserUpdates(
      organizationUserUpdatesSmithy: List[smithy.OrganizationUserUpdate]
  ): ValidatedNec[InvalidFieldError, List[OrganizationUserUpdate]] = {
    val userIDs =
      organizationUserUpdatesSmithy.map(organizationUserUpdateSmithy => UserID(organizationUserUpdateSmithy.userID))

    organizationUserUpdatesSmithy.zipWithIndex.traverse { case (organizationUserUpdateSmithy, index) =>
      val userID               = UserID(organizationUserUpdateSmithy.userID)
      val organizationUserRole = organizationUserUpdateSmithy.userRole.transformInto[OrganizationUserRole]
      val userRoleValidated    =
        if (organizationUserRole == OrganizationUserRole.Owner)
          InvalidFieldError(
            FieldInfo.fromPathSegments("usersUpdate", index, "userRole"),
            "Role must be Admin or User",
            List(organizationUserRole.toString),
          ).invalidNec
        else organizationUserRole.validNec
      val userIDValidated =
        if (userIDs.take(index).contains(userID))
          InvalidFieldError(
            FieldInfo.fromPathSegments("usersUpdate", index, "userID"),
            "User ID must be unique within this list",
            List(userID.value.toString),
          ).invalidNec
        else userID.validNec

      (userIDValidated, userRoleValidated).mapN(OrganizationUserUpdate.apply)
    }
  }

  private def validateUsersArchive(
      userIDsArchiveSmithy: List[UUID],
      userID: UserID,
  ): ValidatedNec[InvalidFieldError, List[UserID]] = {
    val userIDsArchive = userIDsArchiveSmithy.map(UserID(_))

    userIDsArchive.zipWithIndex.traverse { case (userIDArchive, index) =>
      val userIDSelfValidated =
        if (userIDArchive == userID)
          InvalidFieldError(
            FieldInfo.fromPathSegments("usersArchive", index),
            "Cannot remove yourself; leave the organization instead",
            List(userIDArchive.value.toString),
          ).invalidNec
        else ().validNec
      val userIDRepeatedValidated =
        if (userIDsArchive.take(index).contains(userIDArchive))
          InvalidFieldError(
            FieldInfo.fromPathSegments("usersArchive", index),
            "User ID must be unique within this list",
            List(userIDArchive.value.toString),
          ).invalidNec
        else ().validNec

      (userIDSelfValidated, userIDRepeatedValidated).mapN((_, _) => userIDArchive)
    }
  }

  private def validateOrganizationSlugRequired(
      organizationSlugRawOpt: Option[String]
  ): ValidatedNec[InvalidFieldError, OrganizationSlug] =
    organizationSlugRawOpt match {
      case None => InvalidFieldError(FieldInfo.fromPathSegments("slug"), "Slug is required", Seq.empty).invalidNec
      case Some(organizationSlugRaw) => validateRequiredField("slug", organizationSlugRaw, OrganizationSlug.either)
    }

  private def validateOrganizationEmailEntries(
      organizationEmailEntriesSmithy: List[smithy.OrganizationEmailEntry]
  ): UIO[ValidatedNec[InvalidFieldError, List[OrganizationEmailEntry]]] =
    validateAll("emails", organizationEmailEntriesSmithy)(organizationEmailEntrySmithy =>
      emailValidator
        .validate(organizationEmailEntrySmithy.email, OrganizationEmail.either)
        .map(
          _.map(organizationEmail => OrganizationEmailEntry(organizationEmail, organizationEmailEntrySmithy.isDefault))
        )
    ).map(_.andThen(organizationEmailEntries => validateSingleDefault("emails", organizationEmailEntries)(_.isDefault)))

  private def validateOrganizationPhoneNumberEntries(
      organizationPhoneNumberEntriesSmithy: List[smithy.OrganizationPhoneNumberEntry]
  ): UIO[ValidatedNec[InvalidFieldError, List[OrganizationPhoneNumberEntry]]] =
    validateAll("phoneNumbers", organizationPhoneNumberEntriesSmithy)(organizationPhoneNumberEntrySmithy =>
      phoneNumberDomainValidator
        .validate(
          organizationPhoneNumberEntrySmithy.phoneNumber.phoneCountryCode,
          organizationPhoneNumberEntrySmithy.phoneNumber.phoneNationalNumber,
        )
        .map(
          prependPathSegments("phoneNumber")(_).map(phoneNumber =>
            OrganizationPhoneNumberEntry(
              OrganizationPhoneNumber(phoneNumber),
              organizationPhoneNumberEntrySmithy.isDefault,
            )
          )
        )
    ).map(
      _.andThen(organizationPhoneNumberEntries =>
        validateSingleDefault("phoneNumbers", organizationPhoneNumberEntries)(_.isDefault)
      )
    )

  private def validateOrganizationAddressEntries(
      organizationAddressEntriesSmithy: List[smithy.OrganizationAddressEntry]
  ): UIO[ValidatedNec[InvalidFieldError, List[OrganizationAddressEntry]]] =
    addressValidator
      .validateAddressEntries(organizationAddressEntriesSmithy.transformInto[List[smithy.AddressEntryRequest]])
      .map(_.map(_.map(OrganizationAddressEntry(_))))
}

object OrganizationManagementRequestValidator {

  val live = ZLayer.derive[OrganizationManagementRequestValidator]
}
