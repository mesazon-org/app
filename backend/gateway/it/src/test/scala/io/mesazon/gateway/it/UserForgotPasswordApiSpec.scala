package io.mesazon.gateway.it

import com.dimafeng.testcontainers.DockerComposeContainer
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.it.client.GatewayClient
import io.mesazon.gateway.it.client.GatewayClient.given
import io.mesazon.gateway.it.harness.GatewayAcceptanceTest
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.smithy
import io.mesazon.gateway.utils.*
import io.mesazon.testkit.base.*
import org.scalatest.DoNotDiscover
import sttp.model.*
import zio.*

import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

@DoNotDiscover
class UserForgotPasswordApiSpec(dockerComposeContainer: => DockerComposeContainer)
    extends GatewayAcceptanceTest(dockerComposeContainer),
      SmithyArbitraries,
      UserForgotPasswordSmithyArbitraries,
      RepositoryArbitraries,
      IronRefinedTypeTransformer {

  override def beforeEach(): Unit = {
    super.beforeEach()

    withContext { context =>
      import context.*

      for {
        _ <- postgresClient.truncateTable(
          repositoryConfig.schema,
          repositoryConfig.userDetailsTable,
          repositoryConfig.userCredentialsTable,
          repositoryConfig.userOtpTable,
          repositoryConfig.userActionAttemptTable,
          repositoryConfig.userTokenTable,
        )
        _ <- mailHogClient.clearInbox()
      } yield ()
    }
  }

  "User Forgot Password API" when {
    "POST /forgot/password" should {
      "successfully email a passcode for an email that can recover a password, storing it under the email stand-in with the email and counting the request" in withContext {
        context =>
          import context.*

          for {
            instantNow                              = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpForgotPasswordExpiresAtOffsetSeconds = 300L
            otpForgotPasswordResendAtOffsetSeconds  = 30L
            email                                   = arbitrarySample[Email]
            userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            onboardStage <- Random.shuffle(OnboardStage.forgotPasswordAllowedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

            forgotPasswordPostResponse <- gatewayClient.forgotPasswordPost[smithy.InternalServerError](email)

            mailHogResponse <- mailHogClient.readInbox()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = forgotPasswordPostResponse.code shouldBe StatusCode.Ok
            _ = forgotPasswordPostResponse.body.value shouldBe smithy.ForgotPasswordPostResponse(
              otpID = userOtpRowsAll.head.otpID.value,
              otpExpiresInSeconds = otpForgotPasswordExpiresAtOffsetSeconds,
              otpResendInSeconds = otpForgotPasswordResendAtOffsetSeconds,
            )
            _ = mailHogResponse.total shouldBe 1
            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head shouldBe UserOtpRow(
              otpID = userOtpRowsAll.head.otpID,
              userID = userIDEmail,
              otp = userOtpRowsAll.head.otp,
              otpType = OtpType.ForgotPassword,
              data = Some(UserOtpData.ForgotPassword(email)),
              createdAt = userOtpRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userOtpRowsAll.head.createdAt.value),
              expiresAt = userOtpRowsAll.head.expiresAt,
            )
            _ = userOtpRowsAll.head.createdAt.value.isAfter(instantNow.minusSeconds(60)) shouldBe true
            _ = ChronoUnit.SECONDS.between(
              userOtpRowsAll.head.createdAt.value,
              userOtpRowsAll.head.expiresAt.value,
            ) shouldBe (otpForgotPasswordExpiresAtOffsetSeconds +- 1L)
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
              attempts = Attempts.assume(2),
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userActionAttemptRowsAll.head.createdAt.value),
            )
          } yield ()
      }

      "successfully hand back the waiting passcode inside its resend timer with the real time left, emailing, counting and storing nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow                              = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpForgotPasswordExpiresAtOffsetSeconds = 300L
            otpForgotPasswordResendAtOffsetSeconds  = 30L
            otpAgeSeconds                           = 10L
            email                                   = arbitrarySample[Email]
            userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            createdAt   = instantNow.minusSeconds(otpAgeSeconds)
            userOtpRow  = arbitrarySample[UserOtpRow].copy(
              userID = userIDEmail,
              otpType = OtpType.ForgotPassword,
              data = Some(UserOtpData.ForgotPassword(email)),
              createdAt = CreatedAt(createdAt),
              updatedAt = UpdatedAt(createdAt),
              expiresAt = ExpiresAt(createdAt.plusSeconds(otpForgotPasswordExpiresAtOffsetSeconds)),
            )
            userActionAttemptRowForgotPasswordRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
              attempts = Attempts.assume(2),
              createdAt = CreatedAt(createdAt),
              updatedAt = UpdatedAt(createdAt),
            )

            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowForgotPasswordRequest)
            )

            forgotPasswordPostResponse <- gatewayClient.forgotPasswordPost[smithy.InternalServerError](email)

            mailHogResponse <- mailHogClient.readInbox()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = forgotPasswordPostResponse.code shouldBe StatusCode.Ok
            _ = forgotPasswordPostResponse.body.value.otpID shouldBe userOtpRow.otpID.value
            _ = forgotPasswordPostResponse.body.value.otpExpiresInSeconds shouldBe
              (otpForgotPasswordExpiresAtOffsetSeconds - otpAgeSeconds +- 2L)
            _ = forgotPasswordPostResponse.body.value.otpResendInSeconds shouldBe
              (otpForgotPasswordResendAtOffsetSeconds - otpAgeSeconds +- 2L)
            _ = mailHogResponse.total shouldBe 0
            _ = userDetailsRowsAll shouldBe empty
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll shouldBe List(userActionAttemptRowForgotPasswordRequest)
          } yield ()
      }

      "successfully email a new passcode once the resend timer has run out, replacing the waiting one and resetting the wrong-try counter" in withContext {
        context =>
          import context.*

          for {
            instantNow                              = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpForgotPasswordExpiresAtOffsetSeconds = 300L
            otpForgotPasswordResendAtOffsetSeconds  = 30L
            email                                   = arbitrarySample[Email]
            userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            onboardStage <- Random.shuffle(OnboardStage.forgotPasswordAllowedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)
            createdAt      = instantNow.minusSeconds(otpForgotPasswordResendAtOffsetSeconds + 1)
            userOtpRow     = arbitrarySample[UserOtpRow].copy(
              userID = userIDEmail,
              otpType = OtpType.ForgotPassword,
              data = Some(UserOtpData.ForgotPassword(email)),
              createdAt = CreatedAt(createdAt),
              updatedAt = UpdatedAt(createdAt),
              expiresAt = ExpiresAt(createdAt.plusSeconds(otpForgotPasswordExpiresAtOffsetSeconds)),
            )
            userActionAttemptRowForgotPasswordRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
              attempts = Attempts.assume(2),
              createdAt = CreatedAt(createdAt),
              updatedAt = UpdatedAt(createdAt),
            )
            userActionAttemptRowForgotPasswordVerifyOTP = arbitrarySample[UserActionAttemptRow].copy(
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
              attempts = Attempts.assume(3),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowForgotPasswordRequest)
            )
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowForgotPasswordVerifyOTP)
            )

            forgotPasswordPostResponse <- gatewayClient.forgotPasswordPost[smithy.InternalServerError](email)

            mailHogResponse <- mailHogClient.readInbox()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = forgotPasswordPostResponse.code shouldBe StatusCode.Ok
            _ = forgotPasswordPostResponse.body.value shouldBe smithy.ForgotPasswordPostResponse(
              otpID = userOtpRowsAll.head.otpID.value,
              otpExpiresInSeconds = otpForgotPasswordExpiresAtOffsetSeconds,
              otpResendInSeconds = otpForgotPasswordResendAtOffsetSeconds,
            )
            _ = mailHogResponse.total shouldBe 1
            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head shouldBe UserOtpRow(
              otpID = userOtpRowsAll.head.otpID,
              userID = userIDEmail,
              otp = userOtpRowsAll.head.otp,
              otpType = OtpType.ForgotPassword,
              data = Some(UserOtpData.ForgotPassword(email)),
              createdAt = userOtpRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userOtpRowsAll.head.createdAt.value),
              expiresAt = userOtpRowsAll.head.expiresAt,
            )
            _ = userOtpRowsAll.head.otpID shouldNot equal(userOtpRow.otpID)
            _ = userOtpRowsAll.head.createdAt shouldNot equal(userOtpRow.createdAt)
            _ = userActionAttemptRowsAll shouldBe List(
              userActionAttemptRowForgotPasswordRequest.copy(
                attempts = Attempts.assume(3),
                updatedAt = userActionAttemptRowsAll.head.updatedAt,
              )
            )
          } yield ()
      }

      "successfully store a passcode without emailing it, giving the same answer, for an email no user has" in withContext {
        context =>
          import context.*

          for {
            otpForgotPasswordExpiresAtOffsetSeconds = 300L
            otpForgotPasswordResendAtOffsetSeconds  = 30L
            email                                   = arbitrarySample[Email]
            userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

            forgotPasswordPostResponse <- gatewayClient.forgotPasswordPost[smithy.InternalServerError](email)

            mailHogResponse <- mailHogClient.readInbox()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = forgotPasswordPostResponse.code shouldBe StatusCode.Ok
            _ = forgotPasswordPostResponse.body.value shouldBe smithy.ForgotPasswordPostResponse(
              otpID = userOtpRowsAll.head.otpID.value,
              otpExpiresInSeconds = otpForgotPasswordExpiresAtOffsetSeconds,
              otpResendInSeconds = otpForgotPasswordResendAtOffsetSeconds,
            )
            _ = mailHogResponse.total shouldBe 0
            _ = userDetailsRowsAll shouldBe empty
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head shouldBe UserOtpRow(
              otpID = userOtpRowsAll.head.otpID,
              userID = userIDEmail,
              otp = userOtpRowsAll.head.otp,
              otpType = OtpType.ForgotPassword,
              data = Some(UserOtpData.ForgotPassword(email)),
              createdAt = userOtpRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userOtpRowsAll.head.createdAt.value),
              expiresAt = userOtpRowsAll.head.expiresAt,
            )
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
              attempts = Attempts.assume(2),
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userActionAttemptRowsAll.head.createdAt.value),
            )
          } yield ()
      }

      "successfully store a passcode without emailing it, giving the same answer, for an archived user's email" in withContext {
        context =>
          import context.*

          for {
            otpForgotPasswordExpiresAtOffsetSeconds = 300L
            otpForgotPasswordResendAtOffsetSeconds  = 30L
            email                                   = arbitrarySample[Email]
            userIDEmail            = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            userDetailsRowArchived = arbitrarySample[UserDetailsRow].copy(email = email, isArchived = true)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowArchived))

            forgotPasswordPostResponse <- gatewayClient.forgotPasswordPost[smithy.InternalServerError](email)

            mailHogResponse <- mailHogClient.readInbox()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = forgotPasswordPostResponse.code shouldBe StatusCode.Ok
            _ = forgotPasswordPostResponse.body.value shouldBe smithy.ForgotPasswordPostResponse(
              otpID = userOtpRowsAll.head.otpID.value,
              otpExpiresInSeconds = otpForgotPasswordExpiresAtOffsetSeconds,
              otpResendInSeconds = otpForgotPasswordResendAtOffsetSeconds,
            )
            _ = mailHogResponse.total shouldBe 0
            _ = userDetailsRowsAll shouldBe List(userDetailsRowArchived)
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head shouldBe UserOtpRow(
              otpID = userOtpRowsAll.head.otpID,
              userID = userIDEmail,
              otp = userOtpRowsAll.head.otp,
              otpType = OtpType.ForgotPassword,
              data = Some(UserOtpData.ForgotPassword(email)),
              createdAt = userOtpRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userOtpRowsAll.head.createdAt.value),
              expiresAt = userOtpRowsAll.head.expiresAt,
            )
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
              attempts = Attempts.assume(2),
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userActionAttemptRowsAll.head.createdAt.value),
            )
          } yield ()
      }

      "successfully store a passcode without emailing it, giving the same answer, for a user who has not set a password yet" in withContext {
        context =>
          import context.*

          for {
            otpForgotPasswordExpiresAtOffsetSeconds = 300L
            otpForgotPasswordResendAtOffsetSeconds  = 30L
            email                                   = arbitrarySample[Email]
            userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            onboardStage <- Random
              .shuffle(OnboardStage.values.toList diff OnboardStage.forgotPasswordAllowedStages)
              .map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

            forgotPasswordPostResponse <- gatewayClient.forgotPasswordPost[smithy.InternalServerError](email)

            mailHogResponse <- mailHogClient.readInbox()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = forgotPasswordPostResponse.code shouldBe StatusCode.Ok
            _ = forgotPasswordPostResponse.body.value shouldBe smithy.ForgotPasswordPostResponse(
              otpID = userOtpRowsAll.head.otpID.value,
              otpExpiresInSeconds = otpForgotPasswordExpiresAtOffsetSeconds,
              otpResendInSeconds = otpForgotPasswordResendAtOffsetSeconds,
            )
            _ = mailHogResponse.total shouldBe 0
            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head shouldBe UserOtpRow(
              otpID = userOtpRowsAll.head.otpID,
              userID = userIDEmail,
              otp = userOtpRowsAll.head.otp,
              otpType = OtpType.ForgotPassword,
              data = Some(UserOtpData.ForgotPassword(email)),
              createdAt = userOtpRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userOtpRowsAll.head.createdAt.value),
              expiresAt = userOtpRowsAll.head.expiresAt,
            )
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
              attempts = Attempts.assume(2),
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userActionAttemptRowsAll.head.createdAt.value),
            )
          } yield ()
      }

      "successfully email the fourth passcode within 24 hours of the first counted request, keeping the window" in withContext {
        context =>
          import context.*

          for {
            instantNow                                       = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            forgotPasswordRequestMaxAttempts                 = 4
            forgotPasswordRequestAttemptsWindowSeconds       = 24 * 3600L
            forgotPasswordRequestAttemptsWindowMarginSeconds = 3600L
            forgotPasswordRequestAgeInsideWindowSeconds      =
              forgotPasswordRequestAttemptsWindowSeconds - forgotPasswordRequestAttemptsWindowMarginSeconds
            email       = arbitrarySample[Email]
            userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            onboardStage <- Random.shuffle(OnboardStage.forgotPasswordAllowedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)
            userActionAttemptRowForgotPasswordRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
              attempts = Attempts.assume(forgotPasswordRequestMaxAttempts),
              createdAt = CreatedAt(instantNow.minusSeconds(forgotPasswordRequestAgeInsideWindowSeconds)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(forgotPasswordRequestAgeInsideWindowSeconds)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowForgotPasswordRequest)
            )

            forgotPasswordPostResponse <- gatewayClient.forgotPasswordPost[smithy.InternalServerError](email)

            mailHogResponse <- mailHogClient.readInbox()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = forgotPasswordPostResponse.code shouldBe StatusCode.Ok
            _ = mailHogResponse.total shouldBe 1
            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll should have size 1
            _ = userActionAttemptRowsAll shouldBe List(
              userActionAttemptRowForgotPasswordRequest.copy(
                attempts = Attempts.assume(forgotPasswordRequestMaxAttempts + 1),
                updatedAt = userActionAttemptRowsAll.head.updatedAt,
              )
            )
          } yield ()
      }

      "successfully start a new count and email a passcode once 24 hours have passed since the first counted request" in withContext {
        context =>
          import context.*

          for {
            instantNow                                       = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            forgotPasswordRequestMaxAttempts                 = 4
            forgotPasswordRequestAttemptsWindowSeconds       = 24 * 3600L
            forgotPasswordRequestAttemptsWindowMarginSeconds = 3600L
            forgotPasswordRequestAgeOutsideWindowSeconds     =
              forgotPasswordRequestAttemptsWindowSeconds + forgotPasswordRequestAttemptsWindowMarginSeconds
            email       = arbitrarySample[Email]
            userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            onboardStage <- Random.shuffle(OnboardStage.forgotPasswordAllowedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)
            userActionAttemptRowForgotPasswordRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
              attempts = Attempts.assume(forgotPasswordRequestMaxAttempts + 1),
              createdAt = CreatedAt(instantNow.minusSeconds(forgotPasswordRequestAgeOutsideWindowSeconds)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(forgotPasswordRequestAgeOutsideWindowSeconds)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowForgotPasswordRequest)
            )

            forgotPasswordPostResponse <- gatewayClient.forgotPasswordPost[smithy.InternalServerError](email)

            mailHogResponse <- mailHogClient.readInbox()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = forgotPasswordPostResponse.code shouldBe StatusCode.Ok
            _ = mailHogResponse.total shouldBe 1
            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll should have size 1
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head.actionAttemptType shouldBe ActionAttemptType.ForgotPasswordRequest
            _ = userActionAttemptRowsAll.head.attempts shouldBe Attempts.assume(2)
            _ = userActionAttemptRowsAll.head.createdAt shouldNot equal(
              userActionAttemptRowForgotPasswordRequest.createdAt
            )
          } yield ()
      }

      "fail with a ValidationError when the email is invalid, emailing, counting and storing nothing" in withContext {
        context =>
          import context.*

          for {
            forgotPasswordPostResponse <- gatewayClient.forgotPasswordPost[smithy.ValidationError](
              Email.assume("invalid-email")
            )

            mailHogResponse <- mailHogClient.readInbox()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = forgotPasswordPostResponse.code shouldBe StatusCode.BadRequest
            _ = forgotPasswordPostResponse.body.left.value shouldBe smithy.ValidationError(invalidFields =
              List(smithy.InvalidField(path = "/email"))
            )
            _ = mailHogResponse.total shouldBe 0
            _ = userDetailsRowsAll shouldBe empty
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe empty
          } yield ()
      }

      "fail with a ValidationError no sooner than the minimum response time, as every code request answers" in withContext {
        context =>
          import context.*

          for {
            forgotPasswordRequestMinResponseTime = 1.second

            forgotPasswordPostResponseTimed <- gatewayClient
              .forgotPasswordPost[smithy.ValidationError](Email.assume("invalid-email"))
              .timed
            (forgotPasswordPostDuration, forgotPasswordPostResponse) = forgotPasswordPostResponseTimed

            _ = forgotPasswordPostResponse.code shouldBe StatusCode.BadRequest
            _ = forgotPasswordPostResponse.body.left.value shouldBe smithy.ValidationError(invalidFields =
              List(smithy.InvalidField(path = "/email"))
            )
            _ = forgotPasswordPostDuration.toMillis should be >= forgotPasswordRequestMinResponseTime.toMillis
          } yield ()
      }

      "fail with a TooManyRequests for the fifth request within 24 hours of the first counted request, emailing and storing nothing and keeping the window" in withContext {
        context =>
          import context.*

          for {
            instantNow                                       = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            forgotPasswordRequestMaxAttempts                 = 4
            forgotPasswordRequestAttemptsWindowSeconds       = 24 * 3600L
            forgotPasswordRequestAttemptsWindowMarginSeconds = 3600L
            forgotPasswordRequestAgeInsideWindowSeconds      =
              forgotPasswordRequestAttemptsWindowSeconds - forgotPasswordRequestAttemptsWindowMarginSeconds
            email       = arbitrarySample[Email]
            userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            onboardStage <- Random.shuffle(OnboardStage.forgotPasswordAllowedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)
            userActionAttemptRowForgotPasswordRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
              attempts = Attempts.assume(forgotPasswordRequestMaxAttempts + 1),
              createdAt = CreatedAt(instantNow.minusSeconds(forgotPasswordRequestAgeInsideWindowSeconds)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(forgotPasswordRequestAgeInsideWindowSeconds)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowForgotPasswordRequest)
            )

            forgotPasswordPostResponse <- gatewayClient.forgotPasswordPost[smithy.TooManyRequests](email)

            mailHogResponse <- mailHogClient.readInbox()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = forgotPasswordPostResponse.code shouldBe StatusCode.TooManyRequests
            _ = forgotPasswordPostResponse.body.left.value shouldBe smithy.TooManyRequests()
            _ = mailHogResponse.total shouldBe 0
            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe List(
              userActionAttemptRowForgotPasswordRequest.copy(
                attempts = Attempts.assume(forgotPasswordRequestMaxAttempts + 2),
                updatedAt = userActionAttemptRowsAll.head.updatedAt,
              )
            )
          } yield ()
      }
    }

    "POST /forgot/password/verify-otp" should {
      "successfully issue a reset password token on the last allowed attempt, deleting the passcode, the wrong-try counter and the user's earlier tokens and keeping the request count" in withContext {
        context =>
          import context.*

          for {
            instantNow                  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpTimeLeftSeconds          = 290L
            otpVerifyAttemptsMaxRetries = 5
            email                       = arbitrarySample[Email]
            userIDEmail                 = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            onboardStage <- Random.shuffle(OnboardStage.forgotPasswordAllowedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)
            userOtpRow     = arbitrarySample[UserOtpRow].copy(
              userID = userIDEmail,
              otpType = OtpType.ForgotPassword,
              data = Some(UserOtpData.ForgotPassword(email)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpTimeLeftSeconds)),
            )
            userActionAttemptRowForgotPasswordVerifyOTP = arbitrarySample[UserActionAttemptRow].copy(
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
              attempts = Attempts.assume(otpVerifyAttemptsMaxRetries),
            )
            userActionAttemptRowForgotPasswordRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.ForgotPasswordRequest,
              attempts = Attempts.assume(2),
            )
            userTokenRowRefreshToken = arbitrarySample[UserTokenRow].copy(
              userID = userDetailsRow.userID,
              tokenType = TokenType.RefreshToken,
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowForgotPasswordVerifyOTP)
            )
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowForgotPasswordRequest)
            )
            _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRowRefreshToken))

            forgotPasswordVerifyOTPPostResponse <- gatewayClient
              .forgotPasswordVerifyOTPPost[smithy.InternalServerError](
                userOtpRow.otpID,
                userOtpRow.otp,
              )

            _ = forgotPasswordVerifyOTPPostResponse.code shouldBe StatusCode.Ok

            authedUserResetPassword <- jwtService.verifyResetPasswordToken(
              ResetPasswordToken.assume(forgotPasswordVerifyOTPPostResponse.body.value.resetPasswordToken)
            )

            mailHogResponse <- mailHogClient.readInbox()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = authedUserResetPassword.userID shouldBe userDetailsRow.userID
            _ = mailHogResponse.total shouldBe 0
            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe List(userActionAttemptRowForgotPasswordRequest)
            _ = userTokenRowsAll shouldBe List(
              UserTokenRow(
                tokenID = authedUserResetPassword.tokenID,
                userID = userDetailsRow.userID,
                tokenType = TokenType.ResetPasswordToken,
                createdAt = userTokenRowsAll.head.createdAt,
                expiresAt = userTokenRowsAll.head.expiresAt,
              )
            )
          } yield ()
      }

      "fail with a BadRequest when the passcode is wrong, counting the try and keeping the passcode" in withContext {
        context =>
          import context.*

          for {
            instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpTimeLeftSeconds = 290L
            email              = arbitrarySample[Email]
            userIDEmail        = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            userOtpRow         = arbitrarySample[UserOtpRow].copy(
              userID = userIDEmail,
              otp = Otp.assume("ABC123"),
              otpType = OtpType.ForgotPassword,
              data = Some(UserOtpData.ForgotPassword(email)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpTimeLeftSeconds)),
            )
            otpWrong = Otp.assume("XYZ789")

            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

            forgotPasswordVerifyOTPPostResponse <- gatewayClient.forgotPasswordVerifyOTPPost[smithy.BadRequest](
              userOtpRow.otpID,
              otpWrong,
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = forgotPasswordVerifyOTPPostResponse.code shouldBe StatusCode.BadRequest
            _ = forgotPasswordVerifyOTPPostResponse.body.left.value shouldBe smithy.BadRequest()
            _ = userDetailsRowsAll shouldBe empty
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll.map(userActionAttemptRow =>
              (userActionAttemptRow.actionAttemptType, userActionAttemptRow.attempts)
            ) shouldBe List((ActionAttemptType.ForgotPasswordVerifyOTP, Attempts.assume(2)))
            _ = userTokenRowsAll shouldBe empty
          } yield ()
      }

      "fail with a BadRequest and delete the passcode when it has expired, counting the try" in withContext { context =>
        import context.*

        for {
          instantNow  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          email       = arbitrarySample[Email]
          userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
          userOtpRow  = arbitrarySample[UserOtpRow].copy(
            userID = userIDEmail,
            otpType = OtpType.ForgotPassword,
            data = Some(UserOtpData.ForgotPassword(email)),
            expiresAt = ExpiresAt(instantNow.minusSeconds(1)),
          )

          _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

          forgotPasswordVerifyOTPPostResponse <- gatewayClient.forgotPasswordVerifyOTPPost[smithy.BadRequest](
            userOtpRow.otpID,
            userOtpRow.otp,
          )

          userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )

          _ = forgotPasswordVerifyOTPPostResponse.code shouldBe StatusCode.BadRequest
          _ = forgotPasswordVerifyOTPPostResponse.body.left.value shouldBe smithy.BadRequest()
          _ = userDetailsRowsAll shouldBe empty
          _ = userOtpRowsAll shouldBe empty
          _ = userActionAttemptRowsAll.map(userActionAttemptRow =>
            (userActionAttemptRow.actionAttemptType, userActionAttemptRow.attempts)
          ) shouldBe List((ActionAttemptType.ForgotPasswordVerifyOTP, Attempts.assume(2)))
        } yield ()
      }

      "fail with a BadRequest and delete the passcode when the tries are over the limit, even with the correct passcode" in withContext {
        context =>
          import context.*

          for {
            instantNow                  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpTimeLeftSeconds          = 290L
            otpVerifyAttemptsMaxRetries = 5
            email                       = arbitrarySample[Email]
            userIDEmail                 = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            userOtpRow                  = arbitrarySample[UserOtpRow].copy(
              userID = userIDEmail,
              otpType = OtpType.ForgotPassword,
              data = Some(UserOtpData.ForgotPassword(email)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpTimeLeftSeconds)),
            )
            userActionAttemptRowForgotPasswordVerifyOTP = arbitrarySample[UserActionAttemptRow].copy(
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
              attempts = Attempts.assume(otpVerifyAttemptsMaxRetries + 1),
            )

            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowForgotPasswordVerifyOTP)
            )

            forgotPasswordVerifyOTPPostResponse <- gatewayClient.forgotPasswordVerifyOTPPost[smithy.BadRequest](
              userOtpRow.otpID,
              userOtpRow.otp,
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = forgotPasswordVerifyOTPPostResponse.code shouldBe StatusCode.BadRequest
            _ = forgotPasswordVerifyOTPPostResponse.body.left.value shouldBe smithy.BadRequest()
            _ = userDetailsRowsAll shouldBe empty
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe List(
              userActionAttemptRowForgotPasswordVerifyOTP.copy(
                attempts = Attempts.assume(otpVerifyAttemptsMaxRetries + 2),
                updatedAt = userActionAttemptRowsAll.head.updatedAt,
              )
            )
          } yield ()
      }

      "fail with a BadRequest when the OTP ID is not recognized, counting and storing nothing" in withContext {
        context =>
          import context.*

          for {
            forgotPasswordVerifyOTPPostResponse <- gatewayClient.forgotPasswordVerifyOTPPost[smithy.BadRequest](
              otpID = arbitrarySample[OtpID],
              otp = arbitrarySample[Otp],
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = forgotPasswordVerifyOTPPostResponse.code shouldBe StatusCode.BadRequest
            _ = forgotPasswordVerifyOTPPostResponse.body.left.value shouldBe smithy.BadRequest()
            _ = userDetailsRowsAll shouldBe empty
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe empty
            _ = userTokenRowsAll shouldBe empty
          } yield ()
      }

      "fail with a BadRequest, as for a wrong passcode, when the passcode is correct but no user has the email, keeping the passcode" in withContext {
        context =>
          import context.*

          for {
            instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpTimeLeftSeconds = 290L
            email              = arbitrarySample[Email]
            userIDEmail        = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            userOtpRow         = arbitrarySample[UserOtpRow].copy(
              userID = userIDEmail,
              otpType = OtpType.ForgotPassword,
              data = Some(UserOtpData.ForgotPassword(email)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpTimeLeftSeconds)),
            )

            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

            forgotPasswordVerifyOTPPostResponse <- gatewayClient.forgotPasswordVerifyOTPPost[smithy.BadRequest](
              userOtpRow.otpID,
              userOtpRow.otp,
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = forgotPasswordVerifyOTPPostResponse.code shouldBe StatusCode.BadRequest
            _ = forgotPasswordVerifyOTPPostResponse.body.left.value shouldBe smithy.BadRequest()
            _ = userDetailsRowsAll shouldBe empty
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll.map(userActionAttemptRow =>
              (userActionAttemptRow.actionAttemptType, userActionAttemptRow.attempts)
            ) shouldBe List((ActionAttemptType.ForgotPasswordVerifyOTP, Attempts.assume(2)))
            _ = userTokenRowsAll shouldBe empty
          } yield ()
      }

      "fail with a BadRequest, as for a wrong passcode, when the passcode is correct but the email belongs to an archived user, keeping the passcode and the user's tokens" in withContext {
        context =>
          import context.*

          for {
            instantNow             = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpTimeLeftSeconds     = 290L
            email                  = arbitrarySample[Email]
            userIDEmail            = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            userDetailsRowArchived = arbitrarySample[UserDetailsRow].copy(email = email, isArchived = true)
            userOtpRow             = arbitrarySample[UserOtpRow].copy(
              userID = userIDEmail,
              otpType = OtpType.ForgotPassword,
              data = Some(UserOtpData.ForgotPassword(email)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpTimeLeftSeconds)),
            )
            userTokenRowRefreshToken = arbitrarySample[UserTokenRow].copy(
              userID = userDetailsRowArchived.userID,
              tokenType = TokenType.RefreshToken,
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowArchived))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRowRefreshToken))

            forgotPasswordVerifyOTPPostResponse <- gatewayClient.forgotPasswordVerifyOTPPost[smithy.BadRequest](
              userOtpRow.otpID,
              userOtpRow.otp,
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = forgotPasswordVerifyOTPPostResponse.code shouldBe StatusCode.BadRequest
            _ = forgotPasswordVerifyOTPPostResponse.body.left.value shouldBe smithy.BadRequest()
            _ = userDetailsRowsAll shouldBe List(userDetailsRowArchived)
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll.map(userActionAttemptRow =>
              (userActionAttemptRow.actionAttemptType, userActionAttemptRow.attempts)
            ) shouldBe List((ActionAttemptType.ForgotPasswordVerifyOTP, Attempts.assume(2)))
            _ = userTokenRowsAll shouldBe List(userTokenRowRefreshToken)
          } yield ()
      }

      "fail with a BadRequest, as for a wrong passcode, when the passcode is correct but the user has not set a password yet, keeping the passcode and the user's tokens" in withContext {
        context =>
          import context.*

          for {
            instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpTimeLeftSeconds = 290L
            email              = arbitrarySample[Email]
            userIDEmail        = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            onboardStage <- Random
              .shuffle(OnboardStage.values.toList diff OnboardStage.forgotPasswordAllowedStages)
              .map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)
            userOtpRow     = arbitrarySample[UserOtpRow].copy(
              userID = userIDEmail,
              otpType = OtpType.ForgotPassword,
              data = Some(UserOtpData.ForgotPassword(email)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpTimeLeftSeconds)),
            )
            userTokenRowRefreshToken = arbitrarySample[UserTokenRow].copy(
              userID = userDetailsRow.userID,
              tokenType = TokenType.RefreshToken,
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRowRefreshToken))

            forgotPasswordVerifyOTPPostResponse <- gatewayClient.forgotPasswordVerifyOTPPost[smithy.BadRequest](
              userOtpRow.otpID,
              userOtpRow.otp,
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = forgotPasswordVerifyOTPPostResponse.code shouldBe StatusCode.BadRequest
            _ = forgotPasswordVerifyOTPPostResponse.body.left.value shouldBe smithy.BadRequest()
            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll.map(userActionAttemptRow =>
              (userActionAttemptRow.actionAttemptType, userActionAttemptRow.attempts)
            ) shouldBe List((ActionAttemptType.ForgotPasswordVerifyOTP, Attempts.assume(2)))
            _ = userTokenRowsAll shouldBe List(userTokenRowRefreshToken)
          } yield ()
      }

      "fail with a ValidationError when the OTP is invalid, counting nothing" in withContext { context =>
        import context.*

        for {
          forgotPasswordVerifyOTPPostResponse <- gatewayClient.forgotPasswordVerifyOTPPost[smithy.ValidationError](
            otpID = arbitrarySample[OtpID],
            otp = Otp.assume("invalid-otp"),
          )

          userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )
          userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

          _ = forgotPasswordVerifyOTPPostResponse.code shouldBe StatusCode.BadRequest
          _ = forgotPasswordVerifyOTPPostResponse.body.left.value shouldBe smithy.ValidationError(invalidFields =
            List(smithy.InvalidField(path = "/otp"))
          )
          _ = userDetailsRowsAll shouldBe empty
          _ = userOtpRowsAll shouldBe empty
          _ = userActionAttemptRowsAll shouldBe empty
          _ = userTokenRowsAll shouldBe empty
        } yield ()
      }
    }

    "POST /forgot/password/reset" should {
      "successfully reset the password, delete the reset password token and send a confirmation email" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.forgotPasswordAllowedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(userID = userDetailsRow.userID)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userCredentialsQueries.insertUserCredentials(userCredentialsRow))

            resetPasswordJwt <- jwtService.generateResetPasswordToken(userDetailsRow.userID)

            userTokenRow = arbitrarySample[UserTokenRow]
              .copy(
                tokenID = resetPasswordJwt.tokenID,
                userID = userDetailsRow.userID,
                tokenType = TokenType.ResetPasswordToken,
                expiresAt = resetPasswordJwt.expiresAt,
              )

            _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRow))

            passwordNew = arbitrarySample[Password]

            forgotPasswordResetPostResponse <- gatewayClient
              .forgotPasswordResetPost[smithy.InternalServerError](
                resetPasswordJwt.resetPasswordToken,
                passwordNew,
              )

            _ = forgotPasswordResetPostResponse.code shouldBe StatusCode.NoContent

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 1

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll       <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)
            userCredentialsRowsAll <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)

            _ = userDetailsRowsAll should have size 1
            _ = userDetailsRowsAll.head shouldBe userDetailsRow
            _ = userOtpRowsAll should have size 0
            _ = userActionAttemptRowsAll should have size 0
            _ = userTokenRowsAll should have size 0
            _ = userCredentialsRowsAll should have size 1
            _ = userCredentialsRowsAll.head.passwordHash should not be userCredentialsRow.passwordHash
            _ = userCredentialsRowsAll.head shouldBe userCredentialsRow.copy(
              passwordHash = userCredentialsRowsAll.head.passwordHash,
              updatedAt = userCredentialsRowsAll.head.updatedAt,
            )

            isPasswordNewVerified <- passwordService.verifyPassword(
              passwordNew,
              userCredentialsRowsAll.head.passwordHash,
            )

            _ = isPasswordNewVerified shouldBe true
          } yield ()
      }

      "fail with BadRequest ValidationError when the password is invalid, keeping the reset password token usable" in withContext {
        context =>
          import context.*

          for {
            userID = arbitrarySample[UserID]

            resetPasswordJwt <- jwtService.generateResetPasswordToken(userID)

            userTokenRow = arbitrarySample[UserTokenRow]
              .copy(
                tokenID = resetPasswordJwt.tokenID,
                userID = userID,
                tokenType = TokenType.ResetPasswordToken,
                expiresAt = resetPasswordJwt.expiresAt,
              )

            _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRow))

            forgotPasswordResetPostResponse <- gatewayClient
              .forgotPasswordResetPost[smithy.ValidationError](
                resetPasswordToken = resetPasswordJwt.resetPasswordToken,
                password = Password.assume("short"),
              )

            _ = forgotPasswordResetPostResponse.code shouldBe StatusCode.BadRequest
            _ = forgotPasswordResetPostResponse.body.left.value shouldBe smithy.ValidationError(invalidFields =
              List(smithy.InvalidField(path = "/password"))
            )

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll       <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)
            userCredentialsRowsAll <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)

            _ = userDetailsRowsAll should have size 0
            _ = userOtpRowsAll should have size 0
            _ = userActionAttemptRowsAll should have size 0
            _ = userTokenRowsAll shouldBe List(userTokenRow)
            _ = userCredentialsRowsAll should have size 0
          } yield ()
      }

      "fail with Unauthorized when the reset password token is invalid" in withContext { context =>
        import context.*

        for {
          passwordNew = arbitrarySample[Password]

          forgotPasswordResetPostResponse <- gatewayClient
            .forgotPasswordResetPost[smithy.Unauthorized](
              resetPasswordToken = ResetPasswordToken.assume("invalid-reset-password-token"),
              password = passwordNew,
            )

          _ = forgotPasswordResetPostResponse.code shouldBe StatusCode.Unauthorized
          _ = forgotPasswordResetPostResponse.body.left.value shouldBe smithy.Unauthorized()

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 0

          userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )
          userTokenRowsAll       <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)
          userCredentialsRowsAll <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)

          _ = userDetailsRowsAll shouldBe empty
          _ = userOtpRowsAll shouldBe empty
          _ = userActionAttemptRowsAll shouldBe empty
          _ = userTokenRowsAll shouldBe empty
          _ = userCredentialsRowsAll shouldBe empty
        } yield ()
      }

      "fail with Unauthorized when a refresh token is sent as the reset password token" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.forgotPasswordAllowedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(userID = userDetailsRow.userID)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(userCredentialsQueries.insertUserCredentials(userCredentialsRow))

          refreshJwt <- jwtService.generateRefreshToken(userDetailsRow.userID)

          // Stored as a reset password token so that only the JWT audience check can reject the request
          userTokenRow = arbitrarySample[UserTokenRow]
            .copy(
              tokenID = refreshJwt.tokenID,
              userID = userDetailsRow.userID,
              tokenType = TokenType.ResetPasswordToken,
            )

          _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRow))

          passwordNew = arbitrarySample[Password]

          forgotPasswordResetPostResponse <- gatewayClient
            .forgotPasswordResetPost[smithy.Unauthorized](
              resetPasswordToken = ResetPasswordToken.assume(refreshJwt.refreshToken.value),
              password = passwordNew,
            )

          _ = forgotPasswordResetPostResponse.code shouldBe StatusCode.Unauthorized
          _ = forgotPasswordResetPostResponse.body.left.value shouldBe smithy.Unauthorized()

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 0

          userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )
          userTokenRowsAll       <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)
          userCredentialsRowsAll <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
          _ = userOtpRowsAll shouldBe empty
          _ = userActionAttemptRowsAll shouldBe empty
          _ = userTokenRowsAll shouldBe List(userTokenRow)
          _ = userCredentialsRowsAll shouldBe List(userCredentialsRow)
        } yield ()
      }

      "fail with Unauthorized when an access token is sent as the reset password token" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.forgotPasswordAllowedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(userID = userDetailsRow.userID)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(userCredentialsQueries.insertUserCredentials(userCredentialsRow))

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          passwordNew = arbitrarySample[Password]

          forgotPasswordResetPostResponse <- gatewayClient
            .forgotPasswordResetPost[smithy.Unauthorized](
              resetPasswordToken = ResetPasswordToken.assume(accessJwt.accessToken.value),
              password = passwordNew,
            )

          _ = forgotPasswordResetPostResponse.code shouldBe StatusCode.Unauthorized
          _ = forgotPasswordResetPostResponse.body.left.value shouldBe smithy.Unauthorized()

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 0

          userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )
          userTokenRowsAll       <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)
          userCredentialsRowsAll <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
          _ = userOtpRowsAll shouldBe empty
          _ = userActionAttemptRowsAll shouldBe empty
          _ = userTokenRowsAll shouldBe empty
          _ = userCredentialsRowsAll shouldBe List(userCredentialsRow)
        } yield ()
      }

      "fail with InternalServerError when the reset password token is valid but not stored" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.forgotPasswordAllowedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(userID = userDetailsRow.userID)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(userCredentialsQueries.insertUserCredentials(userCredentialsRow))

          resetPasswordJwt <- jwtService.generateResetPasswordToken(userDetailsRow.userID)

          passwordNew = arbitrarySample[Password]

          forgotPasswordResetPostResponse <- gatewayClient
            .forgotPasswordResetPost[smithy.InternalServerError](
              resetPasswordToken = resetPasswordJwt.resetPasswordToken,
              password = passwordNew,
            )

          _ = forgotPasswordResetPostResponse.code shouldBe StatusCode.InternalServerError
          _ = forgotPasswordResetPostResponse.body.left.value shouldBe smithy.InternalServerError()

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 0

          userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )
          userTokenRowsAll       <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)
          userCredentialsRowsAll <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)

          _ = userDetailsRowsAll should have size 1
          _ = userDetailsRowsAll.head shouldBe userDetailsRow
          _ = userOtpRowsAll should have size 0
          _ = userActionAttemptRowsAll should have size 0
          _ = userTokenRowsAll should have size 0
          _ = userCredentialsRowsAll should have size 1
          _ = userCredentialsRowsAll.head shouldBe userCredentialsRow
        } yield ()
      }
    }

    "middleware" should {
      "fail with a Forbidden when the user is not in an onboard stage the reset endpoint allows" in withContext {
        context =>
          import context.*

          for {
            onboardStageInvalid <- Random
              .shuffle(OnboardStage.values.toList.diff(OnboardStage.forgotPasswordAllowedStages))
              .map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStageInvalid, phoneNumber = None)
            userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(userID = userDetailsRow.userID)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userCredentialsQueries.insertUserCredentials(userCredentialsRow))

            resetPasswordJwt <- jwtService.generateResetPasswordToken(userDetailsRow.userID)

            passwordNew = arbitrarySample[Password]

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.forgotPasswordResetPost[smithy.Forbidden](
                  resetPasswordToken = resetPasswordJwt.resetPasswordToken,
                  password = passwordNew,
                )
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(1)(StatusCode.Forbidden)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(1)(Some(smithy.Forbidden()))

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0

            userDetailsRowsAll     <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userTokenRowsAll       <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)
            userCredentialsRowsAll <- postgresClient.executeQuery(
              userCredentialsQueries.getAllUserCredentialsTesting
            )

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userTokenRowsAll shouldBe empty
            _ = userCredentialsRowsAll shouldBe List(userCredentialsRow)
          } yield ()
      }

      "fail with an InternalServerError when the user details do not exist on the reset endpoint, which loads the user by ID" in withContext {
        context =>
          import context.*

          for {
            userID = arbitrarySample[UserID]

            resetPasswordJwt <- jwtService.generateResetPasswordToken(userID)

            passwordNew = arbitrarySample[Password]

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.forgotPasswordResetPost[smithy.InternalServerError](
                  resetPasswordToken = resetPasswordJwt.resetPasswordToken,
                  password = passwordNew,
                )
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(1)(StatusCode.InternalServerError)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(1)(Some(smithy.InternalServerError()))

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0

            userDetailsRowsAll     <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userTokenRowsAll       <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)
            userCredentialsRowsAll <- postgresClient.executeQuery(
              userCredentialsQueries.getAllUserCredentialsTesting
            )

            _ = userDetailsRowsAll shouldBe empty
            _ = userTokenRowsAll shouldBe empty
            _ = userCredentialsRowsAll shouldBe empty
          } yield ()
      }

      "fail with an InternalServerError when the user is archived on the reset endpoint, which loads the user by ID, changing nothing" in withContext {
        context =>
          import context.*

          for {
            userDetailsRowArchived = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = OnboardStage.PhoneVerified, isArchived = true)
            userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(userID = userDetailsRowArchived.userID)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowArchived))
            _ <- postgresClient.executeQuery(userCredentialsQueries.insertUserCredentials(userCredentialsRow))

            resetPasswordJwt <- jwtService.generateResetPasswordToken(userDetailsRowArchived.userID)

            userTokenRow = arbitrarySample[UserTokenRow]
              .copy(
                tokenID = resetPasswordJwt.tokenID,
                userID = userDetailsRowArchived.userID,
                tokenType = TokenType.ResetPasswordToken,
                expiresAt = resetPasswordJwt.expiresAt,
              )

            _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRow))

            passwordNew = arbitrarySample[Password]

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.forgotPasswordResetPost[smithy.InternalServerError](
                  resetPasswordToken = resetPasswordJwt.resetPasswordToken,
                  password = passwordNew,
                )
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(1)(StatusCode.InternalServerError)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(1)(Some(smithy.InternalServerError()))

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0

            userDetailsRowsAll     <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userTokenRowsAll       <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)
            userCredentialsRowsAll <- postgresClient.executeQuery(
              userCredentialsQueries.getAllUserCredentialsTesting
            )

            _ = userDetailsRowsAll shouldBe List(userDetailsRowArchived)
            _ = userTokenRowsAll shouldBe List(userTokenRow)
            _ = userCredentialsRowsAll shouldBe List(userCredentialsRow)
          } yield ()
      }
    }
  }
}
