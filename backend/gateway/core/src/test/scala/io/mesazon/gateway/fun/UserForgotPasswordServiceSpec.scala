package io.mesazon.gateway.fun

import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.ServiceError.BadRequestError.InvalidFieldError
import io.mesazon.domain.gateway.{OtpType, *}
import io.mesazon.gateway.clients.EmailClient
import io.mesazon.gateway.config.UserForgotPasswordConfig
import io.mesazon.gateway.repository.*
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.service.*
import io.mesazon.gateway.service.JwtService.*
import io.mesazon.gateway.smithy
import io.mesazon.gateway.utils.*
import io.mesazon.gateway.validation.domain.EmailValidator
import io.mesazon.gateway.validation.service.*
import io.mesazon.testkit.base.ZWordSpecBase
import zio.*

import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

class UserForgotPasswordServiceSpec
    extends ZWordSpecBase,
      SmithyArbitraries,
      UserForgotPasswordSmithyArbitraries,
      RepositoryArbitraries,
      TokenArbitraries {

  "userForgotPasswordService" when {
    "forgotPasswordPost" should {
      "successfully email a new passcode, stored under the email stand-in with the email, and return both full timers for an email that can recover a password" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val onboardStage   = Random.shuffle(OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

        val userActionAttemptRowForgotPasswordRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val forgotPasswordPostRequest = smithy.ForgotPasswordPostRequest(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.ForgotPassword)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordRequest)
            .returningZIO(userActionAttemptRowForgotPasswordRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
          emailClientMock.sendForgotPasswordEmail
            .expects(email, userOtpRow.otp)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              userIDEmail,
              OtpType.ForgotPassword,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.ForgotPassword(email)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordPostResponse =
          userForgotPasswordService.forgotPasswordPost(forgotPasswordPostRequest).zioValue

        forgotPasswordPostResponse shouldBe smithy.ForgotPasswordPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds,
          otpResendInSeconds = userForgotPasswordConfig.otpForgotPasswordResendAtOffset.toSeconds,
        )
      }

      "successfully store a new passcode without emailing it, giving the same answer, for an email with no visible user, unknown or archived" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userActionAttemptRowForgotPasswordRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val forgotPasswordPostRequest = smithy.ForgotPasswordPostRequest(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.ForgotPassword)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordRequest)
            .returningZIO(userActionAttemptRowForgotPasswordRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(None)
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              userIDEmail,
              OtpType.ForgotPassword,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.ForgotPassword(email)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordPostResponse =
          userForgotPasswordService.forgotPasswordPost(forgotPasswordPostRequest).zioValue

        forgotPasswordPostResponse shouldBe smithy.ForgotPasswordPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds,
          otpResendInSeconds = userForgotPasswordConfig.otpForgotPasswordResendAtOffset.toSeconds,
        )
      }

      "successfully store a new passcode without emailing it, giving the same answer, for a user who has not set a password yet" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val onboardStage =
          Random.shuffle(OnboardStage.values.toList diff OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

        val userActionAttemptRowForgotPasswordRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val forgotPasswordPostRequest = smithy.ForgotPasswordPostRequest(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.ForgotPassword)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordRequest)
            .returningZIO(userActionAttemptRowForgotPasswordRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              userIDEmail,
              OtpType.ForgotPassword,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.ForgotPassword(email)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordPostResponse =
          userForgotPasswordService.forgotPasswordPost(forgotPasswordPostRequest).zioValue

        forgotPasswordPostResponse shouldBe smithy.ForgotPasswordPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds,
          otpResendInSeconds = userForgotPasswordConfig.otpForgotPasswordResendAtOffset.toSeconds,
        )
      }

      "successfully hand back the waiting passcode with the real time left on both timers inside its resend timer, counting, emailing and storing nothing" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val instantNowWholeSecond   = instantNow.truncatedTo(ChronoUnit.SECONDS)
        val otpResendElapsedSeconds =
          Random.nextIntBetween(1, userForgotPasswordConfig.otpForgotPasswordResendAtOffset.toSeconds.toInt).zioValue
        val createdAt = instantNowWholeSecond.minusSeconds(otpResendElapsedSeconds.toLong)

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            createdAt = CreatedAt(createdAt),
            updatedAt = UpdatedAt(createdAt),
            expiresAt =
              ExpiresAt(createdAt.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val forgotPasswordPostRequest = smithy.ForgotPasswordPostRequest(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.ForgotPassword)
            .returningZIO(Some(userOtpRow))
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNowWholeSecond).once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordPostResponse =
          userForgotPasswordService.forgotPasswordPost(forgotPasswordPostRequest).zioValue

        forgotPasswordPostResponse shouldBe smithy.ForgotPasswordPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds =
            userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds - otpResendElapsedSeconds,
          otpResendInSeconds =
            userForgotPasswordConfig.otpForgotPasswordResendAtOffset.toSeconds - otpResendElapsedSeconds,
        )
      }

      "successfully hand back the waiting passcode with no seconds left on its resend timer one millisecond before the resend timer runs out" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val instantNowWholeSecond = instantNow.truncatedTo(ChronoUnit.SECONDS)
        val createdAt             = instantNowWholeSecond
          .minusSeconds(userForgotPasswordConfig.otpForgotPasswordResendAtOffset.toSeconds)
          .plusMillis(1)

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            createdAt = CreatedAt(createdAt),
            updatedAt = UpdatedAt(createdAt),
            expiresAt =
              ExpiresAt(createdAt.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val forgotPasswordPostRequest = smithy.ForgotPasswordPostRequest(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.ForgotPassword)
            .returningZIO(Some(userOtpRow))
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNowWholeSecond).once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordPostResponse =
          userForgotPasswordService.forgotPasswordPost(forgotPasswordPostRequest).zioValue

        forgotPasswordPostResponse shouldBe smithy.ForgotPasswordPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds -
            userForgotPasswordConfig.otpForgotPasswordResendAtOffset.toSeconds,
          otpResendInSeconds = 0L,
        )
      }

      "successfully email a new passcode at exactly the end of the resend timer of the waiting passcode" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val onboardStage   = Random.shuffle(OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

        val createdAt = instantNow.minusSeconds(userForgotPasswordConfig.otpForgotPasswordResendAtOffset.toSeconds)
        val userOtpRowExisting = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            createdAt = CreatedAt(createdAt),
            updatedAt = UpdatedAt(createdAt),
            expiresAt =
              ExpiresAt(createdAt.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowForgotPasswordRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
            attempts = Attempts.assume(2),
            createdAt = CreatedAt(createdAt),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val forgotPasswordPostRequest = smithy.ForgotPasswordPostRequest(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.ForgotPassword)
            .returningZIO(Some(userOtpRowExisting))
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordRequest)
            .returningZIO(userActionAttemptRowForgotPasswordRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
          emailClientMock.sendForgotPasswordEmail
            .expects(email, userOtpRow.otp)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              userIDEmail,
              OtpType.ForgotPassword,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.ForgotPassword(email)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordPostResponse =
          userForgotPasswordService.forgotPasswordPost(forgotPasswordPostRequest).zioValue

        forgotPasswordPostResponse shouldBe smithy.ForgotPasswordPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds,
          otpResendInSeconds = userForgotPasswordConfig.otpForgotPasswordResendAtOffset.toSeconds,
        )
      }

      "successfully email a new passcode for the last request allowed within the attempts window" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val onboardStage   = Random.shuffle(OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

        val createdAtWindow = instantNow
          .minusSeconds(userForgotPasswordConfig.forgotPasswordRequestAttemptsWindow.toSeconds)
          .plusMillis(1)

        val userActionAttemptRowForgotPasswordRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
            attempts = Attempts.assume(userForgotPasswordConfig.forgotPasswordRequestMaxAttempts),
            createdAt = CreatedAt(createdAtWindow),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val forgotPasswordPostRequest = smithy.ForgotPasswordPostRequest(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.ForgotPassword)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordRequest)
            .returningZIO(userActionAttemptRowForgotPasswordRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
          emailClientMock.sendForgotPasswordEmail
            .expects(email, userOtpRow.otp)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              userIDEmail,
              OtpType.ForgotPassword,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.ForgotPassword(email)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordPostResponse =
          userForgotPasswordService.forgotPasswordPost(forgotPasswordPostRequest).zioValue

        forgotPasswordPostResponse shouldBe smithy.ForgotPasswordPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds,
          otpResendInSeconds = userForgotPasswordConfig.otpForgotPasswordResendAtOffset.toSeconds,
        )
      }

      "successfully start a new attempts window and email a new passcode at exactly the end of the previous window" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val onboardStage   = Random.shuffle(OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

        val createdAtWindow =
          instantNow.minusSeconds(userForgotPasswordConfig.forgotPasswordRequestAttemptsWindow.toSeconds)

        val userActionAttemptRowForgotPasswordRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
            attempts = Attempts.assume(userForgotPasswordConfig.forgotPasswordRequestMaxAttempts + 1),
            createdAt = CreatedAt(createdAtWindow),
          )
        val userActionAttemptRowForgotPasswordRequestReset = userActionAttemptRowForgotPasswordRequest
          .copy(attempts = Attempts.assume(1), createdAt = CreatedAt(instantNow))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val forgotPasswordPostRequest = smithy.ForgotPasswordPostRequest(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.ForgotPassword)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordRequest)
            .returningZIO(userActionAttemptRowForgotPasswordRequest)
            .once(),
          userActionAttemptRepositoryMock.resetUserActionAttempt
            .expects(
              userActionAttemptRowForgotPasswordRequest.actionAttemptID,
              userIDEmail,
              ActionAttemptType.ForgotPasswordRequest,
            )
            .returningZIO(userActionAttemptRowForgotPasswordRequestReset)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
          emailClientMock.sendForgotPasswordEmail
            .expects(email, userOtpRow.otp)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              userIDEmail,
              OtpType.ForgotPassword,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.ForgotPassword(email)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordPostResponse =
          userForgotPasswordService.forgotPasswordPost(forgotPasswordPostRequest).zioValue

        forgotPasswordPostResponse shouldBe smithy.ForgotPasswordPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds,
          otpResendInSeconds = userForgotPasswordConfig.otpForgotPasswordResendAtOffset.toSeconds,
        )
      }

      "successfully email a new passcode when isDev is true" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val onboardStage   = Random.shuffle(OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

        val userActionAttemptRowForgotPasswordRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val forgotPasswordPostRequest = smithy.ForgotPasswordPostRequest(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.ForgotPassword)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordRequest)
            .returningZIO(userActionAttemptRowForgotPasswordRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
          emailClientMock.sendForgotPasswordEmail
            .expects(email, userOtpRow.otp)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              userIDEmail,
              OtpType.ForgotPassword,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.ForgotPassword(email)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService(isDev = true)

        val forgotPasswordPostResponse =
          userForgotPasswordService.forgotPasswordPost(forgotPasswordPostRequest).zioValue

        forgotPasswordPostResponse shouldBe smithy.ForgotPasswordPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds,
          otpResendInSeconds = userForgotPasswordConfig.otpForgotPasswordResendAtOffset.toSeconds,
        )
      }

      "successfully email the new passcode after retrying failed sends" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val onboardStage   = Random.shuffle(OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

        val userActionAttemptRowForgotPasswordRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val forgotPasswordPostRequest = smithy.ForgotPasswordPostRequest(email = email.value)

        val sendForgotPasswordEmailCounter = counterRef.zioValue

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.ForgotPassword)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordRequest)
            .returningZIO(userActionAttemptRowForgotPasswordRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
          emailClientMock.sendForgotPasswordEmail
            .expects(email, userOtpRow.otp)
            .returns(
              sendForgotPasswordEmailCounter.incrementAndGet.flatMap(sendForgotPasswordEmailAttempt =>
                ZIO
                  .fail(ServiceError.InternalServerError.UnexpectedError("Email client error"))
                  .when(sendForgotPasswordEmailAttempt <= userForgotPasswordConfig.sendForgotPasswordEmailMaxRetries)
                  .unit
              )
            )
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              userIDEmail,
              OtpType.ForgotPassword,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.ForgotPassword(email)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordPostResponse =
          userForgotPasswordService.forgotPasswordPost(forgotPasswordPostRequest).zioValue

        forgotPasswordPostResponse shouldBe smithy.ForgotPasswordPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds,
          otpResendInSeconds = userForgotPasswordConfig.otpForgotPasswordResendAtOffset.toSeconds,
        )

        sendForgotPasswordEmailCounter.get.zioValue shouldBe userForgotPasswordConfig.sendForgotPasswordEmailMaxRetries + 1
      }

      "fail with a ValidationError when the email is invalid, touching nothing" in new TestContext {
        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordPostRequest = smithy.ForgotPasswordPostRequest(email = "invalid-email")

        val serviceError = userForgotPasswordService.forgotPasswordPost(forgotPasswordPostRequest).zioError

        serviceError shouldBe a[ServiceError.BadRequestError.ValidationError]
        serviceError
          .asInstanceOf[ServiceError.BadRequestError.ValidationError] shouldBe
          ServiceError.BadRequestError.ValidationError(
            invalidFields = Seq(
              ServiceError.BadRequestError.InvalidFieldError(
                fieldInfo = FieldInfo("/email"),
                errorMessage = "Invalid email format: [invalid-email], error: [null]",
                invalidValue = "invalid-email",
              )
            )
          )
      }

      "fail with an EmailOtpRequestLimitReachedError for a request over the limit one millisecond before the attempts window ends, emailing and storing nothing" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val createdAtWindow = instantNow
          .minusSeconds(userForgotPasswordConfig.forgotPasswordRequestAttemptsWindow.toSeconds)
          .plusMillis(1)

        val userActionAttemptRowForgotPasswordRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
            attempts = Attempts.assume(userForgotPasswordConfig.forgotPasswordRequestMaxAttempts + 1),
            createdAt = CreatedAt(createdAtWindow),
          )

        val forgotPasswordPostRequest = smithy.ForgotPasswordPostRequest(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.ForgotPassword)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordRequest)
            .returningZIO(userActionAttemptRowForgotPasswordRequest)
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val serviceError = userForgotPasswordService.forgotPasswordPost(forgotPasswordPostRequest).zioError

        serviceError shouldBe ServiceError.TooManyRequestsError.EmailOtpRequestLimitReachedError(
          email,
          OtpType.ForgotPassword,
          userForgotPasswordConfig.forgotPasswordRequestMaxAttempts,
          createdAtWindow.plusSeconds(userForgotPasswordConfig.forgotPasswordRequestAttemptsWindow.toSeconds),
        )
      }

      "fail with the email client's UnexpectedError when the passcode email still fails after every retry, taking back only this request's count, leaving the wrong-try counter untouched and storing nothing" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val onboardStage   = Random.shuffle(OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

        val userActionAttemptRowForgotPasswordRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val otp = arbitrarySample[Otp]

        val forgotPasswordPostRequest = smithy.ForgotPasswordPostRequest(email = email.value)

        val sendForgotPasswordEmailCounter = counterRef.zioValue

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.ForgotPassword)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordRequest)
            .returningZIO(userActionAttemptRowForgotPasswordRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
          emailClientMock.sendForgotPasswordEmail
            .expects(email, otp)
            .returns(
              sendForgotPasswordEmailCounter.incrementAndGet *> ZIO.fail(
                ServiceError.InternalServerError.UnexpectedError("Email client error")
              )
            )
            .once(),
          userActionAttemptRepositoryMock.decreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordRequest)
            .returningZIOUnit
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val serviceError = userForgotPasswordService.forgotPasswordPost(forgotPasswordPostRequest).zioError

        serviceError shouldBe ServiceError.InternalServerError.UnexpectedError("Email client error")

        sendForgotPasswordEmailCounter.get.zioValue shouldBe userForgotPasswordConfig.sendForgotPasswordEmailMaxRetries + 1
      }

      "fail with the email client's UnexpectedError when the passcode email still fails after every retry, even when taking back this request's count fails" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val onboardStage   = Random.shuffle(OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

        val userActionAttemptRowForgotPasswordRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val otp = arbitrarySample[Otp]

        val serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
          "Failed to decrease",
          new RuntimeException("database error"),
        )

        val forgotPasswordPostRequest = smithy.ForgotPasswordPostRequest(email = email.value)

        val sendForgotPasswordEmailCounter = counterRef.zioValue

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.ForgotPassword)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordRequest)
            .returningZIO(userActionAttemptRowForgotPasswordRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
          emailClientMock.sendForgotPasswordEmail
            .expects(email, otp)
            .returns(
              sendForgotPasswordEmailCounter.incrementAndGet *> ZIO.fail(
                ServiceError.InternalServerError.UnexpectedError("Email client error")
              )
            )
            .once(),
          userActionAttemptRepositoryMock.decreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordRequest)
            .returns(ZIO.fail(serviceErrorExpected))
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val serviceError = userForgotPasswordService.forgotPasswordPost(forgotPasswordPostRequest).zioError

        serviceError shouldBe ServiceError.InternalServerError.UnexpectedError("Email client error")

        sendForgotPasswordEmailCounter.get.zioValue shouldBe userForgotPasswordConfig.sendForgotPasswordEmailMaxRetries + 1
      }

      "fail with the store's RepositoryError when storing the passcode fails after it was emailed, with the wrong-try counter already reset" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val onboardStage   = Random.shuffle(OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

        val userActionAttemptRowForgotPasswordRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val otp = arbitrarySample[Otp]

        val serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
          "Failed to upsert",
          new RuntimeException("database error"),
        )

        val forgotPasswordPostRequest = smithy.ForgotPasswordPostRequest(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.ForgotPassword)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordRequest)
            .returningZIO(userActionAttemptRowForgotPasswordRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
          emailClientMock.sendForgotPasswordEmail
            .expects(email, otp)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              userIDEmail,
              OtpType.ForgotPassword,
              otp,
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
              Some(UserOtpData.ForgotPassword(email)),
            )
            .returns(ZIO.fail(serviceErrorExpected))
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val serviceError = userForgotPasswordService.forgotPasswordPost(forgotPasswordPostRequest).zioError

        serviceError shouldBe serviceErrorExpected
      }
    }

    "forgotPasswordVerifyOTPPost" should {
      "successfully verify the passcode of an email that can recover, deleting the passcode then the wrong-try counter, ending earlier sessions and issuing a reset token" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowForgotPasswordVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val onboardStage   = Random.shuffle(OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

        val resetPasswordJwt = arbitrarySample[ResetPasswordJwt]

        val forgotPasswordVerifyOTPPostRequest = smithy.ForgotPasswordVerifyOTPPostRequest(
          otpID = userOtpRow.otpID.value,
          otp = userOtpRow.otp.value,
        )

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.ForgotPassword)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIO(userActionAttemptRowForgotPasswordVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.ForgotPassword)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIOUnit
            .once(),
          userTokenRepositoryMock.deleteAllUserTokens.expects(userDetailsRow.userID).returningZIOUnit.once(),
          jwtServiceMock.generateResetPasswordToken
            .expects(userDetailsRow.userID)
            .returningZIO(resetPasswordJwt)
            .once(),
          userTokenRepositoryMock.upsertUserToken
            .expects(
              resetPasswordJwt.tokenID,
              userDetailsRow.userID,
              TokenType.ResetPasswordToken,
              resetPasswordJwt.expiresAt,
              None,
            )
            .returningZIOUnit
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordVerifyOTPPostResponse =
          userForgotPasswordService.forgotPasswordVerifyOTPPost(forgotPasswordVerifyOTPPostRequest).zioValue

        forgotPasswordVerifyOTPPostResponse shouldBe smithy.ForgotPasswordVerifyOTPPostResponse(
          resetPasswordToken = resetPasswordJwt.resetPasswordToken.value,
          resetPasswordTokenExpiresInSeconds = resetPasswordJwt.expiresIn.toSeconds,
        )
      }

      "successfully verify the passcode on the last allowed attempt" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowForgotPasswordVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
            attempts = Attempts.assume(userForgotPasswordConfig.otpVerifyAttemptsMaxRetries),
          )

        val onboardStage   = Random.shuffle(OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

        val resetPasswordJwt = arbitrarySample[ResetPasswordJwt]

        val forgotPasswordVerifyOTPPostRequest = smithy.ForgotPasswordVerifyOTPPostRequest(
          otpID = userOtpRow.otpID.value,
          otp = userOtpRow.otp.value,
        )

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.ForgotPassword)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIO(userActionAttemptRowForgotPasswordVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.ForgotPassword)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIOUnit
            .once(),
          userTokenRepositoryMock.deleteAllUserTokens.expects(userDetailsRow.userID).returningZIOUnit.once(),
          jwtServiceMock.generateResetPasswordToken
            .expects(userDetailsRow.userID)
            .returningZIO(resetPasswordJwt)
            .once(),
          userTokenRepositoryMock.upsertUserToken
            .expects(
              resetPasswordJwt.tokenID,
              userDetailsRow.userID,
              TokenType.ResetPasswordToken,
              resetPasswordJwt.expiresAt,
              None,
            )
            .returningZIOUnit
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordVerifyOTPPostResponse =
          userForgotPasswordService.forgotPasswordVerifyOTPPost(forgotPasswordVerifyOTPPostRequest).zioValue

        forgotPasswordVerifyOTPPostResponse shouldBe smithy.ForgotPasswordVerifyOTPPostResponse(
          resetPasswordToken = resetPasswordJwt.resetPasswordToken.value,
          resetPasswordTokenExpiresInSeconds = resetPasswordJwt.expiresIn.toSeconds,
        )
      }

      "successfully verify a passcode at exactly its expiry" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt = ExpiresAt(instantNow),
          )

        val userActionAttemptRowForgotPasswordVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val onboardStage   = Random.shuffle(OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

        val resetPasswordJwt = arbitrarySample[ResetPasswordJwt]

        val forgotPasswordVerifyOTPPostRequest = smithy.ForgotPasswordVerifyOTPPostRequest(
          otpID = userOtpRow.otpID.value,
          otp = userOtpRow.otp.value,
        )

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.ForgotPassword)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIO(userActionAttemptRowForgotPasswordVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.ForgotPassword)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIOUnit
            .once(),
          userTokenRepositoryMock.deleteAllUserTokens.expects(userDetailsRow.userID).returningZIOUnit.once(),
          jwtServiceMock.generateResetPasswordToken
            .expects(userDetailsRow.userID)
            .returningZIO(resetPasswordJwt)
            .once(),
          userTokenRepositoryMock.upsertUserToken
            .expects(
              resetPasswordJwt.tokenID,
              userDetailsRow.userID,
              TokenType.ResetPasswordToken,
              resetPasswordJwt.expiresAt,
              None,
            )
            .returningZIOUnit
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordVerifyOTPPostResponse =
          userForgotPasswordService.forgotPasswordVerifyOTPPost(forgotPasswordVerifyOTPPostRequest).zioValue

        forgotPasswordVerifyOTPPostResponse shouldBe smithy.ForgotPasswordVerifyOTPPostResponse(
          resetPasswordToken = resetPasswordJwt.resetPasswordToken.value,
          resetPasswordTokenExpiresInSeconds = resetPasswordJwt.expiresIn.toSeconds,
        )
      }

      "successfully verify with the dev passcode not matching the stored passcode when isDev is true" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otp = Otp.assume("ABC123"),
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowForgotPasswordVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val onboardStage   = Random.shuffle(OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

        val resetPasswordJwt = arbitrarySample[ResetPasswordJwt]

        val forgotPasswordVerifyOTPPostRequest = smithy.ForgotPasswordVerifyOTPPostRequest(
          otpID = userOtpRow.otpID.value,
          otp = DevOtp,
        )

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.ForgotPassword)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIO(userActionAttemptRowForgotPasswordVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.ForgotPassword)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIOUnit
            .once(),
          userTokenRepositoryMock.deleteAllUserTokens.expects(userDetailsRow.userID).returningZIOUnit.once(),
          jwtServiceMock.generateResetPasswordToken
            .expects(userDetailsRow.userID)
            .returningZIO(resetPasswordJwt)
            .once(),
          userTokenRepositoryMock.upsertUserToken
            .expects(
              resetPasswordJwt.tokenID,
              userDetailsRow.userID,
              TokenType.ResetPasswordToken,
              resetPasswordJwt.expiresAt,
              None,
            )
            .returningZIOUnit
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService(isDev = true)

        val forgotPasswordVerifyOTPPostResponse =
          userForgotPasswordService.forgotPasswordVerifyOTPPost(forgotPasswordVerifyOTPPostRequest).zioValue

        forgotPasswordVerifyOTPPostResponse shouldBe smithy.ForgotPasswordVerifyOTPPostResponse(
          resetPasswordToken = resetPasswordJwt.resetPasswordToken.value,
          resetPasswordTokenExpiresInSeconds = resetPasswordJwt.expiresIn.toSeconds,
        )
      }

      "successfully verify the passcode, delete the wrong-try counter and issue a reset token even when deleting the passcode fails" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowForgotPasswordVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val onboardStage   = Random.shuffle(OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

        val resetPasswordJwt = arbitrarySample[ResetPasswordJwt]

        val serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
          "Failed to delete",
          new RuntimeException("database error"),
        )

        val forgotPasswordVerifyOTPPostRequest = smithy.ForgotPasswordVerifyOTPPostRequest(
          otpID = userOtpRow.otpID.value,
          otp = userOtpRow.otp.value,
        )

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.ForgotPassword)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIO(userActionAttemptRowForgotPasswordVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.ForgotPassword)
            .returns(ZIO.fail(serviceErrorExpected))
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIOUnit
            .once(),
          userTokenRepositoryMock.deleteAllUserTokens.expects(userDetailsRow.userID).returningZIOUnit.once(),
          jwtServiceMock.generateResetPasswordToken
            .expects(userDetailsRow.userID)
            .returningZIO(resetPasswordJwt)
            .once(),
          userTokenRepositoryMock.upsertUserToken
            .expects(
              resetPasswordJwt.tokenID,
              userDetailsRow.userID,
              TokenType.ResetPasswordToken,
              resetPasswordJwt.expiresAt,
              None,
            )
            .returningZIOUnit
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordVerifyOTPPostResponse =
          userForgotPasswordService.forgotPasswordVerifyOTPPost(forgotPasswordVerifyOTPPostRequest).zioValue

        forgotPasswordVerifyOTPPostResponse shouldBe smithy.ForgotPasswordVerifyOTPPostResponse(
          resetPasswordToken = resetPasswordJwt.resetPasswordToken.value,
          resetPasswordTokenExpiresInSeconds = resetPasswordJwt.expiresIn.toSeconds,
        )
      }

      "successfully verify the passcode and issue a reset token even when deleting the wrong-try counter fails" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowForgotPasswordVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val onboardStage   = Random.shuffle(OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

        val resetPasswordJwt = arbitrarySample[ResetPasswordJwt]

        val serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
          "Failed to delete",
          new RuntimeException("database error"),
        )

        val forgotPasswordVerifyOTPPostRequest = smithy.ForgotPasswordVerifyOTPPostRequest(
          otpID = userOtpRow.otpID.value,
          otp = userOtpRow.otp.value,
        )

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.ForgotPassword)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIO(userActionAttemptRowForgotPasswordVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.ForgotPassword)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returns(ZIO.fail(serviceErrorExpected))
            .once(),
          userTokenRepositoryMock.deleteAllUserTokens.expects(userDetailsRow.userID).returningZIOUnit.once(),
          jwtServiceMock.generateResetPasswordToken
            .expects(userDetailsRow.userID)
            .returningZIO(resetPasswordJwt)
            .once(),
          userTokenRepositoryMock.upsertUserToken
            .expects(
              resetPasswordJwt.tokenID,
              userDetailsRow.userID,
              TokenType.ResetPasswordToken,
              resetPasswordJwt.expiresAt,
              None,
            )
            .returningZIOUnit
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordVerifyOTPPostResponse =
          userForgotPasswordService.forgotPasswordVerifyOTPPost(forgotPasswordVerifyOTPPostRequest).zioValue

        forgotPasswordVerifyOTPPostResponse shouldBe smithy.ForgotPasswordVerifyOTPPostResponse(
          resetPasswordToken = resetPasswordJwt.resetPasswordToken.value,
          resetPasswordTokenExpiresInSeconds = resetPasswordJwt.expiresIn.toSeconds,
        )
      }

      "fail with a ValidationError when the passcode is invalid, touching nothing" in new TestContext {
        val userForgotPasswordService = buildUserForgotPasswordService()

        val otpID = arbitrarySample[OtpID]

        val forgotPasswordVerifyOTPPostRequest =
          smithy.ForgotPasswordVerifyOTPPostRequest(otpID = otpID.value, otp = "invalid-otp")

        val serviceError =
          userForgotPasswordService.forgotPasswordVerifyOTPPost(forgotPasswordVerifyOTPPostRequest).zioError

        serviceError shouldBe ServiceError.BadRequestError.ValidationError(
          invalidFields = Seq(
            ServiceError.BadRequestError.InvalidFieldError(
              fieldInfo = FieldInfo("/otp"),
              errorMessage = "Should match ^[A-Z0-9]{6}$",
              invalidValue = "<redacted>",
            )
          )
        )
      }

      "fail with an OtpVerifyError when no forgot password passcode exists for the otpID, counting and deleting nothing" in new TestContext {
        val otpID = arbitrarySample[OtpID]
        val otp   = arbitrarySample[Otp]

        val forgotPasswordVerifyOTPPostRequest =
          smithy.ForgotPasswordVerifyOTPPostRequest(otpID = otpID.value, otp = otp.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(otpID, OtpType.ForgotPassword)
            .returningZIO(None)
            .once()
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val serviceError =
          userForgotPasswordService.forgotPasswordVerifyOTPPost(forgotPasswordVerifyOTPPostRequest).zioError

        serviceError shouldBe ServiceError.BadRequestError.OtpVerifyError(
          s"No OTP found for OTP ID [$otpID] and OTP type [${OtpType.ForgotPassword}]"
        )
      }

      "fail with an OtpVerifyError and delete the passcode without comparing it on the first attempt over the limit" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowForgotPasswordVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
            attempts = Attempts.assume(userForgotPasswordConfig.otpVerifyAttemptsMaxRetries + 1),
          )

        val forgotPasswordVerifyOTPPostRequest = smithy.ForgotPasswordVerifyOTPPostRequest(
          otpID = userOtpRow.otpID.value,
          otp = userOtpRow.otp.value,
        )

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.ForgotPassword)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIO(userActionAttemptRowForgotPasswordVerifyOTP)
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.ForgotPassword)
            .returningZIOUnit
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val serviceError =
          userForgotPasswordService.forgotPasswordVerifyOTPPost(forgotPasswordVerifyOTPPostRequest).zioError

        serviceError shouldBe ServiceError.BadRequestError.OtpVerifyError(
          s"OTP validation attempts exceeded for OTP ID [${userOtpRow.otpID}] and OTP type [${OtpType.ForgotPassword}]"
        )
      }

      "fail with an OtpVerifyError on the first attempt over the limit even when deleting the passcode fails" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowForgotPasswordVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
            attempts = Attempts.assume(userForgotPasswordConfig.otpVerifyAttemptsMaxRetries + 1),
          )

        val serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
          "Failed to delete",
          new RuntimeException("database error"),
        )

        val forgotPasswordVerifyOTPPostRequest = smithy.ForgotPasswordVerifyOTPPostRequest(
          otpID = userOtpRow.otpID.value,
          otp = userOtpRow.otp.value,
        )

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.ForgotPassword)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIO(userActionAttemptRowForgotPasswordVerifyOTP)
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.ForgotPassword)
            .returns(ZIO.fail(serviceErrorExpected))
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val serviceError =
          userForgotPasswordService.forgotPasswordVerifyOTPPost(forgotPasswordVerifyOTPPostRequest).zioError

        serviceError shouldBe ServiceError.BadRequestError.OtpVerifyError(
          s"OTP validation attempts exceeded for OTP ID [${userOtpRow.otpID}] and OTP type [${OtpType.ForgotPassword}]"
        )
      }

      "fail with an OtpVerifyError and delete the passcode when it expired one millisecond ago" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt = ExpiresAt(instantNow.minusMillis(1)),
          )

        val userActionAttemptRowForgotPasswordVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val forgotPasswordVerifyOTPPostRequest = smithy.ForgotPasswordVerifyOTPPostRequest(
          otpID = userOtpRow.otpID.value,
          otp = userOtpRow.otp.value,
        )

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.ForgotPassword)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIO(userActionAttemptRowForgotPasswordVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.ForgotPassword)
            .returningZIOUnit
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val serviceError =
          userForgotPasswordService.forgotPasswordVerifyOTPPost(forgotPasswordVerifyOTPPostRequest).zioError

        serviceError shouldBe ServiceError.BadRequestError.OtpVerifyError(
          s"Expired OTP provided for OTP ID [${userOtpRow.otpID}] and OTP type [${OtpType.ForgotPassword}]"
        )
      }

      "fail with an OtpVerifyError when the passcode expired even when deleting the passcode fails" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt = ExpiresAt(instantNow.minusMillis(1)),
          )

        val userActionAttemptRowForgotPasswordVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
          "Failed to delete",
          new RuntimeException("database error"),
        )

        val forgotPasswordVerifyOTPPostRequest = smithy.ForgotPasswordVerifyOTPPostRequest(
          otpID = userOtpRow.otpID.value,
          otp = userOtpRow.otp.value,
        )

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.ForgotPassword)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIO(userActionAttemptRowForgotPasswordVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.ForgotPassword)
            .returns(ZIO.fail(serviceErrorExpected))
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val serviceError =
          userForgotPasswordService.forgotPasswordVerifyOTPPost(forgotPasswordVerifyOTPPostRequest).zioError

        serviceError shouldBe ServiceError.BadRequestError.OtpVerifyError(
          s"Expired OTP provided for OTP ID [${userOtpRow.otpID}] and OTP type [${OtpType.ForgotPassword}]"
        )
      }

      "fail with an OtpVerifyError when the passcode is wrong, deleting nothing" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otp = Otp.assume("ABC123"),
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )
        val otpWrong = Otp.assume("XYZ789")

        val userActionAttemptRowForgotPasswordVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val forgotPasswordVerifyOTPPostRequest = smithy.ForgotPasswordVerifyOTPPostRequest(
          otpID = userOtpRow.otpID.value,
          otp = otpWrong.value,
        )

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.ForgotPassword)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIO(userActionAttemptRowForgotPasswordVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val serviceError =
          userForgotPasswordService.forgotPasswordVerifyOTPPost(forgotPasswordVerifyOTPPostRequest).zioError

        serviceError shouldBe ServiceError.BadRequestError.OtpVerifyError(
          s"Wrong OTP provided for OTP ID [${userOtpRow.otpID}] and OTP type [${OtpType.ForgotPassword}]"
        )
      }

      "fail with the wrong-passcode OtpVerifyError when the passcode is correct but the email has no visible user, unknown or archived, keeping the passcode and issuing nothing" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowForgotPasswordVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val forgotPasswordVerifyOTPPostRequest = smithy.ForgotPasswordVerifyOTPPostRequest(
          otpID = userOtpRow.otpID.value,
          otp = userOtpRow.otp.value,
        )

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.ForgotPassword)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIO(userActionAttemptRowForgotPasswordVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(None)
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val serviceError =
          userForgotPasswordService.forgotPasswordVerifyOTPPost(forgotPasswordVerifyOTPPostRequest).zioError

        serviceError shouldBe ServiceError.BadRequestError.OtpVerifyError(
          s"Email cannot recover a password for forgot password otpID: [${userOtpRow.otpID}] or the user is archived"
        )
      }

      "fail with the wrong-passcode OtpVerifyError when the passcode is correct but the user has not set a password yet, keeping the passcode and issuing nothing" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowForgotPasswordVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val onboardStage =
          Random.shuffle(OnboardStage.values.toList diff OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

        val forgotPasswordVerifyOTPPostRequest = smithy.ForgotPasswordVerifyOTPPostRequest(
          otpID = userOtpRow.otpID.value,
          otp = userOtpRow.otp.value,
        )

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.ForgotPassword)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIO(userActionAttemptRowForgotPasswordVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val serviceError =
          userForgotPasswordService.forgotPasswordVerifyOTPPost(forgotPasswordVerifyOTPPostRequest).zioError

        serviceError shouldBe ServiceError.BadRequestError.OtpVerifyError(
          s"Email cannot recover a password for forgot password otpID: [${userOtpRow.otpID}] or the user is archived"
        )
      }

      "fail with an UnexpectedError when the passcode holds no email, writing nothing" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = None,
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowForgotPasswordVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val forgotPasswordVerifyOTPPostRequest = smithy.ForgotPasswordVerifyOTPPostRequest(
          otpID = userOtpRow.otpID.value,
          otp = userOtpRow.otp.value,
        )

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.ForgotPassword)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.ForgotPasswordVerifyOTP)
            .returningZIO(userActionAttemptRowForgotPasswordVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val serviceError =
          userForgotPasswordService.forgotPasswordVerifyOTPPost(forgotPasswordVerifyOTPPostRequest).zioError

        serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
          s"Forgot password OTP has no email for otpID: [${userOtpRow.otpID}]"
        )
      }
    }

    "forgotPasswordResetPost" should {
      "successfully forgot password reset" in new TestContext {
        val onboardStage   = Random.shuffle(OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(onboardStage = onboardStage)

        val tokenID      = arbitrarySample[TokenID]
        val userTokenRow = arbitrarySample[UserTokenRow]
          .copy(tokenID = tokenID, userID = userDetailsRow.userID, tokenType = TokenType.ResetPasswordToken)

        val passwordHashNew = arbitrarySample[PasswordHash]

        val authedUserResetPassword = arbitrarySample[AuthedUserResetPassword]
          .copy(tokenID = tokenID, userID = userDetailsRow.userID)

        val resetPasswordToken = arbitrarySample[ResetPasswordToken]
        val passwordNew        = arbitrarySample[Password]

        val forgotPasswordResetPostRequest = arbitrarySample[smithy.ForgotPasswordResetPostRequest]
          .copy(resetPasswordToken = resetPasswordToken.value, password = passwordNew.value)

        inSequence(
          jwtServiceMock.verifyResetPasswordToken
            .expects(resetPasswordToken)
            .returningZIO(authedUserResetPassword)
            .once(),
          userManagementRepositoryMock.getUserDetails
            .expects(userDetailsRow.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userTokenRepositoryMock.getUserToken
            .expects(authedUserResetPassword.tokenID, userDetailsRow.userID, TokenType.ResetPasswordToken)
            .returningZIO(Some(userTokenRow))
            .once(),
          passwordServiceMock.hashPassword
            .expects(passwordNew)
            .returningZIO(passwordHashNew)
            .once(),
          userCredentialsRepositoryMock.updateUserCredentials
            .expects(userDetailsRow.userID, passwordHashNew)
            .returnsZIOUnit
            .once(),
          userTokenRepositoryMock.deleteUserToken
            .expects(userTokenRow.tokenID, userDetailsRow.userID, TokenType.ResetPasswordToken)
            .returnsZIOUnit
            .once(),
          emailClientMock.sendPasswordChangeConfirmationEmail.expects(userDetailsRow.email).returnsZIOUnit.once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordResetPostResponse =
          userForgotPasswordService.forgotPasswordResetPost(forgotPasswordResetPostRequest).zioEither

        assert(forgotPasswordResetPostResponse.isRight)
      }

      "successfully forgot password reset in scenario where email client fails to send password change confirmation email" in new TestContext {
        val onboardStage   = Random.shuffle(OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(onboardStage = onboardStage)

        val userTokenRow = arbitrarySample[UserTokenRow]
          .copy(userID = userDetailsRow.userID, tokenType = TokenType.ResetPasswordToken)

        val authedUserResetPassword = arbitrarySample[AuthedUserResetPassword]
          .copy(tokenID = userTokenRow.tokenID, userID = userDetailsRow.userID)

        val resetPasswordToken = arbitrarySample[ResetPasswordToken]

        val passwordNew     = arbitrarySample[Password]
        val passwordHashNew = arbitrarySample[PasswordHash]

        val sendPasswordChangeConfirmationEmailCounter = counterRef.zioValue

        inSequence(
          jwtServiceMock.verifyResetPasswordToken
            .expects(resetPasswordToken)
            .returningZIO(authedUserResetPassword)
            .once(),
          userManagementRepositoryMock.getUserDetails
            .expects(userDetailsRow.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userTokenRepositoryMock.getUserToken
            .expects(authedUserResetPassword.tokenID, userDetailsRow.userID, TokenType.ResetPasswordToken)
            .returningZIO(Some(userTokenRow))
            .once(),
          passwordServiceMock.hashPassword
            .expects(passwordNew)
            .returningZIO(passwordHashNew)
            .once(),
          userCredentialsRepositoryMock.updateUserCredentials
            .expects(userDetailsRow.userID, passwordHashNew)
            .returnsZIOUnit
            .once(),
          userTokenRepositoryMock.deleteUserToken
            .expects(userTokenRow.tokenID, userDetailsRow.userID, TokenType.ResetPasswordToken)
            .returnsZIOUnit
            .once(),
          emailClientMock.sendPasswordChangeConfirmationEmail
            .expects(userDetailsRow.email)
            .returns(
              sendPasswordChangeConfirmationEmailCounter.incrementAndGet *> ZIO.fail(
                ServiceError.InternalServerError.UnexpectedError("Email service error")
              )
            )
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordResetPostRequest = arbitrarySample[smithy.ForgotPasswordResetPostRequest]
          .copy(resetPasswordToken = resetPasswordToken.value, password = passwordNew.value)

        val forgotPasswordResetPostResponse =
          userForgotPasswordService.forgotPasswordResetPost(forgotPasswordResetPostRequest).zioEither

        assert(forgotPasswordResetPostResponse.isRight)

        sendPasswordChangeConfirmationEmailCounter.get.zioValue shouldBe userForgotPasswordConfig.sendPasswordChangeConfirmationEmailMaxRetries + 1
      }

      "fail with ValidationError when forgot password reset request validation fails" in new TestContext {
        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordResetPostRequest = smithy.ForgotPasswordResetPostRequest(
          resetPasswordToken = "",
          password = "short",
        )

        val serviceError =
          userForgotPasswordService.forgotPasswordResetPost(forgotPasswordResetPostRequest).zioError

        serviceError shouldBe a[ServiceError.BadRequestError.ValidationError]
        serviceError
          .asInstanceOf[ServiceError.BadRequestError.ValidationError] shouldBe ServiceError.BadRequestError
          .ValidationError(
            invalidFields = Seq(
              InvalidFieldError(
                fieldInfo = FieldInfo("/resetPasswordToken"),
                errorMessage = "Should not have leading or trailing whitespaces & Should have a minimum length of 1",
                invalidValue = "<redacted>",
              ),
              InvalidFieldError(
                fieldInfo = FieldInfo("/password"),
                errorMessage =
                  "Should match ^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[@$!%#*^,?)(&._-])[A-Za-z\\d@$!%#*^,?)(&._-]{8,72}$",
                invalidValue = "<redacted>",
              ),
            )
          )
      }

      "fail with UnexpectedError Error when reset password token is missing" in new TestContext {
        val onboardStage   = Random.shuffle(OnboardStage.forgotPasswordAllowedStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(onboardStage = onboardStage)

        val authedUserResetPassword = arbitrarySample[AuthedUserResetPassword]
          .copy(userID = userDetailsRow.userID)

        val resetPasswordToken = arbitrarySample[ResetPasswordToken]

        inSequence(
          jwtServiceMock.verifyResetPasswordToken
            .expects(resetPasswordToken)
            .returningZIO(authedUserResetPassword)
            .once(),
          userManagementRepositoryMock.getUserDetails
            .expects(userDetailsRow.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userTokenRepositoryMock.getUserToken
            .expects(authedUserResetPassword.tokenID, userDetailsRow.userID, TokenType.ResetPasswordToken)
            .returningZIO(None)
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordResetPostRequest = arbitrarySample[smithy.ForgotPasswordResetPostRequest]
          .copy(resetPasswordToken = resetPasswordToken.value)

        val serviceError =
          userForgotPasswordService.forgotPasswordResetPost(forgotPasswordResetPostRequest).zioError

        serviceError shouldBe a[ServiceError.InternalServerError.UnexpectedError]
        serviceError.asInstanceOf[
          ServiceError.InternalServerError.UnexpectedError
        ] shouldBe ServiceError.InternalServerError.UnexpectedError(
          s"Reset password token not found for tokenID: [${authedUserResetPassword.tokenID}], userID: [${authedUserResetPassword.userID}] and tokenType: [${TokenType.ResetPasswordToken}]"
        )
      }

      "fail with UnexpectedError when user details is missing for the reset password token" in new TestContext {
        val authedUserResetPassword = arbitrarySample[AuthedUserResetPassword]

        val resetPasswordToken = arbitrarySample[ResetPasswordToken]

        inSequence(
          jwtServiceMock.verifyResetPasswordToken
            .expects(resetPasswordToken)
            .returningZIO(authedUserResetPassword)
            .once(),
          userManagementRepositoryMock.getUserDetails.expects(authedUserResetPassword.userID).returningZIO(None).once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordResetPostRequest = arbitrarySample[smithy.ForgotPasswordResetPostRequest]
          .copy(resetPasswordToken = resetPasswordToken.value)

        val serviceError =
          userForgotPasswordService.forgotPasswordResetPost(forgotPasswordResetPostRequest).zioError

        serviceError shouldBe a[ServiceError.InternalServerError.UnexpectedError]
        serviceError
          .asInstanceOf[ServiceError.InternalServerError.UnexpectedError] shouldBe ServiceError.InternalServerError
          .UnexpectedError(
            s"No user details found for userID: [${authedUserResetPassword.userID.value}] or the user is archived"
          )
      }

      "fail with InvalidOnboardStage when user is not in allowed onboard stage" in new TestContext {
        val onboardStage =
          Random.shuffle(OnboardStage.values.diff(OnboardStage.forgotPasswordAllowedStages).toList).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(onboardStage = onboardStage)

        val authedUserResetPassword = arbitrarySample[AuthedUserResetPassword]
          .copy(userID = userDetailsRow.userID)

        val resetPasswordToken = arbitrarySample[ResetPasswordToken]

        inSequence(
          jwtServiceMock.verifyResetPasswordToken
            .expects(resetPasswordToken)
            .returningZIO(authedUserResetPassword)
            .once(),
          userManagementRepositoryMock.getUserDetails
            .expects(userDetailsRow.userID)
            .returningZIO(Some(userDetailsRow))
            .once(),
        )

        val userForgotPasswordService = buildUserForgotPasswordService()

        val forgotPasswordResetPostRequest = arbitrarySample[smithy.ForgotPasswordResetPostRequest]
          .copy(resetPasswordToken = resetPasswordToken.value)

        val serviceError =
          userForgotPasswordService.forgotPasswordResetPost(forgotPasswordResetPostRequest).zioError

        serviceError shouldBe a[ServiceError.ForbiddenError.InvalidOnboardStage]
        serviceError
          .asInstanceOf[ServiceError.ForbiddenError.InvalidOnboardStage] shouldBe ServiceError.ForbiddenError
          .InvalidOnboardStage(
            userID = userDetailsRow.userID,
            onboardStageUser = onboardStage,
            onboardStagesAllowed = OnboardStage.forgotPasswordAllowedStages,
          )
      }
    }
  }

  trait TestContext {
    val instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)

    lazy val userForgotPasswordConfig = UserForgotPasswordConfig(
      isDev = false,
      otpForgotPasswordExpiresAtOffset = 5.minutes,
      otpForgotPasswordResendAtOffset = 30.seconds,
      forgotPasswordRequestMaxAttempts = 4,
      forgotPasswordRequestAttemptsWindow = 24.hours,
      forgotPasswordRequestMinResponseTime = 3.seconds,
      sendForgotPasswordEmailMaxRetries = 5,
      sendForgotPasswordEmailRetryDelay = 100.milliseconds,
      otpVerifyAttemptsMaxRetries = 5,
      sendPasswordChangeConfirmationEmailMaxRetries = 5,
      sendPasswordChangeConfirmationEmailRetryDelay = 100.milliseconds,
    )

    val otpGeneratorMock                = mock[OtpGenerator]
    val userTokenRepositoryMock         = mock[UserTokenRepository]
    val timeProviderMock                = mock[TimeProvider]
    val jwtServiceMock                  = mock[JwtService]
    val userManagementRepositoryMock    = mock[UserManagementRepository]
    val userActionAttemptRepositoryMock = mock[UserActionAttemptRepository]
    val userOtpRepositoryMock           = mock[UserOtpRepository]
    val userCredentialsRepositoryMock   = mock[UserCredentialsRepository]
    val passwordServiceMock             = mock[PasswordService]
    val emailClientMock                 = mock[EmailClient]

    def buildUserForgotPasswordService(isDev: Boolean = false): smithy.UserForgotPasswordService[ServiceTask] = ZIO
      .service[smithy.UserForgotPasswordService[ServiceTask]]
      .provide(
        UserForgotPasswordService.local,
        EmailValidator.live,
        UserForgotPasswordRequestValidator.live,
        ZLayer.succeed(userForgotPasswordConfig.copy(isDev = isDev)),
        ZLayer.succeed(otpGeneratorMock),
        ZLayer.succeed(userTokenRepositoryMock),
        ZLayer.succeed(timeProviderMock),
        ZLayer.succeed(jwtServiceMock),
        ZLayer.succeed(userManagementRepositoryMock),
        ZLayer.succeed(userActionAttemptRepositoryMock),
        ZLayer.succeed(userOtpRepositoryMock),
        ZLayer.succeed(userCredentialsRepositoryMock),
        ZLayer.succeed(passwordServiceMock),
        ZLayer.succeed(emailClientMock),
      )
      .zioValue
  }
}
