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
              InvalidFieldError("fullName", nonEmptyTrimmedError, List(""))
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
                "phoneCountryCode",
                "PhoneRegion is not supported, phoneCountryCode: [+123], phoneNationalNumber: [12345678], supportedPhoneRegions: [CY,GB], error: [None]",
                List("+123"),
              ),
              InvalidFieldError(
                "phoneNationalNumber",
                "PhoneNationalNumber could not be validated due to phone region is not supported, phoneCountryCode: [+123], phoneNationalNumber: [12345678], supportedPhoneRegions: [CY,GB], error: [None]",
                List("12345678"),
              ),
            )
          )
        } yield ()
      }
    }

    "validatedUserManagementUserPhoneNumberConfirmPutRequest" should {
      "successfully validate a valid phone number change confirm request" in withContext { context =>
        import context.*

        for {
          userManagementUserPhoneNumberConfirmPutRequest =
            arbitrarySample[UserManagementUserPhoneNumberConfirmPutRequest]

          userManagementUserPhoneNumberConfirmPutRequestValidated <- userManagementRequestValidator
            .validatedUserManagementUserPhoneNumberConfirmPutRequest(
              userManagementUserPhoneNumberConfirmPutRequest
                .transformInto[smithy.UserManagementUserPhoneNumberConfirmPutRequest]
            )

          _ = userManagementUserPhoneNumberConfirmPutRequestValidated shouldBe
            userManagementUserPhoneNumberConfirmPutRequest
        } yield ()
      }

      "fail with a ValidationError when the OTP is invalid" in withContext { context =>
        import context.*

        for {
          userManagementUserPhoneNumberConfirmPutRequestSmithy =
            arbitrarySample[smithy.UserManagementUserPhoneNumberConfirmPutRequest].copy(otp = "invalid-otp")

          validatedUserManagementUserPhoneNumberConfirmPutRequestResult <- userManagementRequestValidator
            .validatedUserManagementUserPhoneNumberConfirmPutRequest(
              userManagementUserPhoneNumberConfirmPutRequestSmithy
            )
            .either
          serviceError = validatedUserManagementUserPhoneNumberConfirmPutRequestResult.left.value

          _ = serviceError shouldBe ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError("otp", "Should match ^[A-Z0-9]{6}$", List("invalid-otp"))
            )
          )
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
