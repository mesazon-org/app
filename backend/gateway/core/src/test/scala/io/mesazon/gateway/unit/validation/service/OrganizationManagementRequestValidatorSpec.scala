package io.mesazon.gateway.unit.validation.service

import io.github.iltotore.iron.chimney.given
import io.mesazon.domain.gateway.*
import io.mesazon.domain.gateway.ServiceError.BadRequestError.InvalidFieldError
import io.mesazon.gateway.config.PhoneNumberValidatorConfig
import io.mesazon.gateway.smithy
import io.mesazon.gateway.transform.given
import io.mesazon.gateway.utils.*
import io.mesazon.gateway.validation.domain.*
import io.mesazon.gateway.validation.service.*
import io.mesazon.testkit.base.*
import io.scalaland.chimney.dsl.*
import smithy4s.Nullable
import zio.*

class OrganizationManagementRequestValidatorSpec extends ZWordSpecBase, OrganizationManagementSmithyArbitraries {

  private val nonEmptyTrimmedError =
    "Should not have leading or trailing whitespaces & Should have a minimum length of 1 & Should have a maximum length of 255"

  private inline val userRoleOwnerError = "Role must be Admin or User"

  private inline val userIDRepeatedError = "User ID must be unique within this list"

  private inline val userIDSelfArchiveError = "Cannot remove yourself; leave the organization instead"

  private inline val slugRequiredError = "Slug is required"

  private inline val organizationSlugInvalid = "Not A Slug"

  private val organizationSlugInvalidError = OrganizationSlug.either(organizationSlugInvalid).fold(identity, _ => "")

  private def emailFormatError(rawEmail: String, index: Int) =
    InvalidFieldError("email", s"Invalid email format: [$rawEmail], error: [null]", List(rawEmail), index = index)

  private def validEmailSmithy(index: Int, isDefault: Boolean = false) =
    smithy.OrganizationEmailEntry(email = s"user$index@example.com", isDefault = isDefault)

  private val validator: OrganizationManagementRequestValidator = ZIO
    .service[OrganizationManagementRequestValidator]
    .provide(
      OrganizationManagementRequestValidator.live,
      EmailValidator.live,
      PhoneNumberDomainValidator.live,
      AddressValidator.live,
      PhoneNumberUtil.live,
      ZLayer.succeed(PhoneNumberValidatorConfig(supportedPhoneRegions = Set("CY", "GB"))),
    )
    .zioValue

  "OrganizationManagementRequestValidator" should {

    "validatedOrganizationManagementOrganizationPostRequest" should {
      "successfully validate a valid request" in {
        val organizationManagementOrganizationPostRequest =
          arbitrarySample[OrganizationManagementOrganizationPostRequest]

        validator
          .validatedOrganizationManagementOrganizationPostRequest(
            organizationManagementOrganizationPostRequest
              .transformInto[smithy.OrganizationManagementOrganizationPostRequest]
          )
          .zioValue shouldBe organizationManagementOrganizationPostRequest
      }

      "accumulate every field error" in {
        val organizationManagementOrganizationPostRequestSmithy =
          arbitrarySample[smithy.OrganizationManagementOrganizationPostRequest].copy(
            name = "",
            emails = List(smithy.OrganizationEmailEntry(email = "invalid-email", isDefault = true)),
            addresses = List(
              smithy.OrganizationAddressEntry(
                address = smithy.AddressRequest(
                  addressLine1 = Some("1 Main Street"),
                  city = Some(""),
                  postalCode = Some("1010"),
                  country = Some("Cyprus"),
                ),
                addressType = smithy.AddressType.ShippingAndBilling,
              )
            ),
            vatID = Some(""),
          )

        validator
          .validatedOrganizationManagementOrganizationPostRequest(organizationManagementOrganizationPostRequestSmithy)
          .zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError("name", nonEmptyTrimmedError, List("")),
              emailFormatError("invalid-email", index = 0),
              InvalidFieldError("city", nonEmptyTrimmedError, List(""), index = 0),
              InvalidFieldError("vatID", nonEmptyTrimmedError, List("")),
            )
          )
      }

      "report only the failing entries of an email list, tagging each with its list index" in {
        val organizationManagementOrganizationPostRequestSmithy =
          arbitrarySample[smithy.OrganizationManagementOrganizationPostRequest].copy(
            emails = List(
              validEmailSmithy(0, isDefault = true),
              smithy.OrganizationEmailEntry(email = "bad-1", isDefault = false),
              validEmailSmithy(2),
              smithy.OrganizationEmailEntry(email = "bad-3", isDefault = false),
            ),
            phoneNumbers = Nil,
          )

        validator
          .validatedOrganizationManagementOrganizationPostRequest(organizationManagementOrganizationPostRequestSmithy)
          .zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              emailFormatError("bad-1", index = 1),
              emailFormatError("bad-3", index = 3),
            )
          )
      }

      "reject when more than one email is marked default" in {
        val organizationManagementOrganizationPostRequestSmithy =
          arbitrarySample[smithy.OrganizationManagementOrganizationPostRequest].copy(
            emails = List(validEmailSmithy(0, isDefault = true), validEmailSmithy(1, isDefault = true)),
            phoneNumbers = Nil,
          )

        validator
          .validatedOrganizationManagementOrganizationPostRequest(organizationManagementOrganizationPostRequestSmithy)
          .zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError("emails", "Exactly one entry must be marked as default", List())
            )
          )
      }

      "reject when no phone number is marked default" in {
        val organizationManagementOrganizationPostRequestSmithy =
          arbitrarySample[smithy.OrganizationManagementOrganizationPostRequest].copy(
            emails = Nil,
            phoneNumbers = List(
              smithy.OrganizationPhoneNumberEntry(
                phoneNumber = smithy.PhoneNumberRequest(phoneNationalNumber = "99135215", phoneCountryCode = "+357"),
                isDefault = false,
              )
            ),
          )

        validator
          .validatedOrganizationManagementOrganizationPostRequest(organizationManagementOrganizationPostRequestSmithy)
          .zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError("phoneNumbers", "Exactly one entry must be marked as default", List())
            )
          )
      }
    }

    "validatedOrganizationManagementOrganizationPutRequest" should {
      "successfully validate a valid request" in {
        val userID                                       = arbitrarySample[UserID]
        val organizationManagementOrganizationPutRequest =
          arbitrarySample[OrganizationManagementOrganizationPutRequest]

        organizationManagementOrganizationPutRequest.usersArchive shouldNot contain(userID)

        validator
          .validatedOrganizationManagementOrganizationPutRequest(
            organizationManagementOrganizationPutRequest
              .transformInto[smithy.OrganizationManagementOrganizationPutRequest],
            userID,
          )
          .zioValue shouldBe organizationManagementOrganizationPutRequest
      }

      "successfully keep every field left out, with no role change and no removal" in {
        val userID = arbitrarySample[UserID]

        validator
          .validatedOrganizationManagementOrganizationPutRequest(
            smithy.OrganizationManagementOrganizationPutRequest(),
            userID,
          )
          .zioValue shouldBe OrganizationManagementOrganizationPutRequest(
          name = None,
          slug = None,
          tagline = None,
          emails = None,
          phoneNumbers = None,
          addresses = None,
          registrationNumber = None,
          taxID = None,
          vatID = None,
          usersUpdate = Nil,
          usersArchive = Nil,
        )
      }

      "successfully clear the tagline, registration number, tax ID and VAT ID sent as null and the lists sent empty" in {
        val userID = arbitrarySample[UserID]

        validator
          .validatedOrganizationManagementOrganizationPutRequest(
            smithy.OrganizationManagementOrganizationPutRequest(
              tagline = Some(Nullable.Null),
              emails = Some(Nil),
              phoneNumbers = Some(Nil),
              addresses = Some(Nil),
              registrationNumber = Some(Nullable.Null),
              taxID = Some(Nullable.Null),
              vatID = Some(Nullable.Null),
            ),
            userID,
          )
          .zioValue shouldBe OrganizationManagementOrganizationPutRequest(
          name = None,
          slug = None,
          tagline = Some(None),
          emails = Some(Nil),
          phoneNumbers = Some(Nil),
          addresses = Some(Nil),
          registrationNumber = Some(None),
          taxID = Some(None),
          vatID = Some(None),
          usersUpdate = Nil,
          usersArchive = Nil,
        )
      }

      "successfully accept a user named in both the role list and the removal list" in {
        val userID                 = arbitrarySample[UserID]
        val organizationUserUpdate = arbitrarySample[OrganizationUserUpdate]

        organizationUserUpdate.userID shouldNot equal(userID)

        validator
          .validatedOrganizationManagementOrganizationPutRequest(
            smithy.OrganizationManagementOrganizationPutRequest(
              usersUpdate = List(organizationUserUpdate.transformInto[smithy.OrganizationUserUpdate]),
              usersArchive = List(organizationUserUpdate.userID.value),
            ),
            userID,
          )
          .zioValue shouldBe OrganizationManagementOrganizationPutRequest(
          name = None,
          slug = None,
          tagline = None,
          emails = None,
          phoneNumbers = None,
          addresses = None,
          registrationNumber = None,
          taxID = None,
          vatID = None,
          usersUpdate = List(organizationUserUpdate),
          usersArchive = List(organizationUserUpdate.userID),
        )
      }

      "fail with a ValidationError when a new role is Owner" in {
        val userID                 = arbitrarySample[UserID]
        val organizationUserUpdate = arbitrarySample[OrganizationUserUpdate]

        validator
          .validatedOrganizationManagementOrganizationPutRequest(
            smithy.OrganizationManagementOrganizationPutRequest(
              usersUpdate = List(
                smithy.OrganizationUserUpdate(organizationUserUpdate.userID.value, smithy.OrganizationUserRole.Owner)
              )
            ),
            userID,
          )
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          invalidFields = List(InvalidFieldError("userRole", userRoleOwnerError, List("Owner"), index = 0))
        )
      }

      "fail with a ValidationError when a user is named twice in the role list" in {
        val userID                  = arbitrarySample[UserID]
        val organizationUserUpdate1 = arbitrarySample[OrganizationUserUpdate]
        val organizationUserUpdate2 =
          arbitrarySample[OrganizationUserUpdate].copy(userID = organizationUserUpdate1.userID)

        validator
          .validatedOrganizationManagementOrganizationPutRequest(
            smithy.OrganizationManagementOrganizationPutRequest(
              usersUpdate = List(organizationUserUpdate1, organizationUserUpdate2)
                .map(_.transformInto[smithy.OrganizationUserUpdate])
            ),
            userID,
          )
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          invalidFields = List(
            InvalidFieldError(
              "userID",
              userIDRepeatedError,
              List(organizationUserUpdate1.userID.value.toString),
              index = 1,
            )
          )
        )
      }

      "fail with a ValidationError when a user is named twice in the removal list" in {
        val userID        = arbitrarySample[UserID]
        val userIDArchive = arbitrarySample[UserID]

        userIDArchive shouldNot equal(userID)

        validator
          .validatedOrganizationManagementOrganizationPutRequest(
            smithy.OrganizationManagementOrganizationPutRequest(
              usersArchive = List(userIDArchive.value, userIDArchive.value)
            ),
            userID,
          )
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          invalidFields = List(
            InvalidFieldError("usersArchive", userIDRepeatedError, List(userIDArchive.value.toString), index = 1)
          )
        )
      }

      "fail with a ValidationError when the removal list names the requesting user" in {
        val userID = arbitrarySample[UserID]

        validator
          .validatedOrganizationManagementOrganizationPutRequest(
            smithy.OrganizationManagementOrganizationPutRequest(usersArchive = List(userID.value)),
            userID,
          )
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          invalidFields = List(InvalidFieldError("usersArchive", userIDSelfArchiveError, List(userID.value.toString)))
        )
      }

      "accumulate every field error together with the role and removal errors" in {
        val userID                  = arbitrarySample[UserID]
        val organizationUserUpdate1 = arbitrarySample[OrganizationUserUpdate]
        val organizationUserUpdate2 = arbitrarySample[OrganizationUserUpdate]
        val userIDArchive           = arbitrarySample[UserID]

        organizationUserUpdate1.userID shouldNot equal(organizationUserUpdate2.userID)
        userIDArchive shouldNot equal(userID)

        validator
          .validatedOrganizationManagementOrganizationPutRequest(
            smithy.OrganizationManagementOrganizationPutRequest(
              name = Some(""),
              emails = Some(List(smithy.OrganizationEmailEntry(email = "invalid-email", isDefault = true))),
              vatID = Some(Nullable.Value("")),
              usersUpdate = List(
                organizationUserUpdate1.transformInto[smithy.OrganizationUserUpdate],
                smithy.OrganizationUserUpdate(organizationUserUpdate2.userID.value, smithy.OrganizationUserRole.Owner),
                organizationUserUpdate1.transformInto[smithy.OrganizationUserUpdate],
              ),
              usersArchive = List(userID.value, userIDArchive.value, userIDArchive.value),
            ),
            userID,
          )
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          invalidFields = List(
            InvalidFieldError("name", nonEmptyTrimmedError, List("")),
            emailFormatError("invalid-email", index = 0),
            InvalidFieldError("vatID", nonEmptyTrimmedError, List("")),
            InvalidFieldError("userRole", userRoleOwnerError, List("Owner"), index = 1),
            InvalidFieldError(
              "userID",
              userIDRepeatedError,
              List(organizationUserUpdate1.userID.value.toString),
              index = 2,
            ),
            InvalidFieldError("usersArchive", userIDSelfArchiveError, List(userID.value.toString), index = 0),
            InvalidFieldError("usersArchive", userIDRepeatedError, List(userIDArchive.value.toString), index = 2),
          )
        )
      }
    }

    "validatedOrganizationManagementOrganizationUniquenessGetRequest" should {
      "successfully validate a valid slug" in {
        val organizationID                                         = arbitrarySample[OrganizationID]
        val organizationManagementOrganizationUniquenessGetRequest =
          arbitrarySample[OrganizationManagementOrganizationUniquenessGetRequest]

        validator
          .validatedOrganizationManagementOrganizationUniquenessGetRequest(
            smithy.OrganizationManagementOrganizationUniquenessGetInput(
              organizationID = organizationID.value,
              slug = Some(organizationManagementOrganizationUniquenessGetRequest.slug.value),
            )
          )
          .zioValue shouldBe organizationManagementOrganizationUniquenessGetRequest
      }

      "fail with a ValidationError when the slug is missing" in {
        val organizationID = arbitrarySample[OrganizationID]

        validator
          .validatedOrganizationManagementOrganizationUniquenessGetRequest(
            smithy.OrganizationManagementOrganizationUniquenessGetInput(organizationID = organizationID.value)
          )
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          invalidFields = List(InvalidFieldError("slug", slugRequiredError, List()))
        )
      }

      "fail with a ValidationError when the slug has the wrong shape" in {
        val organizationID = arbitrarySample[OrganizationID]

        validator
          .validatedOrganizationManagementOrganizationUniquenessGetRequest(
            smithy.OrganizationManagementOrganizationUniquenessGetInput(
              organizationID = organizationID.value,
              slug = Some(organizationSlugInvalid),
            )
          )
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          invalidFields = List(InvalidFieldError("slug", organizationSlugInvalidError, List(organizationSlugInvalid)))
        )
      }
    }

    "validatedOrganizationManagementPublicOrganizationUniquenessGetRequest" should {
      "successfully validate a valid slug" in {
        val organizationManagementPublicOrganizationUniquenessGetRequest =
          arbitrarySample[OrganizationManagementPublicOrganizationUniquenessGetRequest]

        validator
          .validatedOrganizationManagementPublicOrganizationUniquenessGetRequest(
            smithy.OrganizationManagementPublicOrganizationUniquenessGetInput(
              slug = Some(organizationManagementPublicOrganizationUniquenessGetRequest.slug.value)
            )
          )
          .zioValue shouldBe organizationManagementPublicOrganizationUniquenessGetRequest
      }

      "fail with a ValidationError when the slug is missing" in {
        validator
          .validatedOrganizationManagementPublicOrganizationUniquenessGetRequest(
            smithy.OrganizationManagementPublicOrganizationUniquenessGetInput()
          )
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          invalidFields = List(InvalidFieldError("slug", slugRequiredError, List()))
        )
      }

      "fail with a ValidationError when the slug has the wrong shape" in {
        validator
          .validatedOrganizationManagementPublicOrganizationUniquenessGetRequest(
            smithy.OrganizationManagementPublicOrganizationUniquenessGetInput(slug = Some(organizationSlugInvalid))
          )
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          invalidFields = List(InvalidFieldError("slug", organizationSlugInvalidError, List(organizationSlugInvalid)))
        )
      }
    }
  }
}
