package io.mesazon.gateway.fun

import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.domain.gateway.ServiceError.BadRequestError.InvalidFieldError
import io.mesazon.gateway.clients.{EmailClient, TwilioClient}
import io.mesazon.gateway.config.*
import io.mesazon.gateway.repository.*
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.service.*
import io.mesazon.gateway.smithy
import io.mesazon.gateway.state.AuthState
import io.mesazon.gateway.utils.*
import io.mesazon.gateway.validation.domain.PhoneNumberDomainValidator
import io.mesazon.gateway.validation.service.*
import io.mesazon.testkit.base.ZWordSpecBase
import zio.*

import java.time.Instant
import java.time.temporal.ChronoUnit

class UserOnboardServiceSpec
    extends ZWordSpecBase,
      SmithyArbitraries,
      UserOnboardSmithyArbitraries,
      RepositoryArbitraries {

  "UserOnboardService" when {
    "onboardPasswordPost" should {
      "successfully onboard password for user in email verified stage" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardPasswordStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val password     = arbitrarySample[Password]
        val passwordHash = arbitrarySample[PasswordHash]

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(userDetailsRow.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          passwordServiceMock.hashPassword.expects(password).returningZIO(passwordHash).once(),
          userCredentialsRepositoryMock.insertUserCredentials
            .expects(userDetailsRow.userID, passwordHash)
            .returningZIOUnit
            .once(),
          userManagementRepositoryMock.updateUserDetails
            .expects(userDetailsRow.userID, OnboardStage.PasswordProvided, None, None)
            .returningZIOUnit
            .once(),
          emailClientMock.sendWelcomeEmail
            .expects(userDetailsRow.email)
            .returningZIOUnit
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardPasswordPostRequest = arbitrarySample[smithy.OnboardPasswordPostRequest]
          .copy(password = password.value)

        val onboardPasswordPostResponse =
          userOnboardService.onboardPasswordPost(onboardPasswordPostRequest).zioValue

        onboardPasswordPostResponse shouldBe smithy.OnboardPasswordPostResponse(smithy.OnboardStage.PasswordProvided)
      }

      "successfully onboard password for user but retry sending welcome email when fails to send email" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardPasswordStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val password     = arbitrarySample[Password]
        val passwordHash = arbitrarySample[PasswordHash]

        val sendWelcomeEmailCounter = counterRef.zioValue

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(userDetailsRow.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          passwordServiceMock.hashPassword.expects(password).returningZIO(passwordHash).once(),
          userCredentialsRepositoryMock.insertUserCredentials
            .expects(userDetailsRow.userID, passwordHash)
            .returningZIOUnit
            .once(),
          userManagementRepositoryMock.updateUserDetails
            .expects(userDetailsRow.userID, OnboardStage.PasswordProvided, None, None)
            .returningZIOUnit
            .once(),
          emailClientMock.sendWelcomeEmail
            .expects(userDetailsRow.email)
            .returns(
              sendWelcomeEmailCounter.incrementAndGet *> ZIO.fail(
                ServiceError.InternalServerError.UnexpectedError("Email service error")
              )
            )
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardPasswordPostRequest = arbitrarySample[smithy.OnboardPasswordPostRequest]
          .copy(password = password.value)

        val onboardPasswordPostResponse =
          userOnboardService.onboardPasswordPost(onboardPasswordPostRequest).zioValue

        onboardPasswordPostResponse shouldBe smithy.OnboardPasswordPostResponse(smithy.OnboardStage.PasswordProvided)

        sendWelcomeEmailCounter.get.zioValue shouldBe userOnboardConfig.sendWelcomeEmailMaxRetries + 1
      }

      "fail with InvalidOnboardStage when onboard password for user not in email verified stage" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(
            userID = authedUser.userID,
            onboardStage =
              Random.shuffle(OnboardStage.values.diff(List(OnboardStage.EmailVerified)).toList).zioValue.head,
          )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(userDetailsRow.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardPasswordPostRequest = arbitrarySample[smithy.OnboardPasswordPostRequest]

        val serviceError = userOnboardService.onboardPasswordPost(onboardPasswordPostRequest).zioError

        serviceError shouldBe a[ServiceError.ForbiddenError.InvalidOnboardStage]
        serviceError
          .asInstanceOf[ServiceError.ForbiddenError.InvalidOnboardStage] shouldBe ServiceError.ForbiddenError
          .InvalidOnboardStage(
            userID = userDetailsRow.userID,
            onboardStageUser = userDetailsRow.onboardStage,
            onboardStagesAllowed = OnboardStage.onboardPasswordStages,
          )
      }

      "fail with ValidationError when onboard password with invalid password" in new TestContext {
        val authedUser = arbitrarySample[AuthedUser]

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once()
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardPasswordPostRequest = arbitrarySample[smithy.OnboardPasswordPostRequest]
          .copy(password = "short")

        val serviceError = userOnboardService.onboardPasswordPost(onboardPasswordPostRequest).zioError

        serviceError shouldBe a[ServiceError.BadRequestError.ValidationError]
        serviceError
          .asInstanceOf[ServiceError.BadRequestError.ValidationError] shouldBe ServiceError.BadRequestError
          .ValidationError(invalidFields =
            List(
              InvalidFieldError(
                FieldInfo("/password"),
                "Should match ^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[@$!%#*^,?)(&._-])[A-Za-z\\d@$!%#*^,?)(&._-]{8,72}$",
                Seq("<redacted>"),
              )
            )
          )
      }

      "fail with UnexpectedError when user details does not exist" in new TestContext {
        val authedUser = arbitrarySample[AuthedUser]

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(None)
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardPasswordPostRequest = arbitrarySample[smithy.OnboardPasswordPostRequest]

        val serviceError = userOnboardService.onboardPasswordPost(onboardPasswordPostRequest).zioError

        serviceError shouldBe a[ServiceError.InternalServerError.UnexpectedError]
        serviceError
          .asInstanceOf[ServiceError.InternalServerError.UnexpectedError] shouldBe ServiceError.InternalServerError
          .UnexpectedError(
            s"User details not found for userID: [${authedUser.userID}] or the user is archived"
          )
      }
    }

    "onboardDetailsPost" should {
      "successfully save the name, text a new passcode holding the phone number and return both timers on a first submission" in new TestContext {
        val authedUser   = arbitrarySample[AuthedUser]
        val onboardStage = Random.shuffle(OnboardStage.onboardDetailsStages).zioValue.head

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val fullName    = arbitrarySample[FullName]
        val phoneNumber = arbitrarySample[PhoneNumber]

        val userActionAttemptRowPhoneNumberOnboardRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds)),
          )

        val onboardDetailsPostRequest = arbitrarySample[smithy.OnboardDetailsPostRequest]
          .copy(
            fullName = fullName.value,
            phoneNumber = smithy.PhoneNumberRequest(
              phoneNumber.phoneNationalNumber.value,
              phoneNumber.phoneCountryCode.value,
            ),
          )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardRequest)
            .returningZIO(userActionAttemptRowPhoneNumberOnboardRequest)
            .once(),
          userManagementRepositoryMock.updateUserDetails
            .expects(authedUser.userID, OnboardStage.PhoneVerification, Some(fullName), None)
            .returningZIOUnit
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.isUniqueUserPhoneNumber
            .expects(phoneNumber.phoneNumberE164)
            .returningZIO(true)
            .once(),
          twilioClientMock.sendOtpSms
            .expects(phoneNumber.phoneNumberE164, userOtpRow.otp)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              authedUser.userID,
              OtpType.PhoneNumberOnboard,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardDetailsPostResponse =
          userOnboardService.onboardDetailsPost(onboardDetailsPostRequest).zioValue

        onboardDetailsPostResponse shouldBe smithy.OnboardDetailsPostResponse(
          onboardStage = smithy.OnboardStage.PhoneVerification,
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds,
          otpResendInSeconds = userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds,
        )
      }

      "successfully text a new passcode at exactly the end of the resend timer of the waiting passcode" in new TestContext {
        val authedUser   = arbitrarySample[AuthedUser]
        val onboardStage = Random.shuffle(OnboardStage.onboardDetailsStages).zioValue.head

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val fullName    = arbitrarySample[FullName]
        val phoneNumber = arbitrarySample[PhoneNumber]

        val createdAtExisting = instantNow.minusSeconds(userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds)
        val userOtpRowExisting = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            createdAt = CreatedAt(createdAtExisting),
            updatedAt = UpdatedAt(createdAtExisting),
            expiresAt = ExpiresAt(
              createdAtExisting.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds)
            ),
          )

        val userActionAttemptRowPhoneNumberOnboardRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
            attempts = Attempts.assume(2),
            createdAt = CreatedAt(createdAtExisting),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds)),
          )

        val onboardDetailsPostRequest = arbitrarySample[smithy.OnboardDetailsPostRequest]
          .copy(
            fullName = fullName.value,
            phoneNumber = smithy.PhoneNumberRequest(
              phoneNumber.phoneNationalNumber.value,
              phoneNumber.phoneCountryCode.value,
            ),
          )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRowExisting))
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardRequest)
            .returningZIO(userActionAttemptRowPhoneNumberOnboardRequest)
            .once(),
          userManagementRepositoryMock.updateUserDetails
            .expects(authedUser.userID, OnboardStage.PhoneVerification, Some(fullName), None)
            .returningZIOUnit
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.isUniqueUserPhoneNumber
            .expects(phoneNumber.phoneNumberE164)
            .returningZIO(true)
            .once(),
          twilioClientMock.sendOtpSms
            .expects(phoneNumber.phoneNumberE164, userOtpRow.otp)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              authedUser.userID,
              OtpType.PhoneNumberOnboard,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardDetailsPostResponse =
          userOnboardService.onboardDetailsPost(onboardDetailsPostRequest).zioValue

        onboardDetailsPostResponse shouldBe smithy.OnboardDetailsPostResponse(
          onboardStage = smithy.OnboardStage.PhoneVerification,
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds,
          otpResendInSeconds = userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds,
        )
      }

      "successfully text a new passcode before the resend timer runs out when the waiting passcode is nearly expired, with exactly the expiry margin left" in new TestContext {
        val authedUser   = arbitrarySample[AuthedUser]
        val onboardStage = Random.shuffle(OnboardStage.onboardDetailsStages).zioValue.head

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val fullName    = arbitrarySample[FullName]
        val phoneNumber = arbitrarySample[PhoneNumber]

        val otpResendElapsedSeconds =
          Random.nextIntBetween(1, userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds.toInt).zioValue
        val createdAtExisting  = instantNow.minusSeconds(otpResendElapsedSeconds.toLong)
        val userOtpRowExisting = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
            createdAt = CreatedAt(createdAtExisting),
            updatedAt = UpdatedAt(createdAtExisting),
            expiresAt = ExpiresAt(instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiryMargin.toSeconds)),
          )

        val userActionAttemptRowPhoneNumberOnboardRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
            attempts = Attempts.assume(2),
            createdAt = CreatedAt(createdAtExisting),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds)),
          )

        val onboardDetailsPostRequest = arbitrarySample[smithy.OnboardDetailsPostRequest]
          .copy(
            fullName = fullName.value,
            phoneNumber = smithy.PhoneNumberRequest(
              phoneNumber.phoneNationalNumber.value,
              phoneNumber.phoneCountryCode.value,
            ),
          )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRowExisting))
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardRequest)
            .returningZIO(userActionAttemptRowPhoneNumberOnboardRequest)
            .once(),
          userManagementRepositoryMock.updateUserDetails
            .expects(authedUser.userID, OnboardStage.PhoneVerification, Some(fullName), None)
            .returningZIOUnit
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.isUniqueUserPhoneNumber
            .expects(phoneNumber.phoneNumberE164)
            .returningZIO(true)
            .once(),
          twilioClientMock.sendOtpSms
            .expects(phoneNumber.phoneNumberE164, userOtpRow.otp)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              authedUser.userID,
              OtpType.PhoneNumberOnboard,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardDetailsPostResponse =
          userOnboardService.onboardDetailsPost(onboardDetailsPostRequest).zioValue

        onboardDetailsPostResponse shouldBe smithy.OnboardDetailsPostResponse(
          onboardStage = smithy.OnboardStage.PhoneVerification,
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds,
          otpResendInSeconds = userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds,
        )
      }

      "successfully text a new passcode for the last request allowed within the attempts window" in new TestContext {
        val authedUser   = arbitrarySample[AuthedUser]
        val onboardStage = Random.shuffle(OnboardStage.onboardDetailsStages).zioValue.head

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val fullName    = arbitrarySample[FullName]
        val phoneNumber = arbitrarySample[PhoneNumber]

        val userActionAttemptRowPhoneNumberOnboardRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
            attempts = Attempts.assume(userOnboardConfig.phoneNumberOnboardRequestMaxAttempts),
            createdAt = CreatedAt(
              instantNow
                .minusSeconds(userOnboardConfig.phoneNumberOnboardRequestAttemptsWindow.toSeconds)
                .plusMillis(1)
            ),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds)),
          )

        val onboardDetailsPostRequest = arbitrarySample[smithy.OnboardDetailsPostRequest]
          .copy(
            fullName = fullName.value,
            phoneNumber = smithy.PhoneNumberRequest(
              phoneNumber.phoneNationalNumber.value,
              phoneNumber.phoneCountryCode.value,
            ),
          )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardRequest)
            .returningZIO(userActionAttemptRowPhoneNumberOnboardRequest)
            .once(),
          userManagementRepositoryMock.updateUserDetails
            .expects(authedUser.userID, OnboardStage.PhoneVerification, Some(fullName), None)
            .returningZIOUnit
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.isUniqueUserPhoneNumber
            .expects(phoneNumber.phoneNumberE164)
            .returningZIO(true)
            .once(),
          twilioClientMock.sendOtpSms
            .expects(phoneNumber.phoneNumberE164, userOtpRow.otp)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              authedUser.userID,
              OtpType.PhoneNumberOnboard,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardDetailsPostResponse =
          userOnboardService.onboardDetailsPost(onboardDetailsPostRequest).zioValue

        onboardDetailsPostResponse shouldBe smithy.OnboardDetailsPostResponse(
          onboardStage = smithy.OnboardStage.PhoneVerification,
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds,
          otpResendInSeconds = userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds,
        )
      }

      "successfully start a new attempts window and text a new passcode at exactly the end of the previous window" in new TestContext {
        val authedUser   = arbitrarySample[AuthedUser]
        val onboardStage = Random.shuffle(OnboardStage.onboardDetailsStages).zioValue.head

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val fullName    = arbitrarySample[FullName]
        val phoneNumber = arbitrarySample[PhoneNumber]

        val userActionAttemptRowPhoneNumberOnboardRequestExpired = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
            attempts = Attempts.assume(userOnboardConfig.phoneNumberOnboardRequestMaxAttempts + 1),
            createdAt = CreatedAt(
              instantNow.minusSeconds(userOnboardConfig.phoneNumberOnboardRequestAttemptsWindow.toSeconds)
            ),
          )
        val userActionAttemptRowPhoneNumberOnboardRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds)),
          )

        val onboardDetailsPostRequest = arbitrarySample[smithy.OnboardDetailsPostRequest]
          .copy(
            fullName = fullName.value,
            phoneNumber = smithy.PhoneNumberRequest(
              phoneNumber.phoneNationalNumber.value,
              phoneNumber.phoneCountryCode.value,
            ),
          )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardRequest)
            .returningZIO(userActionAttemptRowPhoneNumberOnboardRequestExpired)
            .once(),
          userActionAttemptRepositoryMock.resetUserActionAttempt
            .expects(
              userActionAttemptRowPhoneNumberOnboardRequestExpired.actionAttemptID,
              authedUser.userID,
              ActionAttemptType.PhoneNumberOnboardRequest,
            )
            .returningZIO(userActionAttemptRowPhoneNumberOnboardRequest)
            .once(),
          userManagementRepositoryMock.updateUserDetails
            .expects(authedUser.userID, OnboardStage.PhoneVerification, Some(fullName), None)
            .returningZIOUnit
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.isUniqueUserPhoneNumber
            .expects(phoneNumber.phoneNumberE164)
            .returningZIO(true)
            .once(),
          twilioClientMock.sendOtpSms
            .expects(phoneNumber.phoneNumberE164, userOtpRow.otp)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              authedUser.userID,
              OtpType.PhoneNumberOnboard,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardDetailsPostResponse =
          userOnboardService.onboardDetailsPost(onboardDetailsPostRequest).zioValue

        onboardDetailsPostResponse shouldBe smithy.OnboardDetailsPostResponse(
          onboardStage = smithy.OnboardStage.PhoneVerification,
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds,
          otpResendInSeconds = userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds,
        )
      }

      "successfully store the new passcode without texting it when the phone number belongs to a different user" in new TestContext {
        val authedUser   = arbitrarySample[AuthedUser]
        val onboardStage = Random.shuffle(OnboardStage.onboardDetailsStages).zioValue.head

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val fullName    = arbitrarySample[FullName]
        val phoneNumber = arbitrarySample[PhoneNumber]

        val userActionAttemptRowPhoneNumberOnboardRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds)),
          )

        val onboardDetailsPostRequest = arbitrarySample[smithy.OnboardDetailsPostRequest]
          .copy(
            fullName = fullName.value,
            phoneNumber = smithy.PhoneNumberRequest(
              phoneNumber.phoneNationalNumber.value,
              phoneNumber.phoneCountryCode.value,
            ),
          )

        // No twilioClientMock expectation: a number held by a different user is never texted
        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardRequest)
            .returningZIO(userActionAttemptRowPhoneNumberOnboardRequest)
            .once(),
          userManagementRepositoryMock.updateUserDetails
            .expects(authedUser.userID, OnboardStage.PhoneVerification, Some(fullName), None)
            .returningZIOUnit
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.isUniqueUserPhoneNumber
            .expects(phoneNumber.phoneNumberE164)
            .returningZIO(false)
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              authedUser.userID,
              OtpType.PhoneNumberOnboard,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardDetailsPostResponse =
          userOnboardService.onboardDetailsPost(onboardDetailsPostRequest).zioValue

        onboardDetailsPostResponse shouldBe smithy.OnboardDetailsPostResponse(
          onboardStage = smithy.OnboardStage.PhoneVerification,
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds,
          otpResendInSeconds = userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds,
        )
      }

      "successfully store the new passcode without texting it when isDev is true" in new TestContext {
        val authedUser   = arbitrarySample[AuthedUser]
        val onboardStage = Random.shuffle(OnboardStage.onboardDetailsStages).zioValue.head

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val fullName    = arbitrarySample[FullName]
        val phoneNumber = arbitrarySample[PhoneNumber]

        val userActionAttemptRowPhoneNumberOnboardRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds)),
          )

        val onboardDetailsPostRequest = arbitrarySample[smithy.OnboardDetailsPostRequest]
          .copy(
            fullName = fullName.value,
            phoneNumber = smithy.PhoneNumberRequest(
              phoneNumber.phoneNationalNumber.value,
              phoneNumber.phoneCountryCode.value,
            ),
          )

        // No twilioClientMock expectation: in dev mode the OTP SMS must not be sent
        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardRequest)
            .returningZIO(userActionAttemptRowPhoneNumberOnboardRequest)
            .once(),
          userManagementRepositoryMock.updateUserDetails
            .expects(authedUser.userID, OnboardStage.PhoneVerification, Some(fullName), None)
            .returningZIOUnit
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.isUniqueUserPhoneNumber
            .expects(phoneNumber.phoneNumberE164)
            .returningZIO(true)
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              authedUser.userID,
              OtpType.PhoneNumberOnboard,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive(isDev = true)

        val onboardDetailsPostResponse =
          userOnboardService.onboardDetailsPost(onboardDetailsPostRequest).zioValue

        onboardDetailsPostResponse shouldBe smithy.OnboardDetailsPostResponse(
          onboardStage = smithy.OnboardStage.PhoneVerification,
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds,
          otpResendInSeconds = userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds,
        )
      }

      "successfully text the new passcode after retrying failed sends" in new TestContext {
        val authedUser   = arbitrarySample[AuthedUser]
        val onboardStage = Random.shuffle(OnboardStage.onboardDetailsStages).zioValue.head

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val fullName    = arbitrarySample[FullName]
        val phoneNumber = arbitrarySample[PhoneNumber]

        val userActionAttemptRowPhoneNumberOnboardRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds)),
          )

        val onboardDetailsPostRequest = arbitrarySample[smithy.OnboardDetailsPostRequest]
          .copy(
            fullName = fullName.value,
            phoneNumber = smithy.PhoneNumberRequest(
              phoneNumber.phoneNationalNumber.value,
              phoneNumber.phoneCountryCode.value,
            ),
          )

        val sendOtpSmsCounter = counterRef.zioValue

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardRequest)
            .returningZIO(userActionAttemptRowPhoneNumberOnboardRequest)
            .once(),
          userManagementRepositoryMock.updateUserDetails
            .expects(authedUser.userID, OnboardStage.PhoneVerification, Some(fullName), None)
            .returningZIOUnit
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.isUniqueUserPhoneNumber
            .expects(phoneNumber.phoneNumberE164)
            .returningZIO(true)
            .once(),
          twilioClientMock.sendOtpSms
            .expects(phoneNumber.phoneNumberE164, userOtpRow.otp)
            .returns(
              sendOtpSmsCounter.incrementAndGet.flatMap(sendOtpSmsAttempt =>
                ZIO
                  .fail(ServiceError.InternalServerError.UnexpectedError("Failed to send sms"))
                  .when(sendOtpSmsAttempt <= userOnboardConfig.sendPhoneNumberOnboardOtpMaxRetries)
                  .unit
              )
            )
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              authedUser.userID,
              OtpType.PhoneNumberOnboard,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardDetailsPostResponse =
          userOnboardService.onboardDetailsPost(onboardDetailsPostRequest).zioValue

        onboardDetailsPostResponse shouldBe smithy.OnboardDetailsPostResponse(
          onboardStage = smithy.OnboardStage.PhoneVerification,
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds,
          otpResendInSeconds = userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds,
        )

        sendOtpSmsCounter.get.zioValue shouldBe userOnboardConfig.sendPhoneNumberOnboardOtpMaxRetries + 1
      }

      "fail with ValidationError when is request is invalid" in new TestContext {
        val authedUser = arbitrarySample[AuthedUser]

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once()
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardDetailsPostRequest = arbitrarySample[smithy.OnboardDetailsPostRequest]
          .copy(fullName = "")

        val serviceError =
          userOnboardService.onboardDetailsPost(onboardDetailsPostRequest).zioError

        serviceError shouldBe a[ServiceError.BadRequestError.ValidationError]
        serviceError
          .asInstanceOf[ServiceError.BadRequestError.ValidationError] shouldBe ServiceError.BadRequestError
          .ValidationError(
            invalidFields = List(
              InvalidFieldError(
                fieldInfo = FieldInfo("/fullName"),
                errorMessage =
                  "Should not have leading or trailing whitespaces & Should have a minimum length of 1 & Should have a maximum length of 255",
                invalidValues = Seq(""),
              )
            )
          )
      }

      "fail with InvalidOnboardStage when onboardStage is not valid" in new TestContext {
        val authedUser   = arbitrarySample[AuthedUser]
        val onboardStage =
          Random.shuffle(OnboardStage.values.diff(OnboardStage.onboardDetailsStages).toList).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardDetailsPostRequest = arbitrarySample[smithy.OnboardDetailsPostRequest]

        val serviceError = userOnboardService.onboardDetailsPost(onboardDetailsPostRequest).zioError

        serviceError shouldBe a[ServiceError.ForbiddenError.InvalidOnboardStage]
        serviceError
          .asInstanceOf[ServiceError.ForbiddenError.InvalidOnboardStage] shouldBe ServiceError.ForbiddenError
          .InvalidOnboardStage(
            userID = userDetailsRow.userID,
            onboardStageUser = userDetailsRow.onboardStage,
            onboardStagesAllowed = OnboardStage.onboardDetailsStages,
          )
      }

      "fail with an OtpResendNotAllowedError one millisecond before the resend timer of the waiting passcode runs out, counting and changing nothing" in new TestContext {
        val authedUser   = arbitrarySample[AuthedUser]
        val onboardStage = Random.shuffle(OnboardStage.onboardDetailsStages).zioValue.head

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val createdAtExisting = instantNow
          .minusSeconds(userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds)
          .plusMillis(1)
        val userOtpRowExisting = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
            createdAt = CreatedAt(createdAtExisting),
            updatedAt = UpdatedAt(createdAtExisting),
            expiresAt = ExpiresAt(
              createdAtExisting.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds)
            ),
          )

        val onboardDetailsPostRequest = arbitrarySample[smithy.OnboardDetailsPostRequest]

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRowExisting))
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val serviceError = userOnboardService.onboardDetailsPost(onboardDetailsPostRequest).zioError

        serviceError shouldBe a[ServiceError.TooManyRequestsError.OtpResendNotAllowedError]
        serviceError
          .asInstanceOf[
            ServiceError.TooManyRequestsError.OtpResendNotAllowedError
          ] shouldBe ServiceError.TooManyRequestsError
          .OtpResendNotAllowedError(
            authedUser.userID,
            OtpType.PhoneNumberOnboard,
            createdAtExisting.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds),
          )
      }

      "fail with an OtpResendNotAllowedError before the resend timer runs out when the waiting passcode has one millisecond more than the expiry margin left, counting and changing nothing" in new TestContext {
        val authedUser   = arbitrarySample[AuthedUser]
        val onboardStage = Random.shuffle(OnboardStage.onboardDetailsStages).zioValue.head

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val otpResendElapsedSeconds =
          Random.nextIntBetween(1, userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds.toInt).zioValue
        val createdAtExisting  = instantNow.minusSeconds(otpResendElapsedSeconds.toLong)
        val userOtpRowExisting = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
            createdAt = CreatedAt(createdAtExisting),
            updatedAt = UpdatedAt(createdAtExisting),
            expiresAt = ExpiresAt(
              instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiryMargin.toSeconds).plusMillis(1)
            ),
          )

        val onboardDetailsPostRequest = arbitrarySample[smithy.OnboardDetailsPostRequest]

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRowExisting))
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val serviceError = userOnboardService.onboardDetailsPost(onboardDetailsPostRequest).zioError

        serviceError shouldBe a[ServiceError.TooManyRequestsError.OtpResendNotAllowedError]
        serviceError
          .asInstanceOf[
            ServiceError.TooManyRequestsError.OtpResendNotAllowedError
          ] shouldBe ServiceError.TooManyRequestsError
          .OtpResendNotAllowedError(
            authedUser.userID,
            OtpType.PhoneNumberOnboard,
            createdAtExisting.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds),
          )
      }

      "fail with an OtpRequestLimitReachedError for a request over the limit one millisecond before the attempts window ends, texting and storing nothing" in new TestContext {
        val authedUser   = arbitrarySample[AuthedUser]
        val onboardStage = Random.shuffle(OnboardStage.onboardDetailsStages).zioValue.head

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val createdAtWindow = instantNow
          .minusSeconds(userOnboardConfig.phoneNumberOnboardRequestAttemptsWindow.toSeconds)
          .plusMillis(1)
        val userActionAttemptRowPhoneNumberOnboardRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
            attempts = Attempts.assume(userOnboardConfig.phoneNumberOnboardRequestMaxAttempts + 1),
            createdAt = CreatedAt(createdAtWindow),
          )

        val onboardDetailsPostRequest = arbitrarySample[smithy.OnboardDetailsPostRequest]

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardRequest)
            .returningZIO(userActionAttemptRowPhoneNumberOnboardRequest)
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val serviceError = userOnboardService.onboardDetailsPost(onboardDetailsPostRequest).zioError

        serviceError shouldBe a[ServiceError.TooManyRequestsError.OtpRequestLimitReachedError]
        serviceError
          .asInstanceOf[
            ServiceError.TooManyRequestsError.OtpRequestLimitReachedError
          ] shouldBe ServiceError.TooManyRequestsError
          .OtpRequestLimitReachedError(
            authedUser.userID,
            OtpType.PhoneNumberOnboard,
            userOnboardConfig.phoneNumberOnboardRequestMaxAttempts,
            createdAtWindow.plusSeconds(userOnboardConfig.phoneNumberOnboardRequestAttemptsWindow.toSeconds),
          )
      }

      "fail with UnexpectedError when user details does not exist" in new TestContext {
        val authedUser = arbitrarySample[AuthedUser]

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(None)
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardDetailsPostRequest = arbitrarySample[smithy.OnboardDetailsPostRequest]

        val serviceError = userOnboardService.onboardDetailsPost(onboardDetailsPostRequest).zioError

        serviceError shouldBe a[ServiceError.InternalServerError.UnexpectedError]
        serviceError
          .asInstanceOf[ServiceError.InternalServerError.UnexpectedError] shouldBe ServiceError.InternalServerError
          .UnexpectedError(
            s"User details not found for userID: [${authedUser.userID}] or the user is archived"
          )
      }

      "fail with UnexpectedError when the passcode text still fails after every retry, storing nothing and leaving the wrong-try counter untouched" in new TestContext {
        val authedUser   = arbitrarySample[AuthedUser]
        val onboardStage = Random.shuffle(OnboardStage.onboardDetailsStages).zioValue.head

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val fullName    = arbitrarySample[FullName]
        val phoneNumber = arbitrarySample[PhoneNumber]
        val otp         = arbitrarySample[Otp]

        val userActionAttemptRowPhoneNumberOnboardRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val onboardDetailsPostRequest = arbitrarySample[smithy.OnboardDetailsPostRequest]
          .copy(
            fullName = fullName.value,
            phoneNumber = smithy.PhoneNumberRequest(
              phoneNumber.phoneNationalNumber.value,
              phoneNumber.phoneCountryCode.value,
            ),
          )

        val sendOtpSmsCounter = counterRef.zioValue

        // No upsertUserOtp expectation: a passcode that was never texted is never stored
        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardRequest)
            .returningZIO(userActionAttemptRowPhoneNumberOnboardRequest)
            .once(),
          userManagementRepositoryMock.updateUserDetails
            .expects(authedUser.userID, OnboardStage.PhoneVerification, Some(fullName), None)
            .returningZIOUnit
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
          userManagementRepositoryMock.isUniqueUserPhoneNumber
            .expects(phoneNumber.phoneNumberE164)
            .returningZIO(true)
            .once(),
          twilioClientMock.sendOtpSms
            .expects(phoneNumber.phoneNumberE164, otp)
            .returns(
              sendOtpSmsCounter.incrementAndGet *> ZIO.fail(
                ServiceError.InternalServerError.UnexpectedError("Failed to send sms")
              )
            )
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val serviceError = userOnboardService.onboardDetailsPost(onboardDetailsPostRequest).zioError

        serviceError shouldBe a[ServiceError.InternalServerError.UnexpectedError]
        serviceError
          .asInstanceOf[ServiceError.InternalServerError.UnexpectedError] shouldBe ServiceError.InternalServerError
          .UnexpectedError("Failed to send sms")

        sendOtpSmsCounter.get.zioValue shouldBe userOnboardConfig.sendPhoneNumberOnboardOtpMaxRetries + 1
      }

      "fail with RepositoryError when checking whether the phone number belongs to a different user fails, texting, storing and resetting nothing" in new TestContext {
        val authedUser   = arbitrarySample[AuthedUser]
        val onboardStage = Random.shuffle(OnboardStage.onboardDetailsStages).zioValue.head

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val fullName    = arbitrarySample[FullName]
        val phoneNumber = arbitrarySample[PhoneNumber]
        val otp         = arbitrarySample[Otp]

        val userActionAttemptRowPhoneNumberOnboardRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val onboardDetailsPostRequest = arbitrarySample[smithy.OnboardDetailsPostRequest]
          .copy(
            fullName = fullName.value,
            phoneNumber = smithy.PhoneNumberRequest(
              phoneNumber.phoneNationalNumber.value,
              phoneNumber.phoneCountryCode.value,
            ),
          )

        val serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
          "Failed to check phone number uniqueness",
          new RuntimeException("database error"),
        )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardRequest)
            .returningZIO(userActionAttemptRowPhoneNumberOnboardRequest)
            .once(),
          userManagementRepositoryMock.updateUserDetails
            .expects(authedUser.userID, OnboardStage.PhoneVerification, Some(fullName), None)
            .returningZIOUnit
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
          userManagementRepositoryMock.isUniqueUserPhoneNumber
            .expects(phoneNumber.phoneNumberE164)
            .returns(ZIO.fail(serviceErrorExpected))
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val serviceError = userOnboardService.onboardDetailsPost(onboardDetailsPostRequest).zioError

        serviceError shouldBe serviceErrorExpected
      }
    }

    "onboardVerifyPhoneNumberPost" should {
      "successfully verify the phone number, saving the pending phone number on the user and moving the user to PhoneVerified" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val phoneNumber     = arbitrarySample[PhoneNumber]
        val expiresAtBuffer = Random.nextIntBetween(1, 1000).zioValue
        val userOtpRow      = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            expiresAt = ExpiresAt(
              instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds + expiresAtBuffer)
            ),
          )

        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
            attempts = Attempts.assume(1),
          )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIO(userActionAttemptRow)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.updateUserDetails
            .expects(authedUser.userID, OnboardStage.PhoneVerified, None, Some(phoneNumber))
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIOUnit
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardVerifyPhoneNumberPostRequest = smithy.OnboardVerifyPhoneNumberPostRequest(
          userOtpRow.otpID.value,
          userOtpRow.otp.value,
        )

        val onboardVerifyPhoneNumberResponse =
          userOnboardService.onboardVerifyPhoneNumberPost(onboardVerifyPhoneNumberPostRequest).zioValue

        onboardVerifyPhoneNumberResponse shouldBe smithy.OnboardVerifyPhoneNumberPostResponse(
          smithy.OnboardStage.PhoneVerified
        )
      }

      "successfully verify the phone number with a passcode at exactly its expiry" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val phoneNumber = arbitrarySample[PhoneNumber]
        val userOtpRow  = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            expiresAt = ExpiresAt(instantNow),
          )

        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
            attempts = Attempts.assume(1),
          )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIO(userActionAttemptRow)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.updateUserDetails
            .expects(authedUser.userID, OnboardStage.PhoneVerified, None, Some(phoneNumber))
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIOUnit
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardVerifyPhoneNumberPostRequest = smithy.OnboardVerifyPhoneNumberPostRequest(
          userOtpRow.otpID.value,
          userOtpRow.otp.value,
        )

        val onboardVerifyPhoneNumberResponse =
          userOnboardService.onboardVerifyPhoneNumberPost(onboardVerifyPhoneNumberPostRequest).zioValue

        onboardVerifyPhoneNumberResponse shouldBe smithy.OnboardVerifyPhoneNumberPostResponse(
          smithy.OnboardStage.PhoneVerified
        )
      }

      "successfully verify the phone number with the dev OTP not matching the stored OTP when isDev is true, saving the pending phone number on the user" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val phoneNumber     = arbitrarySample[PhoneNumber]
        val expiresAtBuffer = Random.nextIntBetween(1, 1000).zioValue
        val userOtpRow      = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            expiresAt = ExpiresAt(
              instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds + expiresAtBuffer)
            ),
          )

        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
            attempts = Attempts.assume(1),
          )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIO(userActionAttemptRow)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.updateUserDetails
            .expects(authedUser.userID, OnboardStage.PhoneVerified, None, Some(phoneNumber))
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIOUnit
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive(isDev = true)

        val onboardVerifyPhoneNumberPostRequest = smithy.OnboardVerifyPhoneNumberPostRequest(
          userOtpRow.otpID.value,
          DevOtp,
        )

        val onboardVerifyPhoneNumberResponse =
          userOnboardService.onboardVerifyPhoneNumberPost(onboardVerifyPhoneNumberPostRequest).zioValue

        onboardVerifyPhoneNumberResponse shouldBe smithy.OnboardVerifyPhoneNumberPostResponse(
          smithy.OnboardStage.PhoneVerified
        )
      }

      "successfully verify the phone number and reset the attempts counter even when deleting the passcode fails" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val phoneNumber     = arbitrarySample[PhoneNumber]
        val expiresAtBuffer = Random.nextIntBetween(1, 1000).zioValue
        val userOtpRow      = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            expiresAt = ExpiresAt(
              instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds + expiresAtBuffer)
            ),
          )

        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
          "Failed to delete",
          new RuntimeException("database error"),
        )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIO(userActionAttemptRow)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.updateUserDetails
            .expects(authedUser.userID, OnboardStage.PhoneVerified, None, Some(phoneNumber))
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returns(ZIO.fail(serviceErrorExpected))
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIOUnit
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardVerifyPhoneNumberPostRequest = smithy.OnboardVerifyPhoneNumberPostRequest(
          userOtpRow.otpID.value,
          userOtpRow.otp.value,
        )

        val onboardVerifyPhoneNumberResponse =
          userOnboardService.onboardVerifyPhoneNumberPost(onboardVerifyPhoneNumberPostRequest).zioValue

        onboardVerifyPhoneNumberResponse shouldBe smithy.OnboardVerifyPhoneNumberPostResponse(
          smithy.OnboardStage.PhoneVerified
        )
      }

      "successfully verify the phone number and delete the passcode even when resetting the attempts counter fails" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val phoneNumber     = arbitrarySample[PhoneNumber]
        val expiresAtBuffer = Random.nextIntBetween(1, 1000).zioValue
        val userOtpRow      = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            expiresAt = ExpiresAt(
              instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds + expiresAtBuffer)
            ),
          )

        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
          "Failed to delete",
          new RuntimeException("database error"),
        )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIO(userActionAttemptRow)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.updateUserDetails
            .expects(authedUser.userID, OnboardStage.PhoneVerified, None, Some(phoneNumber))
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returns(ZIO.fail(serviceErrorExpected))
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardVerifyPhoneNumberPostRequest = smithy.OnboardVerifyPhoneNumberPostRequest(
          userOtpRow.otpID.value,
          userOtpRow.otp.value,
        )

        val onboardVerifyPhoneNumberResponse =
          userOnboardService.onboardVerifyPhoneNumberPost(onboardVerifyPhoneNumberPostRequest).zioValue

        onboardVerifyPhoneNumberResponse shouldBe smithy.OnboardVerifyPhoneNumberPostResponse(
          smithy.OnboardStage.PhoneVerified
        )
      }

      "fail with OtpVerifyError when otp is wrong" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val expiresAtBuffer = Random.nextIntBetween(1, 300).zioValue
        val userOtpRow      = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
            expiresAt = ExpiresAt(
              instantNow.plusSeconds(expiresAtBuffer.toLong)
            ),
          )

        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
            attempts = Attempts.assume(1),
          )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIO(userActionAttemptRow)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardVerifyPhoneNumberPostRequest = smithy.OnboardVerifyPhoneNumberPostRequest(
          userOtpRow.otpID.value,
          "123ABC",
        )

        val serviceError =
          userOnboardService.onboardVerifyPhoneNumberPost(onboardVerifyPhoneNumberPostRequest).zioError

        serviceError shouldBe a[ServiceError.BadRequestError.OtpVerifyError]
        serviceError
          .asInstanceOf[ServiceError.BadRequestError.OtpVerifyError] shouldBe ServiceError.BadRequestError
          .OtpVerifyError(
            s"Wrong OTP provided for otpID: [${userOtpRow.otpID}]"
          )
      }

      "fail with OtpVerifyError when wrong otp is submitted on the 5th attempt, at the limit but not exceeding it" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val expiresAtBuffer = Random.nextIntBetween(1, 300).zioValue
        val userOtpRow      = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
            expiresAt = ExpiresAt(
              instantNow.plusSeconds(expiresAtBuffer.toLong)
            ),
          )

        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
            attempts = Attempts.assume(userOnboardConfig.otpVerifyAttemptsMaxRetries),
          )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIO(userActionAttemptRow)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardVerifyPhoneNumberPostRequest = smithy.OnboardVerifyPhoneNumberPostRequest(
          userOtpRow.otpID.value,
          "123ABC",
        )

        val serviceError =
          userOnboardService.onboardVerifyPhoneNumberPost(onboardVerifyPhoneNumberPostRequest).zioError

        serviceError shouldBe a[ServiceError.BadRequestError.OtpVerifyError]
        serviceError
          .asInstanceOf[ServiceError.BadRequestError.OtpVerifyError] shouldBe ServiceError.BadRequestError
          .OtpVerifyError(
            s"Wrong OTP provided for otpID: [${userOtpRow.otpID}]"
          )
      }

      "fail with ValidationError when request is invalid" in new TestContext {
        val authedUser = arbitrarySample[AuthedUser]

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once()
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardVerifyPhoneNumberPostRequest = arbitrarySample[smithy.OnboardVerifyPhoneNumberPostRequest]
          .copy(otp = "invalid")

        val serviceError =
          userOnboardService.onboardVerifyPhoneNumberPost(onboardVerifyPhoneNumberPostRequest).zioError

        serviceError shouldBe a[ServiceError.BadRequestError.ValidationError]
        serviceError
          .asInstanceOf[ServiceError.BadRequestError.ValidationError] shouldBe ServiceError.BadRequestError
          .ValidationError(invalidFields =
            List(
              InvalidFieldError(FieldInfo("/otp"), "Should match ^[A-Z0-9]{6}$", Seq("<redacted>"))
            )
          )
      }

      "fail with OtpVerificationFailedError when otp is expired" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val expiresAtbuffer = Random.nextIntBetween(1, 1000).zioValue
        val userOtpRow      = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
            expiresAt = ExpiresAt(instantNow.minusSeconds(expiresAtbuffer)),
          )

        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
            attempts = Attempts.assume(1),
          )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIO(userActionAttemptRow)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIOUnit
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardVerifyPhoneNumberPostRequest = smithy.OnboardVerifyPhoneNumberPostRequest(
          userOtpRow.otpID.value,
          userOtpRow.otp.value,
        )

        val serviceError =
          userOnboardService.onboardVerifyPhoneNumberPost(onboardVerifyPhoneNumberPostRequest).zioError

        serviceError shouldBe a[ServiceError.UnauthorizedError.OtpVerificationFailedError]
        serviceError
          .asInstanceOf[
            ServiceError.UnauthorizedError.OtpVerificationFailedError
          ] shouldBe ServiceError.UnauthorizedError
          .OtpVerificationFailedError(
            s"Expired OTP provided for otpID: [${userOtpRow.otpID}]"
          )
      }

      "fail with OtpVerificationFailedError when otp is expired, even when deleting the passcode fails" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val expiresAtbuffer = Random.nextIntBetween(1, 1000).zioValue
        val userOtpRow      = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
            expiresAt = ExpiresAt(instantNow.minusSeconds(expiresAtbuffer)),
          )

        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val serviceErrorDeleteUserOtp = ServiceError.InternalServerError.RepositoryError(
          "Failed to delete",
          new RuntimeException("database error"),
        )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIO(userActionAttemptRow)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returns(ZIO.fail(serviceErrorDeleteUserOtp))
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardVerifyPhoneNumberPostRequest = smithy.OnboardVerifyPhoneNumberPostRequest(
          userOtpRow.otpID.value,
          userOtpRow.otp.value,
        )

        val serviceError =
          userOnboardService.onboardVerifyPhoneNumberPost(onboardVerifyPhoneNumberPostRequest).zioError

        serviceError shouldBe a[ServiceError.UnauthorizedError.OtpVerificationFailedError]
        serviceError
          .asInstanceOf[
            ServiceError.UnauthorizedError.OtpVerificationFailedError
          ] shouldBe ServiceError.UnauthorizedError
          .OtpVerificationFailedError(
            s"Expired OTP provided for otpID: [${userOtpRow.otpID}]"
          )
      }

      "fail with OtpVerificationFailedError when otp does not exist" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val otpID = arbitrarySample[OtpID]

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtp
            .expects(otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(None)
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardVerifyPhoneNumberPostRequest = arbitrarySample[smithy.OnboardVerifyPhoneNumberPostRequest]
          .copy(otpID = otpID.value)

        val serviceError =
          userOnboardService.onboardVerifyPhoneNumberPost(onboardVerifyPhoneNumberPostRequest).zioError

        serviceError shouldBe a[ServiceError.UnauthorizedError.OtpVerificationFailedError]
        serviceError
          .asInstanceOf[
            ServiceError.UnauthorizedError.OtpVerificationFailedError
          ] shouldBe ServiceError.UnauthorizedError
          .OtpVerificationFailedError(
            s"No OTP found for otpID: [${onboardVerifyPhoneNumberPostRequest.otpID}]"
          )
      }

      "fail with OtpVerificationFailedError when verify attempts has reached the limit" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val expiresAtBuffer = Random.nextIntBetween(1, 300).zioValue
        val userOtpRow      = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
            expiresAt = ExpiresAt(
              instantNow.plusSeconds(expiresAtBuffer.toLong)
            ),
          )

        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
            attempts = Attempts.assume(userOnboardConfig.otpVerifyAttemptsMaxRetries + 1),
          )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIO(userActionAttemptRow)
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIOUnit
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        // Actually-correct OTP submitted as the 6th call must still be rejected without being checked
        val onboardVerifyPhoneNumberPostRequest = smithy.OnboardVerifyPhoneNumberPostRequest(
          userOtpRow.otpID.value,
          userOtpRow.otp.value,
        )

        val serviceError =
          userOnboardService.onboardVerifyPhoneNumberPost(onboardVerifyPhoneNumberPostRequest).zioError

        serviceError shouldBe a[ServiceError.UnauthorizedError.OtpVerificationFailedError]
        serviceError
          .asInstanceOf[
            ServiceError.UnauthorizedError.OtpVerificationFailedError
          ] shouldBe ServiceError.UnauthorizedError
          .OtpVerificationFailedError(
            s"OTP validation attempts exceeded for otpID: [${userOtpRow.otpID}]: attempts [${userActionAttemptRow.attempts.value}] reached max [${userOnboardConfig.otpVerifyAttemptsMaxRetries}]"
          )
      }

      "fail with OtpVerificationFailedError when verify attempts has reached the limit, even when deleting the passcode fails" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val expiresAtBuffer = Random.nextIntBetween(1, 300).zioValue
        val userOtpRow      = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
            expiresAt = ExpiresAt(
              instantNow.plusSeconds(expiresAtBuffer.toLong)
            ),
          )

        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
            attempts = Attempts.assume(userOnboardConfig.otpVerifyAttemptsMaxRetries + 1),
          )

        val serviceErrorDeleteUserOtp = ServiceError.InternalServerError.RepositoryError(
          "Failed to delete",
          new RuntimeException("database error"),
        )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIO(userActionAttemptRow)
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returns(ZIO.fail(serviceErrorDeleteUserOtp))
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        // Actually-correct OTP submitted as the 6th call must still be rejected without being checked
        val onboardVerifyPhoneNumberPostRequest = smithy.OnboardVerifyPhoneNumberPostRequest(
          userOtpRow.otpID.value,
          userOtpRow.otp.value,
        )

        val serviceError =
          userOnboardService.onboardVerifyPhoneNumberPost(onboardVerifyPhoneNumberPostRequest).zioError

        serviceError shouldBe a[ServiceError.UnauthorizedError.OtpVerificationFailedError]
        serviceError
          .asInstanceOf[
            ServiceError.UnauthorizedError.OtpVerificationFailedError
          ] shouldBe ServiceError.UnauthorizedError
          .OtpVerificationFailedError(
            s"OTP validation attempts exceeded for otpID: [${userOtpRow.otpID}]: attempts [${userActionAttemptRow.attempts.value}] reached max [${userOnboardConfig.otpVerifyAttemptsMaxRetries}]"
          )
      }

      "fail with InvalidOnboardStage when onboard stage is not valid" in new TestContext {
        val authedUser   = arbitrarySample[AuthedUser]
        val onboardStage =
          Random.shuffle(OnboardStage.values.diff(OnboardStage.onboardVerifyPhoneNumberStages).toList).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardVerifyPhoneNumberPostRequest = arbitrarySample[smithy.OnboardVerifyPhoneNumberPostRequest]

        val serviceError =
          userOnboardService.onboardVerifyPhoneNumberPost(onboardVerifyPhoneNumberPostRequest).zioError

        serviceError shouldBe a[ServiceError.ForbiddenError.InvalidOnboardStage]
        serviceError
          .asInstanceOf[ServiceError.ForbiddenError.InvalidOnboardStage] shouldBe ServiceError.ForbiddenError
          .InvalidOnboardStage(
            userID = userDetailsRow.userID,
            onboardStageUser = userDetailsRow.onboardStage,
            onboardStagesAllowed = OnboardStage.onboardVerifyPhoneNumberStages,
          )
      }

      "fail with UniqueConstraintViolation when the pending phone number belongs to a different user, deleting the passcode and keeping the attempts counter" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val phoneNumber     = arbitrarySample[PhoneNumber]
        val expiresAtBuffer = Random.nextIntBetween(1, 1000).zioValue
        val userOtpRow      = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            expiresAt = ExpiresAt(
              instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds + expiresAtBuffer)
            ),
          )

        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val serviceErrorExpected = ServiceError.ConflictError.UniqueConstraintViolation(
          "The phone number given already belongs to a different account",
          new RuntimeException("unique violation"),
        )

        // No deleteUserActionAttempt expectation: the attempts counter is kept for the next passcode to reset
        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIO(userActionAttemptRow)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.updateUserDetails
            .expects(authedUser.userID, OnboardStage.PhoneVerified, None, Some(phoneNumber))
            .returns(ZIO.fail(serviceErrorExpected))
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIOUnit
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardVerifyPhoneNumberPostRequest = smithy.OnboardVerifyPhoneNumberPostRequest(
          userOtpRow.otpID.value,
          userOtpRow.otp.value,
        )

        val serviceError =
          userOnboardService.onboardVerifyPhoneNumberPost(onboardVerifyPhoneNumberPostRequest).zioError

        serviceError shouldBe serviceErrorExpected
      }

      "fail with UniqueConstraintViolation when the pending phone number belongs to a different user, even when deleting the passcode fails" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val phoneNumber     = arbitrarySample[PhoneNumber]
        val expiresAtBuffer = Random.nextIntBetween(1, 1000).zioValue
        val userOtpRow      = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            expiresAt = ExpiresAt(
              instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds + expiresAtBuffer)
            ),
          )

        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val serviceErrorDeleteUserOtp = ServiceError.InternalServerError.RepositoryError(
          "Failed to delete",
          new RuntimeException("database error"),
        )

        val serviceErrorExpected = ServiceError.ConflictError.UniqueConstraintViolation(
          "The phone number given already belongs to a different account",
          new RuntimeException("unique violation"),
        )

        // No deleteUserActionAttempt expectation: the attempts counter is kept for the next passcode to reset
        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIO(userActionAttemptRow)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.updateUserDetails
            .expects(authedUser.userID, OnboardStage.PhoneVerified, None, Some(phoneNumber))
            .returns(ZIO.fail(serviceErrorExpected))
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returns(ZIO.fail(serviceErrorDeleteUserOtp))
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardVerifyPhoneNumberPostRequest = smithy.OnboardVerifyPhoneNumberPostRequest(
          userOtpRow.otpID.value,
          userOtpRow.otp.value,
        )

        val serviceError =
          userOnboardService.onboardVerifyPhoneNumberPost(onboardVerifyPhoneNumberPostRequest).zioError

        serviceError shouldBe serviceErrorExpected
      }

      "fail with UnexpectedError when user details does not exist" in new TestContext {
        val authedUser = arbitrarySample[AuthedUser]

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(None)
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardVerifyPhoneNumberPostRequest = arbitrarySample[smithy.OnboardVerifyPhoneNumberPostRequest]

        val serviceError =
          userOnboardService.onboardVerifyPhoneNumberPost(onboardVerifyPhoneNumberPostRequest).zioError

        serviceError shouldBe a[ServiceError.InternalServerError.UnexpectedError]
        serviceError.asInstanceOf[
          ServiceError.InternalServerError.UnexpectedError
        ] shouldBe ServiceError.InternalServerError
          .UnexpectedError(
            s"User details not found for userID: [${authedUser.userID}] or the user is archived"
          )
      }

      "fail with UnexpectedError when the passcode holds no phone number, writing nothing" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val expiresAtBuffer = Random.nextIntBetween(1, 1000).zioValue
        val userOtpRow      = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = None,
            expiresAt = ExpiresAt(
              instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds + expiresAtBuffer)
            ),
          )

        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = authedUser.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
            attempts = Attempts.assume(1),
          )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
            .returningZIO(userActionAttemptRow)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardVerifyPhoneNumberPostRequest = smithy.OnboardVerifyPhoneNumberPostRequest(
          userOtpRow.otpID.value,
          userOtpRow.otp.value,
        )

        val serviceError =
          userOnboardService.onboardVerifyPhoneNumberPost(onboardVerifyPhoneNumberPostRequest).zioError

        serviceError shouldBe a[ServiceError.InternalServerError.UnexpectedError]
        serviceError
          .asInstanceOf[ServiceError.InternalServerError.UnexpectedError] shouldBe ServiceError.InternalServerError
          .UnexpectedError(
            s"Phone number onboard OTP has no phone number for otpID: [${userOtpRow.otpID}]"
          )
      }
    }

    "onboardVerifyPhoneNumberGet" when {
      "successfully get the waiting phone number onboard OTP with its remaining seconds and the seconds left on its resend timer" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val otpResendElapsedSeconds =
          Random.nextIntBetween(1, userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds.toInt).zioValue
        val createdAt  = instantNow.minusSeconds(otpResendElapsedSeconds.toLong)
        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
            createdAt = CreatedAt(createdAt),
            updatedAt = UpdatedAt(createdAt),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds)),
          )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardVerifyPhoneNumberGetResponse =
          userOnboardService.onboardVerifyPhoneNumberGet().zioValue

        onboardVerifyPhoneNumberGetResponse shouldBe smithy.OnboardVerifyPhoneNumberGetResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds,
          otpResendInSeconds = userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds - otpResendElapsedSeconds,
        )
      }

      "successfully get the waiting phone number onboard OTP with no seconds left on its resend timer at exactly the end of the resend timer" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val createdAt  = instantNow.minusSeconds(userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds)
        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
            createdAt = CreatedAt(createdAt),
            updatedAt = UpdatedAt(createdAt),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds)),
          )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardVerifyPhoneNumberGetResponse =
          userOnboardService.onboardVerifyPhoneNumberGet().zioValue

        onboardVerifyPhoneNumberGetResponse shouldBe smithy.OnboardVerifyPhoneNumberGetResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds,
          otpResendInSeconds = 0L,
        )
      }

      "successfully get the waiting phone number onboard OTP with no seconds left on its resend timer, never negative, once the resend timer has run out" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val otpResendOverdueSeconds = Random.nextIntBetween(1, 300).zioValue
        val createdAt               = instantNow.minusSeconds(
          userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds + otpResendOverdueSeconds
        )
        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
            createdAt = CreatedAt(createdAt),
            updatedAt = UpdatedAt(createdAt),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds)),
          )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardVerifyPhoneNumberGetResponse =
          userOnboardService.onboardVerifyPhoneNumberGet().zioValue

        onboardVerifyPhoneNumberGetResponse shouldBe smithy.OnboardVerifyPhoneNumberGetResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds,
          otpResendInSeconds = 0L,
        )
      }

      "successfully get the waiting phone number onboard OTP with one millisecond more than the expiry margin left, without deleting it" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val instantNowWholeSecond      = instantNow.truncatedTo(ChronoUnit.SECONDS)
        val otpExpiresInSecondsMinimum = 30L
        val otpResendOverdueSeconds    = Random.nextIntBetween(1, 300).zioValue
        val createdAt                  = instantNowWholeSecond.minusSeconds(
          userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds + otpResendOverdueSeconds
        )
        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
            createdAt = CreatedAt(createdAt),
            updatedAt = UpdatedAt(createdAt),
            expiresAt = ExpiresAt(
              instantNowWholeSecond
                .plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiryMargin.toSeconds)
                .plusMillis(1)
            ),
          )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNowWholeSecond).once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val onboardVerifyPhoneNumberGetResponse =
          userOnboardService.onboardVerifyPhoneNumberGet().zioValue

        onboardVerifyPhoneNumberGetResponse shouldBe smithy.OnboardVerifyPhoneNumberGetResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = otpExpiresInSecondsMinimum,
          otpResendInSeconds = 0L,
        )
      }

      "fail with OtpVerificationFailedError when otp does not exist for user" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(None)
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val serviceError =
          userOnboardService.onboardVerifyPhoneNumberGet().zioError

        serviceError shouldBe a[ServiceError.UnauthorizedError.OtpVerificationFailedError]
        serviceError
          .asInstanceOf[
            ServiceError.UnauthorizedError.OtpVerificationFailedError
          ] shouldBe ServiceError.UnauthorizedError
          .OtpVerificationFailedError(
            s"No OTP found for userID: [${authedUser.userID}] and otpType: [${OtpType.PhoneNumberOnboard}]"
          )
      }

      "fail with OtpVerificationFailedError and delete the OTP when it is nearly expired, with exactly the expiry margin left" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val otpResendOverdueSeconds = Random.nextIntBetween(1, 300).zioValue
        val createdAt               = instantNow.minusSeconds(
          userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds + otpResendOverdueSeconds
        )
        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
            createdAt = CreatedAt(createdAt),
            updatedAt = UpdatedAt(createdAt),
            expiresAt = ExpiresAt(instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiryMargin.toSeconds)),
          )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIOUnit
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val serviceError =
          userOnboardService.onboardVerifyPhoneNumberGet().zioError

        serviceError shouldBe a[ServiceError.UnauthorizedError.OtpVerificationFailedError]
        serviceError
          .asInstanceOf[
            ServiceError.UnauthorizedError.OtpVerificationFailedError
          ] shouldBe ServiceError.UnauthorizedError
          .OtpVerificationFailedError(
            s"OTP expired or nearly expired for otpID: [${userOtpRow.otpID}]"
          )
      }

      "fail with OtpVerificationFailedError when the OTP is nearly expired, with exactly the expiry margin left, even when deleting it fails" in new TestContext {
        val authedUser     = arbitrarySample[AuthedUser]
        val onboardStage   = Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        val otpResendOverdueSeconds = Random.nextIntBetween(1, 300).zioValue
        val createdAt               = instantNow.minusSeconds(
          userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds + otpResendOverdueSeconds
        )
        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = authedUser.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
            createdAt = CreatedAt(createdAt),
            updatedAt = UpdatedAt(createdAt),
            expiresAt = ExpiresAt(instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiryMargin.toSeconds)),
          )

        val serviceErrorDeleteUserOtp = ServiceError.InternalServerError.RepositoryError(
          "Failed to delete",
          new RuntimeException("database error"),
        )

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(authedUser.userID, OtpType.PhoneNumberOnboard)
            .returningZIO(Some(userOtpRow))
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
            .returns(ZIO.fail(serviceErrorDeleteUserOtp))
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val serviceError =
          userOnboardService.onboardVerifyPhoneNumberGet().zioError

        serviceError shouldBe a[ServiceError.UnauthorizedError.OtpVerificationFailedError]
        serviceError
          .asInstanceOf[
            ServiceError.UnauthorizedError.OtpVerificationFailedError
          ] shouldBe ServiceError.UnauthorizedError
          .OtpVerificationFailedError(
            s"OTP expired or nearly expired for otpID: [${userOtpRow.otpID}]"
          )
      }

      "fail with InvalidOnboardStage when onboard stage is not valid" in new TestContext {
        val authedUser   = arbitrarySample[AuthedUser]
        val onboardStage =
          Random.shuffle(OnboardStage.values.diff(OnboardStage.onboardVerifyPhoneNumberStages).toList).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(userID = authedUser.userID, onboardStage = onboardStage)

        inSequence(
          (() => authStateMock.get).expects().returningZIO(authedUser).once(),
          userManagementRepositoryMock.getUserDetails
            .expects(authedUser.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
        )

        val userOnboardService = buildUserOnboardServiceLive()

        val serviceError =
          userOnboardService.onboardVerifyPhoneNumberGet().zioError

        serviceError shouldBe a[ServiceError.ForbiddenError.InvalidOnboardStage]
        serviceError
          .asInstanceOf[ServiceError.ForbiddenError.InvalidOnboardStage] shouldBe ServiceError.ForbiddenError
          .InvalidOnboardStage(
            userID = userDetailsRow.userID,
            onboardStageUser = userDetailsRow.onboardStage,
            onboardStagesAllowed = OnboardStage.onboardVerifyPhoneNumberStages,
          )
      }
    }
  }

  trait TestContext {

    val instantNow = Instant.now().truncatedTo(ChronoUnit.MILLIS)

    lazy val userOnboardConfig = UserOnboardConfig(
      isDev = false,
      otpPhoneNumberOnboardExpiresAtOffset = 5.minutes,
      otpPhoneNumberOnboardResendAtOffset = 30.seconds,
      otpPhoneNumberOnboardExpiryMargin = 30.seconds,
      sendWelcomeEmailMaxRetries = 3,
      sendWelcomeEmailRetryDelay = 1.millisecond,
      sendPhoneNumberOnboardOtpMaxRetries = 5,
      sendPhoneNumberOnboardOtpRetryDelay = 1.millisecond,
      otpVerifyAttemptsMaxRetries = 5,
      phoneNumberOnboardRequestMaxAttempts = 4,
      phoneNumberOnboardRequestAttemptsWindow = 24.hours,
    )

    val otpGeneratorMock                = mock[OtpGenerator]
    val timeProviderMock                = mock[TimeProvider]
    val twilioClientMock                = mock[TwilioClient]
    val passwordServiceMock             = mock[PasswordService]
    val authStateMock                   = mock[AuthState]
    val userManagementRepositoryMock    = mock[UserManagementRepository]
    val userOtpRepositoryMock           = mock[UserOtpRepository]
    val userActionAttemptRepositoryMock = mock[UserActionAttemptRepository]
    val userCredentialsRepositoryMock   = mock[UserCredentialsRepository]
    val emailClientMock                 = mock[EmailClient]

    def buildUserOnboardServiceLive(isDev: Boolean = false): smithy.UserOnboardService[ServiceTask] =
      ZIO
        .service[smithy.UserOnboardService[ServiceTask]]
        .provide(
          UserOnboardService.local,
          PhoneNumberUtil.live,
          ZLayer.succeed(
            PhoneNumberValidatorConfig(
              supportedPhoneRegions = Set("GB", "CY")
            )
          ),
          PhoneNumberDomainValidator.live,
          UserOnboardRequestValidator.live,
          ZLayer.succeed(userOnboardConfig.copy(isDev = isDev)),
          ZLayer.succeed(otpGeneratorMock),
          ZLayer.succeed(timeProviderMock),
          ZLayer.succeed(twilioClientMock),
          ZLayer.succeed(passwordServiceMock),
          ZLayer.succeed(authStateMock),
          ZLayer.succeed(userManagementRepositoryMock),
          ZLayer.succeed(userOtpRepositoryMock),
          ZLayer.succeed(userActionAttemptRepositoryMock),
          ZLayer.succeed(userCredentialsRepositoryMock),
          ZLayer.succeed(emailClientMock),
        )
        .zioValue
  }
}
