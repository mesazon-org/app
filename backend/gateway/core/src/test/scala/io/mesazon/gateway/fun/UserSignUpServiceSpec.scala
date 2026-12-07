package io.mesazon.gateway.fun

import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.clients.EmailClient
import io.mesazon.gateway.config.*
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

class UserSignUpServiceSpec
    extends ZWordSpecBase,
      SmithyArbitraries,
      UserSignUpSmithyArbitraries,
      RepositoryArbitraries,
      TokenArbitraries {

  "userSignUpService" when {
    "signUpEmailPost" should {
      "successfully email a new passcode, stored under the email stand-in with the email, and return both full timers for an email with no user, as for an archived user's email" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userActionAttemptRowEmailVerificationRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val signUpEmailPostRequest = arbitrarySample[smithy.SignUpEmailPostRequest]
          .copy(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.EmailVerification)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationRequest)
            .returningZIO(userActionAttemptRowEmailVerificationRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(None)
            .once(),
          emailClientMock.sendEmailVerificationEmail
            .expects(email, userOtpRow.otp)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              userIDEmail,
              OtpType.EmailVerification,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.EmailVerification(email)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val signUpEmailPostResponse = userSignUpService.signUpEmailPost(signUpEmailPostRequest).zioValue

        signUpEmailPostResponse shouldBe smithy.SignUpEmailPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds,
          otpResendInSeconds = userSignUpConfig.otpEmailVerificationResendAtOffset.toSeconds,
        )
      }

      "successfully email a new passcode to a user who has not set a password yet" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val onboardStage   = Random.shuffle(OnboardStage.signUpEmailStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(email = email, onboardStage = onboardStage)

        val userActionAttemptRowEmailVerificationRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val signUpEmailPostRequest = arbitrarySample[smithy.SignUpEmailPostRequest]
          .copy(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.EmailVerification)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationRequest)
            .returningZIO(userActionAttemptRowEmailVerificationRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
          emailClientMock.sendEmailVerificationEmail
            .expects(email, userOtpRow.otp)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              userIDEmail,
              OtpType.EmailVerification,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.EmailVerification(email)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val signUpEmailPostResponse = userSignUpService.signUpEmailPost(signUpEmailPostRequest).zioValue

        signUpEmailPostResponse shouldBe smithy.SignUpEmailPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds,
          otpResendInSeconds = userSignUpConfig.otpEmailVerificationResendAtOffset.toSeconds,
        )
      }

      "successfully store a new passcode without emailing it, giving the same answer, when the email belongs to a user who has set a password" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val onboardStage =
          Random.shuffle(OnboardStage.values.toList diff OnboardStage.signUpEmailStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(email = email, onboardStage = onboardStage)

        val userActionAttemptRowEmailVerificationRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val signUpEmailPostRequest = arbitrarySample[smithy.SignUpEmailPostRequest]
          .copy(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.EmailVerification)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationRequest)
            .returningZIO(userActionAttemptRowEmailVerificationRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              userIDEmail,
              OtpType.EmailVerification,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.EmailVerification(email)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val signUpEmailPostResponse = userSignUpService.signUpEmailPost(signUpEmailPostRequest).zioValue

        signUpEmailPostResponse shouldBe smithy.SignUpEmailPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds,
          otpResendInSeconds = userSignUpConfig.otpEmailVerificationResendAtOffset.toSeconds,
        )
      }

      "successfully hand back the waiting passcode with the real time left on both timers inside its resend timer, counting, emailing and storing nothing" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val instantNowWholeSecond   = instantNow.truncatedTo(ChronoUnit.SECONDS)
        val otpResendElapsedSeconds =
          Random.nextIntBetween(1, userSignUpConfig.otpEmailVerificationResendAtOffset.toSeconds.toInt).zioValue
        val createdAt  = instantNowWholeSecond.minusSeconds(otpResendElapsedSeconds.toLong)
        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            createdAt = CreatedAt(createdAt),
            updatedAt = UpdatedAt(createdAt),
            expiresAt = ExpiresAt(createdAt.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val signUpEmailPostRequest = arbitrarySample[smithy.SignUpEmailPostRequest]
          .copy(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.EmailVerification)
            .returningZIO(Some(userOtpRow))
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNowWholeSecond).once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val signUpEmailPostResponse = userSignUpService.signUpEmailPost(signUpEmailPostRequest).zioValue

        signUpEmailPostResponse shouldBe smithy.SignUpEmailPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds =
            userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds - otpResendElapsedSeconds,
          otpResendInSeconds = userSignUpConfig.otpEmailVerificationResendAtOffset.toSeconds - otpResendElapsedSeconds,
        )
      }

      "successfully hand back the waiting passcode with no seconds left on its resend timer one millisecond before the resend timer runs out" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val instantNowWholeSecond = instantNow.truncatedTo(ChronoUnit.SECONDS)
        val createdAt             = instantNowWholeSecond
          .minusSeconds(userSignUpConfig.otpEmailVerificationResendAtOffset.toSeconds)
          .plusMillis(1)
        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            createdAt = CreatedAt(createdAt),
            updatedAt = UpdatedAt(createdAt),
            expiresAt = ExpiresAt(createdAt.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val signUpEmailPostRequest = arbitrarySample[smithy.SignUpEmailPostRequest]
          .copy(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.EmailVerification)
            .returningZIO(Some(userOtpRow))
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNowWholeSecond).once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val signUpEmailPostResponse = userSignUpService.signUpEmailPost(signUpEmailPostRequest).zioValue

        signUpEmailPostResponse shouldBe smithy.SignUpEmailPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds -
            userSignUpConfig.otpEmailVerificationResendAtOffset.toSeconds,
          otpResendInSeconds = 0L,
        )
      }

      "successfully email a new passcode at exactly the end of the resend timer of the waiting passcode" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val createdAt          = instantNow.minusSeconds(userSignUpConfig.otpEmailVerificationResendAtOffset.toSeconds)
        val userOtpRowExisting = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            createdAt = CreatedAt(createdAt),
            updatedAt = UpdatedAt(createdAt),
            expiresAt = ExpiresAt(createdAt.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowEmailVerificationRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationRequest,
            attempts = Attempts.assume(2),
            createdAt = CreatedAt(createdAt),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val signUpEmailPostRequest = arbitrarySample[smithy.SignUpEmailPostRequest]
          .copy(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.EmailVerification)
            .returningZIO(Some(userOtpRowExisting))
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationRequest)
            .returningZIO(userActionAttemptRowEmailVerificationRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(None)
            .once(),
          emailClientMock.sendEmailVerificationEmail
            .expects(email, userOtpRow.otp)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              userIDEmail,
              OtpType.EmailVerification,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.EmailVerification(email)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val signUpEmailPostResponse = userSignUpService.signUpEmailPost(signUpEmailPostRequest).zioValue

        signUpEmailPostResponse shouldBe smithy.SignUpEmailPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds,
          otpResendInSeconds = userSignUpConfig.otpEmailVerificationResendAtOffset.toSeconds,
        )
      }

      "successfully email a new passcode for the last request allowed within the attempts window" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val createdAtWindow = instantNow
          .minusSeconds(userSignUpConfig.emailVerificationRequestAttemptsWindow.toSeconds)
          .plusMillis(1)
        val userActionAttemptRowEmailVerificationRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationRequest,
            attempts = Attempts.assume(userSignUpConfig.emailVerificationRequestMaxAttempts),
            createdAt = CreatedAt(createdAtWindow),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val signUpEmailPostRequest = arbitrarySample[smithy.SignUpEmailPostRequest]
          .copy(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.EmailVerification)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationRequest)
            .returningZIO(userActionAttemptRowEmailVerificationRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(None)
            .once(),
          emailClientMock.sendEmailVerificationEmail
            .expects(email, userOtpRow.otp)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              userIDEmail,
              OtpType.EmailVerification,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.EmailVerification(email)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val signUpEmailPostResponse = userSignUpService.signUpEmailPost(signUpEmailPostRequest).zioValue

        signUpEmailPostResponse shouldBe smithy.SignUpEmailPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds,
          otpResendInSeconds = userSignUpConfig.otpEmailVerificationResendAtOffset.toSeconds,
        )
      }

      "successfully start a new attempts window and email a new passcode at exactly the end of the previous window" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val createdAtWindow =
          instantNow.minusSeconds(userSignUpConfig.emailVerificationRequestAttemptsWindow.toSeconds)
        val userActionAttemptRowEmailVerificationRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationRequest,
            attempts = Attempts.assume(userSignUpConfig.emailVerificationRequestMaxAttempts + 1),
            createdAt = CreatedAt(createdAtWindow),
          )
        val userActionAttemptRowEmailVerificationRequestReset = userActionAttemptRowEmailVerificationRequest
          .copy(attempts = Attempts.assume(1), createdAt = CreatedAt(instantNow))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val signUpEmailPostRequest = arbitrarySample[smithy.SignUpEmailPostRequest]
          .copy(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.EmailVerification)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationRequest)
            .returningZIO(userActionAttemptRowEmailVerificationRequest)
            .once(),
          userActionAttemptRepositoryMock.resetUserActionAttempt
            .expects(
              userActionAttemptRowEmailVerificationRequest.actionAttemptID,
              userIDEmail,
              ActionAttemptType.EmailVerificationRequest,
            )
            .returningZIO(userActionAttemptRowEmailVerificationRequestReset)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(None)
            .once(),
          emailClientMock.sendEmailVerificationEmail
            .expects(email, userOtpRow.otp)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              userIDEmail,
              OtpType.EmailVerification,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.EmailVerification(email)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val signUpEmailPostResponse = userSignUpService.signUpEmailPost(signUpEmailPostRequest).zioValue

        signUpEmailPostResponse shouldBe smithy.SignUpEmailPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds,
          otpResendInSeconds = userSignUpConfig.otpEmailVerificationResendAtOffset.toSeconds,
        )
      }

      "successfully email a new passcode when isDev is true" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userActionAttemptRowEmailVerificationRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val signUpEmailPostRequest = arbitrarySample[smithy.SignUpEmailPostRequest]
          .copy(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.EmailVerification)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationRequest)
            .returningZIO(userActionAttemptRowEmailVerificationRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(None)
            .once(),
          emailClientMock.sendEmailVerificationEmail
            .expects(email, userOtpRow.otp)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              userIDEmail,
              OtpType.EmailVerification,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.EmailVerification(email)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive(isDev = true)

        val signUpEmailPostResponse = userSignUpService.signUpEmailPost(signUpEmailPostRequest).zioValue

        signUpEmailPostResponse shouldBe smithy.SignUpEmailPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds,
          otpResendInSeconds = userSignUpConfig.otpEmailVerificationResendAtOffset.toSeconds,
        )
      }

      "successfully email the new passcode after retrying failed sends" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userActionAttemptRowEmailVerificationRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val signUpEmailPostRequest = arbitrarySample[smithy.SignUpEmailPostRequest]
          .copy(email = email.value)

        val sendEmailVerificationEmailCounter = counterRef.zioValue

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.EmailVerification)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationRequest)
            .returningZIO(userActionAttemptRowEmailVerificationRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(userOtpRow.otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(None)
            .once(),
          emailClientMock.sendEmailVerificationEmail
            .expects(email, userOtpRow.otp)
            .returns(
              sendEmailVerificationEmailCounter.incrementAndGet.flatMap(sendEmailVerificationEmailAttempt =>
                ZIO
                  .fail(ServiceError.InternalServerError.UnexpectedError("Email client error"))
                  .when(sendEmailVerificationEmailAttempt <= userSignUpConfig.sendEmailVerificationEmailMaxRetries)
                  .unit
              )
            )
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              userIDEmail,
              OtpType.EmailVerification,
              userOtpRow.otp,
              userOtpRow.expiresAt,
              Some(UserOtpData.EmailVerification(email)),
            )
            .returningZIO(userOtpRow)
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val signUpEmailPostResponse = userSignUpService.signUpEmailPost(signUpEmailPostRequest).zioValue

        signUpEmailPostResponse shouldBe smithy.SignUpEmailPostResponse(
          otpID = userOtpRow.otpID.value,
          otpExpiresInSeconds = userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds,
          otpResendInSeconds = userSignUpConfig.otpEmailVerificationResendAtOffset.toSeconds,
        )

        sendEmailVerificationEmailCounter.get.zioValue shouldBe userSignUpConfig.sendEmailVerificationEmailMaxRetries + 1
      }

      "fail with a ValidationError when the email is invalid, touching nothing" in new TestContext {
        val userSignUpService = buildUserSignUpServiceLive()

        val signUpEmailPostRequest = arbitrarySample[smithy.SignUpEmailPostRequest]
          .copy(email = "invalid-email")

        val serviceError = userSignUpService.signUpEmailPost(signUpEmailPostRequest).zioError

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
          .minusSeconds(userSignUpConfig.emailVerificationRequestAttemptsWindow.toSeconds)
          .plusMillis(1)
        val userActionAttemptRowEmailVerificationRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationRequest,
            attempts = Attempts.assume(userSignUpConfig.emailVerificationRequestMaxAttempts + 1),
            createdAt = CreatedAt(createdAtWindow),
          )

        val signUpEmailPostRequest = arbitrarySample[smithy.SignUpEmailPostRequest]
          .copy(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.EmailVerification)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationRequest)
            .returningZIO(userActionAttemptRowEmailVerificationRequest)
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val serviceError = userSignUpService.signUpEmailPost(signUpEmailPostRequest).zioError

        serviceError shouldBe a[ServiceError.TooManyRequestsError.EmailOtpRequestLimitReachedError]
        serviceError
          .asInstanceOf[
            ServiceError.TooManyRequestsError.EmailOtpRequestLimitReachedError
          ] shouldBe ServiceError.TooManyRequestsError
          .EmailOtpRequestLimitReachedError(
            email,
            OtpType.EmailVerification,
            userSignUpConfig.emailVerificationRequestMaxAttempts,
            createdAtWindow.plusSeconds(userSignUpConfig.emailVerificationRequestAttemptsWindow.toSeconds),
          )
      }

      "fail with the email client's UnexpectedError when the passcode email still fails after every retry, taking back only this request's count, leaving the wrong-try counter untouched and storing nothing" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
        val otp         = arbitrarySample[Otp]

        val userActionAttemptRowEmailVerificationRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val signUpEmailPostRequest = arbitrarySample[smithy.SignUpEmailPostRequest]
          .copy(email = email.value)

        val sendEmailVerificationEmailCounter = counterRef.zioValue

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.EmailVerification)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationRequest)
            .returningZIO(userActionAttemptRowEmailVerificationRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(None)
            .once(),
          emailClientMock.sendEmailVerificationEmail
            .expects(email, otp)
            .returns(
              sendEmailVerificationEmailCounter.incrementAndGet *> ZIO.fail(
                ServiceError.InternalServerError.UnexpectedError("Email client error")
              )
            )
            .once(),
          userActionAttemptRepositoryMock.decreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationRequest)
            .returningZIOUnit
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val serviceError = userSignUpService.signUpEmailPost(signUpEmailPostRequest).zioError

        serviceError shouldBe a[ServiceError.InternalServerError.UnexpectedError]
        serviceError
          .asInstanceOf[ServiceError.InternalServerError.UnexpectedError] shouldBe ServiceError.InternalServerError
          .UnexpectedError("Email client error")

        sendEmailVerificationEmailCounter.get.zioValue shouldBe userSignUpConfig.sendEmailVerificationEmailMaxRetries + 1
      }

      "fail with the email client's UnexpectedError when the passcode email still fails after every retry, even when taking back this request's count fails" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
        val otp         = arbitrarySample[Otp]

        val userActionAttemptRowEmailVerificationRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val signUpEmailPostRequest = arbitrarySample[smithy.SignUpEmailPostRequest]
          .copy(email = email.value)

        val serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
          "Failed to delete",
          new RuntimeException("database error"),
        )

        val sendEmailVerificationEmailCounter = counterRef.zioValue

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.EmailVerification)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationRequest)
            .returningZIO(userActionAttemptRowEmailVerificationRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(None)
            .once(),
          emailClientMock.sendEmailVerificationEmail
            .expects(email, otp)
            .returns(
              sendEmailVerificationEmailCounter.incrementAndGet *> ZIO.fail(
                ServiceError.InternalServerError.UnexpectedError("Email client error")
              )
            )
            .once(),
          userActionAttemptRepositoryMock.decreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationRequest)
            .returns(ZIO.fail(serviceErrorExpected))
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val serviceError = userSignUpService.signUpEmailPost(signUpEmailPostRequest).zioError

        serviceError shouldBe a[ServiceError.InternalServerError.UnexpectedError]
        serviceError
          .asInstanceOf[ServiceError.InternalServerError.UnexpectedError] shouldBe ServiceError.InternalServerError
          .UnexpectedError("Email client error")

        sendEmailVerificationEmailCounter.get.zioValue shouldBe userSignUpConfig.sendEmailVerificationEmailMaxRetries + 1
      }

      "fail with the store's RepositoryError when storing the passcode fails after it was emailed, with the wrong-try counter already reset" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
        val otp         = arbitrarySample[Otp]

        val userActionAttemptRowEmailVerificationRequest = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationRequest,
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(instantNow),
          )

        val serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
          "Failed to upsert",
          new RuntimeException("database error"),
        )

        val signUpEmailPostRequest = arbitrarySample[smithy.SignUpEmailPostRequest]
          .copy(email = email.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByUserID
            .expects(userIDEmail, OtpType.EmailVerification)
            .returningZIO(None)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationRequest)
            .returningZIO(userActionAttemptRowEmailVerificationRequest)
            .once(),
          (() => otpGeneratorMock.generateOtp).expects().returningZIO(otp).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(None)
            .once(),
          emailClientMock.sendEmailVerificationEmail
            .expects(email, otp)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIOUnit
            .once(),
          userOtpRepositoryMock.upsertUserOtp
            .expects(
              userIDEmail,
              OtpType.EmailVerification,
              otp,
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
              Some(UserOtpData.EmailVerification(email)),
            )
            .returns(ZIO.fail(serviceErrorExpected))
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val serviceError = userSignUpService.signUpEmailPost(signUpEmailPostRequest).zioError

        serviceError shouldBe serviceErrorExpected
      }
    }

    "signUpVerifyEmailPost" should {
      "successfully verify the passcode of an email with no user, creating the user at EmailVerified, deleting the passcode then the wrong-try counter and issuing tokens" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowEmailVerificationVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(email = email, onboardStage = OnboardStage.EmailVerified)

        val accessJwt  = arbitrarySample[AccessJwt]
        val refreshJwt = arbitrarySample[RefreshJwt]

        val signUpVerifyEmailPostRequest = arbitrarySample[smithy.SignUpVerifyEmailPostRequest]
          .copy(otpID = userOtpRow.otpID.value, otp = userOtpRow.otp.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.EmailVerification)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIO(userActionAttemptRowEmailVerificationVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(None)
            .once(),
          userManagementRepositoryMock.insertUserDetails
            .expects(email, OnboardStage.EmailVerified)
            .returningZIO(userDetailsRow)
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.EmailVerification)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIOUnit
            .once(),
          userTokenRepositoryMock.deleteAllUserTokens.expects(userDetailsRow.userID).returningZIOUnit.once(),
          jwtServiceMock.generateAccessToken.expects(userDetailsRow.userID).returningZIO(accessJwt).once(),
          jwtServiceMock.generateRefreshToken.expects(userDetailsRow.userID).returningZIO(refreshJwt).once(),
          userTokenRepositoryMock.upsertUserToken
            .expects(refreshJwt.tokenID, userDetailsRow.userID, TokenType.RefreshToken, refreshJwt.expiresAt, None)
            .returningZIOUnit
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val signUpVerifyEmailPostResponse =
          userSignUpService.signUpVerifyEmailPost(signUpVerifyEmailPostRequest).zioValue

        signUpVerifyEmailPostResponse shouldBe smithy.SignUpVerifyEmailPostResponse(
          accessTokenExpiresInSeconds = accessJwt.expiresIn.toSeconds,
          onboardStage = smithy.OnboardStage.EmailVerified,
          refreshToken = refreshJwt.refreshToken.value,
          accessToken = accessJwt.accessToken.value,
        )
      }

      "successfully sign in a user who has not set a password yet without creating a user, ending their earlier sessions" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowEmailVerificationVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val onboardStage   = Random.shuffle(OnboardStage.signUpEmailStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(email = email, onboardStage = onboardStage)

        val accessJwt  = arbitrarySample[AccessJwt]
        val refreshJwt = arbitrarySample[RefreshJwt]

        val signUpVerifyEmailPostRequest = arbitrarySample[smithy.SignUpVerifyEmailPostRequest]
          .copy(otpID = userOtpRow.otpID.value, otp = userOtpRow.otp.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.EmailVerification)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIO(userActionAttemptRowEmailVerificationVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.EmailVerification)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIOUnit
            .once(),
          userTokenRepositoryMock.deleteAllUserTokens.expects(userDetailsRow.userID).returningZIOUnit.once(),
          jwtServiceMock.generateAccessToken.expects(userDetailsRow.userID).returningZIO(accessJwt).once(),
          jwtServiceMock.generateRefreshToken.expects(userDetailsRow.userID).returningZIO(refreshJwt).once(),
          userTokenRepositoryMock.upsertUserToken
            .expects(refreshJwt.tokenID, userDetailsRow.userID, TokenType.RefreshToken, refreshJwt.expiresAt, None)
            .returningZIOUnit
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val signUpVerifyEmailPostResponse =
          userSignUpService.signUpVerifyEmailPost(signUpVerifyEmailPostRequest).zioValue

        signUpVerifyEmailPostResponse shouldBe smithy.SignUpVerifyEmailPostResponse(
          accessTokenExpiresInSeconds = accessJwt.expiresIn.toSeconds,
          onboardStage = smithy.OnboardStage.EmailVerified,
          refreshToken = refreshJwt.refreshToken.value,
          accessToken = accessJwt.accessToken.value,
        )
      }

      "successfully verify the passcode on the last allowed attempt" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowEmailVerificationVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
            attempts = Attempts.assume(userSignUpConfig.otpVerifyAttemptsMaxRetries),
          )

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(email = email, onboardStage = OnboardStage.EmailVerified)

        val accessJwt  = arbitrarySample[AccessJwt]
        val refreshJwt = arbitrarySample[RefreshJwt]

        val signUpVerifyEmailPostRequest = arbitrarySample[smithy.SignUpVerifyEmailPostRequest]
          .copy(otpID = userOtpRow.otpID.value, otp = userOtpRow.otp.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.EmailVerification)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIO(userActionAttemptRowEmailVerificationVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(None)
            .once(),
          userManagementRepositoryMock.insertUserDetails
            .expects(email, OnboardStage.EmailVerified)
            .returningZIO(userDetailsRow)
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.EmailVerification)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIOUnit
            .once(),
          userTokenRepositoryMock.deleteAllUserTokens.expects(userDetailsRow.userID).returningZIOUnit.once(),
          jwtServiceMock.generateAccessToken.expects(userDetailsRow.userID).returningZIO(accessJwt).once(),
          jwtServiceMock.generateRefreshToken.expects(userDetailsRow.userID).returningZIO(refreshJwt).once(),
          userTokenRepositoryMock.upsertUserToken
            .expects(refreshJwt.tokenID, userDetailsRow.userID, TokenType.RefreshToken, refreshJwt.expiresAt, None)
            .returningZIOUnit
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val signUpVerifyEmailPostResponse =
          userSignUpService.signUpVerifyEmailPost(signUpVerifyEmailPostRequest).zioValue

        signUpVerifyEmailPostResponse shouldBe smithy.SignUpVerifyEmailPostResponse(
          accessTokenExpiresInSeconds = accessJwt.expiresIn.toSeconds,
          onboardStage = smithy.OnboardStage.EmailVerified,
          refreshToken = refreshJwt.refreshToken.value,
          accessToken = accessJwt.accessToken.value,
        )
      }

      "successfully verify a passcode at exactly its expiry" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt = ExpiresAt(instantNow),
          )

        val userActionAttemptRowEmailVerificationVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(email = email, onboardStage = OnboardStage.EmailVerified)

        val accessJwt  = arbitrarySample[AccessJwt]
        val refreshJwt = arbitrarySample[RefreshJwt]

        val signUpVerifyEmailPostRequest = arbitrarySample[smithy.SignUpVerifyEmailPostRequest]
          .copy(otpID = userOtpRow.otpID.value, otp = userOtpRow.otp.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.EmailVerification)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIO(userActionAttemptRowEmailVerificationVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(None)
            .once(),
          userManagementRepositoryMock.insertUserDetails
            .expects(email, OnboardStage.EmailVerified)
            .returningZIO(userDetailsRow)
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.EmailVerification)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIOUnit
            .once(),
          userTokenRepositoryMock.deleteAllUserTokens.expects(userDetailsRow.userID).returningZIOUnit.once(),
          jwtServiceMock.generateAccessToken.expects(userDetailsRow.userID).returningZIO(accessJwt).once(),
          jwtServiceMock.generateRefreshToken.expects(userDetailsRow.userID).returningZIO(refreshJwt).once(),
          userTokenRepositoryMock.upsertUserToken
            .expects(refreshJwt.tokenID, userDetailsRow.userID, TokenType.RefreshToken, refreshJwt.expiresAt, None)
            .returningZIOUnit
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val signUpVerifyEmailPostResponse =
          userSignUpService.signUpVerifyEmailPost(signUpVerifyEmailPostRequest).zioValue

        signUpVerifyEmailPostResponse shouldBe smithy.SignUpVerifyEmailPostResponse(
          accessTokenExpiresInSeconds = accessJwt.expiresIn.toSeconds,
          onboardStage = smithy.OnboardStage.EmailVerified,
          refreshToken = refreshJwt.refreshToken.value,
          accessToken = accessJwt.accessToken.value,
        )
      }

      "successfully verify with the dev passcode not matching the stored passcode when isDev is true" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otp = Otp.assume("ABC123"),
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowEmailVerificationVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(email = email, onboardStage = OnboardStage.EmailVerified)

        val accessJwt  = arbitrarySample[AccessJwt]
        val refreshJwt = arbitrarySample[RefreshJwt]

        val signUpVerifyEmailPostRequest = arbitrarySample[smithy.SignUpVerifyEmailPostRequest]
          .copy(otpID = userOtpRow.otpID.value, otp = DevOtp)

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.EmailVerification)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIO(userActionAttemptRowEmailVerificationVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(None)
            .once(),
          userManagementRepositoryMock.insertUserDetails
            .expects(email, OnboardStage.EmailVerified)
            .returningZIO(userDetailsRow)
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.EmailVerification)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIOUnit
            .once(),
          userTokenRepositoryMock.deleteAllUserTokens.expects(userDetailsRow.userID).returningZIOUnit.once(),
          jwtServiceMock.generateAccessToken.expects(userDetailsRow.userID).returningZIO(accessJwt).once(),
          jwtServiceMock.generateRefreshToken.expects(userDetailsRow.userID).returningZIO(refreshJwt).once(),
          userTokenRepositoryMock.upsertUserToken
            .expects(refreshJwt.tokenID, userDetailsRow.userID, TokenType.RefreshToken, refreshJwt.expiresAt, None)
            .returningZIOUnit
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive(isDev = true)

        val signUpVerifyEmailPostResponse =
          userSignUpService.signUpVerifyEmailPost(signUpVerifyEmailPostRequest).zioValue

        signUpVerifyEmailPostResponse shouldBe smithy.SignUpVerifyEmailPostResponse(
          accessTokenExpiresInSeconds = accessJwt.expiresIn.toSeconds,
          onboardStage = smithy.OnboardStage.EmailVerified,
          refreshToken = refreshJwt.refreshToken.value,
          accessToken = accessJwt.accessToken.value,
        )
      }

      "successfully verify the passcode, delete the wrong-try counter and issue tokens even when deleting the passcode fails" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowEmailVerificationVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(email = email, onboardStage = OnboardStage.EmailVerified)

        val accessJwt  = arbitrarySample[AccessJwt]
        val refreshJwt = arbitrarySample[RefreshJwt]

        val serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
          "Failed to delete",
          new RuntimeException("database error"),
        )

        val signUpVerifyEmailPostRequest = arbitrarySample[smithy.SignUpVerifyEmailPostRequest]
          .copy(otpID = userOtpRow.otpID.value, otp = userOtpRow.otp.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.EmailVerification)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIO(userActionAttemptRowEmailVerificationVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(None)
            .once(),
          userManagementRepositoryMock.insertUserDetails
            .expects(email, OnboardStage.EmailVerified)
            .returningZIO(userDetailsRow)
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.EmailVerification)
            .returns(ZIO.fail(serviceErrorExpected))
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIOUnit
            .once(),
          userTokenRepositoryMock.deleteAllUserTokens.expects(userDetailsRow.userID).returningZIOUnit.once(),
          jwtServiceMock.generateAccessToken.expects(userDetailsRow.userID).returningZIO(accessJwt).once(),
          jwtServiceMock.generateRefreshToken.expects(userDetailsRow.userID).returningZIO(refreshJwt).once(),
          userTokenRepositoryMock.upsertUserToken
            .expects(refreshJwt.tokenID, userDetailsRow.userID, TokenType.RefreshToken, refreshJwt.expiresAt, None)
            .returningZIOUnit
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val signUpVerifyEmailPostResponse =
          userSignUpService.signUpVerifyEmailPost(signUpVerifyEmailPostRequest).zioValue

        signUpVerifyEmailPostResponse shouldBe smithy.SignUpVerifyEmailPostResponse(
          accessTokenExpiresInSeconds = accessJwt.expiresIn.toSeconds,
          onboardStage = smithy.OnboardStage.EmailVerified,
          refreshToken = refreshJwt.refreshToken.value,
          accessToken = accessJwt.accessToken.value,
        )
      }

      "successfully verify the passcode and issue tokens even when deleting the wrong-try counter fails" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowEmailVerificationVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(email = email, onboardStage = OnboardStage.EmailVerified)

        val accessJwt  = arbitrarySample[AccessJwt]
        val refreshJwt = arbitrarySample[RefreshJwt]

        val serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
          "Failed to delete",
          new RuntimeException("database error"),
        )

        val signUpVerifyEmailPostRequest = arbitrarySample[smithy.SignUpVerifyEmailPostRequest]
          .copy(otpID = userOtpRow.otpID.value, otp = userOtpRow.otp.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.EmailVerification)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIO(userActionAttemptRowEmailVerificationVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(None)
            .once(),
          userManagementRepositoryMock.insertUserDetails
            .expects(email, OnboardStage.EmailVerified)
            .returningZIO(userDetailsRow)
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.EmailVerification)
            .returningZIOUnit
            .once(),
          userActionAttemptRepositoryMock.deleteUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returns(ZIO.fail(serviceErrorExpected))
            .once(),
          userTokenRepositoryMock.deleteAllUserTokens.expects(userDetailsRow.userID).returningZIOUnit.once(),
          jwtServiceMock.generateAccessToken.expects(userDetailsRow.userID).returningZIO(accessJwt).once(),
          jwtServiceMock.generateRefreshToken.expects(userDetailsRow.userID).returningZIO(refreshJwt).once(),
          userTokenRepositoryMock.upsertUserToken
            .expects(refreshJwt.tokenID, userDetailsRow.userID, TokenType.RefreshToken, refreshJwt.expiresAt, None)
            .returningZIOUnit
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val signUpVerifyEmailPostResponse =
          userSignUpService.signUpVerifyEmailPost(signUpVerifyEmailPostRequest).zioValue

        signUpVerifyEmailPostResponse shouldBe smithy.SignUpVerifyEmailPostResponse(
          accessTokenExpiresInSeconds = accessJwt.expiresIn.toSeconds,
          onboardStage = smithy.OnboardStage.EmailVerified,
          refreshToken = refreshJwt.refreshToken.value,
          accessToken = accessJwt.accessToken.value,
        )
      }

      "fail with a ValidationError when the passcode is invalid, touching nothing" in new TestContext {
        val userSignUpService = buildUserSignUpServiceLive()

        val otpID = arbitrarySample[OtpID]

        val signUpVerifyEmailPostRequest = arbitrarySample[smithy.SignUpVerifyEmailPostRequest]
          .copy(otpID = otpID.value, otp = "invalid-otp")

        val serviceError = userSignUpService.signUpVerifyEmailPost(signUpVerifyEmailPostRequest).zioError

        serviceError shouldBe a[ServiceError.BadRequestError.ValidationError]
        serviceError
          .asInstanceOf[ServiceError.BadRequestError.ValidationError] shouldBe ServiceError.BadRequestError
          .ValidationError(
            invalidFields = Seq(
              ServiceError.BadRequestError.InvalidFieldError(
                fieldInfo = FieldInfo("/otp"),
                errorMessage = "Should match ^[A-Z0-9]{6}$",
                invalidValue = "<redacted>",
              )
            )
          )
      }

      "fail with an OtpVerifyError when no email verification passcode exists for the otpID, counting and deleting nothing" in new TestContext {
        val otpID = arbitrarySample[OtpID]

        val signUpVerifyEmailPostRequest = arbitrarySample[smithy.SignUpVerifyEmailPostRequest]
          .copy(otpID = otpID.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(otpID, OtpType.EmailVerification)
            .returningZIO(None)
            .once()
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val serviceError = userSignUpService.signUpVerifyEmailPost(signUpVerifyEmailPostRequest).zioError

        serviceError shouldBe a[ServiceError.BadRequestError.OtpVerifyError]
        serviceError
          .asInstanceOf[ServiceError.BadRequestError.OtpVerifyError] shouldBe ServiceError.BadRequestError
          .OtpVerifyError(
            s"No otp found for otpID: [$otpID] and otpType: [${OtpType.EmailVerification}]"
          )
      }

      "fail with an OtpVerifyError and delete the passcode without comparing it on the first attempt over the limit" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowEmailVerificationVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
            attempts = Attempts.assume(userSignUpConfig.otpVerifyAttemptsMaxRetries + 1),
          )

        val signUpVerifyEmailPostRequest = arbitrarySample[smithy.SignUpVerifyEmailPostRequest]
          .copy(otpID = userOtpRow.otpID.value, otp = userOtpRow.otp.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.EmailVerification)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIO(userActionAttemptRowEmailVerificationVerifyOTP)
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.EmailVerification)
            .returningZIOUnit
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val serviceError = userSignUpService.signUpVerifyEmailPost(signUpVerifyEmailPostRequest).zioError

        serviceError shouldBe a[ServiceError.BadRequestError.OtpVerifyError]
        serviceError
          .asInstanceOf[ServiceError.BadRequestError.OtpVerifyError] shouldBe ServiceError.BadRequestError
          .OtpVerifyError(
            s"OTP validation attempts exceeded for otpID: [${userOtpRow.otpID}]: attempts [${userActionAttemptRowEmailVerificationVerifyOTP.attempts.value}] reached max [${userSignUpConfig.otpVerifyAttemptsMaxRetries}]"
          )
      }

      "fail with an OtpVerifyError on the first attempt over the limit even when deleting the passcode fails" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowEmailVerificationVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
            attempts = Attempts.assume(userSignUpConfig.otpVerifyAttemptsMaxRetries + 1),
          )

        val serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
          "Failed to delete",
          new RuntimeException("database error"),
        )

        val signUpVerifyEmailPostRequest = arbitrarySample[smithy.SignUpVerifyEmailPostRequest]
          .copy(otpID = userOtpRow.otpID.value, otp = userOtpRow.otp.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.EmailVerification)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIO(userActionAttemptRowEmailVerificationVerifyOTP)
            .once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.EmailVerification)
            .returns(ZIO.fail(serviceErrorExpected))
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val serviceError = userSignUpService.signUpVerifyEmailPost(signUpVerifyEmailPostRequest).zioError

        serviceError shouldBe a[ServiceError.BadRequestError.OtpVerifyError]
        serviceError
          .asInstanceOf[ServiceError.BadRequestError.OtpVerifyError] shouldBe ServiceError.BadRequestError
          .OtpVerifyError(
            s"OTP validation attempts exceeded for otpID: [${userOtpRow.otpID}]: attempts [${userActionAttemptRowEmailVerificationVerifyOTP.attempts.value}] reached max [${userSignUpConfig.otpVerifyAttemptsMaxRetries}]"
          )
      }

      "fail with an OtpVerifyError and delete the passcode when it expired one millisecond ago" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt = ExpiresAt(instantNow.minusMillis(1)),
          )

        val userActionAttemptRowEmailVerificationVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val signUpVerifyEmailPostRequest = arbitrarySample[smithy.SignUpVerifyEmailPostRequest]
          .copy(otpID = userOtpRow.otpID.value, otp = userOtpRow.otp.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.EmailVerification)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIO(userActionAttemptRowEmailVerificationVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.EmailVerification)
            .returningZIOUnit
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val serviceError = userSignUpService.signUpVerifyEmailPost(signUpVerifyEmailPostRequest).zioError

        serviceError shouldBe a[ServiceError.BadRequestError.OtpVerifyError]
        serviceError
          .asInstanceOf[ServiceError.BadRequestError.OtpVerifyError] shouldBe ServiceError.BadRequestError
          .OtpVerifyError(s"Expired OTP provided for otpID: [${userOtpRow.otpID}]")
      }

      "fail with an OtpVerifyError when the passcode expired even when deleting the passcode fails" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt = ExpiresAt(instantNow.minusMillis(1)),
          )

        val userActionAttemptRowEmailVerificationVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val serviceErrorExpected = ServiceError.InternalServerError.RepositoryError(
          "Failed to delete",
          new RuntimeException("database error"),
        )

        val signUpVerifyEmailPostRequest = arbitrarySample[smithy.SignUpVerifyEmailPostRequest]
          .copy(otpID = userOtpRow.otpID.value, otp = userOtpRow.otp.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.EmailVerification)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIO(userActionAttemptRowEmailVerificationVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userOtpRepositoryMock.deleteUserOtp
            .expects(userOtpRow.otpID, userIDEmail, OtpType.EmailVerification)
            .returns(ZIO.fail(serviceErrorExpected))
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val serviceError = userSignUpService.signUpVerifyEmailPost(signUpVerifyEmailPostRequest).zioError

        serviceError shouldBe a[ServiceError.BadRequestError.OtpVerifyError]
        serviceError
          .asInstanceOf[ServiceError.BadRequestError.OtpVerifyError] shouldBe ServiceError.BadRequestError
          .OtpVerifyError(s"Expired OTP provided for otpID: [${userOtpRow.otpID}]")
      }

      "fail with an OtpVerifyError when the passcode is wrong, deleting nothing" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otp = Otp.assume("ABC123"),
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )
        val otpWrong = Otp.assume("XYZ789")

        val userActionAttemptRowEmailVerificationVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val signUpVerifyEmailPostRequest = arbitrarySample[smithy.SignUpVerifyEmailPostRequest]
          .copy(otpID = userOtpRow.otpID.value, otp = otpWrong.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.EmailVerification)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIO(userActionAttemptRowEmailVerificationVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val serviceError = userSignUpService.signUpVerifyEmailPost(signUpVerifyEmailPostRequest).zioError

        serviceError shouldBe a[ServiceError.BadRequestError.OtpVerifyError]
        serviceError
          .asInstanceOf[ServiceError.BadRequestError.OtpVerifyError] shouldBe ServiceError.BadRequestError
          .OtpVerifyError(s"Wrong OTP provided for otpID: [${userOtpRow.otpID}]")
      }

      "fail with the wrong-passcode OtpVerifyError when the passcode is correct but the email belongs to a user who has set a password, keeping the passcode and writing nothing" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowEmailVerificationVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val onboardStage =
          Random.shuffle(OnboardStage.values.toList diff OnboardStage.signUpEmailStages).zioValue.head
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(email = email, onboardStage = onboardStage)

        val signUpVerifyEmailPostRequest = arbitrarySample[smithy.SignUpVerifyEmailPostRequest]
          .copy(otpID = userOtpRow.otpID.value, otp = userOtpRow.otp.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.EmailVerification)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIO(userActionAttemptRowEmailVerificationVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(Some(userDetailsRow))
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val serviceError = userSignUpService.signUpVerifyEmailPost(signUpVerifyEmailPostRequest).zioError

        serviceError shouldBe a[ServiceError.BadRequestError.OtpVerifyError]
        serviceError
          .asInstanceOf[ServiceError.BadRequestError.OtpVerifyError] shouldBe ServiceError.BadRequestError
          .OtpVerifyError(s"Email is registered for email verification otpID: [${userOtpRow.otpID}]")
      }

      "fail with the wrong-passcode OtpVerifyError when the passcode is correct but creating the user hits the email's unique constraint, keeping the passcode and issuing no tokens" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowEmailVerificationVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val uniqueConstraintViolation = ServiceError.ConflictError.UniqueConstraintViolation(
          "The email given already belongs to a different account",
          new RuntimeException("uq_user_details_email"),
        )

        val signUpVerifyEmailPostRequest = arbitrarySample[smithy.SignUpVerifyEmailPostRequest]
          .copy(otpID = userOtpRow.otpID.value, otp = userOtpRow.otp.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.EmailVerification)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIO(userActionAttemptRowEmailVerificationVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
          userManagementRepositoryMock.getUserDetailsByEmail
            .expects(email)
            .returningZIO(None)
            .once(),
          userManagementRepositoryMock.insertUserDetails
            .expects(email, OnboardStage.EmailVerified)
            .returns(ZIO.fail(uniqueConstraintViolation))
            .once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val serviceError = userSignUpService.signUpVerifyEmailPost(signUpVerifyEmailPostRequest).zioError

        serviceError shouldBe a[ServiceError.BadRequestError.OtpVerifyError]
        serviceError
          .asInstanceOf[ServiceError.BadRequestError.OtpVerifyError] shouldBe ServiceError.BadRequestError
          .OtpVerifyError(
            s"Email is held by an archived user or was signed up by a concurrent verify for email verification otpID: [${userOtpRow.otpID}]"
          )
      }

      "fail with an UnexpectedError when the passcode holds no email, writing nothing" in new TestContext {
        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

        val userOtpRow = arbitrarySample[UserOtpRow]
          .copy(
            userID = userIDEmail,
            otpType = OtpType.EmailVerification,
            data = None,
            expiresAt =
              ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
          )

        val userActionAttemptRowEmailVerificationVerifyOTP = arbitrarySample[UserActionAttemptRow]
          .copy(
            userID = userIDEmail,
            actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
            attempts = Attempts.assume(1),
          )

        val signUpVerifyEmailPostRequest = arbitrarySample[smithy.SignUpVerifyEmailPostRequest]
          .copy(otpID = userOtpRow.otpID.value, otp = userOtpRow.otp.value)

        inSequence(
          userOtpRepositoryMock.getUserOtpByOtpID
            .expects(userOtpRow.otpID, OtpType.EmailVerification)
            .returningZIO(Some(userOtpRow))
            .once(),
          userActionAttemptRepositoryMock.getAndIncreaseUserActionAttempt
            .expects(userIDEmail, ActionAttemptType.EmailVerificationVerifyOTP)
            .returningZIO(userActionAttemptRowEmailVerificationVerifyOTP)
            .once(),
          (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once(),
        )

        val userSignUpService = buildUserSignUpServiceLive()

        val serviceError = userSignUpService.signUpVerifyEmailPost(signUpVerifyEmailPostRequest).zioError

        serviceError shouldBe a[ServiceError.InternalServerError.UnexpectedError]
        serviceError
          .asInstanceOf[ServiceError.InternalServerError.UnexpectedError] shouldBe ServiceError.InternalServerError
          .UnexpectedError(s"Email verification OTP has no email for otpID: [${userOtpRow.otpID}]")
      }
    }
  }

  trait TestContext {
    val instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)

    lazy val userSignUpConfig = UserSignUpConfig(
      isDev = false,
      otpEmailVerificationExpiresAtOffset = 5.minutes,
      otpEmailVerificationResendAtOffset = 30.seconds,
      emailVerificationRequestMaxAttempts = 4,
      emailVerificationRequestAttemptsWindow = 24.hours,
      emailVerificationRequestMinResponseTime = 3.seconds,
      sendEmailVerificationEmailMaxRetries = 5,
      sendEmailVerificationEmailRetryDelay = 100.milliseconds,
      otpVerifyAttemptsMaxRetries = 5,
    )

    val userManagementRepositoryMock    = mock[UserManagementRepository]
    val userTokenRepositoryMock         = mock[UserTokenRepository]
    val userOtpRepositoryMock           = mock[UserOtpRepository]
    val userActionAttemptRepositoryMock = mock[UserActionAttemptRepository]
    val jwtServiceMock                  = mock[JwtService]
    val emailClientMock                 = mock[EmailClient]
    val otpGeneratorMock                = mock[OtpGenerator]
    val timeProviderMock                = mock[TimeProvider]

    def buildUserSignUpServiceLive(isDev: Boolean = false): smithy.UserSignUpService[ServiceTask] =
      ZIO
        .service[smithy.UserSignUpService[ServiceTask]]
        .provide(
          UserSignUpService.local,
          ZLayer.succeed(userSignUpConfig.copy(isDev = isDev)),
          EmailValidator.live,
          UserSignUpRequestValidator.live,
          ZLayer.succeed(userManagementRepositoryMock),
          ZLayer.succeed(userTokenRepositoryMock),
          ZLayer.succeed(userOtpRepositoryMock),
          ZLayer.succeed(userActionAttemptRepositoryMock),
          ZLayer.succeed(jwtServiceMock),
          ZLayer.succeed(emailClientMock),
          ZLayer.succeed(otpGeneratorMock),
          ZLayer.succeed(timeProviderMock),
        )
        .zioValue
  }
}
