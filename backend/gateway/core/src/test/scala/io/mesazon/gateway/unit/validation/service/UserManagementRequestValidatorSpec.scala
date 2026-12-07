package io.mesazon.gateway.unit.validation.service

import io.mesazon.domain.gateway.*
import io.mesazon.domain.gateway.ServiceError.BadRequestError.InvalidFieldError
import io.mesazon.gateway.config.PhoneNumberValidatorConfig
import io.mesazon.gateway.smithy
import io.mesazon.gateway.utils.*
import io.mesazon.gateway.validation.domain.*
import io.mesazon.gateway.validation.service.*
import io.mesazon.testkit.base.*
import io.scalaland.chimney.dsl.*
import zio.*

class UserManagementRequestValidatorSpec extends ZWordSpecBase, UserManagementSmithyArbitraries {

  private val passwordError =
    "Should match ^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[@$!%#*^,?)(&._-])[A-Za-z\\d@$!%#*^,?)(&._-]{8,72}$"

  private val nonEmptyTrimmedError =
    "Should not have leading or trailing whitespaces & Should have a minimum length of 1 & Should have a maximum length of 255"

  "UserManagementRequestValidator" when {
    "validatedUserManagementUserPutRequest" should {
      "successfully validate a valid user put request" in withContext { context =>
        import context.*

        for {
          userManagementUserPutRequest = arbitrarySample[UserManagementUserPutRequest]

          userManagementUserPutRequestValidated <- userManagementRequestValidator
            .validatedUserManagementUserPutRequest(
              userManagementUserPutRequest.transformInto[smithy.UserManagementUserPutRequest]
            )

          _ = userManagementUserPutRequestValidated shouldBe userManagementUserPutRequest
        } yield ()
      }

      "fail with a ValidationError when the full name is invalid" in withContext { context =>
        import context.*

        for {
          userManagementUserPutRequestSmithy = smithy.UserManagementUserPutRequest(fullName = "")

          validatedUserManagementUserPutRequestResult <- userManagementRequestValidator
            .validatedUserManagementUserPutRequest(userManagementUserPutRequestSmithy)
            .either
          serviceError = validatedUserManagementUserPutRequestResult.left.value

          _ = serviceError shouldBe ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError(FieldInfo("/fullName"), nonEmptyTrimmedError, List(""))
            )
          )
        } yield ()
      }
    }

    "validatedUserManagementUserPhoneNumberPutRequest" should {
      "successfully validate a valid phone number change request" in withContext { context =>
        import context.*

        for {
          userManagementUserPhoneNumberPutRequest = arbitrarySample[UserManagementUserPhoneNumberPutRequest]

          userManagementUserPhoneNumberPutRequestValidated <- userManagementRequestValidator
            .validatedUserManagementUserPhoneNumberPutRequest(
              userManagementUserPhoneNumberPutRequest
                .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            )

          _ = userManagementUserPhoneNumberPutRequestValidated shouldBe
            userManagementUserPhoneNumberPutRequest
        } yield ()
      }

      "fail with a ValidationError accumulating every phone number field error" in withContext { context =>
        import context.*

        for {
          userManagementUserPhoneNumberPutRequestSmithy = smithy.UserManagementUserPhoneNumberPutRequest(
            phoneNumber = smithy.PhoneNumberRequest(phoneCountryCode = "+123", phoneNationalNumber = "12345678")
          )

          validatedUserManagementUserPhoneNumberPutRequestResult <- userManagementRequestValidator
            .validatedUserManagementUserPhoneNumberPutRequest(userManagementUserPhoneNumberPutRequestSmithy)
            .either
          serviceError = validatedUserManagementUserPhoneNumberPutRequestResult.left.value

          _ = serviceError shouldBe ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError(
                FieldInfo("/phoneNumber/phoneCountryCode"),
                "PhoneRegion is not supported, phoneCountryCode: [+123], phoneNationalNumber: [12345678], supportedPhoneRegions: [CY,GB], error: [None]",
                List("+123"),
              ),
              InvalidFieldError(
                FieldInfo("/phoneNumber/phoneNationalNumber"),
                "PhoneNationalNumber could not be validated due to phone region is not supported, phoneCountryCode: [+123], phoneNationalNumber: [12345678], supportedPhoneRegions: [CY,GB], error: [None]",
                List("12345678"),
              ),
            )
          )
        } yield ()
      }
    }

    "validatedUserManagementUserPhoneNumberVerifyPutRequest" should {
      "successfully validate a valid phone number verify request" in withContext { context =>
        import context.*

        for {
          userManagementUserPhoneNumberVerifyPutRequest =
            arbitrarySample[UserManagementUserPhoneNumberVerifyPutRequest]

          userManagementUserPhoneNumberVerifyPutRequestValidated <- userManagementRequestValidator
            .validatedUserManagementUserPhoneNumberVerifyPutRequest(
              userManagementUserPhoneNumberVerifyPutRequest
                .transformInto[smithy.UserManagementUserPhoneNumberVerifyPutRequest]
            )

          _ = userManagementUserPhoneNumberVerifyPutRequestValidated shouldBe
            userManagementUserPhoneNumberVerifyPutRequest
        } yield ()
      }

      "fail with a ValidationError when the OTP is invalid" in withContext { context =>
        import context.*

        for {
          userManagementUserPhoneNumberVerifyPutRequestSmithy =
            arbitrarySample[smithy.UserManagementUserPhoneNumberVerifyPutRequest].copy(otp = "invalid-otp")

          validatedUserManagementUserPhoneNumberVerifyPutRequestResult <- userManagementRequestValidator
            .validatedUserManagementUserPhoneNumberVerifyPutRequest(
              userManagementUserPhoneNumberVerifyPutRequestSmithy
            )
            .either
          serviceError = validatedUserManagementUserPhoneNumberVerifyPutRequestResult.left.value

          _ = serviceError shouldBe ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError(FieldInfo("/otp"), "Should match ^[A-Z0-9]{6}$", List("<redacted>"))
            )
          )
          _ = serviceError.message should not include "invalid-otp"
        } yield ()
      }
    }

    "validatedUserManagementUserArchiveVerifyPutRequest" should {
      "successfully validate a valid archive verify request" in withContext { context =>
        import context.*

        for {
          userManagementUserPhoneNumberVerifyPutRequest =
            arbitrarySample[UserManagementUserArchiveVerifyPutRequest]

          userManagementUserPhoneNumberVerifyPutRequestValidated <- userManagementRequestValidator
            .validatedUserManagementUserArchiveVerifyPutRequest(
              userManagementUserPhoneNumberVerifyPutRequest
                .transformInto[smithy.UserManagementUserArchiveVerifyPutRequest]
            )

          _ = userManagementUserPhoneNumberVerifyPutRequestValidated shouldBe
            userManagementUserPhoneNumberVerifyPutRequest
        } yield ()
      }

      "fail with a ValidationError when the OTP is invalid" in withContext { context =>
        import context.*

        for {
          userManagementUserPhoneNumberVerifyPutRequestSmithy =
            arbitrarySample[smithy.UserManagementUserArchiveVerifyPutRequest].copy(otp = "invalid-otp")

          validatedUserManagementUserArchiveVerifyPutRequestResult <- userManagementRequestValidator
            .validatedUserManagementUserArchiveVerifyPutRequest(
              userManagementUserPhoneNumberVerifyPutRequestSmithy
            )
            .either
          serviceError = validatedUserManagementUserArchiveVerifyPutRequestResult.left.value

          _ = serviceError shouldBe ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError(FieldInfo("/otp"), "Should match ^[A-Z0-9]{6}$", List("<redacted>"))
            )
          )
          _ = serviceError.message should not include "invalid-otp"
        } yield ()
      }
    }

    "validatedUserManagementUserPasswordPutRequest" should {
      "successfully validate a valid password change request" in withContext { context =>
        import context.*

        for {
          userManagementUserPasswordPutRequest = arbitrarySample[UserManagementUserPasswordPutRequest]

          userManagementUserPasswordPutRequestValidated <- userManagementRequestValidator
            .validatedUserManagementUserPasswordPutRequest(
              userManagementUserPasswordPutRequest.transformInto[smithy.UserManagementUserPasswordPutRequest]
            )

          _ = userManagementUserPasswordPutRequestValidated shouldBe userManagementUserPasswordPutRequest
        } yield ()
      }

      "fail with a ValidationError accumulating the old and new password errors, redacting both values" in withContext {
        context =>
          import context.*

          for {
            userManagementUserPasswordPutRequestSmithy = smithy.UserManagementUserPasswordPutRequest(
              passwordOld = "old-short",
              passwordNew = "new-short",
            )

            validatedUserManagementUserPasswordPutRequestResult <- userManagementRequestValidator
              .validatedUserManagementUserPasswordPutRequest(userManagementUserPasswordPutRequestSmithy)
              .either
            serviceError = validatedUserManagementUserPasswordPutRequestResult.left.value

            _ = serviceError shouldBe ServiceError.BadRequestError.ValidationError(
              invalidFields = List(
                InvalidFieldError(FieldInfo("/passwordOld"), passwordError, List("<redacted>")),
                InvalidFieldError(FieldInfo("/passwordNew"), passwordError, List("<redacted>")),
              )
            )
            _ = serviceError.message should not include "old-short"
            _ = serviceError.message should not include "new-short"
          } yield ()
      }
    }
  }

  private final case class Context(
      userManagementRequestValidator: UserManagementRequestValidator
  )

  private def withContext[A](f: Context => Task[A]): A =
    ZIO
      .serviceWithZIO[Context](f)
      .provide(
        ZLayer.fromFunction(Context.apply),
        UserManagementRequestValidator.live,
        PhoneNumberDomainValidator.live,
        PhoneNumberUtil.live,
        ZLayer.succeed(PhoneNumberValidatorConfig(supportedPhoneRegions = Set("CY", "GB"))),
      )
      .zioValue
}
