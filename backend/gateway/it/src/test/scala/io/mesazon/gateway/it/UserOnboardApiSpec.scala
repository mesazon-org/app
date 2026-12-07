package io.mesazon.gateway.it

import com.dimafeng.testcontainers.DockerComposeContainer
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.it.client.GatewayClient
import io.mesazon.gateway.it.client.GatewayClient.given
import io.mesazon.gateway.it.harness.GatewayAcceptanceTest
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.smithy
import io.mesazon.gateway.utils.{RepositoryArbitraries, SmithyArbitraries, UserOnboardSmithyArbitraries}
import io.mesazon.testkit.base.IronRefinedTypeTransformer
import org.scalacheck.Gen
import org.scalatest.DoNotDiscover
import sttp.model.*
import zio.*

import java.time.Instant
import java.time.temporal.ChronoUnit

@DoNotDiscover
class UserOnboardApiSpec(dockerComposeContainer: => DockerComposeContainer)
    extends GatewayAcceptanceTest(dockerComposeContainer),
      SmithyArbitraries,
      UserOnboardSmithyArbitraries,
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
        )
        _ <- mailHogClient.clearInbox()
      } yield ()
    }
  }

  "User Onboard API" when {
    "POST /onboard/password" should {
      "successfully store the hashed password, move the user to PasswordProvided and send a welcome email" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.onboardPasswordStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage, phoneNumber = None, fullName = None)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

            onboardPasswordPostRequest = arbitrarySample[smithy.OnboardPasswordPostRequest]
              .copy(password = "ValidPassword123!")

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardPasswordPostResponse <- gatewayClient.onboardPasswordPost[smithy.InternalServerError](
              onboardPasswordPostRequest,
              Some(accessJwt.accessToken),
            )

            _ = onboardPasswordPostResponse.code shouldBe StatusCode.Ok
            _ = onboardPasswordPostResponse.body.value shouldBe smithy.OnboardPasswordPostResponse(
              smithy.OnboardStage.PasswordProvided
            )

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 1

            userDetailsRowsAll     <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userCredentialsRowsAll <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)

            _ = userDetailsRowsAll should have size 1
            _ = userDetailsRowsAll.head shouldBe userDetailsRow.copy(
              onboardStage = OnboardStage.PasswordProvided,
              updatedAt = userDetailsRowsAll.head.updatedAt,
            )
            _ = userCredentialsRowsAll should have size 1
            _ = userCredentialsRowsAll.head shouldBe UserCredentialsRow(
              userID = userDetailsRow.userID,
              passwordHash = userCredentialsRowsAll.head.passwordHash,
              createdAt = userCredentialsRowsAll.head.createdAt,
              updatedAt = userCredentialsRowsAll.head.updatedAt,
            )

            isPasswordVerified <- passwordService.verifyPassword(
              Password.assume(onboardPasswordPostRequest.password),
              userCredentialsRowsAll.head.passwordHash,
            )

            _ = isPasswordVerified shouldBe true
          } yield ()
      }

      "fail with BadRequest ValidationError when request is invalid" in withContext { context =>
        import context.*

        for {
          userID = arbitrarySample[UserID]

          accessJwt <- jwtService.generateAccessToken(userID)

          onboardPasswordPostRequest = arbitrarySample[smithy.OnboardPasswordPostRequest]
            .copy(password = "short!")

          onboardPasswordPostResponse <- gatewayClient.onboardPasswordPost[smithy.ValidationError](
            onboardPasswordPostRequest,
            Some(accessJwt.accessToken),
          )

          _ = onboardPasswordPostResponse.code shouldBe StatusCode.BadRequest
          _ = onboardPasswordPostResponse.body.left.value shouldBe smithy.ValidationError(invalidFields =
            List(smithy.InvalidField(path = "/password"))
          )

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 0

          userCredentialsRowsAll <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)

          _ = userCredentialsRowsAll shouldBe empty
        } yield ()
      }
    }

    "POST /onboard/details" should {
      "successfully save the name and text a new passcode holding the phone number given on a first submission, leaving the number off the user and resetting the verify attempts counter" in withContext {
        context =>
          import context.*

          for {
            instantNow                                  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpPhoneNumberOnboardExpiresAtOffsetSeconds = 300L
            otpPhoneNumberOnboardResendAtOffsetSeconds  = 30L
            phoneNumber                                 = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = OnboardStage.PasswordProvided, fullName = None, phoneNumber = None)
            userActionAttemptRowPhoneNumberOnboardVerifyOTP = arbitrarySample[UserActionAttemptRow]
              .copy(
                userID = userDetailsRow.userID,
                actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
              )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowPhoneNumberOnboardVerifyOTP)
            )

            onboardDetailsPostRequest = smithy.OnboardDetailsPostRequest(
              fullName = "Full Name",
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumber.phoneNationalNumber.value,
                phoneCountryCode = phoneNumber.phoneCountryCode.value,
              ),
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardDetailsPostResponse <- gatewayClient.onboardDetailsPost[smithy.InternalServerError](
              onboardDetailsPostRequest,
              Some(accessJwt.accessToken),
            )

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = onboardDetailsPostResponse.code shouldBe StatusCode.Ok
            _ = onboardDetailsPostResponse.body.value shouldBe smithy.OnboardDetailsPostResponse(
              onboardStage = smithy.OnboardStage.PhoneVerification,
              otpID = userOtpRowsAll.head.otpID.value,
              otpExpiresInSeconds = otpPhoneNumberOnboardExpiresAtOffsetSeconds,
              otpResendInSeconds = otpPhoneNumberOnboardResendAtOffsetSeconds,
            )
            _ = userDetailsRowsAll should have size 1
            _ = userDetailsRowsAll.head shouldBe userDetailsRow.copy(
              fullName = Some(FullName.assume("Full Name")),
              onboardStage = OnboardStage.PhoneVerification,
              updatedAt = userDetailsRowsAll.head.updatedAt,
            )
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head shouldBe UserOtpRow(
              otpID = userOtpRowsAll.head.otpID,
              userID = userDetailsRow.userID,
              otp = userOtpRowsAll.head.otp,
              otpType = OtpType.PhoneNumberOnboard,
              data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
              createdAt = userOtpRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userOtpRowsAll.head.createdAt.value),
              expiresAt = userOtpRowsAll.head.expiresAt,
            )
            _ = userOtpRowsAll.head.createdAt.value.isAfter(instantNow.minusSeconds(60)) shouldBe true
            _ = ChronoUnit.SECONDS.between(
              userOtpRowsAll.head.createdAt.value,
              userOtpRowsAll.head.expiresAt.value,
            ) shouldBe (otpPhoneNumberOnboardExpiresAtOffsetSeconds +- 1L)
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
              attempts = Attempts.assume(2), // stored one ahead: the next request's number
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userActionAttemptRowsAll.head.createdAt.value),
            )
            _ = userActionAttemptRowsAll.head.createdAt.value.isAfter(instantNow.minusSeconds(60)) shouldBe true
          } yield ()
      }

      "successfully text a new passcode for a different number and name once the resend timer has run out, replacing the passcode and the name and resetting the verify attempts counter" in withContext {
        context =>
          import context.*

          for {
            instantNow                                  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpPhoneNumberOnboardExpiresAtOffsetSeconds = 300L
            otpPhoneNumberOnboardResendAtOffsetSeconds  = 30L
            phoneNumberPending                          = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            phoneNumber = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("96123456"),
              PhoneNumberE164.assume("+35796123456"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              onboardStage = OnboardStage.PhoneVerification,
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = None,
            )
            createdAtPending = instantNow.minusSeconds(otpPhoneNumberOnboardResendAtOffsetSeconds + 1)
            userOtpRow       = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberOnboard,
              data = Some(UserOtpData.PhoneNumberOnboard(phoneNumberPending)),
              createdAt = CreatedAt(createdAtPending),
              updatedAt = UpdatedAt(createdAtPending),
              expiresAt = ExpiresAt(createdAtPending.plusSeconds(otpPhoneNumberOnboardExpiresAtOffsetSeconds)),
            )
            userActionAttemptRowPhoneNumberOnboardVerifyOTP = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
              attempts = Attempts.assume(3),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowPhoneNumberOnboardVerifyOTP)
            )

            onboardDetailsPostRequest = smithy.OnboardDetailsPostRequest(
              fullName = "Full Name Updated",
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumber.phoneNationalNumber.value,
                phoneCountryCode = phoneNumber.phoneCountryCode.value,
              ),
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardDetailsPostResponse <- gatewayClient.onboardDetailsPost[smithy.InternalServerError](
              onboardDetailsPostRequest,
              Some(accessJwt.accessToken),
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = onboardDetailsPostResponse.code shouldBe StatusCode.Ok
            _ = onboardDetailsPostResponse.body.value shouldBe smithy.OnboardDetailsPostResponse(
              onboardStage = smithy.OnboardStage.PhoneVerification,
              otpID = userOtpRowsAll.head.otpID.value,
              otpExpiresInSeconds = otpPhoneNumberOnboardExpiresAtOffsetSeconds,
              otpResendInSeconds = otpPhoneNumberOnboardResendAtOffsetSeconds,
            )
            _ = userDetailsRowsAll should have size 1
            _ = userDetailsRowsAll.head shouldBe userDetailsRow.copy(
              fullName = Some(FullName.assume("Full Name Updated")),
              updatedAt = userDetailsRowsAll.head.updatedAt,
            )
            _ = userDetailsRowsAll.head.fullName shouldNot equal(userDetailsRow.fullName)
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head shouldBe UserOtpRow(
              otpID = userOtpRowsAll.head.otpID,
              userID = userDetailsRow.userID,
              otp = userOtpRowsAll.head.otp,
              otpType = OtpType.PhoneNumberOnboard,
              data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
              createdAt = userOtpRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userOtpRowsAll.head.createdAt.value),
              expiresAt = userOtpRowsAll.head.expiresAt,
            )
            _ = userOtpRowsAll.head.otpID shouldNot equal(userOtpRow.otpID)
            _ = userOtpRowsAll.head.createdAt shouldNot equal(userOtpRow.createdAt)
            _ = userOtpRowsAll.head.data shouldNot equal(userOtpRow.data)
            _ = ChronoUnit.SECONDS.between(
              userOtpRowsAll.head.createdAt.value,
              userOtpRowsAll.head.expiresAt.value,
            ) shouldBe (otpPhoneNumberOnboardExpiresAtOffsetSeconds +- 1L)
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
              attempts = Attempts.assume(2), // stored one ahead: the next request's number
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userActionAttemptRowsAll.head.createdAt.value),
            )
            _ = userActionAttemptRowsAll.head.createdAt.value.isAfter(instantNow.minusSeconds(60)) shouldBe true
          } yield ()
      }

      "successfully text a new passcode for a different number and name before the resend timer runs out when the waiting passcode is nearly expired, replacing it" in withContext {
        context =>
          import context.*

          for {
            instantNow                                  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpPhoneNumberOnboardExpiresAtOffsetSeconds = 300L
            otpPhoneNumberOnboardResendAtOffsetSeconds  = 30L
            otpResendElapsedSeconds                     = 10L
            otpExpiresInSecondsNearlyExpired            = 20L
            phoneNumberPending                          = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            phoneNumber = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("96123456"),
              PhoneNumberE164.assume("+35796123456"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              onboardStage = OnboardStage.PhoneVerification,
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = None,
            )
            createdAtPending = instantNow.minusSeconds(otpResendElapsedSeconds)
            userOtpRow       = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberOnboard,
              data = Some(UserOtpData.PhoneNumberOnboard(phoneNumberPending)),
              createdAt = CreatedAt(createdAtPending),
              updatedAt = UpdatedAt(createdAtPending),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpExpiresInSecondsNearlyExpired)),
            )
            userActionAttemptRowPhoneNumberOnboardVerifyOTP = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
              attempts = Attempts.assume(3),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowPhoneNumberOnboardVerifyOTP)
            )

            onboardDetailsPostRequest = smithy.OnboardDetailsPostRequest(
              fullName = "Full Name Updated",
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumber.phoneNationalNumber.value,
                phoneCountryCode = phoneNumber.phoneCountryCode.value,
              ),
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardDetailsPostResponse <- gatewayClient.onboardDetailsPost[smithy.InternalServerError](
              onboardDetailsPostRequest,
              Some(accessJwt.accessToken),
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = onboardDetailsPostResponse.code shouldBe StatusCode.Ok
            _ = onboardDetailsPostResponse.body.value shouldBe smithy.OnboardDetailsPostResponse(
              onboardStage = smithy.OnboardStage.PhoneVerification,
              otpID = userOtpRowsAll.head.otpID.value,
              otpExpiresInSeconds = otpPhoneNumberOnboardExpiresAtOffsetSeconds,
              otpResendInSeconds = otpPhoneNumberOnboardResendAtOffsetSeconds,
            )
            _ = userDetailsRowsAll should have size 1
            _ = userDetailsRowsAll.head shouldBe userDetailsRow.copy(
              fullName = Some(FullName.assume("Full Name Updated")),
              updatedAt = userDetailsRowsAll.head.updatedAt,
            )
            _ = userDetailsRowsAll.head.fullName shouldNot equal(userDetailsRow.fullName)
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head shouldBe UserOtpRow(
              otpID = userOtpRowsAll.head.otpID,
              userID = userDetailsRow.userID,
              otp = userOtpRowsAll.head.otp,
              otpType = OtpType.PhoneNumberOnboard,
              data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
              createdAt = userOtpRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userOtpRowsAll.head.createdAt.value),
              expiresAt = userOtpRowsAll.head.expiresAt,
            )
            _ = userOtpRowsAll.head.otpID shouldNot equal(userOtpRow.otpID)
            _ = userOtpRowsAll.head.createdAt shouldNot equal(userOtpRow.createdAt)
            _ = userOtpRowsAll.head.data shouldNot equal(userOtpRow.data)
            _ = ChronoUnit.SECONDS.between(
              userOtpRowsAll.head.createdAt.value,
              userOtpRowsAll.head.expiresAt.value,
            ) shouldBe (otpPhoneNumberOnboardExpiresAtOffsetSeconds +- 1L)
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
              attempts = Attempts.assume(2), // stored one ahead: the next request's number
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userActionAttemptRowsAll.head.createdAt.value),
            )
            _ = userActionAttemptRowsAll.head.createdAt.value.isAfter(instantNow.minusSeconds(60)) shouldBe true
          } yield ()
      }

      "successfully text a new passcode once the waiting passcode has expired, replacing it" in withContext { context =>
        import context.*

        for {
          instantNow                                  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          otpPhoneNumberOnboardExpiresAtOffsetSeconds = 300L
          otpPhoneNumberOnboardResendAtOffsetSeconds  = 30L
          phoneNumber                                 = PhoneNumber(
            PhoneRegion.assume("CY"),
            PhoneCountryCode.assume("+357"),
            PhoneNationalNumber.assume("99135215"),
            PhoneNumberE164.assume("+35799135215"),
          )
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(
            onboardStage = OnboardStage.PhoneVerification,
            fullName = Some(FullName.assume("Full Name")),
            phoneNumber = None,
          )
          createdAtPending = instantNow.minusSeconds(otpPhoneNumberOnboardExpiresAtOffsetSeconds + 15)
          userOtpRow       = arbitrarySample[UserOtpRow].copy(
            userID = userDetailsRow.userID,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            createdAt = CreatedAt(createdAtPending),
            updatedAt = UpdatedAt(createdAtPending),
            expiresAt = ExpiresAt(createdAtPending.plusSeconds(otpPhoneNumberOnboardExpiresAtOffsetSeconds)),
          )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

          onboardDetailsPostRequest = smithy.OnboardDetailsPostRequest(
            fullName = "Full Name",
            phoneNumber = smithy.PhoneNumberRequest(
              phoneNationalNumber = phoneNumber.phoneNationalNumber.value,
              phoneCountryCode = phoneNumber.phoneCountryCode.value,
            ),
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          onboardDetailsPostResponse <- gatewayClient.onboardDetailsPost[smithy.InternalServerError](
            onboardDetailsPostRequest,
            Some(accessJwt.accessToken),
          )

          userOtpRowsAll <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)

          _ = onboardDetailsPostResponse.code shouldBe StatusCode.Ok
          _ = onboardDetailsPostResponse.body.value shouldBe smithy.OnboardDetailsPostResponse(
            onboardStage = smithy.OnboardStage.PhoneVerification,
            otpID = userOtpRowsAll.head.otpID.value,
            otpExpiresInSeconds = otpPhoneNumberOnboardExpiresAtOffsetSeconds,
            otpResendInSeconds = otpPhoneNumberOnboardResendAtOffsetSeconds,
          )
          _ = userOtpRowsAll should have size 1
          _ = userOtpRowsAll.head shouldBe UserOtpRow(
            otpID = userOtpRowsAll.head.otpID,
            userID = userDetailsRow.userID,
            otp = userOtpRowsAll.head.otp,
            otpType = OtpType.PhoneNumberOnboard,
            data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
            createdAt = userOtpRowsAll.head.createdAt,
            updatedAt = UpdatedAt(userOtpRowsAll.head.createdAt.value),
            expiresAt = userOtpRowsAll.head.expiresAt,
          )
          _ = userOtpRowsAll.head.otpID shouldNot equal(userOtpRow.otpID)
          _ = userOtpRowsAll.head.expiresAt.value.isAfter(userOtpRow.expiresAt.value) shouldBe true
        } yield ()
      }

      "successfully text a new passcode at once at PhoneVerification when no passcode is waiting" in withContext {
        context =>
          import context.*

          for {
            otpPhoneNumberOnboardExpiresAtOffsetSeconds = 300L
            otpPhoneNumberOnboardResendAtOffsetSeconds  = 30L
            phoneNumber                                 = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              onboardStage = OnboardStage.PhoneVerification,
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = None,
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

            onboardDetailsPostRequest = smithy.OnboardDetailsPostRequest(
              fullName = "Full Name",
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumber.phoneNationalNumber.value,
                phoneCountryCode = phoneNumber.phoneCountryCode.value,
              ),
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardDetailsPostResponse <- gatewayClient.onboardDetailsPost[smithy.InternalServerError](
              onboardDetailsPostRequest,
              Some(accessJwt.accessToken),
            )

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)

            _ = onboardDetailsPostResponse.code shouldBe StatusCode.Ok
            _ = onboardDetailsPostResponse.body.value shouldBe smithy.OnboardDetailsPostResponse(
              onboardStage = smithy.OnboardStage.PhoneVerification,
              otpID = userOtpRowsAll.head.otpID.value,
              otpExpiresInSeconds = otpPhoneNumberOnboardExpiresAtOffsetSeconds,
              otpResendInSeconds = otpPhoneNumberOnboardResendAtOffsetSeconds,
            )
            _ = userDetailsRowsAll should have size 1
            _ = userDetailsRowsAll.head shouldBe userDetailsRow.copy(updatedAt = userDetailsRowsAll.head.updatedAt)
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head shouldBe UserOtpRow(
              otpID = userOtpRowsAll.head.otpID,
              userID = userDetailsRow.userID,
              otp = userOtpRowsAll.head.otp,
              otpType = OtpType.PhoneNumberOnboard,
              data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
              createdAt = userOtpRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userOtpRowsAll.head.createdAt.value),
              expiresAt = userOtpRowsAll.head.expiresAt,
            )
          } yield ()
      }

      "successfully store the new passcode for a number a different user holds, keeping both users' numbers" in withContext {
        context =>
          import context.*

          for {
            instantNow                                  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpPhoneNumberOnboardExpiresAtOffsetSeconds = 300L
            otpPhoneNumberOnboardResendAtOffsetSeconds  = 30L
            phoneNumberOther                            = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            onboardStage <- Random.shuffle(OnboardStage.onboardDetailsStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              onboardStage = onboardStage,
              fullName = None,
              phoneNumber = None,
            )
            userDetailsRowOther = arbitrarySample[UserDetailsRow].copy(
              onboardStage = OnboardStage.PhoneVerified,
              fullName = Some(FullName.assume("Full Name Other")),
              phoneNumber = Some(phoneNumberOther),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowOther))

            onboardDetailsPostRequest = smithy.OnboardDetailsPostRequest(
              fullName = "Full Name",
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberOther.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberOther.phoneCountryCode.value,
              ),
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardDetailsPostResponse <- gatewayClient.onboardDetailsPost[smithy.InternalServerError](
              onboardDetailsPostRequest,
              Some(accessJwt.accessToken),
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = onboardDetailsPostResponse.code shouldBe StatusCode.Ok
            _ = onboardDetailsPostResponse.body.value shouldBe smithy.OnboardDetailsPostResponse(
              onboardStage = smithy.OnboardStage.PhoneVerification,
              otpID = userOtpRowsAll.head.otpID.value,
              otpExpiresInSeconds = otpPhoneNumberOnboardExpiresAtOffsetSeconds,
              otpResendInSeconds = otpPhoneNumberOnboardResendAtOffsetSeconds,
            )
            _ = userDetailsRowsAll should contain theSameElementsAs List(
              userDetailsRow.copy(
                fullName = Some(FullName.assume("Full Name")),
                onboardStage = OnboardStage.PhoneVerification,
                updatedAt = userDetailsRowsAll.find(_.userID == userDetailsRow.userID).value.updatedAt,
              ),
              userDetailsRowOther,
            )
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head shouldBe UserOtpRow(
              otpID = userOtpRowsAll.head.otpID,
              userID = userDetailsRow.userID,
              otp = userOtpRowsAll.head.otp,
              otpType = OtpType.PhoneNumberOnboard,
              data = Some(UserOtpData.PhoneNumberOnboard(phoneNumberOther)),
              createdAt = userOtpRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userOtpRowsAll.head.createdAt.value),
              expiresAt = userOtpRowsAll.head.expiresAt,
            )
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
              attempts = Attempts.assume(2), // stored one ahead: the next request's number
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userActionAttemptRowsAll.head.createdAt.value),
            )
            _ = userActionAttemptRowsAll.head.createdAt.value.isAfter(instantNow.minusSeconds(60)) shouldBe true
          } yield ()
      }

      "successfully text a new passcode for a number another user is only waiting to verify, keeping that user's passcode" in withContext {
        context =>
          import context.*

          for {
            instantNow  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            phoneNumber = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("96123456"),
              PhoneNumberE164.assume("+35796123456"),
            )
            onboardStage <- Random.shuffle(OnboardStage.onboardDetailsStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              onboardStage = onboardStage,
              fullName = None,
              phoneNumber = None,
            )
            userDetailsRowOther = arbitrarySample[UserDetailsRow].copy(
              onboardStage = OnboardStage.PhoneVerification,
              fullName = Some(FullName.assume("Full Name Other")),
              phoneNumber = None,
            )
            userOtpRowOther = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRowOther.userID,
              otpType = OtpType.PhoneNumberOnboard,
              data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowOther))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRowOther))

            onboardDetailsPostRequest = smithy.OnboardDetailsPostRequest(
              fullName = "Full Name",
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumber.phoneNationalNumber.value,
                phoneCountryCode = phoneNumber.phoneCountryCode.value,
              ),
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardDetailsPostResponse <- gatewayClient.onboardDetailsPost[smithy.InternalServerError](
              onboardDetailsPostRequest,
              Some(accessJwt.accessToken),
            )

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userOtpRow = userOtpRowsAll.find(_.userID == userDetailsRow.userID).value

            _ = onboardDetailsPostResponse.code shouldBe StatusCode.Ok
            _ = onboardDetailsPostResponse.body.value.otpID shouldBe userOtpRow.otpID.value
            _ = userDetailsRowsAll should contain theSameElementsAs List(
              userDetailsRow.copy(
                fullName = Some(FullName.assume("Full Name")),
                onboardStage = OnboardStage.PhoneVerification,
                updatedAt = userDetailsRowsAll.find(_.userID == userDetailsRow.userID).value.updatedAt,
              ),
              userDetailsRowOther,
            )
            _ = userOtpRowsAll should contain theSameElementsAs List(userOtpRowOther, userOtpRow)
            _ = userOtpRow.data shouldBe Some(UserOtpData.PhoneNumberOnboard(phoneNumber))
          } yield ()
      }

      "successfully text a new passcode for the last request allowed within the attempts window of the first counted request" in withContext {
        context =>
          import context.*

          for {
            instantNow  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            phoneNumber = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              onboardStage = OnboardStage.PhoneVerification,
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = None,
            )
            phoneNumberOnboardRequestMaxAttempts = 4 // application.conf phone-number-onboard-request-max-attempts
            userActionAttemptRowPhoneNumberOnboardRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
              attempts = Attempts.assume(
                phoneNumberOnboardRequestMaxAttempts
              ), // stored one ahead: this call is the last allowed
              createdAt = CreatedAt(instantNow.minusSeconds(3600)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(3600)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowPhoneNumberOnboardRequest)
            )

            onboardDetailsPostRequest = smithy.OnboardDetailsPostRequest(
              fullName = "Full Name",
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumber.phoneNationalNumber.value,
                phoneCountryCode = phoneNumber.phoneCountryCode.value,
              ),
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardDetailsPostResponse <- gatewayClient.onboardDetailsPost[smithy.InternalServerError](
              onboardDetailsPostRequest,
              Some(accessJwt.accessToken),
            )

            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = onboardDetailsPostResponse.code shouldBe StatusCode.Ok
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head.data shouldBe Some(UserOtpData.PhoneNumberOnboard(phoneNumber))
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head.actionAttemptType shouldBe ActionAttemptType.PhoneNumberOnboardRequest
            _ = userActionAttemptRowsAll.head.attempts shouldBe Attempts.assume(
              phoneNumberOnboardRequestMaxAttempts + 1
            )
            _ = userActionAttemptRowsAll.head.createdAt shouldBe userActionAttemptRowPhoneNumberOnboardRequest.createdAt
          } yield ()
      }

      "successfully start a new count and text a new passcode once the attempts window since the first counted request has passed" in withContext {
        context =>
          import context.*

          for {
            instantNow  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            phoneNumber = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              onboardStage = OnboardStage.PhoneVerification,
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = None,
            )
            phoneNumberOnboardRequestAttemptsWindowSeconds =
              24L * 3600 // application.conf phone-number-onboard-request-attempts-window
            userActionAttemptRowPhoneNumberOnboardRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
              attempts = Attempts.assume(5),
              createdAt = CreatedAt(instantNow.minusSeconds(phoneNumberOnboardRequestAttemptsWindowSeconds + 3600)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(phoneNumberOnboardRequestAttemptsWindowSeconds + 3600)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowPhoneNumberOnboardRequest)
            )

            onboardDetailsPostRequest = smithy.OnboardDetailsPostRequest(
              fullName = "Full Name",
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumber.phoneNationalNumber.value,
                phoneCountryCode = phoneNumber.phoneCountryCode.value,
              ),
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardDetailsPostResponse <- gatewayClient.onboardDetailsPost[smithy.InternalServerError](
              onboardDetailsPostRequest,
              Some(accessJwt.accessToken),
            )

            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = onboardDetailsPostResponse.code shouldBe StatusCode.Ok
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head.data shouldBe Some(UserOtpData.PhoneNumberOnboard(phoneNumber))
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head.actionAttemptType shouldBe ActionAttemptType.PhoneNumberOnboardRequest
            _ = userActionAttemptRowsAll.head.attempts shouldBe Attempts.assume(2)
            _ = userActionAttemptRowsAll.head.createdAt shouldNot equal(
              userActionAttemptRowPhoneNumberOnboardRequest.createdAt
            )
          } yield ()
      }

      "successfully text a new passcode on a first submission while the phone number change request counter is over its limit, leaving that counter untouched" in withContext {
        context =>
          import context.*

          for {
            instantNow                                  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpPhoneNumberOnboardExpiresAtOffsetSeconds = 300L
            otpPhoneNumberOnboardResendAtOffsetSeconds  = 30L
            phoneNumber                                 = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = OnboardStage.PasswordProvided, fullName = None, phoneNumber = None)
            phoneNumberChangeRequestMaxAttempts = 4 // application.conf phone-number-change-request-max-attempts
            userActionAttemptRowPhoneNumberChangeRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeRequest,
              attempts = Attempts.assume(
                phoneNumberChangeRequestMaxAttempts + 1
              ), // stored one ahead: a phone number change request would be over its limit
              createdAt = CreatedAt(instantNow.minusSeconds(3600)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(3600)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowPhoneNumberChangeRequest)
            )

            onboardDetailsPostRequest = smithy.OnboardDetailsPostRequest(
              fullName = "Full Name",
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumber.phoneNationalNumber.value,
                phoneCountryCode = phoneNumber.phoneCountryCode.value,
              ),
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardDetailsPostResponse <- gatewayClient.onboardDetailsPost[smithy.InternalServerError](
              onboardDetailsPostRequest,
              Some(accessJwt.accessToken),
            )

            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = onboardDetailsPostResponse.code shouldBe StatusCode.Ok
            _ = onboardDetailsPostResponse.body.value shouldBe smithy.OnboardDetailsPostResponse(
              onboardStage = smithy.OnboardStage.PhoneVerification,
              otpID = userOtpRowsAll.head.otpID.value,
              otpExpiresInSeconds = otpPhoneNumberOnboardExpiresAtOffsetSeconds,
              otpResendInSeconds = otpPhoneNumberOnboardResendAtOffsetSeconds,
            )
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head.data shouldBe Some(UserOtpData.PhoneNumberOnboard(phoneNumber))
            _ = userActionAttemptRowsAll should have size 2
            _ = userActionAttemptRowsAll.filter(
              _.actionAttemptType == ActionAttemptType.PhoneNumberChangeRequest
            ) shouldBe List(userActionAttemptRowPhoneNumberChangeRequest)
            _ = userActionAttemptRowsAll
              .filter(_.actionAttemptType == ActionAttemptType.PhoneNumberOnboardRequest)
              .map(_.attempts) shouldBe List(Attempts.assume(2)) // stored one ahead: the next request's number
          } yield ()
      }

      "fail with BadRequest ValidationError when request is invalid, counting nothing" in withContext { context =>
        import context.*

        for {
          userID = arbitrarySample[UserID]

          accessJwt <- jwtService.generateAccessToken(userID)

          onboardDetailsPostRequest = arbitrarySample[smithy.OnboardDetailsPostRequest]
            .copy(phoneNumber =
              smithy.PhoneNumberRequest(phoneNationalNumber = "invalid-phone", phoneCountryCode = "XX")
            )

          onboardDetailsPostResponse <- gatewayClient.onboardDetailsPost[smithy.ValidationError](
            onboardDetailsPostRequest,
            Some(accessJwt.accessToken),
          )

          _ = onboardDetailsPostResponse.code shouldBe StatusCode.BadRequest
          _ = onboardDetailsPostResponse.body.left.value shouldBe smithy.ValidationError(
            invalidFields = List(smithy.InvalidField(path = "/phoneNumber/phoneNationalNumber"))
          )

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 0

          userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )

          _ = userDetailsRowsAll shouldBe empty
          _ = userOtpRowsAll shouldBe empty
          _ = userActionAttemptRowsAll shouldBe empty
        } yield ()
      }

      "fail with a TooManyRequests when submitted again with a different number and name before the resend timer runs out, changing nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow                                  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpPhoneNumberOnboardExpiresAtOffsetSeconds = 300L
            phoneNumberPending                          = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            phoneNumber = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("96123456"),
              PhoneNumberE164.assume("+35796123456"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              onboardStage = OnboardStage.PhoneVerification,
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = None,
            )
            createdAtPending = instantNow.minusSeconds(10)
            userOtpRow       = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberOnboard,
              data = Some(UserOtpData.PhoneNumberOnboard(phoneNumberPending)),
              createdAt = CreatedAt(createdAtPending),
              updatedAt = UpdatedAt(createdAtPending),
              expiresAt = ExpiresAt(createdAtPending.plusSeconds(otpPhoneNumberOnboardExpiresAtOffsetSeconds)),
            )
            userActionAttemptRowPhoneNumberOnboardVerifyOTP = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
              attempts = Attempts.assume(3),
            )
            userActionAttemptRowPhoneNumberOnboardRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
              attempts = Attempts.assume(2),
              createdAt = CreatedAt(createdAtPending),
              updatedAt = UpdatedAt(createdAtPending),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowPhoneNumberOnboardVerifyOTP)
            )
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowPhoneNumberOnboardRequest)
            )

            onboardDetailsPostRequest = smithy.OnboardDetailsPostRequest(
              fullName = "Full Name Updated",
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumber.phoneNationalNumber.value,
                phoneCountryCode = phoneNumber.phoneCountryCode.value,
              ),
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardDetailsPostResponse <- gatewayClient.onboardDetailsPost[smithy.TooManyRequests](
              onboardDetailsPostRequest,
              Some(accessJwt.accessToken),
            )

            _ = onboardDetailsPostResponse.code shouldBe StatusCode.TooManyRequests
            _ = onboardDetailsPostResponse.body.left.value shouldBe smithy.TooManyRequests()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll should contain theSameElementsAs List(
              userActionAttemptRowPhoneNumberOnboardVerifyOTP,
              userActionAttemptRowPhoneNumberOnboardRequest,
            )
          } yield ()
      }

      "fail with a TooManyRequests when submitted again with the same number before the resend timer runs out, changing nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow                                  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpPhoneNumberOnboardExpiresAtOffsetSeconds = 300L
            phoneNumberPending                          = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              onboardStage = OnboardStage.PhoneVerification,
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = None,
            )
            createdAtPending = instantNow.minusSeconds(10)
            userOtpRow       = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberOnboard,
              data = Some(UserOtpData.PhoneNumberOnboard(phoneNumberPending)),
              createdAt = CreatedAt(createdAtPending),
              updatedAt = UpdatedAt(createdAtPending),
              expiresAt = ExpiresAt(createdAtPending.plusSeconds(otpPhoneNumberOnboardExpiresAtOffsetSeconds)),
            )
            userActionAttemptRowPhoneNumberOnboardVerifyOTP = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
              attempts = Attempts.assume(3),
            )
            userActionAttemptRowPhoneNumberOnboardRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
              attempts = Attempts.assume(2),
              createdAt = CreatedAt(createdAtPending),
              updatedAt = UpdatedAt(createdAtPending),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowPhoneNumberOnboardVerifyOTP)
            )
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowPhoneNumberOnboardRequest)
            )

            onboardDetailsPostRequest = smithy.OnboardDetailsPostRequest(
              fullName = "Full Name",
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberPending.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberPending.phoneCountryCode.value,
              ),
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardDetailsPostResponse <- gatewayClient.onboardDetailsPost[smithy.TooManyRequests](
              onboardDetailsPostRequest,
              Some(accessJwt.accessToken),
            )

            _ = onboardDetailsPostResponse.code shouldBe StatusCode.TooManyRequests
            _ = onboardDetailsPostResponse.body.left.value shouldBe smithy.TooManyRequests()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll should contain theSameElementsAs List(
              userActionAttemptRowPhoneNumberOnboardVerifyOTP,
              userActionAttemptRowPhoneNumberOnboardRequest,
            )
          } yield ()
      }

      "fail with a TooManyRequests for a request over the limit within the attempts window of the first counted request, texting and storing nothing and keeping the window" in withContext {
        context =>
          import context.*

          for {
            instantNow  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            phoneNumber = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              onboardStage = OnboardStage.PhoneVerification,
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = None,
            )
            phoneNumberOnboardRequestMaxAttempts = 4 // application.conf phone-number-onboard-request-max-attempts
            userActionAttemptRowPhoneNumberOnboardRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
              attempts = Attempts.assume(
                phoneNumberOnboardRequestMaxAttempts + 1
              ), // stored one ahead: this call is over the limit
              createdAt = CreatedAt(instantNow.minusSeconds(3600)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(3600)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowPhoneNumberOnboardRequest)
            )

            onboardDetailsPostRequest = smithy.OnboardDetailsPostRequest(
              fullName = "Full Name Updated",
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumber.phoneNationalNumber.value,
                phoneCountryCode = phoneNumber.phoneCountryCode.value,
              ),
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardDetailsPostResponse <- gatewayClient.onboardDetailsPost[smithy.TooManyRequests](
              onboardDetailsPostRequest,
              Some(accessJwt.accessToken),
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = onboardDetailsPostResponse.code shouldBe StatusCode.TooManyRequests
            _ = onboardDetailsPostResponse.body.left.value shouldBe smithy.TooManyRequests()
            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head.attempts shouldBe Attempts.assume(
              phoneNumberOnboardRequestMaxAttempts + 2
            )
            _ = userActionAttemptRowsAll.head.createdAt shouldBe userActionAttemptRowPhoneNumberOnboardRequest.createdAt
          } yield ()
      }
    }

    "POST /onboard/verify/phone-number" should {
      "successfully verify the phone number, saving the pending number on the user, moving the user to PhoneVerified and deleting the OTP" in withContext {
        context =>
          import context.*

          for {
            instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)

            onboardStage <- Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).map(_.head)
            phoneNumberPending = arbitrarySample[PhoneNumber]
            userDetailsRow     = arbitrarySample[UserDetailsRow]
              .copy(
                onboardStage = onboardStage,
                fullName = Some(arbitrarySample[FullName]),
                phoneNumber = None,
              )
            userOtpRow = arbitrarySample[UserOtpRow]
              .copy(
                userID = userDetailsRow.userID,
                otpType = OtpType.PhoneNumberOnboard,
                data = Some(UserOtpData.PhoneNumberOnboard(phoneNumberPending)),
                expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
              )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

            onboardVerifyPhoneNumberPostRequest = arbitrarySample[smithy.OnboardVerifyPhoneNumberPostRequest]
              .copy(otpID = userOtpRow.otpID.value, otp = userOtpRow.otp.value)

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardVerifyPhoneNumberPostResponse <- gatewayClient
              .onboardVerifyPhoneNumberPost[smithy.InternalServerError](
                onboardVerifyPhoneNumberPostRequest,
                Some(accessJwt.accessToken),
              )

            _ = onboardVerifyPhoneNumberPostResponse.code shouldBe StatusCode.Ok
            _ = onboardVerifyPhoneNumberPostResponse.body.value shouldBe smithy.OnboardVerifyPhoneNumberPostResponse(
              smithy.OnboardStage.PhoneVerified
            )

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll should have size 1
            _ = userDetailsRowsAll.head shouldBe userDetailsRow.copy(
              phoneNumber = Some(phoneNumberPending),
              onboardStage = OnboardStage.PhoneVerified,
              updatedAt = userDetailsRowsAll.head.updatedAt,
            )
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe empty
          } yield ()
      }

      "successfully verify the phone number on the last allowed attempt, saving the pending number on the user and deleting the OTP and the wrong-attempt counter" in withContext {
        context =>
          import context.*

          for {
            instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)

            onboardStage <- Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).map(_.head)
            phoneNumberPending = arbitrarySample[PhoneNumber]
            userDetailsRow     = arbitrarySample[UserDetailsRow]
              .copy(
                onboardStage = onboardStage,
                fullName = Some(arbitrarySample[FullName]),
                phoneNumber = None,
              )
            userOtpRow = arbitrarySample[UserOtpRow]
              .copy(
                userID = userDetailsRow.userID,
                otpType = OtpType.PhoneNumberOnboard,
                data = Some(UserOtpData.PhoneNumberOnboard(phoneNumberPending)),
                expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
              )
            otpVerifyAttemptsMaxRetries                     = 5 // application.conf otp-verify-attempts-max-retries
            userActionAttemptRowPhoneNumberOnboardVerifyOTP = arbitrarySample[UserActionAttemptRow]
              .copy(
                userID = userDetailsRow.userID,
                actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
                attempts = Attempts.assume(otpVerifyAttemptsMaxRetries), // stored one ahead: this call is attempt max
              )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowPhoneNumberOnboardVerifyOTP)
            )

            onboardVerifyPhoneNumberPostRequest = arbitrarySample[smithy.OnboardVerifyPhoneNumberPostRequest]
              .copy(otpID = userOtpRow.otpID.value, otp = userOtpRow.otp.value)

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardVerifyPhoneNumberPostResponse <- gatewayClient
              .onboardVerifyPhoneNumberPost[smithy.InternalServerError](
                onboardVerifyPhoneNumberPostRequest,
                Some(accessJwt.accessToken),
              )

            _ = onboardVerifyPhoneNumberPostResponse.code shouldBe StatusCode.Ok
            _ = onboardVerifyPhoneNumberPostResponse.body.value shouldBe smithy.OnboardVerifyPhoneNumberPostResponse(
              smithy.OnboardStage.PhoneVerified
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll should have size 1
            _ = userDetailsRowsAll.head shouldBe userDetailsRow.copy(
              phoneNumber = Some(phoneNumberPending),
              onboardStage = OnboardStage.PhoneVerified,
              updatedAt = userDetailsRowsAll.head.updatedAt,
            )
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe empty
          } yield ()
      }

      "fail with BadRequest when the OTP is wrong, counting the attempt and keeping the OTP usable" in withContext {
        context =>
          import context.*

          for {
            instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)

            onboardStage <- Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(
                onboardStage = onboardStage,
                fullName = Some(arbitrarySample[FullName]),
                phoneNumber = None,
              )
            userOtpRow = arbitrarySample[UserOtpRow]
              .copy(
                userID = userDetailsRow.userID,
                otpType = OtpType.PhoneNumberOnboard,
                data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
                expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
              )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

            onboardVerifyPhoneNumberPostRequest = arbitrarySample[smithy.OnboardVerifyPhoneNumberPostRequest]
              .copy(otpID = userOtpRow.otpID.value, otp = "132ABC") // wrong otp

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardVerifyPhoneNumberPostResponse <- gatewayClient.onboardVerifyPhoneNumberPost[smithy.BadRequest](
              onboardVerifyPhoneNumberPostRequest,
              Some(accessJwt.accessToken),
            )

            _ = onboardVerifyPhoneNumberPostResponse.code shouldBe StatusCode.BadRequest
            _ = onboardVerifyPhoneNumberPostResponse.body.left.value shouldBe smithy.BadRequest()

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
              attempts = Attempts.assume(2), // stored one ahead: the next attempt's number
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = userActionAttemptRowsAll.head.updatedAt,
            )
          } yield ()
      }

      "fail with BadRequest ValidationError when the OTP is invalid" in withContext { context =>
        import context.*

        for {
          userID = arbitrarySample[UserID]

          accessJwt <- jwtService.generateAccessToken(userID)

          onboardVerifyPhoneNumberPostRequest = arbitrarySample[smithy.OnboardVerifyPhoneNumberPostRequest]
            .copy(otp = "invalidotp")

          onboardVerifyPhoneNumberPostResponse <- gatewayClient.onboardVerifyPhoneNumberPost[smithy.ValidationError](
            onboardVerifyPhoneNumberPostRequest,
            Some(accessJwt.accessToken),
          )

          _ = onboardVerifyPhoneNumberPostResponse.code shouldBe StatusCode.BadRequest
          _ = onboardVerifyPhoneNumberPostResponse.body.left.value shouldBe smithy.ValidationError(invalidFields =
            List(smithy.InvalidField(path = "/otp"))
          )

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 0

          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )

          _ = userActionAttemptRowsAll shouldBe empty
        } yield ()
      }

      "fail with UnauthorizedOtp and delete the OTP when it is expired, counting the attempt" in withContext {
        context =>
          import context.*

          for {
            instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)

            onboardStage <- Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(
                onboardStage = onboardStage,
                fullName = Some(arbitrarySample[FullName]),
                phoneNumber = None,
              )
            userOtpRow = arbitrarySample[UserOtpRow]
              .copy(
                userID = userDetailsRow.userID,
                otpType = OtpType.PhoneNumberOnboard,
                data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
                expiresAt = ExpiresAt(instantNow.minusSeconds(10)),
              )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

            onboardVerifyPhoneNumberPostRequest = arbitrarySample[smithy.OnboardVerifyPhoneNumberPostRequest]
              .copy(otpID = userOtpRow.otpID.value, otp = userOtpRow.otp.value)

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardVerifyPhoneNumberPostResponse <- gatewayClient
              .onboardVerifyPhoneNumberPost[smithy.UnauthorizedOtp](
                onboardVerifyPhoneNumberPostRequest,
                Some(accessJwt.accessToken),
              )

            _ = onboardVerifyPhoneNumberPostResponse.code shouldBe StatusCode.Unauthorized
            _ = onboardVerifyPhoneNumberPostResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
              attempts = Attempts.assume(2), // stored one ahead: the next attempt's number
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = userActionAttemptRowsAll.head.updatedAt,
            )
          } yield ()
      }

      "fail with UnauthorizedOtp when the OTP ID is not recognized, deleting nothing" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(
              onboardStage = onboardStage,
              fullName = Some(arbitrarySample[FullName]),
              phoneNumber = None,
            )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          onboardVerifyPhoneNumberPostRequest = arbitrarySample[smithy.OnboardVerifyPhoneNumberPostRequest]

          onboardVerifyPhoneNumberPostResponse <- gatewayClient.onboardVerifyPhoneNumberPost[smithy.UnauthorizedOtp](
            onboardVerifyPhoneNumberPostRequest,
            Some(accessJwt.accessToken),
          )

          _ = onboardVerifyPhoneNumberPostResponse.code shouldBe StatusCode.Unauthorized
          _ = onboardVerifyPhoneNumberPostResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 0

          userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
          _ = userOtpRowsAll shouldBe empty
          _ = userActionAttemptRowsAll shouldBe empty
        } yield ()
      }

      "fail with UnauthorizedOtp when the OTP ID belongs to another user, deleting nothing" in withContext { context =>
        import context.*

        for {
          instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)

          onboardStage <- Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(
              onboardStage = onboardStage,
              fullName = Some(arbitrarySample[FullName]),
              phoneNumber = None,
            )
          userIDOther     = arbitrarySample[UserID]
          userOtpRowOther = arbitrarySample[UserOtpRow]
            .copy(
              userID = userIDOther,
              otpType = OtpType.PhoneNumberOnboard,
              data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
              expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
            )

          _ = userIDOther shouldNot equal(userDetailsRow.userID)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRowOther))

          onboardVerifyPhoneNumberPostRequest = arbitrarySample[smithy.OnboardVerifyPhoneNumberPostRequest]
            .copy(otpID = userOtpRowOther.otpID.value, otp = userOtpRowOther.otp.value)

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          onboardVerifyPhoneNumberPostResponse <- gatewayClient.onboardVerifyPhoneNumberPost[smithy.UnauthorizedOtp](
            onboardVerifyPhoneNumberPostRequest,
            Some(accessJwt.accessToken),
          )

          _ = onboardVerifyPhoneNumberPostResponse.code shouldBe StatusCode.Unauthorized
          _ = onboardVerifyPhoneNumberPostResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 0

          userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
          _ = userOtpRowsAll shouldBe List(userOtpRowOther)
          _ = userActionAttemptRowsAll shouldBe empty
        } yield ()
      }

      "fail with UnauthorizedOtp when the OTP ID belongs to a non-phone-number-onboard OTP of the user, deleting nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)

            onboardStage <- Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(
                onboardStage = onboardStage,
                fullName = Some(arbitrarySample[FullName]),
                phoneNumber = None,
              )
            otpTypeOther = arbitrarySample(Gen.oneOf(OtpType.values.toList diff List(OtpType.PhoneNumberOnboard)))
            userOtpRowOtherType = arbitrarySample[UserOtpRow]
              .copy(
                userID = userDetailsRow.userID,
                otpType = otpTypeOther,
                data = Option.when(otpTypeOther == OtpType.PhoneNumberChange)(
                  UserOtpData.PhoneNumberChange(arbitrarySample[PhoneNumber])
                ),
                expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
              )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRowOtherType))

            onboardVerifyPhoneNumberPostRequest = arbitrarySample[smithy.OnboardVerifyPhoneNumberPostRequest]
              .copy(otpID = userOtpRowOtherType.otpID.value, otp = userOtpRowOtherType.otp.value)

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardVerifyPhoneNumberPostResponse <- gatewayClient
              .onboardVerifyPhoneNumberPost[smithy.UnauthorizedOtp](
                onboardVerifyPhoneNumberPostRequest,
                Some(accessJwt.accessToken),
              )

            _ = onboardVerifyPhoneNumberPostResponse.code shouldBe StatusCode.Unauthorized
            _ = onboardVerifyPhoneNumberPostResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRowOtherType)
            _ = userActionAttemptRowsAll shouldBe empty
          } yield ()
      }

      "fail with UnauthorizedOtp and delete the OTP when the verify attempts are over the limit, even with the correct OTP" in withContext {
        context =>
          import context.*

          for {
            instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)

            onboardStage <- Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(
                onboardStage = onboardStage,
                fullName = Some(arbitrarySample[FullName]),
                phoneNumber = None,
              )
            userOtpRow = arbitrarySample[UserOtpRow]
              .copy(
                userID = userDetailsRow.userID,
                otpType = OtpType.PhoneNumberOnboard,
                data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
                expiresAt = ExpiresAt(instantNow.plusSeconds(100)),
              )
            otpVerifyAttemptsMaxRetries                     = 5 // application.conf otp-verify-attempts-max-retries
            userActionAttemptRowPhoneNumberOnboardVerifyOTP = arbitrarySample[UserActionAttemptRow]
              .copy(
                userID = userDetailsRow.userID,
                actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
                attempts =
                  Attempts.assume(otpVerifyAttemptsMaxRetries + 1), // stored one ahead: this call is attempt max + 1
              )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowPhoneNumberOnboardVerifyOTP)
            )

            // The correct OTP must still be rejected without being checked
            onboardVerifyPhoneNumberPostRequest = arbitrarySample[smithy.OnboardVerifyPhoneNumberPostRequest]
              .copy(otpID = userOtpRow.otpID.value, otp = userOtpRow.otp.value)

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardVerifyPhoneNumberPostResponse <- gatewayClient
              .onboardVerifyPhoneNumberPost[smithy.UnauthorizedOtp](
                onboardVerifyPhoneNumberPostRequest,
                Some(accessJwt.accessToken),
              )

            _ = onboardVerifyPhoneNumberPostResponse.code shouldBe StatusCode.Unauthorized
            _ = onboardVerifyPhoneNumberPostResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe userActionAttemptRowPhoneNumberOnboardVerifyOTP.copy(
              attempts = Attempts.assume(otpVerifyAttemptsMaxRetries + 2),
              updatedAt = userActionAttemptRowsAll.head.updatedAt,
            )
          } yield ()
      }

      "fail with a Conflict when the pending phone number belongs to a different user, deleting the OTP, counting the attempt and leaving the user at PhoneVerification without a number" in withContext {
        context =>
          import context.*

          for {
            instantNow       = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            phoneNumberOther = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              onboardStage = OnboardStage.PhoneVerification,
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = None,
            )
            userDetailsRowOther = arbitrarySample[UserDetailsRow].copy(
              onboardStage = OnboardStage.PhoneVerified,
              fullName = Some(FullName.assume("Full Name Other")),
              phoneNumber = Some(phoneNumberOther),
            )
            userOtpRow = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberOnboard,
              data = Some(UserOtpData.PhoneNumberOnboard(phoneNumberOther)),
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowOther))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

            onboardVerifyPhoneNumberPostRequest = smithy.OnboardVerifyPhoneNumberPostRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardVerifyPhoneNumberPostResponse <- gatewayClient.onboardVerifyPhoneNumberPost[smithy.Conflict](
              onboardVerifyPhoneNumberPostRequest,
              Some(accessJwt.accessToken),
            )

            _ = onboardVerifyPhoneNumberPostResponse.code shouldBe StatusCode.Conflict
            _ = onboardVerifyPhoneNumberPostResponse.body.left.value shouldBe smithy.Conflict(message =
              "The phone number given already belongs to a different account"
            )

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll should contain theSameElementsAs List(userDetailsRow, userDetailsRowOther)
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
              attempts = Attempts.assume(2), // stored one ahead: the next attempt's number
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = userActionAttemptRowsAll.head.updatedAt,
            )
          } yield ()
      }

      "fail with a Conflict for one of two users verifying the same pending number at the same time, saving it only on the other" in withContext {
        context =>
          import context.*

          for {
            instantNow         = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            phoneNumberPending = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("96123456"),
              PhoneNumberE164.assume("+35796123456"),
            )
            userDetailsRow1 = arbitrarySample[UserDetailsRow].copy(
              onboardStage = OnboardStage.PhoneVerification,
              fullName = Some(FullName.assume("Full Name One")),
              phoneNumber = None,
            )
            userDetailsRow2 = arbitrarySample[UserDetailsRow].copy(
              onboardStage = OnboardStage.PhoneVerification,
              fullName = Some(FullName.assume("Full Name Two")),
              phoneNumber = None,
            )
            userOtpRow1 = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow1.userID,
              otpType = OtpType.PhoneNumberOnboard,
              data = Some(UserOtpData.PhoneNumberOnboard(phoneNumberPending)),
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )
            userOtpRow2 = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow2.userID,
              otpType = OtpType.PhoneNumberOnboard,
              data = Some(UserOtpData.PhoneNumberOnboard(phoneNumberPending)),
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow1))
            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow2))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow1))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow2))

            onboardVerifyPhoneNumberPostRequest1 = smithy.OnboardVerifyPhoneNumberPostRequest(
              otpID = userOtpRow1.otpID.value,
              otp = userOtpRow1.otp.value,
            )
            onboardVerifyPhoneNumberPostRequest2 = smithy.OnboardVerifyPhoneNumberPostRequest(
              otpID = userOtpRow2.otpID.value,
              otp = userOtpRow2.otp.value,
            )

            accessJwt1 <- jwtService.generateAccessToken(userDetailsRow1.userID)
            accessJwt2 <- jwtService.generateAccessToken(userDetailsRow2.userID)

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.onboardVerifyPhoneNumberPost[smithy.Conflict](
                  onboardVerifyPhoneNumberPostRequest1,
                  Some(accessJwt1.accessToken),
                ),
                gatewayClient.onboardVerifyPhoneNumberPost[smithy.Conflict](
                  onboardVerifyPhoneNumberPostRequest2,
                  Some(accessJwt2.accessToken),
                ),
              )
            )

            _ = responses.map(_.code) should contain theSameElementsAs List(StatusCode.Ok, StatusCode.Conflict)
            _ = responses.flatMap(_.body.left.toOption) shouldBe List(
              smithy.Conflict(message = "The phone number given already belongs to a different account")
            )

            userDetailsRowWinner = if (responses.head.code == StatusCode.Ok) userDetailsRow1 else userDetailsRow2
            userDetailsRowLoser  = if (responses.head.code == StatusCode.Ok) userDetailsRow2 else userDetailsRow1

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll should contain theSameElementsAs List(
              userDetailsRowWinner.copy(
                phoneNumber = Some(phoneNumberPending),
                onboardStage = OnboardStage.PhoneVerified,
                updatedAt = userDetailsRowsAll.find(_.userID == userDetailsRowWinner.userID).value.updatedAt,
              ),
              userDetailsRowLoser,
            )
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userDetailsRowLoser.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
              attempts = Attempts.assume(2), // stored one ahead: the next attempt's number
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = userActionAttemptRowsAll.head.updatedAt,
            )
          } yield ()
      }
    }

    "GET /onboard/verify/phone-number" should {
      "successfully return the waiting OTP's ID, remaining seconds and resend timer without changing it" in withContext {
        context =>
          import context.*

          for {
            instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)

            onboardStage <- Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(
                onboardStage = onboardStage,
                fullName = Some(arbitrarySample[FullName]),
                phoneNumber = None,
              )
            otpPhoneNumberOnboardExpiresAtOffsetSeconds = 300L
            otpPhoneNumberOnboardResendAtOffsetSeconds  = 30L
            createdAt                                   = instantNow.minusSeconds(10)
            userOtpRow                                  = arbitrarySample[UserOtpRow]
              .copy(
                userID = userDetailsRow.userID,
                otpType = OtpType.PhoneNumberOnboard,
                data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
                createdAt = CreatedAt(createdAt),
                updatedAt = UpdatedAt(createdAt),
                expiresAt = ExpiresAt(createdAt.plusSeconds(otpPhoneNumberOnboardExpiresAtOffsetSeconds)),
              )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            onboardVerifyPhoneNumberGetResponse <- gatewayClient
              .onboardVerifyPhoneNumberGet[smithy.InternalServerError](
                Some(accessJwt.accessToken)
              )

            _ = onboardVerifyPhoneNumberGetResponse.code shouldBe StatusCode.Ok
            _ = onboardVerifyPhoneNumberGetResponse.body.value.otpID shouldBe userOtpRow.otpID.value
            _ = onboardVerifyPhoneNumberGetResponse.body.value.otpExpiresInSeconds shouldBe
              (otpPhoneNumberOnboardExpiresAtOffsetSeconds - 10 +- 1)
            _ = onboardVerifyPhoneNumberGetResponse.body.value.otpResendInSeconds shouldBe
              (otpPhoneNumberOnboardResendAtOffsetSeconds - 10 +- 1)

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRow)
          } yield ()
      }

      "fail with UnauthorizedOtp and delete the OTP when it is nearly expired" in withContext { context =>
        import context.*

        for {
          instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)

          onboardStage <- Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(
              onboardStage = onboardStage,
              fullName = Some(arbitrarySample[FullName]),
              phoneNumber = None,
            )
          otpExpiresInSeconds = 10L
          createdAt           = instantNow.minusSeconds(35)
          userOtpRow          = arbitrarySample[UserOtpRow]
            .copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberOnboard,
              data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
              createdAt = CreatedAt(createdAt),
              updatedAt = UpdatedAt(createdAt),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpExpiresInSeconds)),
            )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          onboardVerifyPhoneNumberGetResponse <- gatewayClient
            .onboardVerifyPhoneNumberGet[smithy.UnauthorizedOtp](
              Some(accessJwt.accessToken)
            )

          _ = onboardVerifyPhoneNumberGetResponse.code shouldBe StatusCode.Unauthorized
          _ = onboardVerifyPhoneNumberGetResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

          userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll     <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
          _ = userOtpRowsAll shouldBe empty
        } yield ()
      }

      "fail with UnauthorizedOtp and delete the OTP when it is expired" in withContext { context =>
        import context.*

        for {
          instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)

          onboardStage <- Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(
              onboardStage = onboardStage,
              fullName = Some(arbitrarySample[FullName]),
              phoneNumber = None,
            )
          userOtpRow = arbitrarySample[UserOtpRow]
            .copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberOnboard,
              data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
              expiresAt = ExpiresAt(instantNow),
            )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          onboardVerifyPhoneNumberGetResponse <- gatewayClient.onboardVerifyPhoneNumberGet[smithy.UnauthorizedOtp](
            Some(accessJwt.accessToken)
          )

          _ = onboardVerifyPhoneNumberGetResponse.code shouldBe StatusCode.Unauthorized
          _ = onboardVerifyPhoneNumberGetResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 0

          userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll     <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
          _ = userOtpRowsAll shouldBe empty
        } yield ()
      }

      "fail with UnauthorizedOtp when no OTP is waiting for the user" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.onboardVerifyPhoneNumberStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(
              onboardStage = onboardStage,
              fullName = Some(arbitrarySample[FullName]),
              phoneNumber = None,
            )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          onboardVerifyPhoneNumberGetResponse <- gatewayClient.onboardVerifyPhoneNumberGet[smithy.UnauthorizedOtp](
            Some(accessJwt.accessToken)
          )

          _ = onboardVerifyPhoneNumberGetResponse.code shouldBe StatusCode.Unauthorized
          _ = onboardVerifyPhoneNumberGetResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 0

          userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll     <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
          _ = userOtpRowsAll shouldBe empty
        } yield ()
      }
    }

    "middleware" should {
      "fail with an Unauthorized when the access token is missing on every endpoint" in withContext { context =>
        import context.*

        for {
          onboardPasswordPostRequest = arbitrarySample[smithy.OnboardPasswordPostRequest]
            .copy(password = "ValidPassword123!")
          onboardDetailsPostRequest           = arbitrarySample[smithy.OnboardDetailsPostRequest]
          onboardVerifyPhoneNumberPostRequest = arbitrarySample[smithy.OnboardVerifyPhoneNumberPostRequest]

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.onboardPasswordPost[smithy.Unauthorized](onboardPasswordPostRequest, None),
              gatewayClient.onboardDetailsPost[smithy.Unauthorized](onboardDetailsPostRequest, None),
              gatewayClient.onboardVerifyPhoneNumberPost[smithy.Unauthorized](
                onboardVerifyPhoneNumberPostRequest,
                None,
              ),
              gatewayClient.onboardVerifyPhoneNumberGet[smithy.Unauthorized](None),
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(4)(StatusCode.Unauthorized)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(4)(Some(smithy.Unauthorized()))

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 0

          userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userCredentialsRowsAll   <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)
          userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )

          _ = userDetailsRowsAll shouldBe empty
          _ = userCredentialsRowsAll shouldBe empty
          _ = userOtpRowsAll shouldBe empty
          _ = userActionAttemptRowsAll shouldBe empty
        } yield ()
      }

      "fail with an Unauthorized when the access token is invalid on every endpoint" in withContext { context =>
        import context.*

        for {
          onboardPasswordPostRequest = arbitrarySample[smithy.OnboardPasswordPostRequest]
            .copy(password = "ValidPassword123!")
          onboardDetailsPostRequest           = arbitrarySample[smithy.OnboardDetailsPostRequest]
          onboardVerifyPhoneNumberPostRequest = arbitrarySample[smithy.OnboardVerifyPhoneNumberPostRequest]
          accessTokenInvalid                  = AccessToken("invalidtoken")

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.onboardPasswordPost[smithy.Unauthorized](
                onboardPasswordPostRequest,
                Some(accessTokenInvalid),
              ),
              gatewayClient.onboardDetailsPost[smithy.Unauthorized](
                onboardDetailsPostRequest,
                Some(accessTokenInvalid),
              ),
              gatewayClient.onboardVerifyPhoneNumberPost[smithy.Unauthorized](
                onboardVerifyPhoneNumberPostRequest,
                Some(accessTokenInvalid),
              ),
              gatewayClient.onboardVerifyPhoneNumberGet[smithy.Unauthorized](Some(accessTokenInvalid)),
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(4)(StatusCode.Unauthorized)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(4)(Some(smithy.Unauthorized()))

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 0

          userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userCredentialsRowsAll   <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)
          userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )

          _ = userDetailsRowsAll shouldBe empty
          _ = userCredentialsRowsAll shouldBe empty
          _ = userOtpRowsAll shouldBe empty
          _ = userActionAttemptRowsAll shouldBe empty
        } yield ()
      }

      "fail with a Forbidden when the user is not in an onboard stage the endpoint allows on every endpoint" in withContext {
        context =>
          import context.*

          for {
            instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)

            onboardStageInvalidOnboardPassword <- Random
              .shuffle(OnboardStage.values.toList diff OnboardStage.onboardPasswordStages)
              .map(_.head)
            onboardStageInvalidOnboardDetails <- Random
              .shuffle(OnboardStage.values.toList diff OnboardStage.onboardDetailsStages)
              .map(_.head)
            onboardStageInvalidOnboardVerifyPhoneNumberPost <- Random
              .shuffle(OnboardStage.values.toList diff OnboardStage.onboardVerifyPhoneNumberStages)
              .map(_.head)
            onboardStageInvalidOnboardVerifyPhoneNumberGet <- Random
              .shuffle(OnboardStage.values.toList diff OnboardStage.onboardVerifyPhoneNumberStages)
              .map(_.head)
            userDetailsRowOnboardPassword = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStageInvalidOnboardPassword, phoneNumber = None, fullName = None)
            userDetailsRowOnboardDetails = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStageInvalidOnboardDetails, phoneNumber = None, fullName = None)
            userDetailsRowOnboardVerifyPhoneNumberPost = arbitrarySample[UserDetailsRow]
              .copy(
                onboardStage = onboardStageInvalidOnboardVerifyPhoneNumberPost,
                fullName = Some(arbitrarySample[FullName]),
                phoneNumber = Some(arbitrarySample[PhoneNumber]),
              )
            userDetailsRowOnboardVerifyPhoneNumberGet = arbitrarySample[UserDetailsRow]
              .copy(
                onboardStage = onboardStageInvalidOnboardVerifyPhoneNumberGet,
                fullName = Some(arbitrarySample[FullName]),
                phoneNumber = Some(arbitrarySample[PhoneNumber]),
              )
            userOtpRowOnboardVerifyPhoneNumberPost = arbitrarySample[UserOtpRow]
              .copy(
                userID = userDetailsRowOnboardVerifyPhoneNumberPost.userID,
                otpType = OtpType.PhoneNumberOnboard,
                data = Some(UserOtpData.PhoneNumberOnboard(arbitrarySample[PhoneNumber])),
                expiresAt = ExpiresAt(instantNow.plusSeconds(10)),
              )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowOnboardPassword))
            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowOnboardDetails))
            _ <- postgresClient.executeQuery(
              userManagementQueries.insertUserDetails(userDetailsRowOnboardVerifyPhoneNumberPost)
            )
            _ <- postgresClient.executeQuery(
              userManagementQueries.insertUserDetails(userDetailsRowOnboardVerifyPhoneNumberGet)
            )
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRowOnboardVerifyPhoneNumberPost))

            onboardPasswordPostRequest = arbitrarySample[smithy.OnboardPasswordPostRequest]
              .copy(password = "ValidPassword123!")
            onboardDetailsPostRequest           = arbitrarySample[smithy.OnboardDetailsPostRequest]
            onboardVerifyPhoneNumberPostRequest = arbitrarySample[smithy.OnboardVerifyPhoneNumberPostRequest]
              .copy(
                otpID = userOtpRowOnboardVerifyPhoneNumberPost.otpID.value,
                otp = userOtpRowOnboardVerifyPhoneNumberPost.otp.value,
              )

            accessJwtOnboardPassword <- jwtService.generateAccessToken(userDetailsRowOnboardPassword.userID)
            accessJwtOnboardDetails  <- jwtService.generateAccessToken(userDetailsRowOnboardDetails.userID)
            accessJwtOnboardVerifyPhoneNumberPost <- jwtService.generateAccessToken(
              userDetailsRowOnboardVerifyPhoneNumberPost.userID
            )
            accessJwtOnboardVerifyPhoneNumberGet <- jwtService.generateAccessToken(
              userDetailsRowOnboardVerifyPhoneNumberGet.userID
            )

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.onboardPasswordPost[smithy.Forbidden](
                  onboardPasswordPostRequest,
                  Some(accessJwtOnboardPassword.accessToken),
                ),
                gatewayClient.onboardDetailsPost[smithy.Forbidden](
                  onboardDetailsPostRequest,
                  Some(accessJwtOnboardDetails.accessToken),
                ),
                gatewayClient.onboardVerifyPhoneNumberPost[smithy.Forbidden](
                  onboardVerifyPhoneNumberPostRequest,
                  Some(accessJwtOnboardVerifyPhoneNumberPost.accessToken),
                ),
                gatewayClient.onboardVerifyPhoneNumberGet[smithy.Forbidden](
                  Some(accessJwtOnboardVerifyPhoneNumberGet.accessToken)
                ),
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(4)(StatusCode.Forbidden)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(4)(Some(smithy.Forbidden()))

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0

            userDetailsRowsAll     <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userCredentialsRowsAll <- postgresClient.executeQuery(
              userCredentialsQueries.getAllUserCredentialsTesting
            )
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll.toSet shouldBe Set(
              userDetailsRowOnboardPassword,
              userDetailsRowOnboardDetails,
              userDetailsRowOnboardVerifyPhoneNumberPost,
              userDetailsRowOnboardVerifyPhoneNumberGet,
            )
            _ = userCredentialsRowsAll shouldBe empty
            _ = userOtpRowsAll shouldBe List(userOtpRowOnboardVerifyPhoneNumberPost)
            _ = userActionAttemptRowsAll shouldBe empty
          } yield ()
      }

      "fail with an InternalServerError when the user details do not exist on every endpoint" in withContext {
        context =>
          import context.*

          for {
            userID = arbitrarySample[UserID]

            onboardPasswordPostRequest = arbitrarySample[smithy.OnboardPasswordPostRequest]
              .copy(password = "ValidPassword123!")
            onboardDetailsPostRequest           = arbitrarySample[smithy.OnboardDetailsPostRequest]
            onboardVerifyPhoneNumberPostRequest = arbitrarySample[smithy.OnboardVerifyPhoneNumberPostRequest]

            accessJwt <- jwtService.generateAccessToken(userID)

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.onboardPasswordPost[smithy.InternalServerError](
                  onboardPasswordPostRequest,
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.onboardDetailsPost[smithy.InternalServerError](
                  onboardDetailsPostRequest,
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.onboardVerifyPhoneNumberPost[smithy.InternalServerError](
                  onboardVerifyPhoneNumberPostRequest,
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.onboardVerifyPhoneNumberGet[smithy.InternalServerError](Some(accessJwt.accessToken)),
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(4)(StatusCode.InternalServerError)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(4)(Some(smithy.InternalServerError()))

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0

            userDetailsRowsAll     <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userCredentialsRowsAll <- postgresClient.executeQuery(
              userCredentialsQueries.getAllUserCredentialsTesting
            )
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll shouldBe empty
            _ = userCredentialsRowsAll shouldBe empty
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe empty
          } yield ()
      }

      "fail with an InternalServerError when the user is archived on every endpoint" in withContext { context =>
        import context.*

        for {
          userDetailsRowArchived = arbitrarySample[UserDetailsRow].copy(
            onboardStage = OnboardStage.PhoneVerified,
            isArchived = true,
          )
          userID = userDetailsRowArchived.userID

          onboardPasswordPostRequest = arbitrarySample[smithy.OnboardPasswordPostRequest]
            .copy(password = "ValidPassword123!")
          onboardDetailsPostRequest           = arbitrarySample[smithy.OnboardDetailsPostRequest]
          onboardVerifyPhoneNumberPostRequest = arbitrarySample[smithy.OnboardVerifyPhoneNumberPostRequest]

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowArchived))

          accessJwt <- jwtService.generateAccessToken(userID)

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.onboardPasswordPost[smithy.InternalServerError](
                onboardPasswordPostRequest,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.onboardDetailsPost[smithy.InternalServerError](
                onboardDetailsPostRequest,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.onboardVerifyPhoneNumberPost[smithy.InternalServerError](
                onboardVerifyPhoneNumberPostRequest,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.onboardVerifyPhoneNumberGet[smithy.InternalServerError](Some(accessJwt.accessToken)),
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(4)(StatusCode.InternalServerError)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(4)(Some(smithy.InternalServerError()))

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 0

          userDetailsRowsAll     <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userCredentialsRowsAll <- postgresClient.executeQuery(
            userCredentialsQueries.getAllUserCredentialsTesting
          )
          userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )

          _ = userDetailsRowsAll shouldBe List(userDetailsRowArchived)
          _ = userCredentialsRowsAll shouldBe empty
          _ = userOtpRowsAll shouldBe empty
          _ = userActionAttemptRowsAll shouldBe empty
        } yield ()
      }
    }
  }
}
