package io.mesazon.gateway.fun

import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.domain.gateway.ServiceError.BadRequestError.InvalidFieldError
import io.mesazon.gateway.clients.TwilioClient
import io.mesazon.gateway.config.*
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.repository.{UserActionAttemptRepository, UserDetailsRepository, UserOtpRepository}
import io.mesazon.gateway.service.*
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

class UserManagementServiceSpec extends ZWordSpecBase, UserManagementSmithyArbitraries, RepositoryArbitraries {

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
            userDetailsRepositoryMock.getUserDetails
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
            userDetailsRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(None)
              .once(),
          )

          userManagementUserGetResult <- userManagementService.userManagementUserGet().either
          serviceError = userManagementUserGetResult.left.value

          _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
            s"User details not found for userID: [${authedUser.userID}]"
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
            userDetailsRepositoryMock.getUserDetails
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
            userDetailsRepositoryMock.getUserDetails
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
            userDetailsRepositoryMock.getUserDetails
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
      "successfully change the full name, writing the onboard stage PhoneVerified unchanged" in withContext { context =>
        import context.*

        for {
          authedUser                         = arbitrarySample[AuthedUser]
          userManagementUserPutRequest       = arbitrarySample[UserManagementUserPutRequest]
          userManagementUserPutRequestSmithy =
            userManagementUserPutRequest.transformInto[smithy.UserManagementUserPutRequest]
          userDetailsRowUpdated = arbitrarySample[UserDetailsRow].copy(
            userID = authedUser.userID,
            fullName = Some(userManagementUserPutRequest.fullName),
            onboardStage = OnboardStage.PhoneVerified,
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userDetailsRepositoryMock.updateUserDetails
              .expects(authedUser.userID, OnboardStage.PhoneVerified, Some(userManagementUserPutRequest.fullName), None)
              .returningZIO(userDetailsRowUpdated)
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
                "fullName",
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
            "Failed to updateUserDetails",
            new RuntimeException("database failure"),
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userDetailsRepositoryMock.updateUserDetails
              .expects(authedUser.userID, OnboardStage.PhoneVerified, Some(userManagementUserPutRequest.fullName), None)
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
            instantNow                              = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser                              = arbitrarySample[AuthedUser]
            userManagementUserPhoneNumberPutRequest =
              arbitrarySample[UserManagementUserPhoneNumberPutRequest]
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == userManagementUserPhoneNumberPutRequest.phoneNumber)
              .next()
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

            _ = phoneNumberCurrent shouldNot equal(userManagementUserPhoneNumberPutRequest.phoneNumber)

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userDetailsRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userDetailsRepositoryMock.isUniqueUserPhoneNumber
                .expects(
                  userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164,
                  Some(authedUser.userID),
                )
                .returningZIO(true)
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(None)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
              twilioClientMock.sendOtpSms
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164, otp)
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
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returnsZIOUnit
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
            instantNow                              = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser                              = arbitrarySample[AuthedUser]
            userManagementUserPhoneNumberPutRequest =
              arbitrarySample[UserManagementUserPhoneNumberPutRequest]
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == userManagementUserPhoneNumberPutRequest.phoneNumber)
              .next()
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

            _ = phoneNumberCurrent shouldNot equal(userManagementUserPhoneNumberPutRequest.phoneNumber)

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userDetailsRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userDetailsRepositoryMock.isUniqueUserPhoneNumber
                .expects(
                  userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164,
                  Some(authedUser.userID),
                )
                .returningZIO(true)
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(Some(userOtpRowPending))
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
              twilioClientMock.sendOtpSms
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164, otp)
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
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returnsZIOUnit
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
            instantNow                              = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser                              = arbitrarySample[AuthedUser]
            userManagementUserPhoneNumberPutRequest =
              arbitrarySample[UserManagementUserPhoneNumberPutRequest]
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == userManagementUserPhoneNumberPutRequest.phoneNumber)
              .next()
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberCurrent),
            )
            userOtpRowPending = arbitrarySample[UserOtpRow].copy(
              userID = authedUser.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(arbitrarySample[PhoneNumber])),
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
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

            _ = phoneNumberCurrent shouldNot equal(userManagementUserPhoneNumberPutRequest.phoneNumber)

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userDetailsRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userDetailsRepositoryMock.isUniqueUserPhoneNumber
                .expects(
                  userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164,
                  Some(authedUser.userID),
                )
                .returningZIO(true)
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(Some(userOtpRowPending))
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
              twilioClientMock.sendOtpSms
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164, otp)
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
              userActionAttemptRepositoryMock.deleteUserActionAttempt
                .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .returnsZIOUnit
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

      "successfully return the waiting passcode's ID and remaining timers without texting or storing when asked again before the resend timer runs out, even for a different number" in withContext {
        context =>
          import context.*

          for {
            instantNow                              = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser                              = arbitrarySample[AuthedUser]
            userManagementUserPhoneNumberPutRequest =
              arbitrarySample[UserManagementUserPhoneNumberPutRequest]
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == userManagementUserPhoneNumberPutRequest.phoneNumber)
              .next()
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberCurrent),
            )
            phoneNumberPending = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == userManagementUserPhoneNumberPutRequest.phoneNumber)
              .next()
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

            _ = phoneNumberPending shouldNot equal(userManagementUserPhoneNumberPutRequest.phoneNumber)

            _ = phoneNumberCurrent shouldNot equal(userManagementUserPhoneNumberPutRequest.phoneNumber)

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userDetailsRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userDetailsRepositoryMock.isUniqueUserPhoneNumber
                .expects(
                  userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164,
                  Some(authedUser.userID),
                )
                .returningZIO(true)
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(Some(userOtpRowPending))
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            )

            userManagementUserPhoneNumberPutResponse <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)

            _ = userManagementUserPhoneNumberPutResponse shouldBe
              smithy.UserManagementUserPhoneNumberPutResponse(
                otpID = userOtpRowPending.otpID.value,
                otpExpiresInSeconds = 35L,
                otpResendInSeconds = 20L,
              )
          } yield ()
      }

      "successfully text a new passcode after the text fails and is retried" in withContext { context =>
        import context.*

        for {
          instantNow                              = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser                              = arbitrarySample[AuthedUser]
          userManagementUserPhoneNumberPutRequest =
            arbitrarySample[UserManagementUserPhoneNumberPutRequest]
          userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
            .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
          phoneNumberCurrent = Iterator
            .continually(arbitrarySample[PhoneNumber])
            .dropWhile(_ == userManagementUserPhoneNumberPutRequest.phoneNumber)
            .next()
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

          _ = phoneNumberCurrent shouldNot equal(userManagementUserPhoneNumberPutRequest.phoneNumber)

          sendOtpSmsCounter <- counterRef

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userDetailsRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(Some(userDetailsRow))
              .once(),
            userDetailsRepositoryMock.isUniqueUserPhoneNumber
              .expects(
                userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164,
                Some(authedUser.userID),
              )
              .returningZIO(true)
              .once(),
            userOtpRepositoryMock.getUserOtpByUserID
              .expects(authedUser.userID, OtpType.PhoneNumberChange)
              .returningZIO(None)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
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
            userActionAttemptRepositoryMock.deleteUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
              .returnsZIOUnit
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
          instantNow                              = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          authedUser                              = arbitrarySample[AuthedUser]
          userManagementUserPhoneNumberPutRequest =
            arbitrarySample[UserManagementUserPhoneNumberPutRequest]
          userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
            .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
          phoneNumberCurrent = Iterator
            .continually(arbitrarySample[PhoneNumber])
            .dropWhile(_ == userManagementUserPhoneNumberPutRequest.phoneNumber)
            .next()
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

          _ = phoneNumberCurrent shouldNot equal(userManagementUserPhoneNumberPutRequest.phoneNumber)

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userDetailsRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(Some(userDetailsRow))
              .once(),
            userDetailsRepositoryMock.isUniqueUserPhoneNumber
              .expects(
                userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164,
                Some(authedUser.userID),
              )
              .returningZIO(true)
              .once(),
            userOtpRepositoryMock.getUserOtpByUserID
              .expects(authedUser.userID, OtpType.PhoneNumberChange)
              .returningZIO(None)
              .once(),
            (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
            (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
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
            userActionAttemptRepositoryMock.deleteUserActionAttempt
              .expects(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
              .returnsZIOUnit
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
                "phoneCountryCode",
                "PhoneRegion is not supported, phoneCountryCode: [+123], phoneNationalNumber: [12345678], supportedPhoneRegions: [GB,CY], error: [None]",
                List("+123"),
              ),
              InvalidFieldError(
                "phoneNationalNumber",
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
              userDetailsRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(None)
                .once(),
            )

            userManagementUserPhoneNumberPutRequestResult <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberPutRequestResult.left.value

            _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
              s"User details not found for userID: [${authedUser.userID}]"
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
              userDetailsRepositoryMock.getUserDetails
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
              userDetailsRepositoryMock.getUserDetails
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

      "fail with a ValidationError when the number is already on the account, texting and storing nothing" in withContext {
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
              userDetailsRepositoryMock.getUserDetails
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
                  "phoneNumber",
                  "The phone number is already on this account",
                  Seq(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164.value),
                )
              )
            )
          } yield ()
      }

      "fail with a UniqueConstraintViolation ConflictError when the number belongs to a different account, texting and storing nothing" in withContext {
        context =>
          import context.*

          for {
            authedUser                              = arbitrarySample[AuthedUser]
            userManagementUserPhoneNumberPutRequest =
              arbitrarySample[UserManagementUserPhoneNumberPutRequest]
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == userManagementUserPhoneNumberPutRequest.phoneNumber)
              .next()
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberCurrent),
            )

            _ = phoneNumberCurrent shouldNot equal(userManagementUserPhoneNumberPutRequest.phoneNumber)

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userDetailsRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userDetailsRepositoryMock.isUniqueUserPhoneNumber
                .expects(
                  userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164,
                  Some(authedUser.userID),
                )
                .returningZIO(false)
                .once(),
            )

            userManagementUserPhoneNumberPutResult <- userManagementService
              .userManagementUserPhoneNumberPut(userManagementUserPhoneNumberPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberPutResult.left.value

            _ = serviceError shouldBe a[ServiceError.ConflictError.UniqueConstraintViolation]
            _ = serviceError.message shouldBe "The phone number given already belongs to a different account"
            _ = serviceError.underlying.value shouldBe a[IllegalStateException]
            _ = serviceError.underlying.value.getMessage shouldBe
              s"Phone number [${userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164}] already belongs to a different account"
          } yield ()
      }

      "fail with a RepositoryError when checking the phone number uniqueness fails, texting and storing nothing" in withContext {
        context =>
          import context.*

          for {
            authedUser                              = arbitrarySample[AuthedUser]
            userManagementUserPhoneNumberPutRequest =
              arbitrarySample[UserManagementUserPhoneNumberPutRequest]
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == userManagementUserPhoneNumberPutRequest.phoneNumber)
              .next()
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberCurrent),
            )
            serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
              "Failed to check phone number uniqueness",
              new RuntimeException("database failure"),
            )

            _ = phoneNumberCurrent shouldNot equal(userManagementUserPhoneNumberPutRequest.phoneNumber)

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userDetailsRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userDetailsRepositoryMock.isUniqueUserPhoneNumber
                .expects(
                  userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164,
                  Some(authedUser.userID),
                )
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

      "fail with an UnexpectedError when the passcode text fails after every retry, storing nothing and leaving the counter" in withContext {
        context =>
          import context.*

          for {
            instantNow                              = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser                              = arbitrarySample[AuthedUser]
            userManagementUserPhoneNumberPutRequest =
              arbitrarySample[UserManagementUserPhoneNumberPutRequest]
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == userManagementUserPhoneNumberPutRequest.phoneNumber)
              .next()
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberCurrent),
            )
            otp                  = arbitrarySample[Otp]
            serviceErrorExpected = ServiceError.InternalServerError.UnexpectedError("Failed to send sms")

            _ = phoneNumberCurrent shouldNot equal(userManagementUserPhoneNumberPutRequest.phoneNumber)

            sendOtpSmsCounter <- counterRef

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userDetailsRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userDetailsRepositoryMock.isUniqueUserPhoneNumber
                .expects(
                  userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164,
                  Some(authedUser.userID),
                )
                .returningZIO(true)
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(None)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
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

      "fail with a RepositoryError when storing the pending change fails after the passcode was texted, leaving the counter" in withContext {
        context =>
          import context.*

          for {
            instantNow                              = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            authedUser                              = arbitrarySample[AuthedUser]
            userManagementUserPhoneNumberPutRequest =
              arbitrarySample[UserManagementUserPhoneNumberPutRequest]
            userManagementUserPhoneNumberPutRequestSmithy = userManagementUserPhoneNumberPutRequest
              .transformInto[smithy.UserManagementUserPhoneNumberPutRequest]
            phoneNumberCurrent = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == userManagementUserPhoneNumberPutRequest.phoneNumber)
              .next()
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberCurrent),
            )
            otp                  = arbitrarySample[Otp]
            serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
              "Failed to upsert user OTP",
              new RuntimeException("database failure"),
            )

            _ = phoneNumberCurrent shouldNot equal(userManagementUserPhoneNumberPutRequest.phoneNumber)

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userDetailsRepositoryMock.getUserDetails
                .expects(authedUser.userID)
                .returningZIO(Some(userDetailsRow))
                .once(),
              userDetailsRepositoryMock.isUniqueUserPhoneNumber
                .expects(
                  userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164,
                  Some(authedUser.userID),
                )
                .returningZIO(true)
                .once(),
              userOtpRepositoryMock.getUserOtpByUserID
                .expects(authedUser.userID, OtpType.PhoneNumberChange)
                .returningZIO(None)
                .once(),
              (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
              (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
              twilioClientMock.sendOtpSms
                .expects(userManagementUserPhoneNumberPutRequest.phoneNumber.phoneNumberE164, otp)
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
    }

    "userManagementUserPhoneNumberConfirmPut" should {
      "successfully switch the account to the pending number, delete the pending change and reset the counter" in withContext {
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
            userDetailsRowUpdated = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberPending),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userManagementUserPhoneNumberConfirmPutRequestSmithy =
              smithy.UserManagementUserPhoneNumberConfirmPutRequest(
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
              userDetailsRepositoryMock.updateUserDetails
                .expects(authedUser.userID, OnboardStage.PhoneVerified, None, Some(phoneNumberPending))
                .returningZIO(userDetailsRowUpdated)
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

            _ <- userManagementService.userManagementUserPhoneNumberConfirmPut(
              userManagementUserPhoneNumberConfirmPutRequestSmithy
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
          userDetailsRowUpdated = arbitrarySample[UserDetailsRow].copy(
            userID = authedUser.userID,
            phoneNumber = Some(phoneNumberPending),
            onboardStage = OnboardStage.PhoneVerified,
          )
          userManagementUserPhoneNumberConfirmPutRequestSmithy =
            smithy.UserManagementUserPhoneNumberConfirmPutRequest(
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
            userDetailsRepositoryMock.updateUserDetails
              .expects(authedUser.userID, OnboardStage.PhoneVerified, None, Some(phoneNumberPending))
              .returningZIO(userDetailsRowUpdated)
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

          _ <- userManagementService.userManagementUserPhoneNumberConfirmPut(
            userManagementUserPhoneNumberConfirmPutRequestSmithy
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
          userDetailsRowUpdated = arbitrarySample[UserDetailsRow].copy(
            userID = authedUser.userID,
            phoneNumber = Some(phoneNumberPending),
            onboardStage = OnboardStage.PhoneVerified,
          )
          userManagementUserPhoneNumberConfirmPutRequestSmithy =
            smithy.UserManagementUserPhoneNumberConfirmPutRequest(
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
            userDetailsRepositoryMock.updateUserDetails
              .expects(authedUser.userID, OnboardStage.PhoneVerified, None, Some(phoneNumberPending))
              .returningZIO(userDetailsRowUpdated)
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

          _ <- userManagementService.userManagementUserPhoneNumberConfirmPut(
            userManagementUserPhoneNumberConfirmPutRequestSmithy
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
            otp = Iterator.continually(arbitrarySample[Otp]).dropWhile(_ == otpDev).next(),
            expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
          )
          userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
            attempts = Attempts.assume(1),
          )
          userDetailsRowUpdated = arbitrarySample[UserDetailsRow].copy(
            userID = authedUser.userID,
            phoneNumber = Some(phoneNumberPending),
            onboardStage = OnboardStage.PhoneVerified,
          )
          userManagementUserPhoneNumberConfirmPutRequestSmithy =
            smithy.UserManagementUserPhoneNumberConfirmPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = otpDev.value,
            )

          _ = userOtpRow.otp shouldNot equal(otpDev)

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
            userDetailsRepositoryMock.updateUserDetails
              .expects(authedUser.userID, OnboardStage.PhoneVerified, None, Some(phoneNumberPending))
              .returningZIO(userDetailsRowUpdated)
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

          _ <- userManagementService.userManagementUserPhoneNumberConfirmPut(
            userManagementUserPhoneNumberConfirmPutRequestSmithy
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
            userDetailsRowUpdated = arbitrarySample[UserDetailsRow].copy(
              userID = authedUser.userID,
              phoneNumber = Some(phoneNumberPending),
              onboardStage = OnboardStage.PhoneVerified,
            )
            repositoryErrorDeleteUserOtp = ServiceError.InternalServerError.RepositoryError(
              "Failed to delete user OTP",
              new RuntimeException("database failure"),
            )
            userManagementUserPhoneNumberConfirmPutRequestSmithy =
              smithy.UserManagementUserPhoneNumberConfirmPutRequest(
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
              userDetailsRepositoryMock.updateUserDetails
                .expects(authedUser.userID, OnboardStage.PhoneVerified, None, Some(phoneNumberPending))
                .returningZIO(userDetailsRowUpdated)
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
              .userManagementUserPhoneNumberConfirmPut(userManagementUserPhoneNumberConfirmPutRequestSmithy)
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
            otpType = OtpType.PhoneNumberChange,
            data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
            expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
          )
          otpWrong             = Iterator.continually(arbitrarySample[Otp]).dropWhile(_ == userOtpRow.otp).next()
          userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
            attempts = Attempts.assume(1),
          )
          userManagementUserPhoneNumberConfirmPutRequestSmithy =
            smithy.UserManagementUserPhoneNumberConfirmPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = otpWrong.value,
            )

          _ = otpWrong shouldNot equal(userOtpRow.otp)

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

          userManagementUserPhoneNumberConfirmPutResult <- userManagementService
            .userManagementUserPhoneNumberConfirmPut(userManagementUserPhoneNumberConfirmPutRequestSmithy)
            .either
          serviceError = userManagementUserPhoneNumberConfirmPutResult.left.value

          _ = serviceError shouldBe ServiceError.BadRequestError.OtpVerifyError(
            s"Wrong OTP provided for otpID: [${userOtpRow.otpID}]"
          )
        } yield ()
      }

      "fail with a ValidationError when the OTP is invalid, reading nothing" in withContext { context =>
        import context.*

        for {
          authedUser                                           = arbitrarySample[AuthedUser]
          userManagementUserPhoneNumberConfirmPutRequestSmithy =
            arbitrarySample[smithy.UserManagementUserPhoneNumberConfirmPutRequest].copy(otp = "invalid-otp")

          _ = (() => authStateMock.get).expects().returningZIO(authedUser).once()

          userManagementUserPhoneNumberConfirmPutResult <- userManagementService
            .userManagementUserPhoneNumberConfirmPut(userManagementUserPhoneNumberConfirmPutRequestSmithy)
            .either
          serviceError = userManagementUserPhoneNumberConfirmPutResult.left.value

          _ = serviceError shouldBe ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError("otp", "Should match ^[A-Z0-9]{6}$", List("invalid-otp"))
            )
          )
        } yield ()
      }

      "fail with an OtpVerificationFailedError when no phone number change passcode of the user matches the OTP ID, counting and deleting nothing" in withContext {
        context =>
          import context.*

          for {
            authedUser                                           = arbitrarySample[AuthedUser]
            userManagementUserPhoneNumberConfirmPutRequestSmithy =
              arbitrarySample[smithy.UserManagementUserPhoneNumberConfirmPutRequest]

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userOtpRepositoryMock.getUserOtp
                .expects(
                  OtpID.assume(userManagementUserPhoneNumberConfirmPutRequestSmithy.otpID),
                  authedUser.userID,
                  OtpType.PhoneNumberChange,
                )
                .returningZIO(None)
                .once(),
            )

            userManagementUserPhoneNumberConfirmPutResult <- userManagementService
              .userManagementUserPhoneNumberConfirmPut(userManagementUserPhoneNumberConfirmPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberConfirmPutResult.left.value

            _ = serviceError shouldBe ServiceError.UnauthorizedError.OtpVerificationFailedError(
              s"No OTP found for otpID: [${userManagementUserPhoneNumberConfirmPutRequestSmithy.otpID}]"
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
            userManagementUserPhoneNumberConfirmPutRequestSmithy =
              smithy.UserManagementUserPhoneNumberConfirmPutRequest(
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

            userManagementUserPhoneNumberConfirmPutResult <- userManagementService
              .userManagementUserPhoneNumberConfirmPut(userManagementUserPhoneNumberConfirmPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberConfirmPutResult.left.value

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
            userManagementUserPhoneNumberConfirmPutRequestSmithy =
              smithy.UserManagementUserPhoneNumberConfirmPutRequest(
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

            userManagementUserPhoneNumberConfirmPutResult <- userManagementService
              .userManagementUserPhoneNumberConfirmPut(userManagementUserPhoneNumberConfirmPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberConfirmPutResult.left.value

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
            userManagementUserPhoneNumberConfirmPutRequestSmithy =
              smithy.UserManagementUserPhoneNumberConfirmPutRequest(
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

            userManagementUserPhoneNumberConfirmPutResult <- userManagementService
              .userManagementUserPhoneNumberConfirmPut(userManagementUserPhoneNumberConfirmPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberConfirmPutResult.left.value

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
            userManagementUserPhoneNumberConfirmPutRequestSmithy =
              smithy.UserManagementUserPhoneNumberConfirmPutRequest(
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

            userManagementUserPhoneNumberConfirmPutResult <- userManagementService
              .userManagementUserPhoneNumberConfirmPut(userManagementUserPhoneNumberConfirmPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberConfirmPutResult.left.value

            _ = serviceError shouldBe ServiceError.UnauthorizedError.OtpVerificationFailedError(
              s"Expired OTP provided for otpID: [${userOtpRow.otpID}]"
            )
          } yield ()
      }

      "fail with a UniqueConstraintViolation ConflictError and delete the pending change when the number was taken by another account since the request, leaving the counter" in withContext {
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
            userManagementUserPhoneNumberConfirmPutRequestSmithy =
              smithy.UserManagementUserPhoneNumberConfirmPutRequest(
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
              userDetailsRepositoryMock.updateUserDetails
                .expects(authedUser.userID, OnboardStage.PhoneVerified, None, Some(phoneNumberPending))
                .failingZIO(serviceErrorExpected)
                .once(),
              userOtpRepositoryMock.deleteUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .returnsZIOUnit
                .once(),
            )

            userManagementUserPhoneNumberConfirmPutResult <- userManagementService
              .userManagementUserPhoneNumberConfirmPut(userManagementUserPhoneNumberConfirmPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberConfirmPutResult.left.value

            _ = serviceError shouldBe serviceErrorExpected
          } yield ()
      }

      "fail with a UniqueConstraintViolation ConflictError when the number was taken by another account since the request, even when deleting the OTP fails" in withContext {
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
            userManagementUserPhoneNumberConfirmPutRequestSmithy =
              smithy.UserManagementUserPhoneNumberConfirmPutRequest(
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
              userDetailsRepositoryMock.updateUserDetails
                .expects(authedUser.userID, OnboardStage.PhoneVerified, None, Some(phoneNumberPending))
                .failingZIO(serviceErrorExpected)
                .once(),
              userOtpRepositoryMock.deleteUserOtp
                .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberChange)
                .failingZIO(repositoryErrorDeleteUserOtp)
                .once(),
            )

            userManagementUserPhoneNumberConfirmPutResult <- userManagementService
              .userManagementUserPhoneNumberConfirmPut(userManagementUserPhoneNumberConfirmPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberConfirmPutResult.left.value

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
            userManagementUserPhoneNumberConfirmPutRequestSmithy =
              smithy.UserManagementUserPhoneNumberConfirmPutRequest(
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

            userManagementUserPhoneNumberConfirmPutResult <- userManagementService
              .userManagementUserPhoneNumberConfirmPut(userManagementUserPhoneNumberConfirmPutRequestSmithy)
              .either
            serviceError = userManagementUserPhoneNumberConfirmPutResult.left.value

            _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
              s"Phone number change OTP has no phone number for otpID: [${userOtpRow.otpID}]"
            )
          } yield ()
      }
    }
  }

  private final case class Context(
      userManagementConfig: UserManagementConfig,
      authStateMock: AuthState,
      userDetailsRepositoryMock: UserDetailsRepository,
      userOtpRepositoryMock: UserOtpRepository,
      userActionAttemptRepositoryMock: UserActionAttemptRepository,
      twilioClientMock: TwilioClient,
      timeProviderMock: TimeProvider,
      otpGeneratorMock: OtpGenerator,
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
            otpPhoneNumberChangeExpiresAtOffset = 45.seconds,
            otpPhoneNumberChangeResendAtOffset = 30.seconds,
            sendPhoneNumberChangeOtpMaxRetries = 3,
            sendPhoneNumberChangeOtpRetryDelay = 100.millis,
            otpVerifyAttemptsMaxRetries = 5,
          )
        ),
        ZLayer.succeed(PhoneNumberValidatorConfig(supportedPhoneRegions = Set("GB", "CY"))),
        ZLayer.succeed(mock[AuthState]),
        ZLayer.succeed(mock[UserDetailsRepository]),
        ZLayer.succeed(mock[UserOtpRepository]),
        ZLayer.succeed(mock[UserActionAttemptRepository]),
        ZLayer.succeed(mock[TwilioClient]),
        ZLayer.succeed(mock[TimeProvider]),
        ZLayer.succeed(mock[OtpGenerator]),
        UserManagementService.local,
        UserManagementRequestValidator.live,
        PhoneNumberDomainValidator.live,
        PhoneNumberUtil.live,
      )
      .zioValue
}
