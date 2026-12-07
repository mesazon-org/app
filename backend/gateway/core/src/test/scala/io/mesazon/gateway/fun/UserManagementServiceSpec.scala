package io.mesazon.gateway.fun

import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.domain.gateway.ServiceError.BadRequestError.InvalidFieldError
import io.mesazon.gateway.clients.{EmailClient, TwilioClient}
import io.mesazon.gateway.config.*
import io.mesazon.gateway.repository.*
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.service.*
import io.mesazon.gateway.service.JwtService.{AccessJwt, RefreshJwt}
import io.mesazon.gateway.smithy
import io.mesazon.gateway.state.AuthState
import io.mesazon.gateway.utils.*
import io.mesazon.gateway.validation.domain.*
import io.mesazon.gateway.validation.service.*
import io.mesazon.testkit.base.ZWordSpecBase
import io.scalaland.chimney.dsl.*
import zio.*

import java.time.Instant
import java.time.temporal.ChronoUnit

class UserManagementServiceSpec
    extends ZWordSpecBase,
      UserManagementSmithyArbitraries,
      RepositoryArbitraries,
      TokenArbitraries {

  "UserManagementService" when {
    "userManagementUserGet" should {
      "successfully return the user's full name, email and current phone number" in withContext { context =>
        import context.*

        for {
          authedUser     = arbitrarySample[AuthedUser]
          fullName       = arbitrarySample[FullName]
          phoneNumber    = arbitrarySample[PhoneNumber]
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(
            userID = authedUser.userID,
            fullName = Some(fullName),
            phoneNumber = Some(phoneNumber),
            onboardStage = OnboardStage.PhoneVerified,
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userManagementRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(Some(userDetailsRow))
              .once(),
          )

          userManagementUserGetResponse <- userManagementService.userManagementUserGet()

          _ = userManagementUserGetResponse shouldBe smithy.UserManagementUserGetResponse(
            fullName = fullName.value,
            email = userDetailsRow.email.value,
            phoneNumber = smithy.PhoneNumberRequest(
              phoneNationalNumber = phoneNumber.phoneNationalNumber.value,
              phoneCountryCode = phoneNumber.phoneCountryCode.value,
            ),
          )
        } yield ()
      }

      "fail with an UnexpectedError when the user details do not exist" in withContext { context =>
        import context.*

        for {
          authedUser = arbitrarySample[AuthedUser]

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userManagementRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(None)
              .once(),
          )

          userManagementUserGetResult <- userManagementService.userManagementUserGet().either
          serviceError = userManagementUserGetResult.left.value

          _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
            s"User details not found for userID: [${authedUser.userID}] or the user is archived"
          )
        } yield ()
      }

      "fail with an UnexpectedError when the full name is missing" in withContext { context =>
        import context.*

        for {
          authedUser     = arbitrarySample[AuthedUser]
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(
            userID = authedUser.userID,
            fullName = None,
            phoneNumber = Some(arbitrarySample[PhoneNumber]),
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userManagementRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(Some(userDetailsRow))
              .once(),
          )

          userManagementUserGetResult <- userManagementService.userManagementUserGet().either
          serviceError = userManagementUserGetResult.left.value

          _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
            s"Full name not found for userID: [${authedUser.userID}]"
          )
        } yield ()
      }

      "fail with an UnexpectedError when the phone number is missing" in withContext { context =>
        import context.*

        for {
          authedUser     = arbitrarySample[AuthedUser]
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(
            userID = authedUser.userID,
            fullName = Some(arbitrarySample[FullName]),
            phoneNumber = None,
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userManagementRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(Some(userDetailsRow))
              .once(),
          )

          userManagementUserGetResult <- userManagementService.userManagementUserGet().either
          serviceError = userManagementUserGetResult.left.value

          _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
            s"Phone number not found for userID: [${authedUser.userID}]"
          )
        } yield ()
      }

      "fail with a RepositoryError when reading the user details fails" in withContext { context =>
        import context.*

        for {
          authedUser           = arbitrarySample[AuthedUser]
          serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
            "Failed to getUserDetails",
            new RuntimeException("database failure"),
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userManagementRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .failingZIO(serviceErrorExpected)
              .once(),
          )

          userManagementUserGetResult <- userManagementService.userManagementUserGet().either
          serviceError = userManagementUserGetResult.left.value

          _ = serviceError shouldBe serviceErrorExpected
        } yield ()
      }
    }

    "userManagementUserPut" should {
      "successfully change the full name, writing no onboard stage" in withContext { context =>
        import context.*

        for {
          authedUser                         = arbitrarySample[AuthedUser]
          userManagementUserPutRequest       = arbitrarySample[UserManagementUserPutRequest]
          userManagementUserPutRequestSmithy =
            userManagementUserPutRequest.transformInto[smithy.UserManagementUserPutRequest]

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userManagementRepositoryMock.updateUserDetailsOptional
              .expects(authedUser.userID, None, Some(userManagementUserPutRequest.fullName), None)
              .returnsZIOUnit
              .once(),
          )

          _ <- userManagementService.userManagementUserPut(userManagementUserPutRequestSmithy)
        } yield ()
      }

      "fail with a ValidationError when the full name is invalid, changing nothing" in withContext { context =>
        import context.*

        for {
          authedUser                         = arbitrarySample[AuthedUser]
          userManagementUserPutRequestSmithy = smithy.UserManagementUserPutRequest(fullName = " name ")

          _ = (() => authStateMock.get).expects().returningZIO(authedUser).once()

          userManagementUserPutResult <- userManagementService
            .userManagementUserPut(userManagementUserPutRequestSmithy)
            .either
          serviceError = userManagementUserPutResult.left.value

          _ = serviceError shouldBe ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError(
                FieldInfo("/fullName"),
                "Should not have leading or trailing whitespaces & Should have a minimum length of 1 & Should have a maximum length of 255",
                List(" name "),
              )
            )
          )
        } yield ()
      }

      "fail with a RepositoryError when updating the user details fails" in withContext { context =>
        import context.*

        for {
          authedUser                         = arbitrarySample[AuthedUser]
          userManagementUserPutRequest       = arbitrarySample[UserManagementUserPutRequest]
          userManagementUserPutRequestSmithy =
            userManagementUserPutRequest.transformInto[smithy.UserManagementUserPutRequest]
          serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
            "Failed to updateUserDetailsOptional",
            new RuntimeException("database failure"),
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userManagementRepositoryMock.updateUserDetailsOptional
              .expects(authedUser.userID, None, Some(userManagementUserPutRequest.fullName), None)
              .failingZIO(serviceErrorExpected)
              .once(),
          )

          userManagementUserPutResult <- userManagementService
            .userManagementUserPut(userManagementUserPutRequestSmithy)
            .either
          serviceError = userManagementUserPutResult.left.value

          _ = serviceError shouldBe serviceErrorExpected
        } yield ()
      }
    }

    "userManagementUserPhoneNumberPut" should {
      "successfully text a new passcode to the requested number and store the pending change when none is pending" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser     = arbitrarySample[AuthedUser]
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userManagementUserPhoneNumberPutRequest = UserManagementUserPhoneNumberPutRequest(phoneNumber =
              phoneNumberNew
            )
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberCurrent),
            )
            otp           = arbitrarySample[Otp]
            userOtpRowNew = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otp = otp,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(userManagementUserPhoneNumberPutRequest.phoneNumber)),
              expiresAt =
                ExpiresAt(instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)),
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(None)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeRequest)
                .returningZIO(
                  arbitrarySample[UserActionAttemptRow]
                    .copy(attempts = Attempts.assume(1), createdAt = CreatedAt(instantNow))
                )
                .once(),
              (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
              userManagementRepositoryMock.isUniqueUserPhoneNumber
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164)
                .returningZIO(true)
                .once(),
              twilioClientMock.sendOtpSms
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164, otp)
                .returnsZIOUnit
                .once(),
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returnsZIOUnit
                .once(),
              userOtpRepositoryMock.upsertUserOtp
                .expects(
                  authedUser.userID,
                  OtpType.PhoneNumberChange,
                  otp,
                  ExpiresAt(
                    instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)
                  ),
                  Some(UserOtpData.PhoneNumberChange(userManagementUserPhoneNumberPutRequest.phoneNumber)),
                )
                .returningZIO(userOtpRowNew)
                .once(),
            )

            userManagementUserPhoneNumberPutResponse <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)

            _ = userManagementUserPhoneNumberPutResponse shouldBe
              smithy.UserManagementUserPhoneNumberPutResponse(
                otpID = userOtpRowNew.otpID.value,
                otpExpiresInSeconds = userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds,
                otpResendInSeconds = userManagementConfig.otpPhoneNumberChangeResendAtOffset.toSeconds,
              )
          } yield ()
      }

      "successfully text the fourth passcode within 24 hours of the first counted request" in withContext { context =>
        import context.*

        for {
          instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser     = arbitrarySample[AuthedUser]
          phoneNumberNew = PhoneNumber(
            PhoneRegion.assume("GB"),
            PhoneCountryCode.assume("+44"),
            PhoneNationalNumber.assume("7734737752"),
            PhoneNumberE164.assume("+447734737752"),
          )
          userManagementUserPhoneNumberPutRequest = UserManagementUserPhoneNumberPutRequest(phoneNumber =
            phoneNumberNew
          )
          userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
            .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
          phoneNumberCurrent = PhoneNumber(
            PhoneRegion.assume("CY"),
            PhoneCountryCode.assume("+357"),
            PhoneNationalNumber.assume("99135215"),
            PhoneNumberE164.assume("+35799135215"),
          )
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(
            userID = authedUser.userID,
            phoneNumber = Some(phoneNumberCurrent),
          )
          otp           = arbitrarySample[Otp]
          userOtpRowNew = arbitrarySample[UserOtpRow].copy(
            userID = authedUser.userID,
            otp = otp,
            otpType = OtpType.PhoneNumberChange,
            data = Some(UserOtpData.PhoneNumberChange(userManagementUserPhoneNumberPutRequest.phoneNumber)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)),
          )
          userActionAttemptRowRequest = arbitrarySample[UserActionAttemptRow].copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberChangeRequest,
            attempts = Attempts.assume(userManagementConfig.phoneNumberChangeRequestMaxAttempts),
            createdAt = CreatedAt(instantNow.minusSeconds(60)),
            updatedAt = UpdatedAt(instantNow.minusSeconds(60)),
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userManagementRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(Some(userDetailsRow))
              .once(),
            userOtpRepositoryMock.getUserOtpByUserID
              .expects(authedUser.userID, OtpType.PhoneNumberChange)
              .returningZIO(None)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeRequest)
              .returningZIO(userActionAttemptRowRequest)
              .once(),
            (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
            userManagementRepositoryMock.isUniqueUserPhoneNumber
              .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164)
              .returningZIO(true)
              .once(),
            twilioClientMock.sendOtpSms
              .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164, otp)
              .returnsZIOUnit
              .once(),
            userActionAttemptRepositoryMock.deleteUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
              .returnsZIOUnit
              .once(),
            userOtpRepositoryMock.upsertUserOtp
              .expects(
                authedUser.userID,
                OtpType.PhoneNumberChange,
                otp,
                ExpiresAt(
                  instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)
                ),
                Some(UserOtpData.PhoneNumberChange(userManagementUserPhoneNumberPutRequest.phoneNumber)),
              )
              .returningZIO(userOtpRowNew)
              .once(),
          )

          userManagementUserPhoneNumberPutResponse <- userManagementService
            .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)

          _ = userManagementUserPhoneNumberPutResponse shouldBe
            smithy.UserManagementUserPhoneNumberPutResponse(
              otpID = userOtpRowNew.otpID.value,
              otpExpiresInSeconds = userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds,
              otpResendInSeconds = userManagementConfig.otpPhoneNumberChangeResendAtOffset.toSeconds,
            )
        } yield ()
      }

      "successfully start a new count and text a passcode once 24 hours have passed since the first counted request, at exactly the window's end" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser     = arbitrarySample[AuthedUser]
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userManagementUserPhoneNumberPutRequest = UserManagementUserPhoneNumberPutRequest(phoneNumber =
              phoneNumberNew
            )
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberCurrent),
            )
            otp           = arbitrarySample[Otp]
            userOtpRowNew = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otp = otp,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(userManagementUserPhoneNumberPutRequest.phoneNumber)),
              expiresAt =
                ExpiresAt(instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)),
            )
            userActionAttemptRowRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeRequest,
              attempts = Attempts.assume(userManagementConfig.phoneNumberChangeRequestMaxAttempts + 1),
              createdAt = CreatedAt(
                instantNow.minusSeconds(userManagementConfig.phoneNumberChangeRequestAttemptsWindow.toSeconds)
              ),
              updatedAt = UpdatedAt(
                instantNow.minusSeconds(userManagementConfig.phoneNumberChangeRequestAttemptsWindow.toSeconds)
              ),
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(None)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeRequest)
                .returningZIO(userActionAttemptRowRequest)
                .once(),
              userActionAttemptRepositoryMock.resetUserActionAttempt
                .expects(
                  userActionAttemptRowRequest.actionAttemptID,
                  authedUser.userID,
                  ActionAttemptType.PhoneNumberChangeRequest,
                )
                .returningZIO(
                  arbitrarySample[UserActionAttemptRow]
                    .copy(attempts = Attempts.assume(1), createdAt = CreatedAt(instantNow))
                )
                .once(),
              (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
              userManagementRepositoryMock.isUniqueUserPhoneNumber
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164)
                .returningZIO(true)
                .once(),
              twilioClientMock.sendOtpSms
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164, otp)
                .returnsZIOUnit
                .once(),
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returnsZIOUnit
                .once(),
              userOtpRepositoryMock.upsertUserOtp
                .expects(
                  authedUser.userID,
                  OtpType.PhoneNumberChange,
                  otp,
                  ExpiresAt(
                    instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)
                  ),
                  Some(UserOtpData.PhoneNumberChange(userManagementUserPhoneNumberPutRequest.phoneNumber)),
                )
                .returningZIO(userOtpRowNew)
                .once(),
            )

            userManagementUserPhoneNumberPutResponse <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)

            _ = userManagementUserPhoneNumberPutResponse shouldBe
              smithy.UserManagementUserPhoneNumberPutResponse(
                otpID = userOtpRowNew.otpID.value,
                otpExpiresInSeconds = userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds,
                otpResendInSeconds = userManagementConfig.otpPhoneNumberChangeResendAtOffset.toSeconds,
              )
          } yield ()
      }

      "successfully text a new passcode and replace the pending change once the resend timer has run out, at exactly its end" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser     = arbitrarySample[AuthedUser]
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userManagementUserPhoneNumberPutRequest = UserManagementUserPhoneNumberPutRequest(phoneNumber =
              phoneNumberNew
            )
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberCurrent),
            )
            createdAtPending =
              instantNow.minusSeconds(userManagementConfig.otpPhoneNumberChangeResendAtOffset.toSeconds)
            userOtpRowPending = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(arbitrarySample[PhoneNumber])),
              createdAt = CreatedAt(createdAtPending),
              updatedAt = UpdatedAt(createdAtPending),
              expiresAt = ExpiresAt(
                createdAtPending.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)
              ),
            )
            otp           = arbitrarySample[Otp]
            userOtpRowNew = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otp = otp,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(userManagementUserPhoneNumberPutRequest.phoneNumber)),
              expiresAt =
                ExpiresAt(instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)),
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(Some(userOtpRowPending))
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeRequest)
                .returningZIO(
                  arbitrarySample[UserActionAttemptRow]
                    .copy(attempts = Attempts.assume(1), createdAt = CreatedAt(instantNow))
                )
                .once(),
              (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
              userManagementRepositoryMock.isUniqueUserPhoneNumber
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164)
                .returningZIO(true)
                .once(),
              twilioClientMock.sendOtpSms
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164, otp)
                .returnsZIOUnit
                .once(),
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returnsZIOUnit
                .once(),
              userOtpRepositoryMock.upsertUserOtp
                .expects(
                  authedUser.userID,
                  OtpType.PhoneNumberChange,
                  otp,
                  ExpiresAt(
                    instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)
                  ),
                  Some(UserOtpData.PhoneNumberChange(userManagementUserPhoneNumberPutRequest.phoneNumber)),
                )
                .returningZIO(userOtpRowNew)
                .once(),
            )

            userManagementUserPhoneNumberPutResponse <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)

            _ = userManagementUserPhoneNumberPutResponse shouldBe
              smithy.UserManagementUserPhoneNumberPutResponse(
                otpID = userOtpRowNew.otpID.value,
                otpExpiresInSeconds = userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds,
                otpResendInSeconds = userManagementConfig.otpPhoneNumberChangeResendAtOffset.toSeconds,
              )
          } yield ()
      }

      "successfully text a new passcode and replace the pending change before the resend timer runs out when its passcode is nearly expired, with exactly the expiry margin left" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser     = arbitrarySample[AuthedUser]
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userManagementUserPhoneNumberPutRequest = UserManagementUserPhoneNumberPutRequest(phoneNumber =
              phoneNumberNew
            )
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberCurrent),
            )
            otpResendElapsedSeconds <- Random.nextIntBetween(
              1,
              userManagementConfig.otpPhoneNumberChangeResendAtOffset.toSeconds.toInt,
            )
            createdAtPending  = instantNow.minusSeconds(otpResendElapsedSeconds.toLong)
            userOtpRowPending = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(arbitrarySample[PhoneNumber])),
              createdAt = CreatedAt(createdAtPending),
              updatedAt = UpdatedAt(createdAtPending),
              expiresAt =
                ExpiresAt(instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiryMargin.toSeconds)),
            )
            otp           = arbitrarySample[Otp]
            userOtpRowNew = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otp = otp,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(userManagementUserPhoneNumberPutRequest.phoneNumber)),
              expiresAt =
                ExpiresAt(instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)),
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(Some(userOtpRowPending))
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeRequest)
                .returningZIO(
                  arbitrarySample[UserActionAttemptRow]
                    .copy(attempts = Attempts.assume(1), createdAt = CreatedAt(instantNow))
                )
                .once(),
              (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
              userManagementRepositoryMock.isUniqueUserPhoneNumber
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164)
                .returningZIO(true)
                .once(),
              twilioClientMock.sendOtpSms
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164, otp)
                .returnsZIOUnit
                .once(),
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returnsZIOUnit
                .once(),
              userOtpRepositoryMock.upsertUserOtp
                .expects(
                  authedUser.userID,
                  OtpType.PhoneNumberChange,
                  otp,
                  ExpiresAt(
                    instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)
                  ),
                  Some(UserOtpData.PhoneNumberChange(userManagementUserPhoneNumberPutRequest.phoneNumber)),
                )
                .returningZIO(userOtpRowNew)
                .once(),
            )

            userManagementUserPhoneNumberPutResponse <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)

            _ = userManagementUserPhoneNumberPutResponse shouldBe
              smithy.UserManagementUserPhoneNumberPutResponse(
                otpID = userOtpRowNew.otpID.value,
                otpExpiresInSeconds = userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds,
                otpResendInSeconds = userManagementConfig.otpPhoneNumberChangeResendAtOffset.toSeconds,
              )
          } yield ()
      }

      "successfully text a new passcode and replace the pending change when its passcode has expired" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser     = arbitrarySample[AuthedUser]
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userManagementUserPhoneNumberPutRequest = UserManagementUserPhoneNumberPutRequest(phoneNumber =
              phoneNumberNew
            )
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberCurrent),
            )
            userOtpRowPending = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(arbitrarySample[PhoneNumber])),
              createdAt = CreatedAt(
                instantNow.minusSeconds(1 + userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)
              ),
              updatedAt = UpdatedAt(
                instantNow.minusSeconds(1 + userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)
              ),
              expiresAt = ExpiresAt(instantNow.minusSeconds(1)),
            )
            otp           = arbitrarySample[Otp]
            userOtpRowNew = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otp = otp,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(userManagementUserPhoneNumberPutRequest.phoneNumber)),
              expiresAt =
                ExpiresAt(instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)),
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(Some(userOtpRowPending))
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeRequest)
                .returningZIO(
                  arbitrarySample[UserActionAttemptRow]
                    .copy(attempts = Attempts.assume(1), createdAt = CreatedAt(instantNow))
                )
                .once(),
              (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
              userManagementRepositoryMock.isUniqueUserPhoneNumber
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164)
                .returningZIO(true)
                .once(),
              twilioClientMock.sendOtpSms
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164, otp)
                .returnsZIOUnit
                .once(),
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returnsZIOUnit
                .once(),
              userOtpRepositoryMock.upsertUserOtp
                .expects(
                  authedUser.userID,
                  OtpType.PhoneNumberChange,
                  otp,
                  ExpiresAt(
                    instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)
                  ),
                  Some(UserOtpData.PhoneNumberChange(userManagementUserPhoneNumberPutRequest.phoneNumber)),
                )
                .returningZIO(userOtpRowNew)
                .once(),
            )

            userManagementUserPhoneNumberPutResponse <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)

            _ = userManagementUserPhoneNumberPutResponse shouldBe
              smithy.UserManagementUserPhoneNumberPutResponse(
                otpID = userOtpRowNew.otpID.value,
                otpExpiresInSeconds = userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds,
                otpResendInSeconds = userManagementConfig.otpPhoneNumberChangeResendAtOffset.toSeconds,
              )
          } yield ()
      }

      "successfully text a new passcode after the text fails and is retried" in withContext { context =>
        import context.*

        for {
          instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser     = arbitrarySample[AuthedUser]
          phoneNumberNew = PhoneNumber(
            PhoneRegion.assume("GB"),
            PhoneCountryCode.assume("+44"),
            PhoneNationalNumber.assume("7734737752"),
            PhoneNumberE164.assume("+447734737752"),
          )
          userManagementUserPhoneNumberPutRequest = UserManagementUserPhoneNumberPutRequest(phoneNumber =
            phoneNumberNew
          )
          userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
            .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
          phoneNumberCurrent = PhoneNumber(
            PhoneRegion.assume("CY"),
            PhoneCountryCode.assume("+357"),
            PhoneNationalNumber.assume("99135215"),
            PhoneNumberE164.assume("+35799135215"),
          )
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(
            userID = authedUser.userID,
            phoneNumber = Some(phoneNumberCurrent),
          )
          otp           = arbitrarySample[Otp]
          userOtpRowNew = arbitrarySample[UserOtpRow].copy(
            userID = authedUser.userID,
            otp = otp,
            otpType = OtpType.PhoneNumberChange,
            data = Some(UserOtpData.PhoneNumberChange(userManagementUserPhoneNumberPutRequest.phoneNumber)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)),
          )

          sendOtpSmsCounter <- counterRef

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userManagementRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(Some(userDetailsRow))
              .once(),
            userOtpRepositoryMock.getUserOtpByUserID
              .expects(authedUser.userID, OtpType.PhoneNumberChange)
              .returningZIO(None)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeRequest)
              .returningZIO(
                arbitrarySample[UserActionAttemptRow]
                  .copy(attempts = Attempts.assume(1), createdAt = CreatedAt(instantNow))
              )
              .once(),
            (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
            userManagementRepositoryMock.isUniqueUserPhoneNumber
              .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164)
              .returningZIO(true)
              .once(),
            twilioClientMock.sendOtpSms
              .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164, otp)
              .returns(
                sendOtpSmsCounter.incrementAndGet.flatMap(sendOtpSmsCount =>
                  ZIO
                    .when(sendOtpSmsCount <= userManagementConfig.sendPhoneNumberChangeOtpMaxRetries)(
                      ZIO.fail(ServiceError.InternalServerError.UnexpectedError("Failed to send sms"))
                    )
                    .unit
                )
              )
              .once(),
            userActionAttemptRepositoryMock.deleteUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
              .returnsZIOUnit
              .once(),
            userOtpRepositoryMock.upsertUserOtp
              .expects(
                authedUser.userID,
                OtpType.PhoneNumberChange,
                otp,
                ExpiresAt(instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)),
                Some(UserOtpData.PhoneNumberChange(userManagementUserPhoneNumberPutRequest.phoneNumber)),
              )
              .returningZIO(userOtpRowNew)
              .once(),
          )

          userManagementUserPhoneNumberPutResponse <- userManagementService
            .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)

          _ = userManagementUserPhoneNumberPutResponse shouldBe
            smithy.UserManagementUserPhoneNumberPutResponse(
              otpID = userOtpRowNew.otpID.value,
              otpExpiresInSeconds = userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds,
              otpResendInSeconds = userManagementConfig.otpPhoneNumberChangeResendAtOffset.toSeconds,
            )

          sendOtpSmsCount <- sendOtpSmsCounter.get

          _ = sendOtpSmsCount shouldBe userManagementConfig.sendPhoneNumberChangeOtpMaxRetries + 1
        } yield ()
      }

      "successfully store the pending change without texting the passcode in dev mode" in withDevContext { context =>
        import context.*

        for {
          instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser     = arbitrarySample[AuthedUser]
          phoneNumberNew = PhoneNumber(
            PhoneRegion.assume("GB"),
            PhoneCountryCode.assume("+44"),
            PhoneNationalNumber.assume("7734737752"),
            PhoneNumberE164.assume("+447734737752"),
          )
          userManagementUserPhoneNumberPutRequest = UserManagementUserPhoneNumberPutRequest(phoneNumber =
            phoneNumberNew
          )
          userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
            .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
          phoneNumberCurrent = PhoneNumber(
            PhoneRegion.assume("CY"),
            PhoneCountryCode.assume("+357"),
            PhoneNationalNumber.assume("99135215"),
            PhoneNumberE164.assume("+35799135215"),
          )
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(
            userID = authedUser.userID,
            phoneNumber = Some(phoneNumberCurrent),
          )
          otp           = arbitrarySample[Otp]
          userOtpRowNew = arbitrarySample[UserOtpRow].copy(
            userID = authedUser.userID,
            otp = otp,
            otpType = OtpType.PhoneNumberChange,
            data = Some(UserOtpData.PhoneNumberChange(userManagementUserPhoneNumberPutRequest.phoneNumber)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)),
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userManagementRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(Some(userDetailsRow))
              .once(),
            userOtpRepositoryMock.getUserOtpByUserID
              .expects(authedUser.userID, OtpType.PhoneNumberChange)
              .returningZIO(None)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeRequest)
              .returningZIO(
                arbitrarySample[UserActionAttemptRow]
                  .copy(attempts = Attempts.assume(1), createdAt = CreatedAt(instantNow))
              )
              .once(),
            (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
            userManagementRepositoryMock.isUniqueUserPhoneNumber
              .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164)
              .returningZIO(true)
              .once(),
            userActionAttemptRepositoryMock.deleteUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
              .returnsZIOUnit
              .once(),
            userOtpRepositoryMock.upsertUserOtp
              .expects(
                authedUser.userID,
                OtpType.PhoneNumberChange,
                otp,
                ExpiresAt(instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)),
                Some(UserOtpData.PhoneNumberChange(userManagementUserPhoneNumberPutRequest.phoneNumber)),
              )
              .returningZIO(userOtpRowNew)
              .once(),
          )

          userManagementUserPhoneNumberPutResponse <- userManagementService
            .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)

          _ = userManagementUserPhoneNumberPutResponse shouldBe
            smithy.UserManagementUserPhoneNumberPutResponse(
              otpID = userOtpRowNew.otpID.value,
              otpExpiresInSeconds = userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds,
              otpResendInSeconds = userManagementConfig.otpPhoneNumberChangeResendAtOffset.toSeconds,
            )
        } yield ()
      }

      "successfully store the pending change without texting when another user holds the number" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser     = arbitrarySample[AuthedUser]
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userManagementUserPhoneNumberPutRequest = UserManagementUserPhoneNumberPutRequest(phoneNumber =
              phoneNumberNew
            )
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberCurrent),
            )
            otp           = arbitrarySample[Otp]
            userOtpRowNew = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otp = otp,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(userManagementUserPhoneNumberPutRequest.phoneNumber)),
              expiresAt =
                ExpiresAt(instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)),
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(None)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeRequest)
                .returningZIO(
                  arbitrarySample[UserActionAttemptRow]
                    .copy(attempts = Attempts.assume(1), createdAt = CreatedAt(instantNow))
                )
                .once(),
              (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
              userManagementRepositoryMock.isUniqueUserPhoneNumber
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164)
                .returningZIO(false)
                .once(),
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returnsZIOUnit
                .once(),
              userOtpRepositoryMock.upsertUserOtp
                .expects(
                  authedUser.userID,
                  OtpType.PhoneNumberChange,
                  otp,
                  ExpiresAt(
                    instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)
                  ),
                  Some(UserOtpData.PhoneNumberChange(userManagementUserPhoneNumberPutRequest.phoneNumber)),
                )
                .returningZIO(userOtpRowNew)
                .once(),
            )

            userManagementUserPhoneNumberPutResponse <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)

            _ = userManagementUserPhoneNumberPutResponse shouldBe
              smithy.UserManagementUserPhoneNumberPutResponse(
                otpID = userOtpRowNew.otpID.value,
                otpExpiresInSeconds = userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds,
                otpResendInSeconds = userManagementConfig.otpPhoneNumberChangeResendAtOffset.toSeconds,
              )
          } yield ()
      }

      "fail with a ValidationError when the phone number is invalid, reading nothing" in withContext { context =>
        import context.*

        for {
          authedUser                                    = arbitrarySample[AuthedUser]
          userManagementUserPhoneNumberPutRequestSmithy = smithy.UserManagementUserPhoneNumberPutRequest(
            phoneNumber = smithy.PhoneNumberRequest(phoneCountryCode = "+123", phoneNationalNumber = "12345678")
          )

          _ = (() => authStateMock.get).expects().returningZIO(authedUser).once()

          userManagementUserPhoneNumberPutResult <- userManagementService
            .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)
            .either
          serviceError = userManagementUserPhoneNumberPutResult.left.value

          _ = serviceError shouldBe ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError(
                FieldInfo("/phoneNumber/phoneCountryCode"),
                "PhoneRegion is not supported, phoneCountryCode: [+123], phoneNationalNumber: [12345678], supportedPhoneRegions: [GB,CY], error: [None]",
                List("+123"),
              ),
              InvalidFieldError(
                FieldInfo("/phoneNumber/phoneNationalNumber"),
                "PhoneNationalNumber could not be validated due to phone region is not supported, phoneCountryCode: [+123], phoneNationalNumber: [12345678], supportedPhoneRegions: [GB,CY], error: [None]",
                List("12345678"),
              ),
            )
          )
        } yield ()
      }

      "fail with an UnexpectedError when the user details do not exist, texting and storing nothing" in withContext {
        context =>
          import context.*

          for {
            authedUser                              = arbitrarySample[AuthedUser]
            userManagementUserPhoneNumberPutRequest =
              arbitrarySample[UserManagementUserPhoneNumberPutRequest]
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(None)
                .once(),
            )

            userManagementUserPhoneNumberPutRequestResult <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberPutRequestResult.left.value

            _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
              s"User details not found for userID: [${authedUser.userID}] or the user is archived"
            )
          } yield ()
      }

      "fail with an UnexpectedError when the phone number is missing, texting and storing nothing" in withContext {
        context =>
          import context.*

          for {
            authedUser                              = arbitrarySample[AuthedUser]
            userManagementUserPhoneNumberPutRequest =
              arbitrarySample[UserManagementUserPhoneNumberPutRequest]
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = None,
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
            )

            userManagementUserPhoneNumberPutRequestResult <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberPutRequestResult.left.value

            _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
              s"Phone number not found for userID: [${authedUser.userID}]"
            )
          } yield ()
      }

      "fail with a RepositoryError when reading the user details fails, texting and storing nothing" in withContext {
        context =>
          import context.*

          for {
            authedUser                              = arbitrarySample[AuthedUser]
            userManagementUserPhoneNumberPutRequest =
              arbitrarySample[UserManagementUserPhoneNumberPutRequest]
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
              "Failed to getUserDetails",
              new RuntimeException("database failure"),
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .failingZIO(serviceErrorExpected)
                .once(),
            )

            userManagementUserPhoneNumberPutRequestResult <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberPutRequestResult.left.value

            _ = serviceError shouldBe serviceErrorExpected
          } yield ()
      }

      "fail with a ValidationError when the number is already the user's, texting and storing nothing" in withContext {
        context =>
          import context.*

          for {
            authedUser                              = arbitrarySample[AuthedUser]
            userManagementUserPhoneNumberPutRequest =
              arbitrarySample[UserManagementUserPhoneNumberPutRequest]
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(userManagementUserPhoneNumberPutRequest.phoneNumber),
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
            )

            userManagementUserPhoneNumberPutResult <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberPutResult.left.value

            _ = serviceError shouldBe ServiceError.BadRequestError.ValidationError(
              invalidFields = List(
                InvalidFieldError(
                  FieldInfo("/phoneNumber"),
                  "The phone number is already on this account",
                  Seq(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164.value),
                )
              )
            )
          } yield ()
      }

      "fail with an OtpRequestLimitReachedError for the fifth request within 24 hours of the first counted request, texting and storing nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser     = arbitrarySample[AuthedUser]
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userManagementUserPhoneNumberPutRequest = UserManagementUserPhoneNumberPutRequest(phoneNumber =
              phoneNumberNew
            )
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberCurrent),
            )
            userActionAttemptRowRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeRequest,
              attempts = Attempts.assume(userManagementConfig.phoneNumberChangeRequestMaxAttempts + 1),
              createdAt = CreatedAt(instantNow.minusSeconds(60)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(60)),
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(None)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeRequest)
                .returningZIO(userActionAttemptRowRequest)
                .once(),
            )

            userManagementUserPhoneNumberPutResult <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberPutResult.left.value

            _ = serviceError shouldBe ServiceError.TooManyRequestsError.OtpRequestLimitReachedError(
              authedUser.userID,
              OtpType.PhoneNumberChange,
              userManagementConfig.phoneNumberChangeRequestMaxAttempts,
              instantNow
                .minusSeconds(60)
                .plusSeconds(userManagementConfig.phoneNumberChangeRequestAttemptsWindow.toSeconds),
            )
          } yield ()
      }

      "fail with an OtpResendNotAllowedError when asked again before the resend timer runs out, even for a different number, texting and storing nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser     = arbitrarySample[AuthedUser]
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userManagementUserPhoneNumberPutRequest = UserManagementUserPhoneNumberPutRequest(phoneNumber =
              phoneNumberNew
            )
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberCurrent),
            )
            phoneNumberPending = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("96123456"),
              PhoneNumberE164.assume("+35796123456"),
            )
            createdAtPending  = instantNow.minusSeconds(10)
            userOtpRowPending = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
              createdAt = CreatedAt(createdAtPending),
              updatedAt = UpdatedAt(createdAtPending),
              expiresAt = ExpiresAt(
                createdAtPending.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)
              ),
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(Some(userOtpRowPending))
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            )

            userManagementUserPhoneNumberPutResult <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberPutResult.left.value

            _ = serviceError shouldBe ServiceError.TooManyRequestsError.OtpResendNotAllowedError(
              authedUser.userID,
              OtpType.PhoneNumberChange,
              createdAtPending.plusSeconds(userManagementConfig.otpPhoneNumberChangeResendAtOffset.toSeconds),
            )
          } yield ()
      }

      "fail with an OtpResendNotAllowedError before the resend timer runs out when the pending passcode has one millisecond more than the expiry margin left, texting and storing nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser     = arbitrarySample[AuthedUser]
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userManagementUserPhoneNumberPutRequest = UserManagementUserPhoneNumberPutRequest(phoneNumber =
              phoneNumberNew
            )
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberCurrent),
            )
            otpResendElapsedSeconds <- Random.nextIntBetween(
              1,
              userManagementConfig.otpPhoneNumberChangeResendAtOffset.toSeconds.toInt,
            )
            createdAtPending  = instantNow.minusSeconds(otpResendElapsedSeconds.toLong)
            userOtpRowPending = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(arbitrarySample[PhoneNumber])),
              createdAt = CreatedAt(createdAtPending),
              updatedAt = UpdatedAt(createdAtPending),
              expiresAt = ExpiresAt(
                instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiryMargin.toSeconds).plusMillis(1)
              ),
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(Some(userOtpRowPending))
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            )

            userManagementUserPhoneNumberPutResult <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberPutResult.left.value

            _ = serviceError shouldBe ServiceError.TooManyRequestsError.OtpResendNotAllowedError(
              authedUser.userID,
              OtpType.PhoneNumberChange,
              createdAtPending.plusSeconds(userManagementConfig.otpPhoneNumberChangeResendAtOffset.toSeconds),
            )
          } yield ()
      }

      "fail with a RepositoryError when checking the number fails, texting, storing and resetting nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser     = arbitrarySample[AuthedUser]
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userManagementUserPhoneNumberPutRequest = UserManagementUserPhoneNumberPutRequest(phoneNumber =
              phoneNumberNew
            )
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberCurrent),
            )
            otp                  = arbitrarySample[Otp]
            serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
              "Failed to check phone number uniqueness",
              new RuntimeException("database failure"),
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(None)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeRequest)
                .returningZIO(
                  arbitrarySample[UserActionAttemptRow]
                    .copy(attempts = Attempts.assume(1), createdAt = CreatedAt(instantNow))
                )
                .once(),
              (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
              userManagementRepositoryMock.isUniqueUserPhoneNumber
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164)
                .failingZIO(serviceErrorExpected)
                .once(),
            )

            userManagementUserPhoneNumberPutResult <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberPutResult.left.value

            _ = serviceError shouldBe serviceErrorExpected
          } yield ()
      }

      "fail with an UnexpectedError when the passcode text fails after every retry, storing nothing and leaving the wrong-try counter untouched" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser     = arbitrarySample[AuthedUser]
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userManagementUserPhoneNumberPutRequest = UserManagementUserPhoneNumberPutRequest(phoneNumber =
              phoneNumberNew
            )
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberCurrent),
            )
            otp                  = arbitrarySample[Otp]
            serviceErrorExpected = ServiceError.InternalServerError.UnexpectedError("Failed to send sms")

            sendOtpSmsCounter <- counterRef

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(None)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeRequest)
                .returningZIO(
                  arbitrarySample[UserActionAttemptRow]
                    .copy(attempts = Attempts.assume(1), createdAt = CreatedAt(instantNow))
                )
                .once(),
              (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
              userManagementRepositoryMock.isUniqueUserPhoneNumber
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164)
                .returningZIO(true)
                .once(),
              twilioClientMock.sendOtpSms
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164, otp)
                .returns(sendOtpSmsCounter.incrementAndGet *> ZIO.fail(serviceErrorExpected))
                .once(),
            )

            userManagementUserPhoneNumberPutResult <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberPutResult.left.value

            _ = serviceError shouldBe serviceErrorExpected

            sendOtpSmsCount <- sendOtpSmsCounter.get

            _ = sendOtpSmsCount shouldBe userManagementConfig.sendPhoneNumberChangeOtpMaxRetries + 1
          } yield ()
      }

      "fail with a RepositoryError when storing the pending change fails after the passcode was texted and the counter reset" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser     = arbitrarySample[AuthedUser]
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userManagementUserPhoneNumberPutRequest = UserManagementUserPhoneNumberPutRequest(phoneNumber =
              phoneNumberNew
            )
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberCurrent),
            )
            otp                  = arbitrarySample[Otp]
            serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
              "Failed to upsert user OTP",
              new RuntimeException("database failure"),
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(None)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeRequest)
                .returningZIO(
                  arbitrarySample[UserActionAttemptRow]
                    .copy(attempts = Attempts.assume(1), createdAt = CreatedAt(instantNow))
                )
                .once(),
              (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
              userManagementRepositoryMock.isUniqueUserPhoneNumber
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164)
                .returningZIO(true)
                .once(),
              twilioClientMock.sendOtpSms
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164, otp)
                .returnsZIOUnit
                .once(),
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returnsZIOUnit
                .once(),
              userOtpRepositoryMock.upsertUserOtp
                .expects(
                  authedUser.userID,
                  OtpType.PhoneNumberChange,
                  otp,
                  ExpiresAt(
                    instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)
                  ),
                  Some(UserOtpData.PhoneNumberChange(userManagementUserPhoneNumberPutRequest.phoneNumber)),
                )
                .failingZIO(serviceErrorExpected)
                .once(),
            )

            userManagementUserPhoneNumberPutResult <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberPutResult.left.value

            _ = serviceError shouldBe serviceErrorExpected
          } yield ()
      }

      "fail with a RepositoryError when resetting the wrong-try counter fails after the passcode was texted, storing nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser     = arbitrarySample[AuthedUser]
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userManagementUserPhoneNumberPutRequest = UserManagementUserPhoneNumberPutRequest(phoneNumber =
              phoneNumberNew
            )
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberCurrent),
            )
            otp                  = arbitrarySample[Otp]
            serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
              "Failed to delete user action attempt",
              new RuntimeException("database failure"),
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(None)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeRequest)
                .returningZIO(
                  arbitrarySample[UserActionAttemptRow]
                    .copy(attempts = Attempts.assume(1), createdAt = CreatedAt(instantNow))
                )
                .once(),
              (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
              userManagementRepositoryMock.isUniqueUserPhoneNumber
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164)
                .returningZIO(true)
                .once(),
              twilioClientMock.sendOtpSms
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164, otp)
                .returnsZIOUnit
                .once(),
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .failingZIO(serviceErrorExpected)
                .once(),
            )

            userManagementUserPhoneNumberPutResult <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberPutResult.left.value

            _ = serviceError shouldBe serviceErrorExpected
          } yield ()
      }
    }

    "userManagementUserPhoneNumberVerifyPut" should {
      "successfully switch the user to the pending number, delete the pending change and reset the counter" in withContext {
        context =>
          import context.*

          for {
            instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser         = arbitrarySample[AuthedUser]
            phoneNumberPending = arbitrarySample[PhoneNumber]
            userOtpRow         = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(1),
            )
            userManagementUserPhoneNumberVerifyPutRequestSmithy =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = userOtpRow.otp.value,
              )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userOtpRepositoryMock.getUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(Some(userOtpRow))
                .once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returningZIO(userActionAttemptRow)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userManagementRepositoryMock.updateUserDetailsOptional
                .expects(authedUser.userID, None, None, Some(phoneNumberPending))
                .returnsZIOUnit
                .once(),
              userOtpRepositoryMock.deleteUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .returnsZIOUnit
                .once(),
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returnsZIOUnit
                .once(),
            )

            _ <- userManagementService.userManagementUserPhoneNumberVerifyPut(
              userManagementUserPhoneNumberVerifyPutRequestSmithy
            )
          } yield ()
      }

      "successfully switch the number with a passcode at exactly its expiry" in withContext { context =>
        import context.*

        for {
          instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser         = arbitrarySample[AuthedUser]
          phoneNumberPending = arbitrarySample[PhoneNumber]
          userOtpRow         = arbitrarySample[UserOtpRow].copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberChange,
            data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
            expiresAt = ExpiresAt(instantNow),
          )
          userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
            attempts = Attempts.assume(1),
          )
          userManagementUserPhoneNumberVerifyPutRequestSmithy =
            smithy.UserManagementUserPhoneNumberVerifyPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userOtpRepositoryMock.getUserOtp
              .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
              .returningZIO(Some(userOtpRow))
              .once(),
            userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
              .returningZIO(userActionAttemptRow)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            userManagementRepositoryMock.updateUserDetailsOptional
              .expects(authedUser.userID, None, None, Some(phoneNumberPending))
              .returnsZIOUnit
              .once(),
            userOtpRepositoryMock.deleteUserOtp
              .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
              .returnsZIOUnit
              .once(),
            userActionAttemptRepositoryMock.deleteUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
              .returnsZIOUnit
              .once(),
          )

          _ <- userManagementService.userManagementUserPhoneNumberVerifyPut(
            userManagementUserPhoneNumberVerifyPutRequestSmithy
          )
        } yield ()
      }

      "successfully switch the number on the last allowed attempt" in withContext { context =>
        import context.*

        for {
          instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser         = arbitrarySample[AuthedUser]
          phoneNumberPending = arbitrarySample[PhoneNumber]
          userOtpRow         = arbitrarySample[UserOtpRow].copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberChange,
            data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
            expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
          )
          userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
            attempts = Attempts.assume(userManagementConfig.otpVerifyAttemptsMaxRetries),
          )
          userManagementUserPhoneNumberVerifyPutRequestSmithy =
            smithy.UserManagementUserPhoneNumberVerifyPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userOtpRepositoryMock.getUserOtp
              .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
              .returningZIO(Some(userOtpRow))
              .once(),
            userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
              .returningZIO(userActionAttemptRow)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            userManagementRepositoryMock.updateUserDetailsOptional
              .expects(authedUser.userID, None, None, Some(phoneNumberPending))
              .returnsZIOUnit
              .once(),
            userOtpRepositoryMock.deleteUserOtp
              .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
              .returnsZIOUnit
              .once(),
            userActionAttemptRepositoryMock.deleteUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
              .returnsZIOUnit
              .once(),
          )

          _ <- userManagementService.userManagementUserPhoneNumberVerifyPut(
            userManagementUserPhoneNumberVerifyPutRequestSmithy
          )
        } yield ()
      }

      "successfully switch the number with the dev passcode in dev mode" in withDevContext { context =>
        import context.*

        for {
          instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser         = arbitrarySample[AuthedUser]
          otpDev             = Otp.assume(DevOtp)
          phoneNumberPending = arbitrarySample[PhoneNumber]
          userOtpRow         = arbitrarySample[UserOtpRow].copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberChange,
            data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
            otp = Otp.assume("ABC123"),
            expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
          )
          userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
            attempts = Attempts.assume(1),
          )
          userManagementUserPhoneNumberVerifyPutRequestSmithy =
            smithy.UserManagementUserPhoneNumberVerifyPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = otpDev.value,
            )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userOtpRepositoryMock.getUserOtp
              .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
              .returningZIO(Some(userOtpRow))
              .once(),
            userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
              .returningZIO(userActionAttemptRow)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            userManagementRepositoryMock.updateUserDetailsOptional
              .expects(authedUser.userID, None, None, Some(phoneNumberPending))
              .returnsZIOUnit
              .once(),
            userOtpRepositoryMock.deleteUserOtp
              .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
              .returnsZIOUnit
              .once(),
            userActionAttemptRepositoryMock.deleteUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
              .returnsZIOUnit
              .once(),
          )

          _ <- userManagementService.userManagementUserPhoneNumberVerifyPut(
            userManagementUserPhoneNumberVerifyPutRequestSmithy
          )
        } yield ()
      }

      "successfully switch the number and reset the counter even when deleting the OTP fails" in withContext {
        context =>
          import context.*

          for {
            instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser         = arbitrarySample[AuthedUser]
            phoneNumberPending = arbitrarySample[PhoneNumber]
            userOtpRow         = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(1),
            )
            repositoryErrorDeleteUserOtp = ServiceError.InternalServerError.RepositoryError(
              "Failed to delete user OTP",
              new RuntimeException("database failure"),
            )
            userManagementUserPhoneNumberVerifyPutRequestSmithy =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = userOtpRow.otp.value,
              )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userOtpRepositoryMock.getUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(Some(userOtpRow))
                .once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returningZIO(userActionAttemptRow)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userManagementRepositoryMock.updateUserDetailsOptional
                .expects(authedUser.userID, None, None, Some(phoneNumberPending))
                .returnsZIOUnit
                .once(),
              userOtpRepositoryMock.deleteUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .failingZIO(repositoryErrorDeleteUserOtp)
                .once(),
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returnsZIOUnit
                .once(),
            )

            _ <- userManagementService
              .userManagementUserPhoneNumberVerifyPut(userManagementUserPhoneNumberVerifyPutRequestSmithy)
          } yield ()
      }

      "successfully switch the number and delete the pending change even when resetting the counter fails" in withContext {
        context =>
          import context.*

          for {
            instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser         = arbitrarySample[AuthedUser]
            phoneNumberPending = arbitrarySample[PhoneNumber]
            userOtpRow         = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(1),
            )
            repositoryErrorDeleteUserActionAttempt = ServiceError.InternalServerError.RepositoryError(
              "Failed to delete user action attempt",
              new RuntimeException("database failure"),
            )
            userManagementUserPhoneNumberVerifyPutRequestSmithy =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = userOtpRow.otp.value,
              )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userOtpRepositoryMock.getUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(Some(userOtpRow))
                .once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returningZIO(userActionAttemptRow)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userManagementRepositoryMock.updateUserDetailsOptional
                .expects(authedUser.userID, None, None, Some(phoneNumberPending))
                .returnsZIOUnit
                .once(),
              userOtpRepositoryMock.deleteUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .returnsZIOUnit
                .once(),
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .failingZIO(repositoryErrorDeleteUserActionAttempt)
                .once(),
            )

            _ <- userManagementService
              .userManagementUserPhoneNumberVerifyPut(userManagementUserPhoneNumberVerifyPutRequestSmithy)
          } yield ()
      }

      "fail with an OtpVerifyError when the passcode is wrong, deleting nothing" in withContext { context =>
        import context.*

        for {
          instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser         = arbitrarySample[AuthedUser]
          phoneNumberPending = arbitrarySample[PhoneNumber]
          userOtpRow         = arbitrarySample[UserOtpRow].copy(
            userID = authedUser.userID,
            otp = Otp.assume("ABC123"),
            otpType = OtpType.PhoneNumberChange,
            data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
            expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
          )
          otpWrong             = Otp.assume("XYZ789")
          userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
            attempts = Attempts.assume(1),
          )
          userManagementUserPhoneNumberVerifyPutRequestSmithy =
            smithy.UserManagementUserPhoneNumberVerifyPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = otpWrong.value,
            )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userOtpRepositoryMock.getUserOtp
              .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
              .returningZIO(Some(userOtpRow))
              .once(),
            userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
              .returningZIO(userActionAttemptRow)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          )

          userManagementUserPhoneNumberVerifyPutResult <- userManagementService
            .userManagementUserPhoneNumberVerifyPut(userManagementUserPhoneNumberVerifyPutRequestSmithy)
            .either
          serviceError = userManagementUserPhoneNumberVerifyPutResult.left.value

          _ = serviceError shouldBe ServiceError.BadRequestError.OtpVerifyError(
            s"Wrong OTP provided for otpID: [${userOtpRow.otpID}]"
          )
        } yield ()
      }

      "fail with a ValidationError when the OTP is invalid, reading nothing" in withContext { context =>
        import context.*

        for {
          authedUser                                          = arbitrarySample[AuthedUser]
          userManagementUserPhoneNumberVerifyPutRequestSmithy =
            arbitrarySample[smithy.UserManagementUserPhoneNumberVerifyPutRequest].copy(otp = "invalid-otp")

          _ = (() => authStateMock.get).expects().returningZIO(authedUser).once()

          userManagementUserPhoneNumberVerifyPutResult <- userManagementService
            .userManagementUserPhoneNumberVerifyPut(userManagementUserPhoneNumberVerifyPutRequestSmithy)
            .either
          serviceError = userManagementUserPhoneNumberVerifyPutResult.left.value

          _ = serviceError shouldBe ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError(FieldInfo("/otp"), "Should match ^[A-Z0-9]{6}$", List("<redacted>"))
            )
          )
        } yield ()
      }

      "fail with an OtpVerificationFailedError when no phone number change passcode of the user matches the OTP ID, counting and deleting nothing" in withContext {
        context =>
          import context.*

          for {
            authedUser                                          = arbitrarySample[AuthedUser]
            userManagementUserPhoneNumberVerifyPutRequestSmithy =
              arbitrarySample[smithy.UserManagementUserPhoneNumberVerifyPutRequest]

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userOtpRepositoryMock.getUserOtp
                .expects(
                  OtpID.assume(userManagementUserPhoneNumberVerifyPutRequestSmithy.otpID),
                  authedUser.userID,
                  OtpType.PhoneNumberChange,
                )
                .returningZIO(None)
                .once(),
            )

            userManagementUserPhoneNumberVerifyPutResult <- userManagementService
              .userManagementUserPhoneNumberVerifyPut(userManagementUserPhoneNumberVerifyPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberVerifyPutResult.left.value

            _ = serviceError shouldBe ServiceError.UnauthorizedError.OtpVerificationFailedError(
              s"No OTP found for otpID: [${userManagementUserPhoneNumberVerifyPutRequestSmithy.otpID}]"
            )
          } yield ()
      }

      "fail with an OtpVerificationFailedError and delete the pending change when the attempts are over the limit, without checking the passcode" in withContext {
        context =>
          import context.*

          for {
            authedUser         = arbitrarySample[AuthedUser]
            phoneNumberPending = arbitrarySample[PhoneNumber]
            userOtpRow         = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(userManagementConfig.otpVerifyAttemptsMaxRetries + 1),
            )
            userManagementUserPhoneNumberVerifyPutRequestSmithy =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = userOtpRow.otp.value,
              )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userOtpRepositoryMock.getUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(Some(userOtpRow))
                .once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returningZIO(userActionAttemptRow)
                .once(),
              userOtpRepositoryMock.deleteUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .returnsZIOUnit
                .once(),
            )

            userManagementUserPhoneNumberVerifyPutResult <- userManagementService
              .userManagementUserPhoneNumberVerifyPut(userManagementUserPhoneNumberVerifyPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberVerifyPutResult.left.value

            _ = serviceError shouldBe ServiceError.UnauthorizedError.OtpVerificationFailedError(
              s"OTP validation attempts exceeded for otpID: [${userOtpRow.otpID}]: attempts [${userActionAttemptRow.attempts.value}] reached max [${userManagementConfig.otpVerifyAttemptsMaxRetries}]"
            )
          } yield ()
      }

      "fail with an OtpVerificationFailedError when the attempts are over the limit, even when deleting the OTP fails" in withContext {
        context =>
          import context.*

          for {
            authedUser         = arbitrarySample[AuthedUser]
            phoneNumberPending = arbitrarySample[PhoneNumber]
            userOtpRow         = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(userManagementConfig.otpVerifyAttemptsMaxRetries + 1),
            )
            repositoryErrorDeleteUserOtp = ServiceError.InternalServerError.RepositoryError(
              "Failed to delete user OTP",
              new RuntimeException("database failure"),
            )
            userManagementUserPhoneNumberVerifyPutRequestSmithy =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = userOtpRow.otp.value,
              )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userOtpRepositoryMock.getUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(Some(userOtpRow))
                .once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returningZIO(userActionAttemptRow)
                .once(),
              userOtpRepositoryMock.deleteUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .failingZIO(repositoryErrorDeleteUserOtp)
                .once(),
            )

            userManagementUserPhoneNumberVerifyPutResult <- userManagementService
              .userManagementUserPhoneNumberVerifyPut(userManagementUserPhoneNumberVerifyPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberVerifyPutResult.left.value

            _ = serviceError shouldBe ServiceError.UnauthorizedError.OtpVerificationFailedError(
              s"OTP validation attempts exceeded for otpID: [${userOtpRow.otpID}]: attempts [${userActionAttemptRow.attempts.value}] reached max [${userManagementConfig.otpVerifyAttemptsMaxRetries}]"
            )
          } yield ()
      }

      "fail with an OtpVerificationFailedError and delete the pending change when the passcode has expired" in withContext {
        context =>
          import context.*

          for {
            instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser         = arbitrarySample[AuthedUser]
            phoneNumberPending = arbitrarySample[PhoneNumber]
            userOtpRow         = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
              expiresAt = ExpiresAt(instantNow.minusMillis(1)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(1),
            )
            userManagementUserPhoneNumberVerifyPutRequestSmithy =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = userOtpRow.otp.value,
              )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userOtpRepositoryMock.getUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(Some(userOtpRow))
                .once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returningZIO(userActionAttemptRow)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userOtpRepositoryMock.deleteUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .returnsZIOUnit
                .once(),
            )

            userManagementUserPhoneNumberVerifyPutResult <- userManagementService
              .userManagementUserPhoneNumberVerifyPut(userManagementUserPhoneNumberVerifyPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberVerifyPutResult.left.value

            _ = serviceError shouldBe ServiceError.UnauthorizedError.OtpVerificationFailedError(
              s"Expired OTP provided for otpID: [${userOtpRow.otpID}]"
            )
          } yield ()
      }

      "fail with an OtpVerificationFailedError when the passcode has expired, even when deleting the OTP fails" in withContext {
        context =>
          import context.*

          for {
            instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser         = arbitrarySample[AuthedUser]
            phoneNumberPending = arbitrarySample[PhoneNumber]
            userOtpRow         = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
              expiresAt = ExpiresAt(instantNow.minusMillis(1)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(1),
            )
            repositoryErrorDeleteUserOtp = ServiceError.InternalServerError.RepositoryError(
              "Failed to delete user OTP",
              new RuntimeException("database failure"),
            )
            userManagementUserPhoneNumberVerifyPutRequestSmithy =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = userOtpRow.otp.value,
              )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userOtpRepositoryMock.getUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(Some(userOtpRow))
                .once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returningZIO(userActionAttemptRow)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userOtpRepositoryMock.deleteUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .failingZIO(repositoryErrorDeleteUserOtp)
                .once(),
            )

            userManagementUserPhoneNumberVerifyPutResult <- userManagementService
              .userManagementUserPhoneNumberVerifyPut(userManagementUserPhoneNumberVerifyPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberVerifyPutResult.left.value

            _ = serviceError shouldBe ServiceError.UnauthorizedError.OtpVerificationFailedError(
              s"Expired OTP provided for otpID: [${userOtpRow.otpID}]"
            )
          } yield ()
      }

      "fail with a UniqueConstraintViolation ConflictError and delete the pending change when the number was taken by another user since the request, leaving the counter" in withContext {
        context =>
          import context.*

          for {
            instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser         = arbitrarySample[AuthedUser]
            phoneNumberPending = arbitrarySample[PhoneNumber]
            userOtpRow         = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(1),
            )
            serviceErrorExpected = ServiceError.ConflictError.UniqueConstraintViolation(
              "The phone number given already belongs to a different account",
              new RuntimeException("uq_user_details_phone_number"),
            )
            userManagementUserPhoneNumberVerifyPutRequestSmithy =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = userOtpRow.otp.value,
              )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userOtpRepositoryMock.getUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(Some(userOtpRow))
                .once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returningZIO(userActionAttemptRow)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userManagementRepositoryMock.updateUserDetailsOptional
                .expects(authedUser.userID, None, None, Some(phoneNumberPending))
                .failingZIO(serviceErrorExpected)
                .once(),
              userOtpRepositoryMock.deleteUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .returnsZIOUnit
                .once(),
            )

            userManagementUserPhoneNumberVerifyPutResult <- userManagementService
              .userManagementUserPhoneNumberVerifyPut(userManagementUserPhoneNumberVerifyPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberVerifyPutResult.left.value

            _ = serviceError shouldBe serviceErrorExpected
          } yield ()
      }

      "fail with a UniqueConstraintViolation ConflictError when the number was taken by another user since the request, even when deleting the OTP fails" in withContext {
        context =>
          import context.*

          for {
            instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser         = arbitrarySample[AuthedUser]
            phoneNumberPending = arbitrarySample[PhoneNumber]
            userOtpRow         = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(1),
            )
            serviceErrorExpected = ServiceError.ConflictError.UniqueConstraintViolation(
              "The phone number given already belongs to a different account",
              new RuntimeException("uq_user_details_phone_number"),
            )
            repositoryErrorDeleteUserOtp = ServiceError.InternalServerError.RepositoryError(
              "Failed to delete user OTP",
              new RuntimeException("database failure"),
            )
            userManagementUserPhoneNumberVerifyPutRequestSmithy =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = userOtpRow.otp.value,
              )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userOtpRepositoryMock.getUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(Some(userOtpRow))
                .once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returningZIO(userActionAttemptRow)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userManagementRepositoryMock.updateUserDetailsOptional
                .expects(authedUser.userID, None, None, Some(phoneNumberPending))
                .failingZIO(serviceErrorExpected)
                .once(),
              userOtpRepositoryMock.deleteUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .failingZIO(repositoryErrorDeleteUserOtp)
                .once(),
            )

            userManagementUserPhoneNumberVerifyPutResult <- userManagementService
              .userManagementUserPhoneNumberVerifyPut(userManagementUserPhoneNumberVerifyPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberVerifyPutResult.left.value

            _ = serviceError shouldBe serviceErrorExpected
          } yield ()
      }

      "fail with an UnexpectedError when the phone number change passcode carries no phone number, switching and deleting nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser = arbitrarySample[AuthedUser]
            userOtpRow = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otpType = OtpType.PhoneNumberChange,
              data = None,
              expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(1),
            )
            userManagementUserPhoneNumberVerifyPutRequestSmithy =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = userOtpRow.otp.value,
              )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userOtpRepositoryMock.getUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(Some(userOtpRow))
                .once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returningZIO(userActionAttemptRow)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            )

            userManagementUserPhoneNumberVerifyPutResult <- userManagementService
              .userManagementUserPhoneNumberVerifyPut(userManagementUserPhoneNumberVerifyPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberVerifyPutResult.left.value

            _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
              s"Phone number change OTP has no phone number for otpID: [${userOtpRow.otpID}]"
            )
          } yield ()
      }
    }

    "userManagementUserArchivePut" should {
      "successfully email a new passcode and store it when none is pending, owning no active organization" in withContext {
        context =>
          import context.*

          for {
            instantNow                         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser                         = arbitrarySample[AuthedUser]
            userDetailsRow                     = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
            organizationAndUserDetailsRowAdmin = arbitrarySample[OrganizationAndUserDetailsRow]
              .copy(userRole = OrganizationUserRole.Admin)
            otp           = arbitrarySample[Otp]
            userOtpRowNew = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otp = otp,
              otpType = OtpType.UserArchive,
              data = None,
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              organizationManagementRepositoryMock.getUserOrganizations
                .expects(authedUser.userID)
                .returningZIO(List(organizationAndUserDetailsRowAdmin))
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.UserArchive)
                .returningZIO(None)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
              emailClientMock.sendUserArchiveOtpEmail
                .expects(userDetailsRow.email, otp)
                .returnsZIOUnit
                .once(),
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.UserArchiveVerifyOTP)
                .returnsZIOUnit
                .once(),
              userOtpRepositoryMock.upsertUserOtp
                .expects(
                  authedUser.userID,
                  OtpType.UserArchive,
                  otp,
                  ExpiresAt(instantNow.plusSeconds(userManagementConfig.otpUserArchiveExpiresAtOffset.toSeconds)),
                  None,
                )
                .returningZIO(userOtpRowNew)
                .once(),
            )

            userManagementUserArchivePutResponse <- userManagementService.userManagementUserArchivePut()

            _ = userManagementUserArchivePutResponse shouldBe smithy.UserManagementUserArchivePutResponse(
              otpID = userOtpRowNew.otpID.value,
              otpExpiresInSeconds = userManagementConfig.otpUserArchiveExpiresAtOffset.toSeconds,
              otpResendInSeconds = userManagementConfig.otpUserArchiveResendAtOffset.toSeconds,
            )
          } yield ()
      }

      "successfully email a new passcode and replace the pending one once the resend timer has run out, at exactly its end" in withContext {
        context =>
          import context.*

          for {
            instantNow        = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser        = arbitrarySample[AuthedUser]
            userDetailsRow    = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
            createdAtPending  = instantNow.minusSeconds(userManagementConfig.otpUserArchiveResendAtOffset.toSeconds)
            userOtpRowPending = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otpType = OtpType.UserArchive,
              data = None,
              createdAt = CreatedAt(createdAtPending),
              updatedAt = UpdatedAt(createdAtPending),
              expiresAt = ExpiresAt(
                createdAtPending.plusSeconds(userManagementConfig.otpUserArchiveExpiresAtOffset.toSeconds)
              ),
            )
            otp           = arbitrarySample[Otp]
            userOtpRowNew = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otp = otp,
              otpType = OtpType.UserArchive,
              data = None,
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              organizationManagementRepositoryMock.getUserOrganizations
                .expects(authedUser.userID)
                .returningZIO(Nil)
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.UserArchive)
                .returningZIO(Some(userOtpRowPending))
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
              emailClientMock.sendUserArchiveOtpEmail
                .expects(userDetailsRow.email, otp)
                .returnsZIOUnit
                .once(),
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.UserArchiveVerifyOTP)
                .returnsZIOUnit
                .once(),
              userOtpRepositoryMock.upsertUserOtp
                .expects(
                  authedUser.userID,
                  OtpType.UserArchive,
                  otp,
                  ExpiresAt(instantNow.plusSeconds(userManagementConfig.otpUserArchiveExpiresAtOffset.toSeconds)),
                  None,
                )
                .returningZIO(userOtpRowNew)
                .once(),
            )

            userManagementUserArchivePutResponse <- userManagementService.userManagementUserArchivePut()

            _ = userManagementUserArchivePutResponse shouldBe smithy.UserManagementUserArchivePutResponse(
              otpID = userOtpRowNew.otpID.value,
              otpExpiresInSeconds = userManagementConfig.otpUserArchiveExpiresAtOffset.toSeconds,
              otpResendInSeconds = userManagementConfig.otpUserArchiveResendAtOffset.toSeconds,
            )
          } yield ()
      }

      "successfully email a new passcode after the email fails and is retried" in withContext { context =>
        import context.*

        for {
          instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser     = arbitrarySample[AuthedUser]
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
          otp            = arbitrarySample[Otp]
          userOtpRowNew  = arbitrarySample[UserOtpRow].copy(
            userID = authedUser.userID,
            otp = otp,
            otpType = OtpType.UserArchive,
            data = None,
          )

          sendUserArchiveOtpEmailCounter <- counterRef

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            organizationManagementRepositoryMock.getUserOrganizations
              .expects(authedUser.userID)
              .returningZIO(Nil)
              .once(),
            userOtpRepositoryMock.getUserOtpByUserID
              .expects(authedUser.userID, OtpType.UserArchive)
              .returningZIO(None)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            userManagementRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(Some(userDetailsRow))
              .once(),
            (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
            emailClientMock.sendUserArchiveOtpEmail
              .expects(userDetailsRow.email, otp)
              .returns(
                sendUserArchiveOtpEmailCounter.incrementAndGet.flatMap(sendUserArchiveOtpEmailCount =>
                  ZIO
                    .when(sendUserArchiveOtpEmailCount <= userManagementConfig.sendUserArchiveOtpEmailMaxRetries)(
                      ZIO.fail(ServiceError.InternalServerError.UnexpectedError("Failed to send email"))
                    )
                    .unit
                )
              )
              .once(),
            userActionAttemptRepositoryMock.deleteUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.UserArchiveVerifyOTP)
              .returnsZIOUnit
              .once(),
            userOtpRepositoryMock.upsertUserOtp
              .expects(
                authedUser.userID,
                OtpType.UserArchive,
                otp,
                ExpiresAt(instantNow.plusSeconds(userManagementConfig.otpUserArchiveExpiresAtOffset.toSeconds)),
                None,
              )
              .returningZIO(userOtpRowNew)
              .once(),
          )

          userManagementUserArchivePutResponse <- userManagementService.userManagementUserArchivePut()

          _ = userManagementUserArchivePutResponse shouldBe smithy.UserManagementUserArchivePutResponse(
            otpID = userOtpRowNew.otpID.value,
            otpExpiresInSeconds = userManagementConfig.otpUserArchiveExpiresAtOffset.toSeconds,
            otpResendInSeconds = userManagementConfig.otpUserArchiveResendAtOffset.toSeconds,
          )

          sendUserArchiveOtpEmailCount <- sendUserArchiveOtpEmailCounter.get

          _ = sendUserArchiveOtpEmailCount shouldBe userManagementConfig.sendUserArchiveOtpEmailMaxRetries + 1
        } yield ()
      }

      "fail with a ForbiddenError when the user owns an active organization, reading, emailing and storing nothing else" in withContext {
        context =>
          import context.*

          for {
            authedUser                         = arbitrarySample[AuthedUser]
            organizationAndUserDetailsRowOwner = arbitrarySample[OrganizationAndUserDetailsRow]
              .copy(userRole = OrganizationUserRole.Owner)
            organizationAndUserDetailsRowUser = arbitrarySample[OrganizationAndUserDetailsRow]
              .copy(userRole = OrganizationUserRole.User)

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              organizationManagementRepositoryMock.getUserOrganizations
                .expects(authedUser.userID)
                .returningZIO(List(organizationAndUserDetailsRowOwner, organizationAndUserDetailsRowUser))
                .once(),
            )

            userManagementUserArchivePutResult <- userManagementService.userManagementUserArchivePut().either
            serviceError = userManagementUserArchivePutResult.left.value

            _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidAction(
              "archiveUserDetails",
              s"User [${authedUser.userID}] owns organizations [${organizationAndUserDetailsRowOwner.organizationID}]; hand over ownership or archive them first",
            )
          } yield ()
      }

      "fail with an OtpResendNotAllowedError when asked again before the resend timer runs out, emailing and storing nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow        = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser        = arbitrarySample[AuthedUser]
            createdAtPending  = instantNow.minusSeconds(10)
            userOtpRowPending = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otpType = OtpType.UserArchive,
              data = None,
              createdAt = CreatedAt(createdAtPending),
              updatedAt = UpdatedAt(createdAtPending),
              expiresAt = ExpiresAt(
                createdAtPending.plusSeconds(userManagementConfig.otpUserArchiveExpiresAtOffset.toSeconds)
              ),
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              organizationManagementRepositoryMock.getUserOrganizations
                .expects(authedUser.userID)
                .returningZIO(Nil)
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.UserArchive)
                .returningZIO(Some(userOtpRowPending))
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            )

            userManagementUserArchivePutResult <- userManagementService.userManagementUserArchivePut().either
            serviceError = userManagementUserArchivePutResult.left.value

            _ = serviceError shouldBe ServiceError.TooManyRequestsError.OtpResendNotAllowedError(
              authedUser.userID,
              OtpType.UserArchive,
              createdAtPending.plusSeconds(userManagementConfig.otpUserArchiveResendAtOffset.toSeconds),
            )
          } yield ()
      }

      "fail with an UnexpectedError when the user details do not exist, emailing and storing nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser = arbitrarySample[AuthedUser]

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              organizationManagementRepositoryMock.getUserOrganizations
                .expects(authedUser.userID)
                .returningZIO(Nil)
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.UserArchive)
                .returningZIO(None)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(None)
                .once(),
            )

            userManagementUserArchivePutResult <- userManagementService.userManagementUserArchivePut().either
            serviceError = userManagementUserArchivePutResult.left.value

            _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
              s"User details not found for userID: [${authedUser.userID}] or the user is archived"
            )
          } yield ()
      }

      "fail with an UnexpectedError when the passcode email fails after every retry, storing nothing and leaving the wrong-try counter untouched" in withContext {
        context =>
          import context.*

          for {
            instantNow        = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser        = arbitrarySample[AuthedUser]
            userDetailsRow    = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
            otp               = arbitrarySample[Otp]
            serviceErrorEmail = ServiceError.InternalServerError.UnexpectedError("Failed to send email")

            sendUserArchiveOtpEmailCounter <- counterRef

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              organizationManagementRepositoryMock.getUserOrganizations
                .expects(authedUser.userID)
                .returningZIO(Nil)
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.UserArchive)
                .returningZIO(None)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
              emailClientMock.sendUserArchiveOtpEmail
                .expects(userDetailsRow.email, otp)
                .returns(sendUserArchiveOtpEmailCounter.incrementAndGet *> ZIO.fail(serviceErrorEmail))
                .once(),
            )

            userManagementUserArchivePutResult <- userManagementService.userManagementUserArchivePut().either
            serviceError = userManagementUserArchivePutResult.left.value

            _ = serviceError shouldBe serviceErrorEmail

            sendUserArchiveOtpEmailCount <- sendUserArchiveOtpEmailCounter.get

            _ = sendUserArchiveOtpEmailCount shouldBe userManagementConfig.sendUserArchiveOtpEmailMaxRetries + 1
          } yield ()
      }
    }

    "userManagementUserArchiveVerifyPut" should {
      "successfully archive the user, delete all their tokens and email the notice" in withContext { context =>
        import context.*

        for {
          instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser     = arbitrarySample[AuthedUser]
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
          userOtpRow     = arbitrarySample[UserOtpRow].copy(
            userID = authedUser.userID,
            otp = Otp.assume("ABC123"),
            otpType = OtpType.UserArchive,
            data = None,
            expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
          )
          userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.UserArchiveVerifyOTP,
            attempts = Attempts.assume(1),
          )
          userManagementUserArchiveVerifyPutRequestSmithy = smithy.UserManagementUserArchiveVerifyPutRequest(
            otpID = userOtpRow.otpID.value,
            otp = userOtpRow.otp.value,
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userOtpRepositoryMock.getUserOtp
              .expects(userOtpRow.otpID, authedUser.userID, OtpType.UserArchive)
              .returningZIO(Some(userOtpRow))
              .once(),
            userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.UserArchiveVerifyOTP)
              .returningZIO(userActionAttemptRow)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            userManagementRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(Some(userDetailsRow))
              .once(),
            organizationManagementRepositoryMock.getUserOrganizations
              .expects(authedUser.userID)
              .returningZIO(Nil)
              .once(),
            userTokenRepositoryMock.deleteAllUserTokens
              .expects(authedUser.userID)
              .returnsZIOUnit
              .once(),
            userManagementRepositoryMock.archiveUserDetails
              .expects(authedUser.userID)
              .returnsZIOUnit
              .once(),
            emailClientMock.sendUserArchivedEmail
              .expects(userDetailsRow.email)
              .returnsZIOUnit
              .once(),
          )

          _ <- userManagementService.userManagementUserArchiveVerifyPut(
            userManagementUserArchiveVerifyPutRequestSmithy
          )
        } yield ()
      }

      "successfully archive the user with a passcode at exactly its expiry" in withContext { context =>
        import context.*

        for {
          instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser     = arbitrarySample[AuthedUser]
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
          userOtpRow     = arbitrarySample[UserOtpRow].copy(
            userID = authedUser.userID,
            otp = Otp.assume("ABC123"),
            otpType = OtpType.UserArchive,
            data = None,
            expiresAt = ExpiresAt(instantNow),
          )
          userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.UserArchiveVerifyOTP,
            attempts = Attempts.assume(1),
          )
          userManagementUserArchiveVerifyPutRequestSmithy = smithy.UserManagementUserArchiveVerifyPutRequest(
            otpID = userOtpRow.otpID.value,
            otp = userOtpRow.otp.value,
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userOtpRepositoryMock.getUserOtp
              .expects(userOtpRow.otpID, authedUser.userID, OtpType.UserArchive)
              .returningZIO(Some(userOtpRow))
              .once(),
            userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.UserArchiveVerifyOTP)
              .returningZIO(userActionAttemptRow)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            userManagementRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(Some(userDetailsRow))
              .once(),
            organizationManagementRepositoryMock.getUserOrganizations
              .expects(authedUser.userID)
              .returningZIO(Nil)
              .once(),
            userTokenRepositoryMock.deleteAllUserTokens
              .expects(authedUser.userID)
              .returnsZIOUnit
              .once(),
            userManagementRepositoryMock.archiveUserDetails
              .expects(authedUser.userID)
              .returnsZIOUnit
              .once(),
            emailClientMock.sendUserArchivedEmail
              .expects(userDetailsRow.email)
              .returnsZIOUnit
              .once(),
          )

          _ <- userManagementService.userManagementUserArchiveVerifyPut(
            userManagementUserArchiveVerifyPutRequestSmithy
          )
        } yield ()
      }

      "successfully archive the user on the last allowed attempt" in withContext { context =>
        import context.*

        for {
          instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser     = arbitrarySample[AuthedUser]
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
          userOtpRow     = arbitrarySample[UserOtpRow].copy(
            userID = authedUser.userID,
            otp = Otp.assume("ABC123"),
            otpType = OtpType.UserArchive,
            data = None,
            expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
          )
          userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.UserArchiveVerifyOTP,
            attempts = Attempts.assume(userManagementConfig.otpVerifyAttemptsMaxRetries),
          )
          userManagementUserArchiveVerifyPutRequestSmithy = smithy.UserManagementUserArchiveVerifyPutRequest(
            otpID = userOtpRow.otpID.value,
            otp = userOtpRow.otp.value,
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userOtpRepositoryMock.getUserOtp
              .expects(userOtpRow.otpID, authedUser.userID, OtpType.UserArchive)
              .returningZIO(Some(userOtpRow))
              .once(),
            userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.UserArchiveVerifyOTP)
              .returningZIO(userActionAttemptRow)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            userManagementRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(Some(userDetailsRow))
              .once(),
            organizationManagementRepositoryMock.getUserOrganizations
              .expects(authedUser.userID)
              .returningZIO(Nil)
              .once(),
            userTokenRepositoryMock.deleteAllUserTokens
              .expects(authedUser.userID)
              .returnsZIOUnit
              .once(),
            userManagementRepositoryMock.archiveUserDetails
              .expects(authedUser.userID)
              .returnsZIOUnit
              .once(),
            emailClientMock.sendUserArchivedEmail
              .expects(userDetailsRow.email)
              .returnsZIOUnit
              .once(),
          )

          _ <- userManagementService.userManagementUserArchiveVerifyPut(
            userManagementUserArchiveVerifyPutRequestSmithy
          )
        } yield ()
      }

      "successfully archive the user with the dev passcode in dev mode" in withDevContext { context =>
        import context.*

        for {
          instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser     = arbitrarySample[AuthedUser]
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
          userOtpRow     = arbitrarySample[UserOtpRow].copy(
            userID = authedUser.userID,
            otp = Otp.assume("ABC123"),
            otpType = OtpType.UserArchive,
            data = None,
            expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
          )
          userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.UserArchiveVerifyOTP,
            attempts = Attempts.assume(1),
          )
          userManagementUserArchiveVerifyPutRequestSmithy = smithy.UserManagementUserArchiveVerifyPutRequest(
            otpID = userOtpRow.otpID.value,
            otp = "123QWE",
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userOtpRepositoryMock.getUserOtp
              .expects(userOtpRow.otpID, authedUser.userID, OtpType.UserArchive)
              .returningZIO(Some(userOtpRow))
              .once(),
            userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.UserArchiveVerifyOTP)
              .returningZIO(userActionAttemptRow)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            userManagementRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(Some(userDetailsRow))
              .once(),
            organizationManagementRepositoryMock.getUserOrganizations
              .expects(authedUser.userID)
              .returningZIO(Nil)
              .once(),
            userTokenRepositoryMock.deleteAllUserTokens
              .expects(authedUser.userID)
              .returnsZIOUnit
              .once(),
            userManagementRepositoryMock.archiveUserDetails
              .expects(authedUser.userID)
              .returnsZIOUnit
              .once(),
            emailClientMock.sendUserArchivedEmail
              .expects(userDetailsRow.email)
              .returnsZIOUnit
              .once(),
          )

          _ <- userManagementService.userManagementUserArchiveVerifyPut(
            userManagementUserArchiveVerifyPutRequestSmithy
          )
        } yield ()
      }

      "successfully archive the user even when the notice email fails after every retry" in withContext { context =>
        import context.*

        for {
          instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser     = arbitrarySample[AuthedUser]
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
          userOtpRow     = arbitrarySample[UserOtpRow].copy(
            userID = authedUser.userID,
            otp = Otp.assume("ABC123"),
            otpType = OtpType.UserArchive,
            data = None,
            expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
          )
          userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.UserArchiveVerifyOTP,
            attempts = Attempts.assume(1),
          )
          userManagementUserArchiveVerifyPutRequestSmithy = smithy.UserManagementUserArchiveVerifyPutRequest(
            otpID = userOtpRow.otpID.value,
            otp = userOtpRow.otp.value,
          )

          sendUserArchivedEmailCounter <- counterRef

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userOtpRepositoryMock.getUserOtp
              .expects(userOtpRow.otpID, authedUser.userID, OtpType.UserArchive)
              .returningZIO(Some(userOtpRow))
              .once(),
            userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.UserArchiveVerifyOTP)
              .returningZIO(userActionAttemptRow)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            userManagementRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(Some(userDetailsRow))
              .once(),
            organizationManagementRepositoryMock.getUserOrganizations
              .expects(authedUser.userID)
              .returningZIO(Nil)
              .once(),
            userTokenRepositoryMock.deleteAllUserTokens
              .expects(authedUser.userID)
              .returnsZIOUnit
              .once(),
            userManagementRepositoryMock.archiveUserDetails
              .expects(authedUser.userID)
              .returnsZIOUnit
              .once(),
            emailClientMock.sendUserArchivedEmail
              .expects(userDetailsRow.email)
              .returns(
                sendUserArchivedEmailCounter.incrementAndGet *> ZIO.fail(
                  ServiceError.InternalServerError.UnexpectedError("Failed to send email")
                )
              )
              .once(),
          )

          _ <- userManagementService.userManagementUserArchiveVerifyPut(
            userManagementUserArchiveVerifyPutRequestSmithy
          )

          sendUserArchivedEmailCount <- sendUserArchivedEmailCounter.get

          _ = sendUserArchivedEmailCount shouldBe userManagementConfig.sendUserArchivedEmailMaxRetries + 1
        } yield ()
      }

      "fail with an OtpVerifyError when the passcode is wrong, deleting and archiving nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser = arbitrarySample[AuthedUser]
            userOtpRow = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otp = Otp.assume("ABC123"),
              otpType = OtpType.UserArchive,
              data = None,
              expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.UserArchiveVerifyOTP,
              attempts = Attempts.assume(1),
            )
            userManagementUserArchiveVerifyPutRequestSmithy = smithy.UserManagementUserArchiveVerifyPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = "XYZ789",
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userOtpRepositoryMock.getUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.UserArchive)
                .returningZIO(Some(userOtpRow))
                .once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.UserArchiveVerifyOTP)
                .returningZIO(userActionAttemptRow)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            )

            userManagementUserArchiveVerifyPutResult <- userManagementService
              .userManagementUserArchiveVerifyPut(userManagementUserArchiveVerifyPutRequestSmithy)
              .either
            serviceError = userManagementUserArchiveVerifyPutResult.left.value

            _ = serviceError shouldBe ServiceError.BadRequestError.OtpVerifyError(
              s"Wrong OTP provided for otpID: [${userOtpRow.otpID}]"
            )
          } yield ()
      }

      "fail with a ValidationError when the OTP is invalid, reading nothing" in withContext { context =>
        import context.*

        for {
          authedUser                                      = arbitrarySample[AuthedUser]
          userManagementUserArchiveVerifyPutRequestSmithy =
            arbitrarySample[smithy.UserManagementUserArchiveVerifyPutRequest].copy(otp = "invalid-otp")

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once()
          )

          userManagementUserArchiveVerifyPutResult <- userManagementService
            .userManagementUserArchiveVerifyPut(userManagementUserArchiveVerifyPutRequestSmithy)
            .either
          serviceError = userManagementUserArchiveVerifyPutResult.left.value

          _ = serviceError shouldBe ServiceError.BadRequestError.ValidationError(
            invalidFields = List(InvalidFieldError(FieldInfo("/otp"), "Should match ^[A-Z0-9]{6}$", List("<redacted>")))
          )
        } yield ()
      }

      "fail with an OtpVerificationFailedError when no user archive passcode of the user matches the OTP ID, counting and deleting nothing" in withContext {
        context =>
          import context.*

          for {
            authedUser                                      = arbitrarySample[AuthedUser]
            userManagementUserArchiveVerifyPutRequestSmithy =
              arbitrarySample[smithy.UserManagementUserArchiveVerifyPutRequest]

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userOtpRepositoryMock.getUserOtp
                .expects(
                  OtpID.assume(userManagementUserArchiveVerifyPutRequestSmithy.otpID),
                  authedUser.userID,
                  OtpType.UserArchive,
                )
                .returningZIO(None)
                .once(),
            )

            userManagementUserArchiveVerifyPutResult <- userManagementService
              .userManagementUserArchiveVerifyPut(userManagementUserArchiveVerifyPutRequestSmithy)
              .either
            serviceError = userManagementUserArchiveVerifyPutResult.left.value

            _ = serviceError shouldBe ServiceError.UnauthorizedError.OtpVerificationFailedError(
              s"No OTP found for otpID: [${userManagementUserArchiveVerifyPutRequestSmithy.otpID}]"
            )
          } yield ()
      }

      "fail with an OtpVerificationFailedError and delete the passcode when the attempts are over the limit, without checking the passcode" in withContext {
        context =>
          import context.*

          for {
            instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser = arbitrarySample[AuthedUser]
            userOtpRow = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otp = Otp.assume("ABC123"),
              otpType = OtpType.UserArchive,
              data = None,
              expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.UserArchiveVerifyOTP,
              attempts = Attempts.assume(userManagementConfig.otpVerifyAttemptsMaxRetries + 1),
            )
            userManagementUserArchiveVerifyPutRequestSmithy = smithy.UserManagementUserArchiveVerifyPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userOtpRepositoryMock.getUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.UserArchive)
                .returningZIO(Some(userOtpRow))
                .once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.UserArchiveVerifyOTP)
                .returningZIO(userActionAttemptRow)
                .once(),
              userOtpRepositoryMock.deleteUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.UserArchive)
                .returnsZIOUnit
                .once(),
            )

            userManagementUserArchiveVerifyPutResult <- userManagementService
              .userManagementUserArchiveVerifyPut(userManagementUserArchiveVerifyPutRequestSmithy)
              .either
            serviceError = userManagementUserArchiveVerifyPutResult.left.value

            _ = serviceError shouldBe ServiceError.UnauthorizedError.OtpVerificationFailedError(
              s"OTP validation attempts exceeded for otpID: [${userOtpRow.otpID}]: attempts [${userActionAttemptRow.attempts.value}] reached max [${userManagementConfig.otpVerifyAttemptsMaxRetries}]"
            )
          } yield ()
      }

      "fail with an OtpVerificationFailedError and delete the passcode when it has expired" in withContext { context =>
        import context.*

        for {
          instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser = arbitrarySample[AuthedUser]
          userOtpRow = arbitrarySample[UserOtpRow].copy(
            userID = authedUser.userID,
            otp = Otp.assume("ABC123"),
            otpType = OtpType.UserArchive,
            data = None,
            expiresAt = ExpiresAt(instantNow.minusMillis(1)),
          )
          userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.UserArchiveVerifyOTP,
            attempts = Attempts.assume(1),
          )
          userManagementUserArchiveVerifyPutRequestSmithy = smithy.UserManagementUserArchiveVerifyPutRequest(
            otpID = userOtpRow.otpID.value,
            otp = userOtpRow.otp.value,
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userOtpRepositoryMock.getUserOtp
              .expects(userOtpRow.otpID, authedUser.userID, OtpType.UserArchive)
              .returningZIO(Some(userOtpRow))
              .once(),
            userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.UserArchiveVerifyOTP)
              .returningZIO(userActionAttemptRow)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            userOtpRepositoryMock.deleteUserOtp
              .expects(userOtpRow.otpID, authedUser.userID, OtpType.UserArchive)
              .returnsZIOUnit
              .once(),
          )

          userManagementUserArchiveVerifyPutResult <- userManagementService
            .userManagementUserArchiveVerifyPut(userManagementUserArchiveVerifyPutRequestSmithy)
            .either
          serviceError = userManagementUserArchiveVerifyPutResult.left.value

          _ = serviceError shouldBe ServiceError.UnauthorizedError.OtpVerificationFailedError(
            s"Expired OTP provided for otpID: [${userOtpRow.otpID}]"
          )
        } yield ()
      }

      "fail with a ForbiddenError when the user owns an active organization again, keeping the passcode and archiving nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser     = arbitrarySample[AuthedUser]
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
            userOtpRow     = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otp = Otp.assume("ABC123"),
              otpType = OtpType.UserArchive,
              data = None,
              expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.UserArchiveVerifyOTP,
              attempts = Attempts.assume(1),
            )
            userManagementUserArchiveVerifyPutRequestSmithy = smithy.UserManagementUserArchiveVerifyPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )
            organizationAndUserDetailsRowOwner = arbitrarySample[OrganizationAndUserDetailsRow]
              .copy(userRole = OrganizationUserRole.Owner)

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userOtpRepositoryMock.getUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.UserArchive)
                .returningZIO(Some(userOtpRow))
                .once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.UserArchiveVerifyOTP)
                .returningZIO(userActionAttemptRow)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              organizationManagementRepositoryMock.getUserOrganizations
                .expects(authedUser.userID)
                .returningZIO(List(organizationAndUserDetailsRowOwner))
                .once(),
            )

            userManagementUserArchiveVerifyPutResult <- userManagementService
              .userManagementUserArchiveVerifyPut(userManagementUserArchiveVerifyPutRequestSmithy)
              .either
            serviceError = userManagementUserArchiveVerifyPutResult.left.value

            _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidAction(
              "archiveUserDetails",
              s"User [${authedUser.userID}] owns organizations [${organizationAndUserDetailsRowOwner.organizationID}]; hand over ownership or archive them first",
            )
          } yield ()
      }

      "fail with an UnexpectedError when the user details do not exist, archiving nothing" in withContext { context =>
        import context.*

        for {
          instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser = arbitrarySample[AuthedUser]
          userOtpRow = arbitrarySample[UserOtpRow].copy(
            userID = authedUser.userID,
            otp = Otp.assume("ABC123"),
            otpType = OtpType.UserArchive,
            data = None,
            expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
          )
          userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.UserArchiveVerifyOTP,
            attempts = Attempts.assume(1),
          )
          userManagementUserArchiveVerifyPutRequestSmithy = smithy.UserManagementUserArchiveVerifyPutRequest(
            otpID = userOtpRow.otpID.value,
            otp = userOtpRow.otp.value,
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userOtpRepositoryMock.getUserOtp
              .expects(userOtpRow.otpID, authedUser.userID, OtpType.UserArchive)
              .returningZIO(Some(userOtpRow))
              .once(),
            userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.UserArchiveVerifyOTP)
              .returningZIO(userActionAttemptRow)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            userManagementRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(None)
              .once(),
          )

          userManagementUserArchiveVerifyPutResult <- userManagementService
            .userManagementUserArchiveVerifyPut(userManagementUserArchiveVerifyPutRequestSmithy)
            .either
          serviceError = userManagementUserArchiveVerifyPutResult.left.value

          _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
            s"User details not found for userID: [${authedUser.userID}] or the user is archived"
          )
        } yield ()
      }

      "fail with a RepositoryError when archiving the user fails after their tokens were deleted, sending no notice" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser     = arbitrarySample[AuthedUser]
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
            userOtpRow     = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otp = Otp.assume("ABC123"),
              otpType = OtpType.UserArchive,
              data = None,
              expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.UserArchiveVerifyOTP,
              attempts = Attempts.assume(1),
            )
            userManagementUserArchiveVerifyPutRequestSmithy = smithy.UserManagementUserArchiveVerifyPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )
            serviceErrorArchive = ServiceError.InternalServerError.RepositoryError(
              s"Failed to archive user details for userID: [${authedUser.userID}]",
              new RuntimeException("Database unavailable"),
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userOtpRepositoryMock.getUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.UserArchive)
                .returningZIO(Some(userOtpRow))
                .once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.UserArchiveVerifyOTP)
                .returningZIO(userActionAttemptRow)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              organizationManagementRepositoryMock.getUserOrganizations
                .expects(authedUser.userID)
                .returningZIO(Nil)
                .once(),
              userTokenRepositoryMock.deleteAllUserTokens
                .expects(authedUser.userID)
                .returnsZIOUnit
                .once(),
              userManagementRepositoryMock.archiveUserDetails
                .expects(authedUser.userID)
                .failingZIO(serviceErrorArchive)
                .once(),
            )

            userManagementUserArchiveVerifyPutResult <- userManagementService
              .userManagementUserArchiveVerifyPut(userManagementUserArchiveVerifyPutRequestSmithy)
              .either
            serviceError = userManagementUserArchiveVerifyPutResult.left.value

            _ = serviceError shouldBe serviceErrorArchive
          } yield ()
      }

    }

    "userManagementUserSignOutPut" should {
      "successfully delete all of the user's stored tokens, touching nothing else" in withContext { context =>
        import context.*

        for {
          authedUser = arbitrarySample[AuthedUser]

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userTokenRepositoryMock.deleteAllUserTokens
              .expects(authedUser.userID)
              .returnsZIOUnit
              .once(),
          )

          _ <- userManagementService.userManagementUserSignOutPut()
        } yield ()
      }

      "fail with a RepositoryError when deleting the user's tokens fails" in withContext { context =>
        import context.*

        for {
          authedUser           = arbitrarySample[AuthedUser]
          serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
            "Failed to deleteAllUserTokens",
            new RuntimeException("database failure"),
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userTokenRepositoryMock.deleteAllUserTokens
              .expects(authedUser.userID)
              .failingZIO(serviceErrorExpected)
              .once(),
          )

          userManagementUserSignOutPutResult <- userManagementService.userManagementUserSignOutPut().either
          serviceError = userManagementUserSignOutPutResult.left.value

          _ = serviceError shouldBe serviceErrorExpected
        } yield ()
      }
    }

    "userManagementUserPasswordPut" should {
      "successfully change the password, replace the user's tokens with a new pair and email the confirmation after it is retried" in withContext {
        context =>
          import context.*

          for {
            instantNow           = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser           = arbitrarySample[AuthedUser]
            passwordOld          = Password.assume("PasswordOld1!")
            passwordNew          = Password.assume("PasswordNew2!")
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PasswordChange,
              attempts = Attempts.assume(1),
            )
            userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(userID = authedUser.userID)
            userDetailsRow     = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
            passwordHashNew    = arbitrarySample[PasswordHash]
            accessJwt          = arbitrarySample[AccessJwt]
            refreshJwt         = arbitrarySample[RefreshJwt]
            userManagementUserPasswordPutRequestSmithy = smithy.UserManagementUserPasswordPutRequest(
              passwordOld = passwordOld.value,
              passwordNew = passwordNew.value,
            )

            sendPasswordChangeConfirmationEmailCounter <- counterRef

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PasswordChange)
                .returningZIO(userActionAttemptRow)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userCredentialsRepositoryMock.getUserCredentials
                .expects(authedUser.userID)
                .returningZIO(Some(userCredentialsRow))
                .once(),
              passwordServiceMock.verifyPassword
                .expects(passwordOld, userCredentialsRow.passwordHash)
                .returningZIO(true)
                .once(),
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PasswordChange)
                .returnsZIOUnit
                .once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              passwordServiceMock.hashPassword
                .expects(passwordNew)
                .returningZIO(passwordHashNew)
                .once(),
              userTokenRepositoryMock.deleteAllUserTokens
                .expects(authedUser.userID)
                .returnsZIOUnit
                .once(),
              userCredentialsRepositoryMock.updateUserCredentials
                .expects(authedUser.userID, passwordHashNew)
                .returnsZIOUnit
                .once(),
              jwtServiceMock.generateAccessToken
                .expects(authedUser.userID)
                .returningZIO(accessJwt)
                .once(),
              jwtServiceMock.generateRefreshToken
                .expects(authedUser.userID)
                .returningZIO(refreshJwt)
                .once(),
              userTokenRepositoryMock.upsertUserToken
                .expects(refreshJwt.tokenID, authedUser.userID, TokenType.RefreshToken, refreshJwt.expiresAt, None)
                .returnsZIOUnit
                .once(),
              emailClientMock.sendPasswordChangeConfirmationEmail
                .expects(userDetailsRow.email)
                .returns(
                  sendPasswordChangeConfirmationEmailCounter.incrementAndGet.flatMap(
                    sendPasswordChangeConfirmationEmailCount =>
                      ZIO
                        .when(
                          sendPasswordChangeConfirmationEmailCount <=
                            userManagementConfig.sendPasswordChangeConfirmationEmailMaxRetries
                        )(
                          ZIO.fail(ServiceError.InternalServerError.UnexpectedError("Failed to send email"))
                        )
                        .unit
                  )
                )
                .once(),
            )

            userManagementUserPasswordPutResponse <- userManagementService.userManagementUserPasswordPut(
              userManagementUserPasswordPutRequestSmithy
            )

            _ = userManagementUserPasswordPutResponse shouldBe smithy.UserManagementUserPasswordPutResponse(
              accessToken = accessJwt.accessToken.value,
              accessTokenExpiresInSeconds = accessJwt.expiresIn.toSeconds,
              refreshToken = refreshJwt.refreshToken.value,
            )

            sendPasswordChangeConfirmationEmailCount <- sendPasswordChangeConfirmationEmailCounter.get

            _ = sendPasswordChangeConfirmationEmailCount shouldBe
              userManagementConfig.sendPasswordChangeConfirmationEmailMaxRetries + 1
          } yield ()
      }

      "successfully change the password when the new password is the same as the old one" in withContext { context =>
        import context.*

        for {
          instantNow           = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser           = arbitrarySample[AuthedUser]
          passwordOld          = Password.assume("PasswordOld1!")
          userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PasswordChange,
            attempts = Attempts.assume(1),
          )
          userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(userID = authedUser.userID)
          userDetailsRow     = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
          passwordHashNew    = arbitrarySample[PasswordHash]
          accessJwt          = arbitrarySample[AccessJwt]
          refreshJwt         = arbitrarySample[RefreshJwt]
          userManagementUserPasswordPutRequestSmithy = smithy.UserManagementUserPasswordPutRequest(
            passwordOld = passwordOld.value,
            passwordNew = passwordOld.value,
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PasswordChange)
              .returningZIO(userActionAttemptRow)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            userCredentialsRepositoryMock.getUserCredentials
              .expects(authedUser.userID)
              .returningZIO(Some(userCredentialsRow))
              .once(),
            passwordServiceMock.verifyPassword
              .expects(passwordOld, userCredentialsRow.passwordHash)
              .returningZIO(true)
              .once(),
            userActionAttemptRepositoryMock.deleteUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PasswordChange)
              .returnsZIOUnit
              .once(),
            userManagementRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(Some(userDetailsRow))
              .once(),
            passwordServiceMock.hashPassword
              .expects(passwordOld)
              .returningZIO(passwordHashNew)
              .once(),
            userTokenRepositoryMock.deleteAllUserTokens
              .expects(authedUser.userID)
              .returnsZIOUnit
              .once(),
            userCredentialsRepositoryMock.updateUserCredentials
              .expects(authedUser.userID, passwordHashNew)
              .returnsZIOUnit
              .once(),
            jwtServiceMock.generateAccessToken
              .expects(authedUser.userID)
              .returningZIO(accessJwt)
              .once(),
            jwtServiceMock.generateRefreshToken
              .expects(authedUser.userID)
              .returningZIO(refreshJwt)
              .once(),
            userTokenRepositoryMock.upsertUserToken
              .expects(refreshJwt.tokenID, authedUser.userID, TokenType.RefreshToken, refreshJwt.expiresAt, None)
              .returnsZIOUnit
              .once(),
            emailClientMock.sendPasswordChangeConfirmationEmail
              .expects(userDetailsRow.email)
              .returnsZIOUnit
              .once(),
          )

          userManagementUserPasswordPutResponse <- userManagementService.userManagementUserPasswordPut(
            userManagementUserPasswordPutRequestSmithy
          )

          _ = userManagementUserPasswordPutResponse shouldBe smithy.UserManagementUserPasswordPutResponse(
            accessToken = accessJwt.accessToken.value,
            accessTokenExpiresInSeconds = accessJwt.expiresIn.toSeconds,
            refreshToken = refreshJwt.refreshToken.value,
          )
        } yield ()
      }

      "successfully change the password on the last allowed try" in withContext { context =>
        import context.*

        for {
          instantNow           = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser           = arbitrarySample[AuthedUser]
          passwordOld          = Password.assume("PasswordOld1!")
          passwordNew          = Password.assume("PasswordNew2!")
          userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PasswordChange,
            attempts = Attempts.assume(userManagementConfig.passwordChangeAttemptsMax),
            updatedAt = UpdatedAt(instantNow),
          )
          userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(userID = authedUser.userID)
          userDetailsRow     = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
          passwordHashNew    = arbitrarySample[PasswordHash]
          accessJwt          = arbitrarySample[AccessJwt]
          refreshJwt         = arbitrarySample[RefreshJwt]
          userManagementUserPasswordPutRequestSmithy = smithy.UserManagementUserPasswordPutRequest(
            passwordOld = passwordOld.value,
            passwordNew = passwordNew.value,
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PasswordChange)
              .returningZIO(userActionAttemptRow)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            userCredentialsRepositoryMock.getUserCredentials
              .expects(authedUser.userID)
              .returningZIO(Some(userCredentialsRow))
              .once(),
            passwordServiceMock.verifyPassword
              .expects(passwordOld, userCredentialsRow.passwordHash)
              .returningZIO(true)
              .once(),
            userActionAttemptRepositoryMock.deleteUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PasswordChange)
              .returnsZIOUnit
              .once(),
            userManagementRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(Some(userDetailsRow))
              .once(),
            passwordServiceMock.hashPassword
              .expects(passwordNew)
              .returningZIO(passwordHashNew)
              .once(),
            userTokenRepositoryMock.deleteAllUserTokens
              .expects(authedUser.userID)
              .returnsZIOUnit
              .once(),
            userCredentialsRepositoryMock.updateUserCredentials
              .expects(authedUser.userID, passwordHashNew)
              .returnsZIOUnit
              .once(),
            jwtServiceMock.generateAccessToken
              .expects(authedUser.userID)
              .returningZIO(accessJwt)
              .once(),
            jwtServiceMock.generateRefreshToken
              .expects(authedUser.userID)
              .returningZIO(refreshJwt)
              .once(),
            userTokenRepositoryMock.upsertUserToken
              .expects(refreshJwt.tokenID, authedUser.userID, TokenType.RefreshToken, refreshJwt.expiresAt, None)
              .returnsZIOUnit
              .once(),
            emailClientMock.sendPasswordChangeConfirmationEmail
              .expects(userDetailsRow.email)
              .returnsZIOUnit
              .once(),
          )

          userManagementUserPasswordPutResponse <- userManagementService.userManagementUserPasswordPut(
            userManagementUserPasswordPutRequestSmithy
          )

          _ = userManagementUserPasswordPutResponse shouldBe smithy.UserManagementUserPasswordPutResponse(
            accessToken = accessJwt.accessToken.value,
            accessTokenExpiresInSeconds = accessJwt.expiresIn.toSeconds,
            refreshToken = refreshJwt.refreshToken.value,
          )
        } yield ()
      }

      "successfully change the password once the block has lapsed, at exactly its end" in withContext { context =>
        import context.*

        for {
          instantNow           = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser           = arbitrarySample[AuthedUser]
          passwordOld          = Password.assume("PasswordOld1!")
          passwordNew          = Password.assume("PasswordNew2!")
          userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PasswordChange,
            attempts = Attempts.assume(userManagementConfig.passwordChangeAttemptsMax + 1),
            updatedAt = UpdatedAt(
              instantNow.minusSeconds(userManagementConfig.passwordChangeAttemptsBlockDuration.toSeconds)
            ),
          )
          userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(userID = authedUser.userID)
          userDetailsRow     = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
          passwordHashNew    = arbitrarySample[PasswordHash]
          accessJwt          = arbitrarySample[AccessJwt]
          refreshJwt         = arbitrarySample[RefreshJwt]
          userManagementUserPasswordPutRequestSmithy = smithy.UserManagementUserPasswordPutRequest(
            passwordOld = passwordOld.value,
            passwordNew = passwordNew.value,
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PasswordChange)
              .returningZIO(userActionAttemptRow)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            userCredentialsRepositoryMock.getUserCredentials
              .expects(authedUser.userID)
              .returningZIO(Some(userCredentialsRow))
              .once(),
            passwordServiceMock.verifyPassword
              .expects(passwordOld, userCredentialsRow.passwordHash)
              .returningZIO(true)
              .once(),
            userActionAttemptRepositoryMock.deleteUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PasswordChange)
              .returnsZIOUnit
              .once(),
            userManagementRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(Some(userDetailsRow))
              .once(),
            passwordServiceMock.hashPassword
              .expects(passwordNew)
              .returningZIO(passwordHashNew)
              .once(),
            userTokenRepositoryMock.deleteAllUserTokens
              .expects(authedUser.userID)
              .returnsZIOUnit
              .once(),
            userCredentialsRepositoryMock.updateUserCredentials
              .expects(authedUser.userID, passwordHashNew)
              .returnsZIOUnit
              .once(),
            jwtServiceMock.generateAccessToken
              .expects(authedUser.userID)
              .returningZIO(accessJwt)
              .once(),
            jwtServiceMock.generateRefreshToken
              .expects(authedUser.userID)
              .returningZIO(refreshJwt)
              .once(),
            userTokenRepositoryMock.upsertUserToken
              .expects(refreshJwt.tokenID, authedUser.userID, TokenType.RefreshToken, refreshJwt.expiresAt, None)
              .returnsZIOUnit
              .once(),
            emailClientMock.sendPasswordChangeConfirmationEmail
              .expects(userDetailsRow.email)
              .returnsZIOUnit
              .once(),
          )

          userManagementUserPasswordPutResponse <- userManagementService.userManagementUserPasswordPut(
            userManagementUserPasswordPutRequestSmithy
          )

          _ = userManagementUserPasswordPutResponse shouldBe smithy.UserManagementUserPasswordPutResponse(
            accessToken = accessJwt.accessToken.value,
            accessTokenExpiresInSeconds = accessJwt.expiresIn.toSeconds,
            refreshToken = refreshJwt.refreshToken.value,
          )
        } yield ()
      }

      "successfully change the password even when the confirmation email fails after every retry" in withContext {
        context =>
          import context.*

          for {
            instantNow           = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser           = arbitrarySample[AuthedUser]
            passwordOld          = Password.assume("PasswordOld1!")
            passwordNew          = Password.assume("PasswordNew2!")
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PasswordChange,
              attempts = Attempts.assume(1),
            )
            userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(userID = authedUser.userID)
            userDetailsRow     = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
            passwordHashNew    = arbitrarySample[PasswordHash]
            accessJwt          = arbitrarySample[AccessJwt]
            refreshJwt         = arbitrarySample[RefreshJwt]
            userManagementUserPasswordPutRequestSmithy = smithy.UserManagementUserPasswordPutRequest(
              passwordOld = passwordOld.value,
              passwordNew = passwordNew.value,
            )

            sendPasswordChangeConfirmationEmailCounter <- counterRef

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PasswordChange)
                .returningZIO(userActionAttemptRow)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userCredentialsRepositoryMock.getUserCredentials
                .expects(authedUser.userID)
                .returningZIO(Some(userCredentialsRow))
                .once(),
              passwordServiceMock.verifyPassword
                .expects(passwordOld, userCredentialsRow.passwordHash)
                .returningZIO(true)
                .once(),
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PasswordChange)
                .returnsZIOUnit
                .once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              passwordServiceMock.hashPassword
                .expects(passwordNew)
                .returningZIO(passwordHashNew)
                .once(),
              userTokenRepositoryMock.deleteAllUserTokens
                .expects(authedUser.userID)
                .returnsZIOUnit
                .once(),
              userCredentialsRepositoryMock.updateUserCredentials
                .expects(authedUser.userID, passwordHashNew)
                .returnsZIOUnit
                .once(),
              jwtServiceMock.generateAccessToken
                .expects(authedUser.userID)
                .returningZIO(accessJwt)
                .once(),
              jwtServiceMock.generateRefreshToken
                .expects(authedUser.userID)
                .returningZIO(refreshJwt)
                .once(),
              userTokenRepositoryMock.upsertUserToken
                .expects(refreshJwt.tokenID, authedUser.userID, TokenType.RefreshToken, refreshJwt.expiresAt, None)
                .returnsZIOUnit
                .once(),
              emailClientMock.sendPasswordChangeConfirmationEmail
                .expects(userDetailsRow.email)
                .returns(
                  sendPasswordChangeConfirmationEmailCounter.incrementAndGet *> ZIO.fail(
                    ServiceError.InternalServerError.UnexpectedError("Failed to send email")
                  )
                )
                .once(),
            )

            userManagementUserPasswordPutResponse <- userManagementService.userManagementUserPasswordPut(
              userManagementUserPasswordPutRequestSmithy
            )

            _ = userManagementUserPasswordPutResponse shouldBe smithy.UserManagementUserPasswordPutResponse(
              accessToken = accessJwt.accessToken.value,
              accessTokenExpiresInSeconds = accessJwt.expiresIn.toSeconds,
              refreshToken = refreshJwt.refreshToken.value,
            )

            sendPasswordChangeConfirmationEmailCount <- sendPasswordChangeConfirmationEmailCounter.get

            _ = sendPasswordChangeConfirmationEmailCount shouldBe
              userManagementConfig.sendPasswordChangeConfirmationEmailMaxRetries + 1
          } yield ()
      }

      "fail with a PasswordChangeInvalidCredentialsError when the old password is wrong, clearing, hashing and writing nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow           = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser           = arbitrarySample[AuthedUser]
            passwordOld          = Password.assume("PasswordOld1!")
            passwordNew          = Password.assume("PasswordNew2!")
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PasswordChange,
              attempts = Attempts.assume(1),
            )
            userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(userID = authedUser.userID)
            userManagementUserPasswordPutRequestSmithy = smithy.UserManagementUserPasswordPutRequest(
              passwordOld = passwordOld.value,
              passwordNew = passwordNew.value,
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PasswordChange)
                .returningZIO(userActionAttemptRow)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userCredentialsRepositoryMock.getUserCredentials
                .expects(authedUser.userID)
                .returningZIO(Some(userCredentialsRow))
                .once(),
              passwordServiceMock.verifyPassword
                .expects(passwordOld, userCredentialsRow.passwordHash)
                .returningZIO(false)
                .once(),
            )

            userManagementUserPasswordPutResult <- userManagementService
              .userManagementUserPasswordPut(userManagementUserPasswordPutRequestSmithy)
              .either
            serviceError = userManagementUserPasswordPutResult.left.value

            _ = serviceError shouldBe ServiceError.BadRequestError.PasswordChangeInvalidCredentialsError(
              authedUser.userID
            )
          } yield ()
      }

      "fail with a ValidationError when the new password breaks the rules, counting nothing" in withContext { context =>
        import context.*

        for {
          authedUser                                 = arbitrarySample[AuthedUser]
          userManagementUserPasswordPutRequestSmithy = smithy.UserManagementUserPasswordPutRequest(
            passwordOld = "PasswordOld1!",
            passwordNew = "short",
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once()
          )

          userManagementUserPasswordPutResult <- userManagementService
            .userManagementUserPasswordPut(userManagementUserPasswordPutRequestSmithy)
            .either
          serviceError = userManagementUserPasswordPutResult.left.value

          _ = serviceError shouldBe ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError(
                FieldInfo("/passwordNew"),
                "Should match ^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[@$!%#*^,?)(&._-])[A-Za-z\\d@$!%#*^,?)(&._-]{8,72}$",
                List("<redacted>"),
              )
            )
          )
        } yield ()
      }

      "fail with a PasswordChangeTooManyAttemptsError while blocked, one millisecond before the block lapses, reading no credentials" in withContext {
        context =>
          import context.*

          for {
            instantNow           = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser           = arbitrarySample[AuthedUser]
            passwordOld          = Password.assume("PasswordOld1!")
            passwordNew          = Password.assume("PasswordNew2!")
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PasswordChange,
              attempts = Attempts.assume(userManagementConfig.passwordChangeAttemptsMax + 1),
              updatedAt = UpdatedAt(
                instantNow
                  .minusSeconds(userManagementConfig.passwordChangeAttemptsBlockDuration.toSeconds)
                  .plusMillis(1)
              ),
            )
            userManagementUserPasswordPutRequestSmithy = smithy.UserManagementUserPasswordPutRequest(
              passwordOld = passwordOld.value,
              passwordNew = passwordNew.value,
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PasswordChange)
                .returningZIO(userActionAttemptRow)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            )

            userManagementUserPasswordPutResult <- userManagementService
              .userManagementUserPasswordPut(userManagementUserPasswordPutRequestSmithy)
              .either
            serviceError = userManagementUserPasswordPutResult.left.value

            _ = serviceError shouldBe ServiceError.TooManyRequestsError.PasswordChangeTooManyAttemptsError(
              authedUser.userID,
              ActionAttemptType.PasswordChange,
              userManagementConfig.passwordChangeAttemptsBlockDuration.toSeconds,
            )
          } yield ()
      }

      "fail with an UnexpectedError when the user credentials do not exist, after counting the try" in withContext {
        context =>
          import context.*

          for {
            instantNow           = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser           = arbitrarySample[AuthedUser]
            passwordOld          = Password.assume("PasswordOld1!")
            passwordNew          = Password.assume("PasswordNew2!")
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PasswordChange,
              attempts = Attempts.assume(1),
            )
            userManagementUserPasswordPutRequestSmithy = smithy.UserManagementUserPasswordPutRequest(
              passwordOld = passwordOld.value,
              passwordNew = passwordNew.value,
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PasswordChange)
                .returningZIO(userActionAttemptRow)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userCredentialsRepositoryMock.getUserCredentials
                .expects(authedUser.userID)
                .returningZIO(None)
                .once(),
            )

            userManagementUserPasswordPutResult <- userManagementService
              .userManagementUserPasswordPut(userManagementUserPasswordPutRequestSmithy)
              .either
            serviceError = userManagementUserPasswordPutResult.left.value

            _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
              s"User credentials not found for userID: [${authedUser.userID}]"
            )
          } yield ()
      }

      "fail with a RepositoryError when deleting the user's tokens fails, updating no credentials" in withContext {
        context =>
          import context.*

          for {
            instantNow           = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser           = arbitrarySample[AuthedUser]
            passwordOld          = Password.assume("PasswordOld1!")
            passwordNew          = Password.assume("PasswordNew2!")
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PasswordChange,
              attempts = Attempts.assume(1),
            )
            userCredentialsRow   = arbitrarySample[UserCredentialsRow].copy(userID = authedUser.userID)
            userDetailsRow       = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
            passwordHashNew      = arbitrarySample[PasswordHash]
            serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
              "Failed to deleteAllUserTokens",
              new RuntimeException("database failure"),
            )
            userManagementUserPasswordPutRequestSmithy = smithy.UserManagementUserPasswordPutRequest(
              passwordOld = passwordOld.value,
              passwordNew = passwordNew.value,
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PasswordChange)
                .returningZIO(userActionAttemptRow)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userCredentialsRepositoryMock.getUserCredentials
                .expects(authedUser.userID)
                .returningZIO(Some(userCredentialsRow))
                .once(),
              passwordServiceMock.verifyPassword
                .expects(passwordOld, userCredentialsRow.passwordHash)
                .returningZIO(true)
                .once(),
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PasswordChange)
                .returnsZIOUnit
                .once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              passwordServiceMock.hashPassword
                .expects(passwordNew)
                .returningZIO(passwordHashNew)
                .once(),
              userTokenRepositoryMock.deleteAllUserTokens
                .expects(authedUser.userID)
                .failingZIO(serviceErrorExpected)
                .once(),
            )

            userManagementUserPasswordPutResult <- userManagementService
              .userManagementUserPasswordPut(userManagementUserPasswordPutRequestSmithy)
              .either
            serviceError = userManagementUserPasswordPutResult.left.value

            _ = serviceError shouldBe serviceErrorExpected
          } yield ()
      }

      "fail with a RepositoryError when updating the credentials fails after the tokens were deleted, issuing no tokens and sending no email" in withContext {
        context =>
          import context.*

          for {
            instantNow           = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser           = arbitrarySample[AuthedUser]
            passwordOld          = Password.assume("PasswordOld1!")
            passwordNew          = Password.assume("PasswordNew2!")
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PasswordChange,
              attempts = Attempts.assume(1),
            )
            userCredentialsRow   = arbitrarySample[UserCredentialsRow].copy(userID = authedUser.userID)
            userDetailsRow       = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
            passwordHashNew      = arbitrarySample[PasswordHash]
            serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
              "Failed to updateUserCredentials",
              new RuntimeException("database failure"),
            )
            userManagementUserPasswordPutRequestSmithy = smithy.UserManagementUserPasswordPutRequest(
              passwordOld = passwordOld.value,
              passwordNew = passwordNew.value,
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PasswordChange)
                .returningZIO(userActionAttemptRow)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userCredentialsRepositoryMock.getUserCredentials
                .expects(authedUser.userID)
                .returningZIO(Some(userCredentialsRow))
                .once(),
              passwordServiceMock.verifyPassword
                .expects(passwordOld, userCredentialsRow.passwordHash)
                .returningZIO(true)
                .once(),
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PasswordChange)
                .returnsZIOUnit
                .once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              passwordServiceMock.hashPassword
                .expects(passwordNew)
                .returningZIO(passwordHashNew)
                .once(),
              userTokenRepositoryMock.deleteAllUserTokens
                .expects(authedUser.userID)
                .returnsZIOUnit
                .once(),
              userCredentialsRepositoryMock.updateUserCredentials
                .expects(authedUser.userID, passwordHashNew)
                .failingZIO(serviceErrorExpected)
                .once(),
            )

            userManagementUserPasswordPutResult <- userManagementService
              .userManagementUserPasswordPut(userManagementUserPasswordPutRequestSmithy)
              .either
            serviceError = userManagementUserPasswordPutResult.left.value

            _ = serviceError shouldBe serviceErrorExpected
          } yield ()
      }

      "fail with a RepositoryError when storing the new refresh token fails, sending no email" in withContext {
        context =>
          import context.*

          for {
            instantNow           = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser           = arbitrarySample[AuthedUser]
            passwordOld          = Password.assume("PasswordOld1!")
            passwordNew          = Password.assume("PasswordNew2!")
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = authedUser.userID,
              actionAttemptType = ActionAttemptType.PasswordChange,
              attempts = Attempts.assume(1),
            )
            userCredentialsRow   = arbitrarySample[UserCredentialsRow].copy(userID = authedUser.userID)
            userDetailsRow       = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
            passwordHashNew      = arbitrarySample[PasswordHash]
            accessJwt            = arbitrarySample[AccessJwt]
            refreshJwt           = arbitrarySample[RefreshJwt]
            serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
              "Failed to upsertUserToken",
              new RuntimeException("database failure"),
            )
            userManagementUserPasswordPutRequestSmithy = smithy.UserManagementUserPasswordPutRequest(
              passwordOld = passwordOld.value,
              passwordNew = passwordNew.value,
            )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PasswordChange)
                .returningZIO(userActionAttemptRow)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              userCredentialsRepositoryMock.getUserCredentials
                .expects(authedUser.userID)
                .returningZIO(Some(userCredentialsRow))
                .once(),
              passwordServiceMock.verifyPassword
                .expects(passwordOld, userCredentialsRow.passwordHash)
                .returningZIO(true)
                .once(),
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PasswordChange)
                .returnsZIOUnit
                .once(),
              userManagementRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              passwordServiceMock.hashPassword
                .expects(passwordNew)
                .returningZIO(passwordHashNew)
                .once(),
              userTokenRepositoryMock.deleteAllUserTokens
                .expects(authedUser.userID)
                .returnsZIOUnit
                .once(),
              userCredentialsRepositoryMock.updateUserCredentials
                .expects(authedUser.userID, passwordHashNew)
                .returnsZIOUnit
                .once(),
              jwtServiceMock.generateAccessToken
                .expects(authedUser.userID)
                .returningZIO(accessJwt)
                .once(),
              jwtServiceMock.generateRefreshToken
                .expects(authedUser.userID)
                .returningZIO(refreshJwt)
                .once(),
              userTokenRepositoryMock.upsertUserToken
                .expects(refreshJwt.tokenID, authedUser.userID, TokenType.RefreshToken, refreshJwt.expiresAt, None)
                .failingZIO(serviceErrorExpected)
                .once(),
            )

            userManagementUserPasswordPutResult <- userManagementService
              .userManagementUserPasswordPut(userManagementUserPasswordPutRequestSmithy)
              .either
            serviceError = userManagementUserPasswordPutResult.left.value

            _ = serviceError shouldBe serviceErrorExpected
          } yield ()
      }
    }
  }

  private final case class Context(
      userManagementConfig: UserManagementConfig,
      authStateMock: AuthState,
      userManagementRepositoryMock: UserManagementRepository,
      userOtpRepositoryMock: UserOtpRepository,
      userActionAttemptRepositoryMock: UserActionAttemptRepository,
      organizationManagementRepositoryMock: OrganizationManagementRepository,
      userTokenRepositoryMock: UserTokenRepository,
      userCredentialsRepositoryMock: UserCredentialsRepository,
      twilioClientMock: TwilioClient,
      emailClientMock: EmailClient,
      timeProviderMock: TimeProvider,
      otpGeneratorMock: OtpGenerator,
      passwordServiceMock: PasswordService,
      jwtServiceMock: JwtService,
      userManagementService: smithy.UserManagementService[ServiceTask],
  )

  private def withContext[A](f: Context => Task[A]): A =
    withContextAndIsDev(isDev = false)(f)

  private def withDevContext[A](f: Context => Task[A]): A =
    withContextAndIsDev(isDev = true)(f)

  private def withContextAndIsDev[A](isDev: Boolean)(f: Context => Task[A]): A =
    ZIO
      .serviceWithZIO[Context](f)
      .provide(
        ZLayer.fromFunction(Context.apply),
        ZLayer.succeed(
          UserManagementConfig(
            isDev = isDev,
            otpPhoneNumberChangeExpiresAtOffset = 5.minutes,
            otpPhoneNumberChangeResendAtOffset = 30.seconds,
            otpPhoneNumberChangeExpiryMargin = 30.seconds,
            sendPhoneNumberChangeOtpMaxRetries = 3,
            sendPhoneNumberChangeOtpRetryDelay = 100.millis,
            otpVerifyAttemptsMaxRetries = 5,
            phoneNumberChangeRequestMaxAttempts = 4,
            phoneNumberChangeRequestAttemptsWindow = 24.hours,
            otpUserArchiveExpiresAtOffset = 45.seconds,
            otpUserArchiveResendAtOffset = 30.seconds,
            sendUserArchiveOtpEmailMaxRetries = 3,
            sendUserArchiveOtpEmailRetryDelay = 100.millis,
            sendUserArchivedEmailMaxRetries = 5,
            sendUserArchivedEmailRetryDelay = 100.millis,
            passwordChangeAttemptsMax = 10,
            passwordChangeAttemptsBlockDuration = 15.minutes,
            sendPasswordChangeConfirmationEmailMaxRetries = 5,
            sendPasswordChangeConfirmationEmailRetryDelay = 100.millis,
          )
        ),
        ZLayer.succeed(PhoneNumberValidatorConfig(supportedPhoneRegions = Set("GB", "CY"))),
        ZLayer.succeed(mock[AuthState]),
        ZLayer.succeed(mock[UserManagementRepository]),
        ZLayer.succeed(mock[UserOtpRepository]),
        ZLayer.succeed(mock[UserActionAttemptRepository]),
        ZLayer.succeed(mock[OrganizationManagementRepository]),
        ZLayer.succeed(mock[UserTokenRepository]),
        ZLayer.succeed(mock[UserCredentialsRepository]),
        ZLayer.succeed(mock[TwilioClient]),
        ZLayer.succeed(mock[EmailClient]),
        ZLayer.succeed(mock[TimeProvider]),
        ZLayer.succeed(mock[OtpGenerator]),
        ZLayer.succeed(mock[PasswordService]),
        ZLayer.succeed(mock[JwtService]),
        UserManagementService.local,
        UserManagementRequestValidator.live,
        PhoneNumberDomainValidator.live,
        PhoneNumberUtil.live,
      )
      .zioValue
}
