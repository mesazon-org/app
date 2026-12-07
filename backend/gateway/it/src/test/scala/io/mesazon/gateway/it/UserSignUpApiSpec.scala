package io.mesazon.gateway.it

import com.dimafeng.testcontainers.DockerComposeContainer
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.it.client.GatewayClient
import io.mesazon.gateway.it.client.GatewayClient.given
import io.mesazon.gateway.it.harness.GatewayAcceptanceTest
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.smithy
import io.mesazon.gateway.utils.{RepositoryArbitraries, SmithyArbitraries, UserSignUpSmithyArbitraries}
import io.mesazon.testkit.base.IronRefinedTypeTransformer
import org.scalatest.DoNotDiscover
import sttp.model.*
import zio.*

import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

@DoNotDiscover
class UserSignUpApiSpec(dockerComposeContainer: => DockerComposeContainer)
    extends GatewayAcceptanceTest(dockerComposeContainer),
      SmithyArbitraries,
      UserSignUpSmithyArbitraries,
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
          repositoryConfig.userOtpTable,
          repositoryConfig.userActionAttemptTable,
          repositoryConfig.userTokenTable,
        )
        _ <- mailHogClient.clearInbox()
      } yield ()
    }
  }

  "User Signup API" when {
    "POST /signup/email" should {
      "successfully email a passcode for a new email, storing it under the email stand-in with the email and counting the request, without creating a user" in withContext {
        context =>
          import context.*

          for {
            instantNow                                 = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpEmailVerificationExpiresAtOffsetSeconds = 300L
            otpEmailVerificationResendAtOffsetSeconds  = 30L
            email                                      = arbitrarySample[Email]
            userIDEmail            = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            signUpEmailPostRequest = smithy.SignUpEmailPostRequest(email = email.value)

            signUpEmailPostResponse <- gatewayClient.signUpEmailPost[smithy.InternalServerError](signUpEmailPostRequest)

            mailHogResponse <- mailHogClient.readInbox()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = signUpEmailPostResponse.code shouldBe StatusCode.Ok
            _ = signUpEmailPostResponse.body.value shouldBe smithy.SignUpEmailPostResponse(
              otpID = userOtpRowsAll.head.otpID.value,
              otpExpiresInSeconds = otpEmailVerificationExpiresAtOffsetSeconds,
              otpResendInSeconds = otpEmailVerificationResendAtOffsetSeconds,
            )
            _ = mailHogResponse.total shouldBe 1
            _ = userDetailsRowsAll shouldBe empty
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head shouldBe UserOtpRow(
              otpID = userOtpRowsAll.head.otpID,
              userID = userIDEmail,
              otp = userOtpRowsAll.head.otp,
              otpType = OtpType.EmailVerification,
              data = Some(UserOtpData.EmailVerification(email)),
              createdAt = userOtpRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userOtpRowsAll.head.createdAt.value),
              expiresAt = userOtpRowsAll.head.expiresAt,
            )
            _ = userOtpRowsAll.head.createdAt.value.isAfter(instantNow.minusSeconds(60)) shouldBe true
            _ = ChronoUnit.SECONDS.between(
              userOtpRowsAll.head.createdAt.value,
              userOtpRowsAll.head.expiresAt.value,
            ) shouldBe (otpEmailVerificationExpiresAtOffsetSeconds +- 1L)
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.EmailVerificationRequest,
              attempts = Attempts.assume(2),
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userActionAttemptRowsAll.head.createdAt.value),
            )
            _ = userActionAttemptRowsAll.head.createdAt.value.isAfter(instantNow.minusSeconds(60)) shouldBe true
          } yield ()
      }

      "successfully treat the same email in other letter case and with surrounding spaces as the same email, under one stand-in" in withContext {
        context =>
          import context.*

          for {
            email                  = Email.assume("sign.up@example.com")
            userIDEmail            = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            signUpEmailPostRequest = smithy.SignUpEmailPostRequest(email = "  Sign.Up@Example.COM  ")

            signUpEmailPostResponse <- gatewayClient.signUpEmailPost[smithy.InternalServerError](signUpEmailPostRequest)

            mailHogResponse <- mailHogClient.readInbox()

            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = signUpEmailPostResponse.code shouldBe StatusCode.Ok
            _ = mailHogResponse.total shouldBe 1
            _ = userOtpRowsAll.map(userOtpRow => (userOtpRow.userID, userOtpRow.data)) shouldBe List(
              (userIDEmail, Some(UserOtpData.EmailVerification(email)))
            )
            _ = userActionAttemptRowsAll.map(userActionAttemptRow =>
              (userActionAttemptRow.userID, userActionAttemptRow.actionAttemptType)
            ) shouldBe List((userIDEmail, ActionAttemptType.EmailVerificationRequest))
          } yield ()
      }

      "successfully hand back the waiting passcode inside its resend timer with the real time left, emailing, counting and storing nothing" in withContext {
        context =>
          import context.*

          for {
            otpEmailVerificationExpiresAtOffsetSeconds = 300L
            otpEmailVerificationResendAtOffsetSeconds  = 30L
            otpAgeSeconds                              = 10L
            instantNow                                 = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            email                                      = arbitrarySample[Email]
            userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            createdAt   = instantNow.minusSeconds(otpAgeSeconds)
            userOtpRow  = arbitrarySample[UserOtpRow].copy(
              userID = userIDEmail,
              otpType = OtpType.EmailVerification,
              data = Some(UserOtpData.EmailVerification(email)),
              createdAt = CreatedAt(createdAt),
              updatedAt = UpdatedAt(createdAt),
              expiresAt = ExpiresAt(createdAt.plusSeconds(otpEmailVerificationExpiresAtOffsetSeconds)),
            )
            userActionAttemptRowEmailVerificationRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.EmailVerificationRequest,
              attempts = Attempts.assume(2),
              createdAt = CreatedAt(createdAt),
              updatedAt = UpdatedAt(createdAt),
            )

            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowEmailVerificationRequest)
            )

            signUpEmailPostRequest = smithy.SignUpEmailPostRequest(email = email.value)

            signUpEmailPostResponse <- gatewayClient.signUpEmailPost[smithy.InternalServerError](signUpEmailPostRequest)

            mailHogResponse <- mailHogClient.readInbox()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = signUpEmailPostResponse.code shouldBe StatusCode.Ok
            _ = signUpEmailPostResponse.body.value.otpID shouldBe userOtpRow.otpID.value
            _ =
              signUpEmailPostResponse.body.value.otpExpiresInSeconds shouldBe (otpEmailVerificationExpiresAtOffsetSeconds - otpAgeSeconds +- 2L)
            _ =
              signUpEmailPostResponse.body.value.otpResendInSeconds shouldBe (otpEmailVerificationResendAtOffsetSeconds - otpAgeSeconds +- 2L)
            _ = mailHogResponse.total shouldBe 0
            _ = userDetailsRowsAll shouldBe empty
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll shouldBe List(userActionAttemptRowEmailVerificationRequest)
          } yield ()
      }

      "successfully email a new passcode once the resend timer has run out, replacing the waiting one and resetting the wrong-try counter" in withContext {
        context =>
          import context.*

          for {
            otpEmailVerificationExpiresAtOffsetSeconds = 300L
            otpEmailVerificationResendAtOffsetSeconds  = 30L
            instantNow                                 = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            email                                      = arbitrarySample[Email]
            userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            createdAt   = instantNow.minusSeconds(otpEmailVerificationResendAtOffsetSeconds + 1)
            userOtpRow  = arbitrarySample[UserOtpRow].copy(
              userID = userIDEmail,
              otpType = OtpType.EmailVerification,
              data = Some(UserOtpData.EmailVerification(email)),
              createdAt = CreatedAt(createdAt),
              updatedAt = UpdatedAt(createdAt),
              expiresAt = ExpiresAt(createdAt.plusSeconds(otpEmailVerificationExpiresAtOffsetSeconds)),
            )
            userActionAttemptRowEmailVerificationRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.EmailVerificationRequest,
              attempts = Attempts.assume(2),
              createdAt = CreatedAt(createdAt),
              updatedAt = UpdatedAt(createdAt),
            )
            userActionAttemptRowEmailVerificationVerifyOTP = arbitrarySample[UserActionAttemptRow].copy(
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
              attempts = Attempts.assume(3),
            )

            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowEmailVerificationRequest)
            )
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowEmailVerificationVerifyOTP)
            )

            signUpEmailPostRequest = smithy.SignUpEmailPostRequest(email = email.value)

            signUpEmailPostResponse <- gatewayClient.signUpEmailPost[smithy.InternalServerError](signUpEmailPostRequest)

            mailHogResponse <- mailHogClient.readInbox()

            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = signUpEmailPostResponse.code shouldBe StatusCode.Ok
            _ = signUpEmailPostResponse.body.value shouldBe smithy.SignUpEmailPostResponse(
              otpID = userOtpRowsAll.head.otpID.value,
              otpExpiresInSeconds = otpEmailVerificationExpiresAtOffsetSeconds,
              otpResendInSeconds = otpEmailVerificationResendAtOffsetSeconds,
            )
            _ = mailHogResponse.total shouldBe 1
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head shouldBe UserOtpRow(
              otpID = userOtpRowsAll.head.otpID,
              userID = userIDEmail,
              otp = userOtpRowsAll.head.otp,
              otpType = OtpType.EmailVerification,
              data = Some(UserOtpData.EmailVerification(email)),
              createdAt = userOtpRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userOtpRowsAll.head.createdAt.value),
              expiresAt = userOtpRowsAll.head.expiresAt,
            )
            _ = userOtpRowsAll.head.otpID shouldNot equal(userOtpRow.otpID)
            _ = userOtpRowsAll.head.createdAt shouldNot equal(userOtpRow.createdAt)
            _ = userActionAttemptRowsAll shouldBe List(
              userActionAttemptRowEmailVerificationRequest.copy(
                attempts = Attempts.assume(3),
                updatedAt = userActionAttemptRowsAll.head.updatedAt,
              )
            )
          } yield ()
      }

      "successfully email a passcode to a user who has not set a password yet, leaving the user unchanged" in withContext {
        context =>
          import context.*

          for {
            email       = arbitrarySample[Email]
            userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            onboardStage <- Random.shuffle(OnboardStage.signUpEmailStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

            signUpEmailPostRequest = smithy.SignUpEmailPostRequest(email = email.value)

            signUpEmailPostResponse <- gatewayClient.signUpEmailPost[smithy.InternalServerError](signUpEmailPostRequest)

            mailHogResponse <- mailHogClient.readInbox()

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)

            _ = signUpEmailPostResponse.code shouldBe StatusCode.Ok
            _ = signUpEmailPostResponse.body.value.otpID shouldBe userOtpRowsAll.head.otpID.value
            _ = mailHogResponse.total shouldBe 1
            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll.map(userOtpRow => (userOtpRow.userID, userOtpRow.data)) shouldBe List(
              (userIDEmail, Some(UserOtpData.EmailVerification(email)))
            )
          } yield ()
      }

      "successfully store a passcode without emailing it, giving the same answer, for a user who has set a password" in withContext {
        context =>
          import context.*

          for {
            otpEmailVerificationExpiresAtOffsetSeconds = 300L
            otpEmailVerificationResendAtOffsetSeconds  = 30L
            email                                      = arbitrarySample[Email]
            userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            onboardStage <- Random.shuffle(OnboardStage.values.toList diff OnboardStage.signUpEmailStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

            signUpEmailPostRequest = smithy.SignUpEmailPostRequest(email = email.value)

            signUpEmailPostResponse <- gatewayClient.signUpEmailPost[smithy.InternalServerError](signUpEmailPostRequest)

            mailHogResponse <- mailHogClient.readInbox()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = signUpEmailPostResponse.code shouldBe StatusCode.Ok
            _ = signUpEmailPostResponse.body.value shouldBe smithy.SignUpEmailPostResponse(
              otpID = userOtpRowsAll.head.otpID.value,
              otpExpiresInSeconds = otpEmailVerificationExpiresAtOffsetSeconds,
              otpResendInSeconds = otpEmailVerificationResendAtOffsetSeconds,
            )
            _ = mailHogResponse.total shouldBe 0
            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll.map(userOtpRow => (userOtpRow.userID, userOtpRow.data)) shouldBe List(
              (userIDEmail, Some(UserOtpData.EmailVerification(email)))
            )
            _ = userActionAttemptRowsAll.map(_.attempts) shouldBe List(Attempts.assume(2))
          } yield ()
      }

      "successfully email a passcode for an archived user's email, leaving the archived user unchanged and creating no user" in withContext {
        context =>
          import context.*

          for {
            otpEmailVerificationExpiresAtOffsetSeconds = 300L
            otpEmailVerificationResendAtOffsetSeconds  = 30L
            email                                      = arbitrarySample[Email]
            userIDEmail            = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            userDetailsRowArchived = arbitrarySample[UserDetailsRow].copy(email = email, isArchived = true)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowArchived))

            signUpEmailPostRequest = smithy.SignUpEmailPostRequest(email = email.value)

            signUpEmailPostResponse <- gatewayClient.signUpEmailPost[smithy.InternalServerError](signUpEmailPostRequest)

            mailHogResponse <- mailHogClient.readInbox()

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)

            _ = signUpEmailPostResponse.code shouldBe StatusCode.Ok
            _ = signUpEmailPostResponse.body.value shouldBe smithy.SignUpEmailPostResponse(
              otpID = userOtpRowsAll.head.otpID.value,
              otpExpiresInSeconds = otpEmailVerificationExpiresAtOffsetSeconds,
              otpResendInSeconds = otpEmailVerificationResendAtOffsetSeconds,
            )
            _ = mailHogResponse.total shouldBe 1
            _ = userDetailsRowsAll shouldBe List(userDetailsRowArchived)
            _ = userOtpRowsAll.map(userOtpRow => (userOtpRow.userID, userOtpRow.data)) shouldBe List(
              (userIDEmail, Some(UserOtpData.EmailVerification(email)))
            )
          } yield ()
      }

      "successfully email the fourth passcode within 24 hours of the first counted request, keeping the window" in withContext {
        context =>
          import context.*

          for {
            emailVerificationRequestMaxAttempts                 = 4
            emailVerificationRequestAttemptsWindowSeconds       = 24 * 3600L
            emailVerificationRequestAttemptsWindowMarginSeconds = 3600L
            emailVerificationRequestAgeInsideWindowSeconds      =
              emailVerificationRequestAttemptsWindowSeconds - emailVerificationRequestAttemptsWindowMarginSeconds
            instantNow  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            email       = arbitrarySample[Email]
            userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            userActionAttemptRowEmailVerificationRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.EmailVerificationRequest,
              attempts = Attempts.assume(emailVerificationRequestMaxAttempts),
              createdAt = CreatedAt(instantNow.minusSeconds(emailVerificationRequestAgeInsideWindowSeconds)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(emailVerificationRequestAgeInsideWindowSeconds)),
            )

            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowEmailVerificationRequest)
            )

            signUpEmailPostRequest = smithy.SignUpEmailPostRequest(email = email.value)

            signUpEmailPostResponse <- gatewayClient.signUpEmailPost[smithy.InternalServerError](signUpEmailPostRequest)

            mailHogResponse <- mailHogClient.readInbox()

            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = signUpEmailPostResponse.code shouldBe StatusCode.Ok
            _ = mailHogResponse.total shouldBe 1
            _ = userOtpRowsAll should have size 1
            _ = userActionAttemptRowsAll shouldBe List(
              userActionAttemptRowEmailVerificationRequest.copy(
                attempts = Attempts.assume(emailVerificationRequestMaxAttempts + 1),
                updatedAt = userActionAttemptRowsAll.head.updatedAt,
              )
            )
          } yield ()
      }

      "successfully start a new count and email a passcode once 24 hours have passed since the first counted request" in withContext {
        context =>
          import context.*

          for {
            emailVerificationRequestMaxAttempts                 = 4
            emailVerificationRequestAttemptsWindowSeconds       = 24 * 3600L
            emailVerificationRequestAttemptsWindowMarginSeconds = 3600L
            emailVerificationRequestAgeOutsideWindowSeconds     =
              emailVerificationRequestAttemptsWindowSeconds + emailVerificationRequestAttemptsWindowMarginSeconds
            instantNow  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            email       = arbitrarySample[Email]
            userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            userActionAttemptRowEmailVerificationRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.EmailVerificationRequest,
              attempts = Attempts.assume(emailVerificationRequestMaxAttempts + 1),
              createdAt = CreatedAt(instantNow.minusSeconds(emailVerificationRequestAgeOutsideWindowSeconds)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(emailVerificationRequestAgeOutsideWindowSeconds)),
            )

            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowEmailVerificationRequest)
            )

            signUpEmailPostRequest = smithy.SignUpEmailPostRequest(email = email.value)

            signUpEmailPostResponse <- gatewayClient.signUpEmailPost[smithy.InternalServerError](signUpEmailPostRequest)

            mailHogResponse <- mailHogClient.readInbox()

            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = signUpEmailPostResponse.code shouldBe StatusCode.Ok
            _ = mailHogResponse.total shouldBe 1
            _ = userOtpRowsAll should have size 1
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head.actionAttemptType shouldBe ActionAttemptType.EmailVerificationRequest
            _ = userActionAttemptRowsAll.head.attempts shouldBe Attempts.assume(2)
            _ = userActionAttemptRowsAll.head.createdAt shouldNot equal(
              userActionAttemptRowEmailVerificationRequest.createdAt
            )
          } yield ()
      }

      "fail with a ValidationError when the email is invalid, emailing, counting and storing nothing" in withContext {
        context =>
          import context.*

          for {
            signUpEmailPostRequest = smithy.SignUpEmailPostRequest(email = "invalidemail")

            signUpEmailPostResponse <- gatewayClient.signUpEmailPost[smithy.ValidationError](signUpEmailPostRequest)

            mailHogResponse <- mailHogClient.readInbox()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = signUpEmailPostResponse.code shouldBe StatusCode.BadRequest
            _ = signUpEmailPostResponse.body.left.value shouldBe smithy.ValidationError(invalidFields =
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
            emailVerificationRequestMinResponseTime = 1.second
            signUpEmailPostRequest                  = smithy.SignUpEmailPostRequest(email = "invalidemail")

            signUpEmailPostResponseTimed <- gatewayClient
              .signUpEmailPost[smithy.ValidationError](signUpEmailPostRequest)
              .timed
            (signUpEmailPostDuration, signUpEmailPostResponse) = signUpEmailPostResponseTimed

            _ = signUpEmailPostResponse.code shouldBe StatusCode.BadRequest
            _ = signUpEmailPostResponse.body.left.value shouldBe smithy.ValidationError(invalidFields =
              List(smithy.InvalidField(path = "/email"))
            )
            _ = signUpEmailPostDuration.toMillis should be >= emailVerificationRequestMinResponseTime.toMillis
          } yield ()
      }

      "fail with a TooManyRequests for the fifth request within 24 hours of the first counted request, emailing and storing nothing and keeping the window" in withContext {
        context =>
          import context.*

          for {
            emailVerificationRequestMaxAttempts                 = 4
            emailVerificationRequestAttemptsWindowSeconds       = 24 * 3600L
            emailVerificationRequestAttemptsWindowMarginSeconds = 3600L
            emailVerificationRequestAgeInsideWindowSeconds      =
              emailVerificationRequestAttemptsWindowSeconds - emailVerificationRequestAttemptsWindowMarginSeconds
            instantNow  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            email       = arbitrarySample[Email]
            userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            userActionAttemptRowEmailVerificationRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.EmailVerificationRequest,
              attempts = Attempts.assume(emailVerificationRequestMaxAttempts + 1),
              createdAt = CreatedAt(instantNow.minusSeconds(emailVerificationRequestAgeInsideWindowSeconds)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(emailVerificationRequestAgeInsideWindowSeconds)),
            )

            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowEmailVerificationRequest)
            )

            signUpEmailPostRequest = smithy.SignUpEmailPostRequest(email = email.value)

            signUpEmailPostResponse <- gatewayClient.signUpEmailPost[smithy.TooManyRequests](signUpEmailPostRequest)

            mailHogResponse <- mailHogClient.readInbox()

            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = signUpEmailPostResponse.code shouldBe StatusCode.TooManyRequests
            _ = signUpEmailPostResponse.body.left.value shouldBe smithy.TooManyRequests()
            _ = mailHogResponse.total shouldBe 0
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe List(
              userActionAttemptRowEmailVerificationRequest.copy(
                attempts = Attempts.assume(emailVerificationRequestMaxAttempts + 2),
                updatedAt = userActionAttemptRowsAll.head.updatedAt,
              )
            )
          } yield ()
      }
    }

    "POST /signup/verify/email" should {
      "successfully create the user at EmailVerified for a new email, deleting the passcode and the wrong-try counter, keeping the request count and storing one refresh token" in withContext {
        context =>
          import context.*

          for {
            otpTimeLeftSeconds = 290L
            otpAgeSeconds      = 10L
            instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            email              = arbitrarySample[Email]
            userIDEmail        = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            userOtpRow         = arbitrarySample[UserOtpRow].copy(
              userID = userIDEmail,
              otpType = OtpType.EmailVerification,
              data = Some(UserOtpData.EmailVerification(email)),
              createdAt = CreatedAt(instantNow.minusSeconds(otpAgeSeconds)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(otpAgeSeconds)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpTimeLeftSeconds)),
            )
            userActionAttemptRowEmailVerificationRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.EmailVerificationRequest,
              attempts = Attempts.assume(2),
            )

            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowEmailVerificationRequest)
            )

            signUpVerifyEmailPostRequest = smithy.SignUpVerifyEmailPostRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

            signUpVerifyEmailPostResponse <- gatewayClient.signUpVerifyEmailPost[smithy.InternalServerError](
              signUpVerifyEmailPostRequest
            )

            _ = signUpVerifyEmailPostResponse.code shouldBe StatusCode.Ok
            _ = signUpVerifyEmailPostResponse.body.value.accessTokenExpiresInSeconds shouldBe 15.minutes.toSeconds
            _ = signUpVerifyEmailPostResponse.body.value.onboardStage shouldBe smithy.OnboardStage.EmailVerified

            authedUserRefresh <- jwtService.verifyRefreshToken(
              RefreshToken.assume(signUpVerifyEmailPostResponse.body.value.refreshToken)
            )

            mailHogResponse <- mailHogClient.readInbox()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = mailHogResponse.total shouldBe 0
            _ = userDetailsRowsAll should have size 1
            _ = userDetailsRowsAll.head shouldBe UserDetailsRow(
              userID = userDetailsRowsAll.head.userID,
              email = email,
              fullName = None,
              phoneNumber = None,
              onboardStage = OnboardStage.EmailVerified,
              isArchived = false,
              createdAt = userDetailsRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userDetailsRowsAll.head.createdAt.value),
            )
            _ = userDetailsRowsAll.head.userID shouldBe authedUserRefresh.userID
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe List(userActionAttemptRowEmailVerificationRequest)
            _ = userTokenRowsAll shouldBe List(
              UserTokenRow(
                tokenID = authedUserRefresh.tokenID,
                userID = userDetailsRowsAll.head.userID,
                tokenType = TokenType.RefreshToken,
                createdAt = userTokenRowsAll.head.createdAt,
                expiresAt = userTokenRowsAll.head.expiresAt,
              )
            )
          } yield ()
      }

      "successfully sign in a user who has not set a password yet, creating no user and replacing their earlier tokens with one refresh token" in withContext {
        context =>
          import context.*

          for {
            otpTimeLeftSeconds = 290L
            instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            email              = arbitrarySample[Email]
            userIDEmail        = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            onboardStage <- Random.shuffle(OnboardStage.signUpEmailStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)
            userOtpRow     = arbitrarySample[UserOtpRow].copy(
              userID = userIDEmail,
              otpType = OtpType.EmailVerification,
              data = Some(UserOtpData.EmailVerification(email)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpTimeLeftSeconds)),
            )
            userTokenRowRefreshToken = arbitrarySample[UserTokenRow].copy(
              userID = userDetailsRow.userID,
              tokenType = TokenType.RefreshToken,
            )
            userTokenRowResetPasswordToken = arbitrarySample[UserTokenRow].copy(
              userID = userDetailsRow.userID,
              tokenType = TokenType.ResetPasswordToken,
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRowRefreshToken))
            _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRowResetPasswordToken))

            signUpVerifyEmailPostRequest = smithy.SignUpVerifyEmailPostRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

            signUpVerifyEmailPostResponse <- gatewayClient.signUpVerifyEmailPost[smithy.InternalServerError](
              signUpVerifyEmailPostRequest
            )

            _ = signUpVerifyEmailPostResponse.code shouldBe StatusCode.Ok
            _ = signUpVerifyEmailPostResponse.body.value.onboardStage shouldBe smithy.OnboardStage.EmailVerified

            authedUserRefresh <- jwtService.verifyRefreshToken(
              RefreshToken.assume(signUpVerifyEmailPostResponse.body.value.refreshToken)
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe empty
            _ = userTokenRowsAll shouldBe List(
              UserTokenRow(
                tokenID = authedUserRefresh.tokenID,
                userID = userDetailsRow.userID,
                tokenType = TokenType.RefreshToken,
                createdAt = userTokenRowsAll.head.createdAt,
                expiresAt = userTokenRowsAll.head.expiresAt,
              )
            )
            _ = authedUserRefresh.tokenID shouldNot equal(userTokenRowRefreshToken.tokenID)
          } yield ()
      }

      "successfully create the user with the correct passcode on the last allowed attempt, deleting the wrong-try counter" in withContext {
        context =>
          import context.*

          for {
            otpTimeLeftSeconds = 290L
            instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            email              = arbitrarySample[Email]
            userIDEmail        = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            userOtpRow         = arbitrarySample[UserOtpRow].copy(
              userID = userIDEmail,
              otpType = OtpType.EmailVerification,
              data = Some(UserOtpData.EmailVerification(email)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpTimeLeftSeconds)),
            )
            otpVerifyAttemptsMaxRetries                    = 5
            userActionAttemptRowEmailVerificationVerifyOTP = arbitrarySample[UserActionAttemptRow].copy(
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
              attempts = Attempts.assume(otpVerifyAttemptsMaxRetries),
            )

            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowEmailVerificationVerifyOTP)
            )

            signUpVerifyEmailPostRequest = smithy.SignUpVerifyEmailPostRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

            signUpVerifyEmailPostResponse <- gatewayClient.signUpVerifyEmailPost[smithy.InternalServerError](
              signUpVerifyEmailPostRequest
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = signUpVerifyEmailPostResponse.code shouldBe StatusCode.Ok
            _ = userDetailsRowsAll.map(userDetailsRow => (userDetailsRow.email, userDetailsRow.onboardStage)) shouldBe
              List((email, OnboardStage.EmailVerified))
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe empty
          } yield ()
      }

      "successfully create the user with a correct passcode that has 30 seconds or less left" in withContext {
        context =>
          import context.*

          for {
            otpTimeLeftSeconds = 20L
            instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            email              = arbitrarySample[Email]
            userIDEmail        = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            userOtpRow         = arbitrarySample[UserOtpRow].copy(
              userID = userIDEmail,
              otpType = OtpType.EmailVerification,
              data = Some(UserOtpData.EmailVerification(email)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpTimeLeftSeconds)),
            )

            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

            signUpVerifyEmailPostRequest = smithy.SignUpVerifyEmailPostRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

            signUpVerifyEmailPostResponse <- gatewayClient.signUpVerifyEmailPost[smithy.InternalServerError](
              signUpVerifyEmailPostRequest
            )

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)

            _ = signUpVerifyEmailPostResponse.code shouldBe StatusCode.Ok
            _ = userDetailsRowsAll.map(userDetailsRow => (userDetailsRow.email, userDetailsRow.onboardStage)) shouldBe
              List((email, OnboardStage.EmailVerified))
            _ = userOtpRowsAll shouldBe empty
          } yield ()
      }

      "fail with a BadRequest when the passcode is wrong, counting the try and keeping the passcode" in withContext {
        context =>
          import context.*

          for {
            otpTimeLeftSeconds = 290L
            instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            email              = arbitrarySample[Email]
            userIDEmail        = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            userOtpRow         = arbitrarySample[UserOtpRow].copy(
              userID = userIDEmail,
              otp = Otp.assume("ABC123"),
              otpType = OtpType.EmailVerification,
              data = Some(UserOtpData.EmailVerification(email)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpTimeLeftSeconds)),
            )
            otpWrong = Otp.assume("XYZ789")

            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

            signUpVerifyEmailPostRequest = smithy.SignUpVerifyEmailPostRequest(
              otpID = userOtpRow.otpID.value,
              otp = otpWrong.value,
            )

            signUpVerifyEmailPostResponse <- gatewayClient.signUpVerifyEmailPost[smithy.BadRequest](
              signUpVerifyEmailPostRequest
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = signUpVerifyEmailPostResponse.code shouldBe StatusCode.BadRequest
            _ = signUpVerifyEmailPostResponse.body.left.value shouldBe smithy.BadRequest()
            _ = userDetailsRowsAll shouldBe empty
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
              attempts = Attempts.assume(2),
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userActionAttemptRowsAll.head.createdAt.value),
            )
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
            otpType = OtpType.EmailVerification,
            data = Some(UserOtpData.EmailVerification(email)),
            expiresAt = ExpiresAt(instantNow.minusSeconds(1)),
          )

          _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

          signUpVerifyEmailPostRequest = smithy.SignUpVerifyEmailPostRequest(
            otpID = userOtpRow.otpID.value,
            otp = userOtpRow.otp.value,
          )

          signUpVerifyEmailPostResponse <- gatewayClient.signUpVerifyEmailPost[smithy.BadRequest](
            signUpVerifyEmailPostRequest
          )

          userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )

          _ = signUpVerifyEmailPostResponse.code shouldBe StatusCode.BadRequest
          _ = signUpVerifyEmailPostResponse.body.left.value shouldBe smithy.BadRequest()
          _ = userDetailsRowsAll shouldBe empty
          _ = userOtpRowsAll shouldBe empty
          _ = userActionAttemptRowsAll.map(userActionAttemptRow =>
            (userActionAttemptRow.actionAttemptType, userActionAttemptRow.attempts)
          ) shouldBe List((ActionAttemptType.EmailVerificationVerifyOTP, Attempts.assume(2)))
        } yield ()
      }

      "fail with a BadRequest and delete the passcode when the tries are over the limit, even with the correct passcode" in withContext {
        context =>
          import context.*

          for {
            otpTimeLeftSeconds = 290L
            instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            email              = arbitrarySample[Email]
            userIDEmail        = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            userOtpRow         = arbitrarySample[UserOtpRow].copy(
              userID = userIDEmail,
              otpType = OtpType.EmailVerification,
              data = Some(UserOtpData.EmailVerification(email)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpTimeLeftSeconds)),
            )
            otpVerifyAttemptsMaxRetries                    = 5
            userActionAttemptRowEmailVerificationVerifyOTP = arbitrarySample[UserActionAttemptRow].copy(
              userID = userIDEmail,
              actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
              attempts = Attempts.assume(otpVerifyAttemptsMaxRetries + 1),
            )

            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowEmailVerificationVerifyOTP)
            )

            signUpVerifyEmailPostRequest = smithy.SignUpVerifyEmailPostRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

            signUpVerifyEmailPostResponse <- gatewayClient.signUpVerifyEmailPost[smithy.BadRequest](
              signUpVerifyEmailPostRequest
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = signUpVerifyEmailPostResponse.code shouldBe StatusCode.BadRequest
            _ = signUpVerifyEmailPostResponse.body.left.value shouldBe smithy.BadRequest()
            _ = userDetailsRowsAll shouldBe empty
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe List(
              userActionAttemptRowEmailVerificationVerifyOTP.copy(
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
            signUpVerifyEmailPostRequest = smithy.SignUpVerifyEmailPostRequest(
              otpID = arbitrarySample[OtpID].value,
              otp = arbitrarySample[Otp].value,
            )

            signUpVerifyEmailPostResponse <- gatewayClient.signUpVerifyEmailPost[smithy.BadRequest](
              signUpVerifyEmailPostRequest
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = signUpVerifyEmailPostResponse.code shouldBe StatusCode.BadRequest
            _ = signUpVerifyEmailPostResponse.body.left.value shouldBe smithy.BadRequest()
            _ = userDetailsRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe empty
            _ = userTokenRowsAll shouldBe empty
          } yield ()
      }

      "fail with a BadRequest when the OTP ID belongs to a forgot-password passcode, leaving it untouched and counting nothing" in withContext {
        context =>
          import context.*

          for {
            otpTimeLeftSeconds       = 290L
            instantNow               = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            userOtpRowForgotPassword = arbitrarySample[UserOtpRow].copy(
              otpType = OtpType.ForgotPassword,
              data = None,
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpTimeLeftSeconds)),
            )

            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRowForgotPassword))

            signUpVerifyEmailPostRequest = smithy.SignUpVerifyEmailPostRequest(
              otpID = userOtpRowForgotPassword.otpID.value,
              otp = userOtpRowForgotPassword.otp.value,
            )

            signUpVerifyEmailPostResponse <- gatewayClient.signUpVerifyEmailPost[smithy.BadRequest](
              signUpVerifyEmailPostRequest
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = signUpVerifyEmailPostResponse.code shouldBe StatusCode.BadRequest
            _ = signUpVerifyEmailPostResponse.body.left.value shouldBe smithy.BadRequest()
            _ = userDetailsRowsAll shouldBe empty
            _ = userOtpRowsAll shouldBe List(userOtpRowForgotPassword)
            _ = userActionAttemptRowsAll shouldBe empty
          } yield ()
      }

      "fail with a BadRequest, as for a wrong passcode, when the passcode is correct but the email belongs to a user who has set a password, keeping the passcode and changing no user" in withContext {
        context =>
          import context.*

          for {
            otpTimeLeftSeconds = 290L
            instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            email              = arbitrarySample[Email]
            userIDEmail        = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            onboardStage <- Random.shuffle(OnboardStage.values.toList diff OnboardStage.signUpEmailStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(email = email, onboardStage = onboardStage)
            userOtpRow     = arbitrarySample[UserOtpRow].copy(
              userID = userIDEmail,
              otpType = OtpType.EmailVerification,
              data = Some(UserOtpData.EmailVerification(email)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpTimeLeftSeconds)),
            )
            userTokenRowRefreshToken = arbitrarySample[UserTokenRow].copy(
              userID = userDetailsRow.userID,
              tokenType = TokenType.RefreshToken,
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRowRefreshToken))

            signUpVerifyEmailPostRequest = smithy.SignUpVerifyEmailPostRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

            signUpVerifyEmailPostResponse <- gatewayClient.signUpVerifyEmailPost[smithy.BadRequest](
              signUpVerifyEmailPostRequest
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = signUpVerifyEmailPostResponse.code shouldBe StatusCode.BadRequest
            _ = signUpVerifyEmailPostResponse.body.left.value shouldBe smithy.BadRequest()
            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll.map(userActionAttemptRow =>
              (userActionAttemptRow.actionAttemptType, userActionAttemptRow.attempts)
            ) shouldBe List((ActionAttemptType.EmailVerificationVerifyOTP, Attempts.assume(2)))
            _ = userTokenRowsAll shouldBe List(userTokenRowRefreshToken)
          } yield ()
      }

      "fail with a BadRequest, as for a wrong passcode, when the passcode is correct but the email belongs to an archived user, keeping the passcode and creating no user" in withContext {
        context =>
          import context.*

          for {
            otpTimeLeftSeconds     = 290L
            instantNow             = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            email                  = arbitrarySample[Email]
            userIDEmail            = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            userDetailsRowArchived = arbitrarySample[UserDetailsRow].copy(email = email, isArchived = true)
            userOtpRow             = arbitrarySample[UserOtpRow].copy(
              userID = userIDEmail,
              otpType = OtpType.EmailVerification,
              data = Some(UserOtpData.EmailVerification(email)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpTimeLeftSeconds)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowArchived))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

            signUpVerifyEmailPostRequest = smithy.SignUpVerifyEmailPostRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

            signUpVerifyEmailPostResponse <- gatewayClient.signUpVerifyEmailPost[smithy.BadRequest](
              signUpVerifyEmailPostRequest
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = signUpVerifyEmailPostResponse.code shouldBe StatusCode.BadRequest
            _ = signUpVerifyEmailPostResponse.body.left.value shouldBe smithy.BadRequest()
            _ = userDetailsRowsAll shouldBe List(userDetailsRowArchived)
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll.map(userActionAttemptRow =>
              (userActionAttemptRow.actionAttemptType, userActionAttemptRow.attempts)
            ) shouldBe List((ActionAttemptType.EmailVerificationVerifyOTP, Attempts.assume(2)))
            _ = userTokenRowsAll shouldBe empty
          } yield ()
      }

      "fail with a BadRequest for at most one of two parallel verifies of a new email's passcode, creating exactly one user" in withContext {
        context =>
          import context.*

          for {
            otpTimeLeftSeconds = 290L
            instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            email              = arbitrarySample[Email]
            userIDEmail        = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
            userOtpRow         = arbitrarySample[UserOtpRow].copy(
              userID = userIDEmail,
              otpType = OtpType.EmailVerification,
              data = Some(UserOtpData.EmailVerification(email)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpTimeLeftSeconds)),
            )

            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

            signUpVerifyEmailPostRequest = smithy.SignUpVerifyEmailPostRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

            signUpVerifyEmailPostResponses <- ZIO.collectAllPar(
              List(
                gatewayClient.signUpVerifyEmailPost[smithy.BadRequest](signUpVerifyEmailPostRequest),
                gatewayClient.signUpVerifyEmailPost[smithy.BadRequest](signUpVerifyEmailPostRequest),
              )
            )

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)

            _ = signUpVerifyEmailPostResponses.map(_.code) should contain(StatusCode.Ok)
            _ = signUpVerifyEmailPostResponses.map(_.code).toSet subsetOf Set(
              StatusCode.Ok,
              StatusCode.BadRequest,
            ) shouldBe true
            _ = signUpVerifyEmailPostResponses.flatMap(_.body.left.toOption).toSet subsetOf Set(
              smithy.BadRequest()
            ) shouldBe true
            _ = userDetailsRowsAll.map(userDetailsRow => (userDetailsRow.email, userDetailsRow.onboardStage)) shouldBe
              List((email, OnboardStage.EmailVerified))
            _ = userOtpRowsAll shouldBe empty
          } yield ()
      }

      "fail with a ValidationError when the OTP is invalid, counting nothing" in withContext { context =>
        import context.*

        for {
          signUpVerifyEmailPostRequest = arbitrarySample[smithy.SignUpVerifyEmailPostRequest]
            .copy(otp = "invalidotp")

          signUpVerifyEmailPostResponse <- gatewayClient.signUpVerifyEmailPost[smithy.ValidationError](
            signUpVerifyEmailPostRequest
          )

          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )
          userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

          _ = signUpVerifyEmailPostResponse.code shouldBe StatusCode.BadRequest
          _ = signUpVerifyEmailPostResponse.body.left.value shouldBe smithy.ValidationError(invalidFields =
            List(smithy.InvalidField(path = "/otp"))
          )
          _ = userActionAttemptRowsAll shouldBe empty
          _ = userTokenRowsAll shouldBe empty
        } yield ()
      }
    }
  }
}
