package io.mesazon.gateway.it

import com.dimafeng.testcontainers.DockerComposeContainer
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.it.client.GatewayClient.given
import io.mesazon.gateway.it.harness.GatewayAcceptanceTest
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.smithy
import io.mesazon.gateway.utils.{RepositoryArbitraries, UserManagementSmithyArbitraries}
import org.scalacheck.Gen
import org.scalatest.DoNotDiscover
import sttp.model.*
import zio.*

import java.time.Instant
import java.time.temporal.ChronoUnit

@DoNotDiscover
class UserManagementApiSpec(dockerComposeContainer: => DockerComposeContainer)
    extends GatewayAcceptanceTest(dockerComposeContainer),
      UserManagementSmithyArbitraries,
      RepositoryArbitraries {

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
          repositoryConfig.userCredentialsTable,
          repositoryConfig.organizationDetailsTable,
          repositoryConfig.organizationUserTable,
        )
        _ <- mailHogClient.clearInbox()
      } yield ()
    }
  }

  "User Management Service API" when {
    "GET /user-management/user" should {
      "successfully return the user's full name, email and current phone number" in withContext { context =>
        import context.*

        for {
          fullName       = FullName.assume("Full Name")
          phoneNumber    = arbitrarySample[PhoneNumber]
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(
            fullName = Some(fullName),
            phoneNumber = Some(phoneNumber),
            onboardStage = OnboardStage.PhoneVerified,
          )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserGetResponse <- gatewayClient.userManagementUserGet[smithy.InternalServerError](
            Some(accessJwt.accessToken)
          )

          _ = userManagementUserGetResponse.code shouldBe StatusCode.Ok
          _ = userManagementUserGetResponse.body.value shouldBe smithy.UserManagementUserGetResponse(
            fullName = "Full Name",
            email = userDetailsRow.email.value,
            phoneNumber = smithy.PhoneNumberRequest(
              phoneNationalNumber = phoneNumber.phoneNationalNumber.value,
              phoneCountryCode = phoneNumber.phoneCountryCode.value,
            ),
          )

          userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
        } yield ()
      }

      "successfully return the current phone number, not the pending one, while a phone number change is waiting" in withContext {
        context =>
          import context.*

          for {
            instantNow  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            fullName    = FullName.assume("Full Name")
            phoneNumber = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(fullName),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userOtpRow = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserGetResponse <- gatewayClient.userManagementUserGet[smithy.InternalServerError](
              Some(accessJwt.accessToken)
            )

            _ = userManagementUserGetResponse.code shouldBe StatusCode.Ok
            _ = userManagementUserGetResponse.body.value shouldBe smithy.UserManagementUserGetResponse(
              fullName = "Full Name",
              email = userDetailsRow.email.value,
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumber.phoneNationalNumber.value,
                phoneCountryCode = phoneNumber.phoneCountryCode.value,
              ),
            )

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRow)
          } yield ()
      }
    }

    "PUT /user-management/user" should {
      "successfully change the full name, keeping the email, phone number, pending change and onboard stage" in withContext {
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
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userOtpRow = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )

            userManagementUserPutRequest = smithy.UserManagementUserPutRequest(fullName = "Full Name New")

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPutResponse <- gatewayClient.userManagementUserPut[smithy.InternalServerError](
              userManagementUserPutRequest,
              Some(accessJwt.accessToken),
            )

            _ = userManagementUserPutResponse.code shouldBe StatusCode.NoContent

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )

            _ = userDetailsRowsAll should have size 1
            _ = userDetailsRowsAll.head shouldBe userDetailsRow.copy(
              fullName = Some(FullName.assume("Full Name New")),
              updatedAt = userDetailsRowsAll.head.updatedAt,
            )
            _ = userOtpRowsAll shouldBe List(userOtpRow)
          } yield ()
      }

      "successfully accept the full name the user already has, changing nothing the user sees" in withContext {
        context =>
          import context.*

          for {
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(arbitrarySample[PhoneNumber]),
              onboardStage = OnboardStage.PhoneVerified,
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

            userManagementUserPutRequest = smithy.UserManagementUserPutRequest(fullName = "Full Name")

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPutResponse <- gatewayClient.userManagementUserPut[smithy.InternalServerError](
              userManagementUserPutRequest,
              Some(accessJwt.accessToken),
            )

            _ = userManagementUserPutResponse.code shouldBe StatusCode.NoContent

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)

            _ = userDetailsRowsAll should have size 1
            _ = userDetailsRowsAll.head shouldBe userDetailsRow.copy(updatedAt = userDetailsRowsAll.head.updatedAt)
          } yield ()
      }

      "fail with a ValidationError when the full name is invalid, changing nothing" in withContext { context =>
        import context.*

        for {
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(
            fullName = Some(FullName.assume("Full Name")),
            phoneNumber = Some(arbitrarySample[PhoneNumber]),
            onboardStage = OnboardStage.PhoneVerified,
          )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

          userManagementUserPutRequest = smithy.UserManagementUserPutRequest(fullName = "")

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserPutResponse <- gatewayClient.userManagementUserPut[smithy.ValidationError](
            userManagementUserPutRequest,
            Some(accessJwt.accessToken),
          )

          _ = userManagementUserPutResponse.code shouldBe StatusCode.BadRequest
          _ = userManagementUserPutResponse.body.left.value shouldBe smithy.ValidationError(invalidFields =
            List(smithy.InvalidField(path = "/fullName"))
          )

          userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
        } yield ()
      }
    }

    "PUT /user-management/user/phone-number" should {
      "successfully text a passcode for a number no other user has, storing the pending change and keeping the current number" in withContext {
        context =>
          import context.*

          for {
            instantNow                                 = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpPhoneNumberChangeExpiresAtOffsetSeconds = 300L
            otpPhoneNumberChangeResendAtOffsetSeconds  = 30L
            phoneNumber                                = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

            userManagementUserPhoneNumberPutRequest = smithy.UserManagementUserPhoneNumberPutRequest(
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberNew.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberNew.phoneCountryCode.value,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberPutResponse <- gatewayClient
              .userManagementUserPhoneNumberPut[smithy.InternalServerError](
                userManagementUserPhoneNumberPutRequest,
                Some(accessJwt.accessToken),
              )

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userManagementUserPhoneNumberPutResponse.code shouldBe StatusCode.Ok
            _ = userManagementUserPhoneNumberPutResponse.body.value shouldBe
              smithy.UserManagementUserPhoneNumberPutResponse(
                otpID = userOtpRowsAll.head.otpID.value,
                otpExpiresInSeconds = otpPhoneNumberChangeExpiresAtOffsetSeconds,
                otpResendInSeconds = otpPhoneNumberChangeResendAtOffsetSeconds,
              )
            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head shouldBe UserOtpRow(
              userID = userDetailsRow.userID,
              otpID = userOtpRowsAll.head.otpID,
              otp = userOtpRowsAll.head.otp,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
              createdAt = userOtpRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userOtpRowsAll.head.createdAt.value),
              expiresAt = userOtpRowsAll.head.expiresAt,
            )
            _ = userOtpRowsAll.head.createdAt.value.isAfter(instantNow.minusSeconds(60)) shouldBe true
            _ = ChronoUnit.SECONDS.between(
              userOtpRowsAll.head.createdAt.value,
              userOtpRowsAll.head.expiresAt.value,
            ) shouldBe (otpPhoneNumberChangeExpiresAtOffsetSeconds +- 1L)
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeRequest,
              attempts = Attempts.assume(2),
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userActionAttemptRowsAll.head.createdAt.value),
            )
            _ = userActionAttemptRowsAll.head.createdAt.value.isAfter(instantNow.minusSeconds(60)) shouldBe true
          } yield ()
      }

      "successfully text a new passcode for a different number once the resend timer has run out, replacing the pending change and resetting the wrong-try counter" in withContext {
        context =>
          import context.*

          for {
            instantNow                                 = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpPhoneNumberChangeExpiresAtOffsetSeconds = 300L
            otpPhoneNumberChangeResendAtOffsetSeconds  = 30L
            phoneNumber                                = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            phoneNumberPending = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("96123456"),
              PhoneNumberE164.assume("+35796123456"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            createdAtPending = instantNow.minusSeconds(otpPhoneNumberChangeResendAtOffsetSeconds + 1)
            userOtpRow       = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
              createdAt = CreatedAt(createdAtPending),
              updatedAt = UpdatedAt(createdAtPending),
              expiresAt = ExpiresAt(createdAtPending.plusSeconds(otpPhoneNumberChangeExpiresAtOffsetSeconds)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(3),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
            )

            userManagementUserPhoneNumberPutRequest = smithy.UserManagementUserPhoneNumberPutRequest(
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberNew.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberNew.phoneCountryCode.value,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberPutResponse <- gatewayClient
              .userManagementUserPhoneNumberPut[smithy.InternalServerError](
                userManagementUserPhoneNumberPutRequest,
                Some(accessJwt.accessToken),
              )

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userManagementUserPhoneNumberPutResponse.code shouldBe StatusCode.Ok
            _ = userManagementUserPhoneNumberPutResponse.body.value shouldBe
              smithy.UserManagementUserPhoneNumberPutResponse(
                otpID = userOtpRowsAll.head.otpID.value,
                otpExpiresInSeconds = otpPhoneNumberChangeExpiresAtOffsetSeconds,
                otpResendInSeconds = otpPhoneNumberChangeResendAtOffsetSeconds,
              )
            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head shouldBe UserOtpRow(
              userID = userDetailsRow.userID,
              otpID = userOtpRowsAll.head.otpID,
              otp = userOtpRowsAll.head.otp,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
              createdAt = userOtpRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userOtpRowsAll.head.createdAt.value),
              expiresAt = userOtpRowsAll.head.expiresAt,
            )
            _ = userOtpRowsAll.head.otpID shouldNot equal(userOtpRow.otpID)
            _ = userOtpRowsAll.head.createdAt shouldNot equal(userOtpRow.createdAt)
            _ = ChronoUnit.SECONDS.between(
              userOtpRowsAll.head.createdAt.value,
              userOtpRowsAll.head.expiresAt.value,
            ) shouldBe (otpPhoneNumberChangeExpiresAtOffsetSeconds +- 1L)
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeRequest,
              attempts = Attempts.assume(2),
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userActionAttemptRowsAll.head.createdAt.value),
            )
            _ = userActionAttemptRowsAll.head.createdAt.value.isAfter(instantNow.minusSeconds(60)) shouldBe true
          } yield ()
      }

      "successfully text a new passcode for a different number before the resend timer runs out when the pending passcode is nearly expired, replacing the pending change and resetting the wrong-try counter" in withContext {
        context =>
          import context.*

          for {
            instantNow                                 = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpPhoneNumberChangeExpiresAtOffsetSeconds = 300L
            otpPhoneNumberChangeResendAtOffsetSeconds  = 30L
            otpResendElapsedSeconds                    = 10L
            otpExpiresInSecondsNearlyExpired           = 20L
            phoneNumber                                = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            phoneNumberPending = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("96123456"),
              PhoneNumberE164.assume("+35796123456"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            createdAtPending = instantNow.minusSeconds(otpResendElapsedSeconds)
            userOtpRow       = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
              createdAt = CreatedAt(createdAtPending),
              updatedAt = UpdatedAt(createdAtPending),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpExpiresInSecondsNearlyExpired)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(3),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
            )

            userManagementUserPhoneNumberPutRequest = smithy.UserManagementUserPhoneNumberPutRequest(
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberNew.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberNew.phoneCountryCode.value,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberPutResponse <- gatewayClient
              .userManagementUserPhoneNumberPut[smithy.InternalServerError](
                userManagementUserPhoneNumberPutRequest,
                Some(accessJwt.accessToken),
              )

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userManagementUserPhoneNumberPutResponse.code shouldBe StatusCode.Ok
            _ = userManagementUserPhoneNumberPutResponse.body.value shouldBe
              smithy.UserManagementUserPhoneNumberPutResponse(
                otpID = userOtpRowsAll.head.otpID.value,
                otpExpiresInSeconds = otpPhoneNumberChangeExpiresAtOffsetSeconds,
                otpResendInSeconds = otpPhoneNumberChangeResendAtOffsetSeconds,
              )
            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head shouldBe UserOtpRow(
              userID = userDetailsRow.userID,
              otpID = userOtpRowsAll.head.otpID,
              otp = userOtpRowsAll.head.otp,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
              createdAt = userOtpRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userOtpRowsAll.head.createdAt.value),
              expiresAt = userOtpRowsAll.head.expiresAt,
            )
            _ = userOtpRowsAll.head.otpID shouldNot equal(userOtpRow.otpID)
            _ = userOtpRowsAll.head.createdAt shouldNot equal(userOtpRow.createdAt)
            _ = ChronoUnit.SECONDS.between(
              userOtpRowsAll.head.createdAt.value,
              userOtpRowsAll.head.expiresAt.value,
            ) shouldBe (otpPhoneNumberChangeExpiresAtOffsetSeconds +- 1L)
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeRequest,
              attempts = Attempts.assume(2),
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userActionAttemptRowsAll.head.createdAt.value),
            )
            _ = userActionAttemptRowsAll.head.createdAt.value.isAfter(instantNow.minusSeconds(60)) shouldBe true
          } yield ()
      }

      "successfully text a new passcode once the pending passcode has expired, replacing the pending change" in withContext {
        context =>
          import context.*

          for {
            instantNow                                 = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpPhoneNumberChangeExpiresAtOffsetSeconds = 300L
            otpPhoneNumberChangeResendAtOffsetSeconds  = 30L
            phoneNumber                                = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            createdAtPending = instantNow.minusSeconds(otpPhoneNumberChangeExpiresAtOffsetSeconds + 15)
            userOtpRow       = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
              createdAt = CreatedAt(createdAtPending),
              updatedAt = UpdatedAt(createdAtPending),
              expiresAt = ExpiresAt(createdAtPending.plusSeconds(otpPhoneNumberChangeExpiresAtOffsetSeconds)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )

            userManagementUserPhoneNumberPutRequest = smithy.UserManagementUserPhoneNumberPutRequest(
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberNew.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberNew.phoneCountryCode.value,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberPutResponse <- gatewayClient
              .userManagementUserPhoneNumberPut[smithy.InternalServerError](
                userManagementUserPhoneNumberPutRequest,
                Some(accessJwt.accessToken),
              )

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )

            _ = userManagementUserPhoneNumberPutResponse.code shouldBe StatusCode.Ok
            _ = userManagementUserPhoneNumberPutResponse.body.value shouldBe
              smithy.UserManagementUserPhoneNumberPutResponse(
                otpID = userOtpRowsAll.head.otpID.value,
                otpExpiresInSeconds = otpPhoneNumberChangeExpiresAtOffsetSeconds,
                otpResendInSeconds = otpPhoneNumberChangeResendAtOffsetSeconds,
              )
            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head shouldBe UserOtpRow(
              userID = userDetailsRow.userID,
              otpID = userOtpRowsAll.head.otpID,
              otp = userOtpRowsAll.head.otp,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
              createdAt = userOtpRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userOtpRowsAll.head.createdAt.value),
              expiresAt = userOtpRowsAll.head.expiresAt,
            )
            _ = userOtpRowsAll.head.otpID shouldNot equal(userOtpRow.otpID)
            _ = userOtpRowsAll.head.expiresAt.value.isAfter(userOtpRow.expiresAt.value) shouldBe true
          } yield ()
      }

      "successfully text a passcode for a number another user is only waiting to verify, leaving that user's pending change" in withContext {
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
            phoneNumberOther = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("96123456"),
              PhoneNumberE164.assume("+35796123456"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userDetailsRowOther = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name Other")),
              phoneNumber = Some(phoneNumberOther),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userOtpRowOther = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRowOther.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowOther))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRowOther)
            )

            userManagementUserPhoneNumberPutRequest = smithy.UserManagementUserPhoneNumberPutRequest(
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberNew.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberNew.phoneCountryCode.value,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberPutResponse <- gatewayClient
              .userManagementUserPhoneNumberPut[smithy.InternalServerError](
                userManagementUserPhoneNumberPutRequest,
                Some(accessJwt.accessToken),
              )

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userOtpRow = userOtpRowsAll.find(_.userID == userDetailsRow.userID).value

            _ = userManagementUserPhoneNumberPutResponse.code shouldBe StatusCode.Ok
            _ = userManagementUserPhoneNumberPutResponse.body.value.otpID shouldBe
              userOtpRow.otpID.value
            _ = userDetailsRowsAll should contain theSameElementsAs List(userDetailsRow, userDetailsRowOther)
            _ = userOtpRowsAll should contain theSameElementsAs List(
              userOtpRowOther,
              userOtpRow,
            )
            _ = userOtpRow.data shouldBe Some(UserOtpData.PhoneNumberChange(phoneNumberNew))
          } yield ()
      }

      "successfully store the pending change without texting for a number a different user holds, keeping both users' numbers" in withContext {
        context =>
          import context.*

          for {
            instantNow                                 = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpPhoneNumberChangeExpiresAtOffsetSeconds = 300L
            otpPhoneNumberChangeResendAtOffsetSeconds  = 30L
            phoneNumber                                = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            phoneNumberOther = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userDetailsRowOther = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name Other")),
              phoneNumber = Some(phoneNumberOther),
              onboardStage = OnboardStage.PhoneVerification,
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowOther))

            userManagementUserPhoneNumberPutRequest = smithy.UserManagementUserPhoneNumberPutRequest(
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberOther.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberOther.phoneCountryCode.value,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberPutResponse <- gatewayClient
              .userManagementUserPhoneNumberPut[smithy.InternalServerError](
                userManagementUserPhoneNumberPutRequest,
                Some(accessJwt.accessToken),
              )

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userManagementUserPhoneNumberPutResponse.code shouldBe StatusCode.Ok
            _ = userManagementUserPhoneNumberPutResponse.body.value shouldBe
              smithy.UserManagementUserPhoneNumberPutResponse(
                otpID = userOtpRowsAll.head.otpID.value,
                otpExpiresInSeconds = otpPhoneNumberChangeExpiresAtOffsetSeconds,
                otpResendInSeconds = otpPhoneNumberChangeResendAtOffsetSeconds,
              )
            _ = userDetailsRowsAll should contain theSameElementsAs List(userDetailsRow, userDetailsRowOther)
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head shouldBe UserOtpRow(
              userID = userDetailsRow.userID,
              otpID = userOtpRowsAll.head.otpID,
              otp = userOtpRowsAll.head.otp,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberOther)),
              createdAt = userOtpRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userOtpRowsAll.head.createdAt.value),
              expiresAt = userOtpRowsAll.head.expiresAt,
            )
            _ = userOtpRowsAll.head.createdAt.value.isAfter(instantNow.minusSeconds(60)) shouldBe true
            _ = ChronoUnit.SECONDS.between(
              userOtpRowsAll.head.createdAt.value,
              userOtpRowsAll.head.expiresAt.value,
            ) shouldBe (otpPhoneNumberChangeExpiresAtOffsetSeconds +- 1L)
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeRequest,
              attempts = Attempts.assume(2),
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = UpdatedAt(userActionAttemptRowsAll.head.createdAt.value),
            )
            _ = userActionAttemptRowsAll.head.createdAt.value.isAfter(instantNow.minusSeconds(60)) shouldBe true
          } yield ()
      }

      "successfully start a new count and text a passcode once 24 hours have passed since the first counted request" in withContext {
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
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userActionAttemptRowRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeRequest,
              attempts = Attempts.assume(5),
              createdAt = CreatedAt(instantNow.minusSeconds(25 * 3600)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(25 * 3600)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowRequest)
            )

            userManagementUserPhoneNumberPutRequest = smithy.UserManagementUserPhoneNumberPutRequest(
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberNew.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberNew.phoneCountryCode.value,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberPutResponse <- gatewayClient
              .userManagementUserPhoneNumberPut[smithy.InternalServerError](
                userManagementUserPhoneNumberPutRequest,
                Some(accessJwt.accessToken),
              )

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userManagementUserPhoneNumberPutResponse.code shouldBe StatusCode.Ok
            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head.data shouldBe Some(UserOtpData.PhoneNumberChange(phoneNumberNew))
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head.actionAttemptType shouldBe ActionAttemptType.PhoneNumberChangeRequest
            _ = userActionAttemptRowsAll.head.attempts shouldBe Attempts.assume(2)
            _ = userActionAttemptRowsAll.head.createdAt shouldNot equal(userActionAttemptRowRequest.createdAt)
          } yield ()
      }

      "successfully text the fourth passcode within 24 hours of the first counted request" in withContext { context =>
        import context.*

        for {
          instantNow  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          phoneNumber = PhoneNumber(
            PhoneRegion.assume("CY"),
            PhoneCountryCode.assume("+357"),
            PhoneNationalNumber.assume("99135215"),
            PhoneNumberE164.assume("+35799135215"),
          )
          phoneNumberNew = PhoneNumber(
            PhoneRegion.assume("GB"),
            PhoneCountryCode.assume("+44"),
            PhoneNationalNumber.assume("7734737752"),
            PhoneNumberE164.assume("+447734737752"),
          )
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(
            fullName = Some(FullName.assume("Full Name")),
            phoneNumber = Some(phoneNumber),
            onboardStage = OnboardStage.PhoneVerified,
          )
          userActionAttemptRowRequest = arbitrarySample[UserActionAttemptRow].copy(
            userID = userDetailsRow.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberChangeRequest,
            attempts = Attempts.assume(4),
            createdAt = CreatedAt(instantNow.minusSeconds(3600)),
            updatedAt = UpdatedAt(instantNow.minusSeconds(3600)),
          )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(
            userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowRequest)
          )

          userManagementUserPhoneNumberPutRequest = smithy.UserManagementUserPhoneNumberPutRequest(
            phoneNumber = smithy.PhoneNumberRequest(
              phoneNationalNumber = phoneNumberNew.phoneNationalNumber.value,
              phoneCountryCode = phoneNumberNew.phoneCountryCode.value,
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserPhoneNumberPutResponse <- gatewayClient
            .userManagementUserPhoneNumberPut[smithy.InternalServerError](
              userManagementUserPhoneNumberPutRequest,
              Some(accessJwt.accessToken),
            )

          userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll     <- postgresClient.executeQuery(
            userOtpQueries.getAllUserOtpsTesting
          )
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )

          _ = userManagementUserPhoneNumberPutResponse.code shouldBe StatusCode.Ok
          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
          _ = userOtpRowsAll should have size 1
          _ = userOtpRowsAll.head.data shouldBe Some(UserOtpData.PhoneNumberChange(phoneNumberNew))
          _ = userActionAttemptRowsAll should have size 1
          _ = userActionAttemptRowsAll.head.attempts shouldBe Attempts.assume(5)
          _ = userActionAttemptRowsAll.head.createdAt shouldBe userActionAttemptRowRequest.createdAt
        } yield ()
      }

      "successfully text a passcode while the phone number onboard request counter is over its limit, leaving that counter untouched" in withContext {
        context =>
          import context.*

          for {
            instantNow                                 = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpPhoneNumberChangeExpiresAtOffsetSeconds = 300L
            otpPhoneNumberChangeResendAtOffsetSeconds  = 30L
            phoneNumber                                = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            phoneNumberOnboardRequestMaxAttempts = 4 // application.conf phone-number-onboard-request-max-attempts
            userActionAttemptRowPhoneNumberOnboardRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberOnboardRequest,
              attempts = Attempts.assume(
                phoneNumberOnboardRequestMaxAttempts + 1
              ), // stored one ahead: an onboarding request would be over its limit
              createdAt = CreatedAt(instantNow.minusSeconds(3600)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(3600)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowPhoneNumberOnboardRequest)
            )

            userManagementUserPhoneNumberPutRequest = smithy.UserManagementUserPhoneNumberPutRequest(
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberNew.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberNew.phoneCountryCode.value,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberPutResponse <- gatewayClient
              .userManagementUserPhoneNumberPut[smithy.InternalServerError](
                userManagementUserPhoneNumberPutRequest,
                Some(accessJwt.accessToken),
              )

            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userManagementUserPhoneNumberPutResponse.code shouldBe StatusCode.Ok
            _ = userManagementUserPhoneNumberPutResponse.body.value shouldBe
              smithy.UserManagementUserPhoneNumberPutResponse(
                otpID = userOtpRowsAll.head.otpID.value,
                otpExpiresInSeconds = otpPhoneNumberChangeExpiresAtOffsetSeconds,
                otpResendInSeconds = otpPhoneNumberChangeResendAtOffsetSeconds,
              )
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head.data shouldBe Some(UserOtpData.PhoneNumberChange(phoneNumberNew))
            _ = userActionAttemptRowsAll should have size 2
            _ = userActionAttemptRowsAll.filter(
              _.actionAttemptType == ActionAttemptType.PhoneNumberOnboardRequest
            ) shouldBe List(userActionAttemptRowPhoneNumberOnboardRequest)
            _ = userActionAttemptRowsAll
              .filter(_.actionAttemptType == ActionAttemptType.PhoneNumberChangeRequest)
              .map(_.attempts) shouldBe List(Attempts.assume(2)) // stored one ahead: the next request's number
          } yield ()
      }

      "fail with a ValidationError when the phone number is invalid, storing nothing" in withContext { context =>
        import context.*

        for {
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(
            fullName = Some(FullName.assume("Full Name")),
            phoneNumber = Some(arbitrarySample[PhoneNumber]),
            onboardStage = OnboardStage.PhoneVerified,
          )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

          userManagementUserPhoneNumberPutRequest = smithy.UserManagementUserPhoneNumberPutRequest(
            phoneNumber = smithy.PhoneNumberRequest(phoneNationalNumber = "invalid-phone", phoneCountryCode = "XX")
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserPhoneNumberPutResponse <- gatewayClient
            .userManagementUserPhoneNumberPut[smithy.ValidationError](
              userManagementUserPhoneNumberPutRequest,
              Some(accessJwt.accessToken),
            )

          _ = userManagementUserPhoneNumberPutResponse.code shouldBe StatusCode.BadRequest
          _ = userManagementUserPhoneNumberPutResponse.body.left.value shouldBe smithy.ValidationError(
            invalidFields = List(smithy.InvalidField(path = "/phoneNumber/phoneNationalNumber"))
          )

          userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll     <- postgresClient.executeQuery(
            userOtpQueries.getAllUserOtpsTesting
          )
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
          _ = userOtpRowsAll shouldBe empty
          _ = userActionAttemptRowsAll shouldBe empty
        } yield ()
      }

      "fail with a ValidationError when the number is already the user's, storing nothing" in withContext { context =>
        import context.*

        for {
          phoneNumber    = arbitrarySample[PhoneNumber]
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(
            fullName = Some(FullName.assume("Full Name")),
            phoneNumber = Some(phoneNumber),
            onboardStage = OnboardStage.PhoneVerified,
          )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

          userManagementUserPhoneNumberPutRequest = smithy.UserManagementUserPhoneNumberPutRequest(
            phoneNumber = smithy.PhoneNumberRequest(
              phoneNationalNumber = phoneNumber.phoneNationalNumber.value,
              phoneCountryCode = phoneNumber.phoneCountryCode.value,
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserPhoneNumberPutResponse <- gatewayClient
            .userManagementUserPhoneNumberPut[smithy.ValidationError](
              userManagementUserPhoneNumberPutRequest,
              Some(accessJwt.accessToken),
            )

          _ = userManagementUserPhoneNumberPutResponse.code shouldBe StatusCode.BadRequest
          _ = userManagementUserPhoneNumberPutResponse.body.left.value shouldBe smithy.ValidationError(
            invalidFields = List(smithy.InvalidField(path = "/phoneNumber"))
          )

          userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll     <- postgresClient.executeQuery(
            userOtpQueries.getAllUserOtpsTesting
          )
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
          _ = userOtpRowsAll shouldBe empty
          _ = userActionAttemptRowsAll shouldBe empty
        } yield ()
      }

      "fail with a TooManyRequests for the fifth request within 24 hours of the first counted request, texting and storing nothing and keeping the window" in withContext {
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
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userActionAttemptRowRequest = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeRequest,
              attempts = Attempts.assume(5),
              createdAt = CreatedAt(instantNow.minusSeconds(3600)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(3600)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowRequest)
            )

            userManagementUserPhoneNumberPutRequest = smithy.UserManagementUserPhoneNumberPutRequest(
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberNew.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberNew.phoneCountryCode.value,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberPutResponse <- gatewayClient
              .userManagementUserPhoneNumberPut[smithy.TooManyRequests](
                userManagementUserPhoneNumberPutRequest,
                Some(accessJwt.accessToken),
              )

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userManagementUserPhoneNumberPutResponse.code shouldBe StatusCode.TooManyRequests
            _ = userManagementUserPhoneNumberPutResponse.body.left.value shouldBe smithy.TooManyRequests()
            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head.attempts shouldBe Attempts.assume(6)
            _ = userActionAttemptRowsAll.head.createdAt shouldBe userActionAttemptRowRequest.createdAt
          } yield ()
      }

      "fail with a TooManyRequests when asked again for a different number before the resend timer runs out, changing nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow                                 = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpPhoneNumberChangeExpiresAtOffsetSeconds = 300L
            phoneNumber                                = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            phoneNumberPending = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("96123456"),
              PhoneNumberE164.assume("+35796123456"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            createdAtPending = instantNow.minusSeconds(10)
            userOtpRow       = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
              createdAt = CreatedAt(createdAtPending),
              updatedAt = UpdatedAt(createdAtPending),
              expiresAt = ExpiresAt(createdAtPending.plusSeconds(otpPhoneNumberChangeExpiresAtOffsetSeconds)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(3),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
            )

            userManagementUserPhoneNumberPutRequest = smithy.UserManagementUserPhoneNumberPutRequest(
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberNew.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberNew.phoneCountryCode.value,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberPutResponse <- gatewayClient
              .userManagementUserPhoneNumberPut[smithy.TooManyRequests](
                userManagementUserPhoneNumberPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberPutResponse.code shouldBe StatusCode.TooManyRequests
            _ = userManagementUserPhoneNumberPutResponse.body.left.value shouldBe smithy.TooManyRequests()

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll shouldBe List(userActionAttemptRow)
          } yield ()
      }

      "fail with a TooManyRequests when asked again for the same number before the resend timer runs out, changing nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow                                 = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpPhoneNumberChangeExpiresAtOffsetSeconds = 300L
            phoneNumber                                = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            phoneNumberPending = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            createdAtPending = instantNow.minusSeconds(10)
            userOtpRow       = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
              createdAt = CreatedAt(createdAtPending),
              updatedAt = UpdatedAt(createdAtPending),
              expiresAt = ExpiresAt(createdAtPending.plusSeconds(otpPhoneNumberChangeExpiresAtOffsetSeconds)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(3),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
            )

            userManagementUserPhoneNumberPutRequest = smithy.UserManagementUserPhoneNumberPutRequest(
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberPending.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberPending.phoneCountryCode.value,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberPutResponse <- gatewayClient
              .userManagementUserPhoneNumberPut[smithy.TooManyRequests](
                userManagementUserPhoneNumberPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberPutResponse.code shouldBe StatusCode.TooManyRequests
            _ = userManagementUserPhoneNumberPutResponse.body.left.value shouldBe smithy.TooManyRequests()

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll shouldBe List(userActionAttemptRow)
          } yield ()
      }
    }

    "PUT /user-management/user/phone-number/verify" should {
      "successfully switch the user to the new number, deleting the pending change and the wrong-try counter" in withContext {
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
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userOtpRow = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(2),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
            )

            userManagementUserPhoneNumberVerifyPutRequest =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = userOtpRow.otp.value,
              )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberVerifyPutResponse <- gatewayClient
              .userManagementUserPhoneNumberVerifyPut[smithy.InternalServerError](
                userManagementUserPhoneNumberVerifyPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberVerifyPutResponse.code shouldBe StatusCode.NoContent

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll should have size 1
            _ = userDetailsRowsAll.head shouldBe userDetailsRow.copy(
              phoneNumber = Some(phoneNumberNew),
              updatedAt = userDetailsRowsAll.head.updatedAt,
            )
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe empty
          } yield ()
      }

      "successfully switch the user to the new number with a nearly expired passcode, 30 seconds or less left" in withContext {
        context =>
          import context.*

          for {
            instantNow                       = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpExpiresInSecondsNearlyExpired = 20L
            otpCreatedSecondsAgo             = 280L
            phoneNumber                      = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userOtpRow = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
              createdAt = CreatedAt(instantNow.minusSeconds(otpCreatedSecondsAgo)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(otpCreatedSecondsAgo)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpExpiresInSecondsNearlyExpired)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(2),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
            )

            userManagementUserPhoneNumberVerifyPutRequest =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = userOtpRow.otp.value,
              )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberVerifyPutResponse <- gatewayClient
              .userManagementUserPhoneNumberVerifyPut[smithy.InternalServerError](
                userManagementUserPhoneNumberVerifyPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberVerifyPutResponse.code shouldBe StatusCode.NoContent

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll should have size 1
            _ = userDetailsRowsAll.head shouldBe userDetailsRow.copy(
              phoneNumber = Some(phoneNumberNew),
              updatedAt = userDetailsRowsAll.head.updatedAt,
            )
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe empty
          } yield ()
      }

      "successfully switch the user to a number an archived user still holds" in withContext { context =>
        import context.*

        for {
          instantNow  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          phoneNumber = PhoneNumber(
            PhoneRegion.assume("CY"),
            PhoneCountryCode.assume("+357"),
            PhoneNationalNumber.assume("99135215"),
            PhoneNumberE164.assume("+35799135215"),
          )
          phoneNumberNew = PhoneNumber(
            PhoneRegion.assume("GB"),
            PhoneCountryCode.assume("+44"),
            PhoneNationalNumber.assume("7734737752"),
            PhoneNumberE164.assume("+447734737752"),
          )
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(
            fullName = Some(FullName.assume("Full Name")),
            phoneNumber = Some(phoneNumber),
            onboardStage = OnboardStage.PhoneVerified,
          )
          userDetailsRowArchived = arbitrarySample[UserDetailsRow].copy(
            fullName = Some(FullName.assume("Full Name Archived")),
            phoneNumber = Some(phoneNumberNew),
            onboardStage = OnboardStage.PhoneVerified,
            isArchived = true,
          )
          userOtpRow = arbitrarySample[UserOtpRow].copy(
            userID = userDetailsRow.userID,
            otpType = OtpType.PhoneNumberChange,
            data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
            createdAt = CreatedAt(instantNow.minusSeconds(10)),
            updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
            expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
          )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowArchived))
          _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

          userManagementUserPhoneNumberVerifyPutRequest =
            smithy.UserManagementUserPhoneNumberVerifyPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserPhoneNumberVerifyPutResponse <- gatewayClient
            .userManagementUserPhoneNumberVerifyPut[smithy.InternalServerError](
              userManagementUserPhoneNumberVerifyPutRequest,
              Some(accessJwt.accessToken),
            )

          _ = userManagementUserPhoneNumberVerifyPutResponse.code shouldBe StatusCode.NoContent

          userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)

          _ = userDetailsRowsAll should have size 2
          _ = userDetailsRowsAll should contain theSameElementsAs List(
            userDetailsRow.copy(
              phoneNumber = Some(phoneNumberNew),
              updatedAt = userDetailsRowsAll.find(_.userID == userDetailsRow.userID).map(_.updatedAt).get,
            ),
            userDetailsRowArchived,
          )
        } yield ()
      }

      "successfully switch the user to the new number on the last allowed attempt" in withContext { context =>
        import context.*

        for {
          instantNow                  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          otpVerifyAttemptsMaxRetries = 5
          phoneNumber                 = PhoneNumber(
            PhoneRegion.assume("CY"),
            PhoneCountryCode.assume("+357"),
            PhoneNationalNumber.assume("99135215"),
            PhoneNumberE164.assume("+35799135215"),
          )
          phoneNumberNew = PhoneNumber(
            PhoneRegion.assume("GB"),
            PhoneCountryCode.assume("+44"),
            PhoneNationalNumber.assume("7734737752"),
            PhoneNumberE164.assume("+447734737752"),
          )
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(
            fullName = Some(FullName.assume("Full Name")),
            phoneNumber = Some(phoneNumber),
            onboardStage = OnboardStage.PhoneVerified,
          )
          userOtpRow = arbitrarySample[UserOtpRow].copy(
            userID = userDetailsRow.userID,
            otpType = OtpType.PhoneNumberChange,
            data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
            createdAt = CreatedAt(instantNow.minusSeconds(10)),
            updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
            expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
          )
          userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
            userID = userDetailsRow.userID,
            actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
            attempts = Attempts.assume(otpVerifyAttemptsMaxRetries),
          )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(
            userOtpQueries.insertUserOtp(userOtpRow)
          )
          _ <- postgresClient.executeQuery(
            userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
          )

          userManagementUserPhoneNumberVerifyPutRequest =
            smithy.UserManagementUserPhoneNumberVerifyPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserPhoneNumberVerifyPutResponse <- gatewayClient
            .userManagementUserPhoneNumberVerifyPut[smithy.InternalServerError](
              userManagementUserPhoneNumberVerifyPutRequest,
              Some(accessJwt.accessToken),
            )

          _ = userManagementUserPhoneNumberVerifyPutResponse.code shouldBe StatusCode.NoContent

          userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll     <- postgresClient.executeQuery(
            userOtpQueries.getAllUserOtpsTesting
          )
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )

          _ = userDetailsRowsAll should have size 1
          _ = userDetailsRowsAll.head shouldBe userDetailsRow.copy(
            phoneNumber = Some(phoneNumberNew),
            updatedAt = userDetailsRowsAll.head.updatedAt,
          )
          _ = userOtpRowsAll shouldBe empty
          _ = userActionAttemptRowsAll shouldBe empty
        } yield ()
      }

      "fail with a BadRequest when the passcode is wrong, counting the try and keeping the pending change and the current number" in withContext {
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
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userOtpRow = arbitrarySample[UserOtpRow].copy(
              otp = Otp.assume("ABC123"),
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )
            otpWrong = Otp.assume("XYZ789")

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )

            userManagementUserPhoneNumberVerifyPutRequest =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = otpWrong.value,
              )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberVerifyPutResponse <- gatewayClient
              .userManagementUserPhoneNumberVerifyPut[smithy.BadRequest](
                userManagementUserPhoneNumberVerifyPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberVerifyPutResponse.code shouldBe StatusCode.BadRequest
            _ = userManagementUserPhoneNumberVerifyPutResponse.body.left.value shouldBe smithy.BadRequest()

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(2),
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = userActionAttemptRowsAll.head.updatedAt,
            )
          } yield ()
      }

      "fail with a ValidationError when the OTP is invalid, counting nothing" in withContext { context =>
        import context.*

        for {
          instantNow  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          phoneNumber = PhoneNumber(
            PhoneRegion.assume("CY"),
            PhoneCountryCode.assume("+357"),
            PhoneNationalNumber.assume("99135215"),
            PhoneNumberE164.assume("+35799135215"),
          )
          phoneNumberNew = PhoneNumber(
            PhoneRegion.assume("GB"),
            PhoneCountryCode.assume("+44"),
            PhoneNationalNumber.assume("7734737752"),
            PhoneNumberE164.assume("+447734737752"),
          )
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(
            fullName = Some(FullName.assume("Full Name")),
            phoneNumber = Some(phoneNumber),
            onboardStage = OnboardStage.PhoneVerified,
          )
          userOtpRow = arbitrarySample[UserOtpRow].copy(
            userID = userDetailsRow.userID,
            otpType = OtpType.PhoneNumberChange,
            data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
            createdAt = CreatedAt(instantNow.minusSeconds(10)),
            updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
            expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
          )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(
            userOtpQueries.insertUserOtp(userOtpRow)
          )

          userManagementUserPhoneNumberVerifyPutRequest =
            smithy.UserManagementUserPhoneNumberVerifyPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = "invalidotp",
            )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserPhoneNumberVerifyPutResponse <- gatewayClient
            .userManagementUserPhoneNumberVerifyPut[smithy.ValidationError](
              userManagementUserPhoneNumberVerifyPutRequest,
              Some(accessJwt.accessToken),
            )

          _ = userManagementUserPhoneNumberVerifyPutResponse.code shouldBe StatusCode.BadRequest
          _ = userManagementUserPhoneNumberVerifyPutResponse.body.left.value shouldBe
            smithy.ValidationError(invalidFields = List(smithy.InvalidField(path = "/otp")))

          userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll     <- postgresClient.executeQuery(
            userOtpQueries.getAllUserOtpsTesting
          )
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
          _ = userOtpRowsAll shouldBe List(userOtpRow)
          _ = userActionAttemptRowsAll shouldBe empty
        } yield ()
      }

      "fail with an UnauthorizedOtp and delete the pending change when the passcode has expired, counting the try" in withContext {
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
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userOtpRow = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
              createdAt = CreatedAt(instantNow.minusSeconds(55)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(55)),
              expiresAt = ExpiresAt(instantNow.minusSeconds(10)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )

            userManagementUserPhoneNumberVerifyPutRequest =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = userOtpRow.otp.value,
              )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberVerifyPutResponse <- gatewayClient
              .userManagementUserPhoneNumberVerifyPut[smithy.UnauthorizedOtp](
                userManagementUserPhoneNumberVerifyPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberVerifyPutResponse.code shouldBe StatusCode.Unauthorized
            _ = userManagementUserPhoneNumberVerifyPutResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(2),
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = userActionAttemptRowsAll.head.updatedAt,
            )
          } yield ()
      }

      "fail with an UnauthorizedOtp and delete the pending change when the tries are over the limit, even with the correct passcode" in withContext {
        context =>
          import context.*

          for {
            instantNow                  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpVerifyAttemptsMaxRetries = 5
            phoneNumber                 = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userOtpRow = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(otpVerifyAttemptsMaxRetries + 1),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
            )

            userManagementUserPhoneNumberVerifyPutRequest =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = userOtpRow.otp.value,
              )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberVerifyPutResponse <- gatewayClient
              .userManagementUserPhoneNumberVerifyPut[smithy.UnauthorizedOtp](
                userManagementUserPhoneNumberVerifyPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberVerifyPutResponse.code shouldBe StatusCode.Unauthorized
            _ = userManagementUserPhoneNumberVerifyPutResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe userActionAttemptRow.copy(
              attempts = Attempts.assume(otpVerifyAttemptsMaxRetries + 2),
              updatedAt = userActionAttemptRowsAll.head.updatedAt,
            )
          } yield ()
      }

      "fail with an UnauthorizedOtp when the OTP ID belongs to a replaced or unknown passcode, deleting and counting nothing" in withContext {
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
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userOtpRow = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )
            otpIDReplaced = arbitrarySample[OtpID]

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )

            userManagementUserPhoneNumberVerifyPutRequest =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = otpIDReplaced.value,
                otp = userOtpRow.otp.value,
              )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberVerifyPutResponse <- gatewayClient
              .userManagementUserPhoneNumberVerifyPut[smithy.UnauthorizedOtp](
                userManagementUserPhoneNumberVerifyPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberVerifyPutResponse.code shouldBe StatusCode.Unauthorized
            _ = userManagementUserPhoneNumberVerifyPutResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll shouldBe empty
          } yield ()
      }

      "fail with an UnauthorizedOtp when no phone number change is waiting, counting nothing" in withContext {
        context =>
          import context.*

          for {
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(arbitrarySample[PhoneNumber]),
              onboardStage = OnboardStage.PhoneVerified,
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

            userManagementUserPhoneNumberVerifyPutRequest =
              arbitrarySample[smithy.UserManagementUserPhoneNumberVerifyPutRequest]

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberVerifyPutResponse <- gatewayClient
              .userManagementUserPhoneNumberVerifyPut[smithy.UnauthorizedOtp](
                userManagementUserPhoneNumberVerifyPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberVerifyPutResponse.code shouldBe StatusCode.Unauthorized
            _ = userManagementUserPhoneNumberVerifyPutResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe empty
          } yield ()
      }

      "fail with an UnauthorizedOtp when the OTP ID belongs to another user's pending change, deleting and counting nothing" in withContext {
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
            phoneNumberOther = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("96123456"),
              PhoneNumberE164.assume("+35796123456"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userDetailsRowOther = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name Other")),
              phoneNumber = Some(phoneNumberOther),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userOtpRow = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )
            userOtpRowOther = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRowOther.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowOther))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRowOther)
            )

            userManagementUserPhoneNumberVerifyPutRequest =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRowOther.otpID.value,
                otp = userOtpRowOther.otp.value,
              )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberVerifyPutResponse <- gatewayClient
              .userManagementUserPhoneNumberVerifyPut[smithy.UnauthorizedOtp](
                userManagementUserPhoneNumberVerifyPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberVerifyPutResponse.code shouldBe StatusCode.Unauthorized
            _ = userManagementUserPhoneNumberVerifyPutResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll should contain theSameElementsAs List(userDetailsRow, userDetailsRowOther)
            _ = userOtpRowsAll should contain theSameElementsAs List(
              userOtpRow,
              userOtpRowOther,
            )
            _ = userActionAttemptRowsAll shouldBe empty
          } yield ()
      }

      "fail with an UnauthorizedOtp when the OTP ID belongs to the user's own passcode of another type, deleting and counting nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            phoneNumber    = arbitrarySample[PhoneNumber]
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            otpTypeOther        = arbitrarySample(Gen.oneOf(OtpType.values.toList diff List(OtpType.PhoneNumberChange)))
            userOtpRowOtherType = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = otpTypeOther,
              data = None,
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRowOtherType))

            userManagementUserPhoneNumberVerifyPutRequest =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRowOtherType.otpID.value,
                otp = userOtpRowOtherType.otp.value,
              )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberVerifyPutResponse <- gatewayClient
              .userManagementUserPhoneNumberVerifyPut[smithy.UnauthorizedOtp](
                userManagementUserPhoneNumberVerifyPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberVerifyPutResponse.code shouldBe StatusCode.Unauthorized
            _ = userManagementUserPhoneNumberVerifyPutResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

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

      "fail with a Conflict when the number was taken by another user since the request, keeping the current number and deleting the pending change" in withContext {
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
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userDetailsRowOther = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name Other")),
              phoneNumber = Some(phoneNumberNew),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userOtpRow = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowOther))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )

            userManagementUserPhoneNumberVerifyPutRequest =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = userOtpRow.otp.value,
              )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberVerifyPutResponse <- gatewayClient
              .userManagementUserPhoneNumberVerifyPut[smithy.Conflict](
                userManagementUserPhoneNumberVerifyPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberVerifyPutResponse.code shouldBe StatusCode.Conflict
            _ = userManagementUserPhoneNumberVerifyPutResponse.body.left.value shouldBe smithy.Conflict(message =
              "The phone number given already belongs to a different account"
            )

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll should contain theSameElementsAs List(userDetailsRow, userDetailsRowOther)
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(2),
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = userActionAttemptRowsAll.head.updatedAt,
            )
          } yield ()
      }

      "fail with a Conflict for one of two users verifying the same number at the same time, switching only the other" in withContext {
        context =>
          import context.*

          for {
            instantNow   = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            phoneNumber1 = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("99135215"),
              PhoneNumberE164.assume("+35799135215"),
            )
            phoneNumber2 = PhoneNumber(
              PhoneRegion.assume("GB"),
              PhoneCountryCode.assume("+44"),
              PhoneNationalNumber.assume("7734737752"),
              PhoneNumberE164.assume("+447734737752"),
            )
            phoneNumberNew = PhoneNumber(
              PhoneRegion.assume("CY"),
              PhoneCountryCode.assume("+357"),
              PhoneNationalNumber.assume("96123456"),
              PhoneNumberE164.assume("+35796123456"),
            )
            userDetailsRow1 = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name One")),
              phoneNumber = Some(phoneNumber1),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userDetailsRow2 = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name Two")),
              phoneNumber = Some(phoneNumber2),
              onboardStage = OnboardStage.PhoneVerified,
            )
            userOtpRow1 = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow1.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )
            userOtpRow2 = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow2.userID,
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow1))
            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow2))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow1)
            )
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow2)
            )

            userManagementUserPhoneNumberVerifyPutRequest1 =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRow1.otpID.value,
                otp = userOtpRow1.otp.value,
              )
            userManagementUserPhoneNumberVerifyPutRequest2 =
              smithy.UserManagementUserPhoneNumberVerifyPutRequest(
                otpID = userOtpRow2.otpID.value,
                otp = userOtpRow2.otp.value,
              )

            accessJwt1 <- jwtService.generateAccessToken(userDetailsRow1.userID)
            accessJwt2 <- jwtService.generateAccessToken(userDetailsRow2.userID)

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.userManagementUserPhoneNumberVerifyPut[smithy.Conflict](
                  userManagementUserPhoneNumberVerifyPutRequest1,
                  Some(accessJwt1.accessToken),
                ),
                gatewayClient.userManagementUserPhoneNumberVerifyPut[smithy.Conflict](
                  userManagementUserPhoneNumberVerifyPutRequest2,
                  Some(accessJwt2.accessToken),
                ),
              )
            )

            _ = responses.map(_.code) should contain theSameElementsAs List(StatusCode.NoContent, StatusCode.Conflict)
            _ = responses.flatMap(_.body.left.toOption) shouldBe List(
              smithy.Conflict(message = "The phone number given already belongs to a different account")
            )

            userDetailsRowWinner =
              if (responses.head.code == StatusCode.NoContent) userDetailsRow1 else userDetailsRow2
            userDetailsRowLoser =
              if (responses.head.code == StatusCode.NoContent) userDetailsRow2 else userDetailsRow1

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll should contain theSameElementsAs List(
              userDetailsRowWinner.copy(
                phoneNumber = Some(phoneNumberNew),
                updatedAt = userDetailsRowsAll.find(_.userID == userDetailsRowWinner.userID).value.updatedAt,
              ),
              userDetailsRowLoser,
            )
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userDetailsRowLoser.userID,
              actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
              attempts = Attempts.assume(2),
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = userActionAttemptRowsAll.head.updatedAt,
            )
          } yield ()
      }
    }

    "PUT /user-management/user/archive" should {
      "successfully email a passcode and store it with both timers, leaving the user unchanged" in withContext {
        context =>
          import context.*

          for {
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserArchivePutResponse <- gatewayClient
              .userManagementUserArchivePut[smithy.InternalServerError](Some(accessJwt.accessToken))

            _ = userManagementUserArchivePutResponse.code shouldBe StatusCode.Ok
            _ = userManagementUserArchivePutResponse.body.value.otpExpiresInSeconds shouldBe 45L // application.conf
            _ = userManagementUserArchivePutResponse.body.value.otpResendInSeconds shouldBe 30L  // application.conf

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            mailHogResponse <- mailHogClient.readInbox()

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head shouldBe UserOtpRow(
              otpID = OtpID.assume(userManagementUserArchivePutResponse.body.value.otpID),
              userID = userDetailsRow.userID,
              otp = userOtpRowsAll.head.otp,
              otpType = OtpType.UserArchive,
              data = None,
              createdAt = userOtpRowsAll.head.createdAt,
              updatedAt = userOtpRowsAll.head.updatedAt,
              expiresAt = userOtpRowsAll.head.expiresAt,
            )
            _ = ChronoUnit.SECONDS.between(
              userOtpRowsAll.head.createdAt.value,
              userOtpRowsAll.head.expiresAt.value,
            ) shouldBe (45L +- 1L)
            _ = userActionAttemptRowsAll shouldBe empty
            _ = mailHogResponse.total shouldBe 1
          } yield ()
      }

      "successfully email a new passcode once the resend timer has run out, replacing the pending one and resetting the wrong-try counter" in withContext {
        context =>
          import context.*

          for {
            instantNow        = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            userDetailsRow    = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            userOtpRowPending = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.UserArchive,
              data = None,
              createdAt = CreatedAt(instantNow.minusSeconds(31)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(31)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(14)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.UserArchiveVerifyOTP,
              attempts = Attempts.assume(3),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRowPending))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserArchivePutResponse <- gatewayClient
              .userManagementUserArchivePut[smithy.InternalServerError](Some(accessJwt.accessToken))

            _ = userManagementUserArchivePutResponse.code shouldBe StatusCode.Ok
            _ = userManagementUserArchivePutResponse.body.value.otpExpiresInSeconds shouldBe 45L // application.conf
            _ = userManagementUserArchivePutResponse.body.value.otpResendInSeconds shouldBe 30L  // application.conf

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            mailHogResponse <- mailHogClient.readInbox()

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll should have size 1
            _ = userOtpRowsAll.head shouldBe UserOtpRow(
              otpID = OtpID.assume(userManagementUserArchivePutResponse.body.value.otpID),
              userID = userDetailsRow.userID,
              otp = userOtpRowsAll.head.otp,
              otpType = OtpType.UserArchive,
              data = None,
              createdAt = userOtpRowsAll.head.createdAt,
              updatedAt = userOtpRowsAll.head.updatedAt,
              expiresAt = userOtpRowsAll.head.expiresAt,
            )
            _ = ChronoUnit.SECONDS.between(
              userOtpRowsAll.head.createdAt.value,
              userOtpRowsAll.head.expiresAt.value,
            ) shouldBe (45L +- 1L)
            _ = userActionAttemptRowsAll shouldBe empty
            _ = mailHogResponse.total shouldBe 1
            _ = userOtpRowsAll.head.otpID shouldNot equal(userOtpRowPending.otpID)
          } yield ()
      }

      "successfully email a passcode when the only owned organization is archived" in withContext { context =>
        import context.*

        for {
          userDetailsRow         = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow].copy(isArchived = true)
          organizationUserRow    = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRow.userID,
            userRole = OrganizationUserRole.Owner,
          )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(
            for {
              _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
              _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRow)
            } yield ()
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserArchivePutResponse <- gatewayClient
            .userManagementUserArchivePut[smithy.InternalServerError](Some(accessJwt.accessToken))

          _ = userManagementUserArchivePutResponse.code shouldBe StatusCode.Ok
          _ = userManagementUserArchivePutResponse.body.value.otpExpiresInSeconds shouldBe 45L // application.conf
          _ = userManagementUserArchivePutResponse.body.value.otpResendInSeconds shouldBe 30L  // application.conf

          userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )
          mailHogResponse <- mailHogClient.readInbox()

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
          _ = userOtpRowsAll should have size 1
          _ = userOtpRowsAll.head shouldBe UserOtpRow(
            otpID = OtpID.assume(userManagementUserArchivePutResponse.body.value.otpID),
            userID = userDetailsRow.userID,
            otp = userOtpRowsAll.head.otp,
            otpType = OtpType.UserArchive,
            data = None,
            createdAt = userOtpRowsAll.head.createdAt,
            updatedAt = userOtpRowsAll.head.updatedAt,
            expiresAt = userOtpRowsAll.head.expiresAt,
          )
          _ = ChronoUnit.SECONDS.between(
            userOtpRowsAll.head.createdAt.value,
            userOtpRowsAll.head.expiresAt.value,
          ) shouldBe (45L +- 1L)
          _ = userActionAttemptRowsAll shouldBe empty
          _ = mailHogResponse.total shouldBe 1

          organizationUserRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationUserRowsTesting
          )

          _ = organizationUserRowsAll shouldBe List(organizationUserRow)
        } yield ()
      }

      "fail with a Forbidden when the user owns an active organization, even inside the resend window, storing and sending nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow             = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            userDetailsRow         = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
            organizationUserRow    = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRow.userID,
              userRole = OrganizationUserRole.Owner,
            )
            userOtpRowPending = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.UserArchive,
              data = None,
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRow)
              } yield ()
            )
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRowPending))

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserArchivePutResponse <- gatewayClient
              .userManagementUserArchivePut[smithy.Forbidden](Some(accessJwt.accessToken))

            _ = userManagementUserArchivePutResponse.code shouldBe StatusCode.Forbidden
            _ = userManagementUserArchivePutResponse.body.left.value shouldBe smithy.Forbidden()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            mailHogResponse <- mailHogClient.readInbox()

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRowPending)
            _ = userActionAttemptRowsAll shouldBe empty
            _ = mailHogResponse.total shouldBe 0
          } yield ()
      }

      "fail with a TooManyRequests when asked again before the resend timer runs out, sending and changing nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow        = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            userDetailsRow    = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            userOtpRowPending = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.UserArchive,
              data = None,
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRowPending))

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserArchivePutResponse <- gatewayClient
              .userManagementUserArchivePut[smithy.TooManyRequests](Some(accessJwt.accessToken))

            _ = userManagementUserArchivePutResponse.code shouldBe StatusCode.TooManyRequests
            _ = userManagementUserArchivePutResponse.body.left.value shouldBe smithy.TooManyRequests()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            mailHogResponse <- mailHogClient.readInbox()

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRowPending)
            _ = userActionAttemptRowsAll shouldBe empty
            _ = mailHogResponse.total shouldBe 0
          } yield ()
      }

      "fail with a TooManyRequests when asked again before the resend timer runs out, even with 30 seconds or less left on the pending passcode, sending and changing nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow                       = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpResendElapsedSeconds          = 10L
            otpExpiresInSecondsNearlyExpired = 20L
            userDetailsRow    = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            userOtpRowPending = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otpType = OtpType.UserArchive,
              data = None,
              createdAt = CreatedAt(instantNow.minusSeconds(otpResendElapsedSeconds)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(otpResendElapsedSeconds)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(otpExpiresInSecondsNearlyExpired)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRowPending))

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserArchivePutResponse <- gatewayClient
              .userManagementUserArchivePut[smithy.TooManyRequests](Some(accessJwt.accessToken))

            _ = userManagementUserArchivePutResponse.code shouldBe StatusCode.TooManyRequests
            _ = userManagementUserArchivePutResponse.body.left.value shouldBe smithy.TooManyRequests()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            mailHogResponse <- mailHogClient.readInbox()

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRowPending)
            _ = userActionAttemptRowsAll shouldBe empty
            _ = mailHogResponse.total shouldBe 0
          } yield ()
      }

    }

    "PUT /user-management/user/archive/verify" should {
      "successfully archive the user, deleting all their tokens and emailing the notice" in withContext { context =>
        import context.*

        for {
          instantNow             = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          userDetailsRow         = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
          organizationUserRow    = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRow.userID,
            userRole = OrganizationUserRole.Admin,
          )
          userOtpRow = arbitrarySample[UserOtpRow].copy(
            userID = userDetailsRow.userID,
            otp = Otp.assume("ABC123"),
            otpType = OtpType.UserArchive,
            data = None,
            createdAt = CreatedAt(instantNow.minusSeconds(10)),
            updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
            expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
          )
          userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
            userID = userDetailsRow.userID,
            actionAttemptType = ActionAttemptType.UserArchiveVerifyOTP,
            attempts = Attempts.assume(2),
          )
          userTokenRowRefresh = arbitrarySample[UserTokenRow]
            .copy(userID = userDetailsRow.userID, tokenType = TokenType.RefreshToken)
          userTokenRowResetPassword = arbitrarySample[UserTokenRow]
            .copy(userID = userDetailsRow.userID, tokenType = TokenType.ResetPasswordToken)
          userIDOther              = arbitrarySample[UserID]
          userTokenRowRefreshOther = arbitrarySample[UserTokenRow]
            .copy(userID = userIDOther, tokenType = TokenType.RefreshToken)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(
            for {
              _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
              _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRow)
            } yield ()
          )
          _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
          _ <- postgresClient.executeQuery(
            userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
          )
          _ <- postgresClient.executeQuery(
            for {
              _ <- userTokenQueries.insertUserToken(userTokenRowRefresh)
              _ <- userTokenQueries.insertUserToken(userTokenRowResetPassword)
              _ <- userTokenQueries.insertUserToken(userTokenRowRefreshOther)
            } yield ()
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserArchiveVerifyPutRequest = smithy.UserManagementUserArchiveVerifyPutRequest(
            otpID = userOtpRow.otpID.value,
            otp = userOtpRow.otp.value,
          )

          userManagementUserArchiveVerifyPutResponse <- gatewayClient
            .userManagementUserArchiveVerifyPut[smithy.InternalServerError](
              userManagementUserArchiveVerifyPutRequest,
              Some(accessJwt.accessToken),
            )

          _ = userManagementUserArchiveVerifyPutResponse.code shouldBe StatusCode.NoContent

          userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )
          mailHogResponse <- mailHogClient.readInbox()

          organizationUserRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationUserRowsTesting
          )
          userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

          _ = userDetailsRowsAll should have size 1
          _ = userDetailsRowsAll.head shouldBe userDetailsRow.copy(
            isArchived = true,
            updatedAt = userDetailsRowsAll.head.updatedAt,
          )
          _ = userOtpRowsAll shouldBe List(userOtpRow)
          _ = userActionAttemptRowsAll shouldBe List(
            userActionAttemptRow.copy(
              attempts = Attempts.assume(3),
              updatedAt = userActionAttemptRowsAll.head.updatedAt,
            )
          )
          _ = organizationUserRowsAll shouldBe List(organizationUserRow)
          _ = userTokenRowsAll shouldBe List(userTokenRowRefreshOther)
          _ = mailHogResponse.total shouldBe 1
        } yield ()
      }

      "successfully archive the user on the last allowed attempt" in withContext { context =>
        import context.*

        for {
          instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
          userOtpRow     = arbitrarySample[UserOtpRow].copy(
            userID = userDetailsRow.userID,
            otp = Otp.assume("ABC123"),
            otpType = OtpType.UserArchive,
            data = None,
            createdAt = CreatedAt(instantNow.minusSeconds(10)),
            updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
            expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
          )
          userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
            userID = userDetailsRow.userID,
            actionAttemptType = ActionAttemptType.UserArchiveVerifyOTP,
            attempts = Attempts.assume(5),
          )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
          _ <- postgresClient.executeQuery(
            userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserArchiveVerifyPutRequest = smithy.UserManagementUserArchiveVerifyPutRequest(
            otpID = userOtpRow.otpID.value,
            otp = userOtpRow.otp.value,
          )

          userManagementUserArchiveVerifyPutResponse <- gatewayClient
            .userManagementUserArchiveVerifyPut[smithy.InternalServerError](
              userManagementUserArchiveVerifyPutRequest,
              Some(accessJwt.accessToken),
            )

          _ = userManagementUserArchiveVerifyPutResponse.code shouldBe StatusCode.NoContent

          userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )
          mailHogResponse <- mailHogClient.readInbox()

          _ = userDetailsRowsAll should have size 1
          _ = userDetailsRowsAll.head.isArchived shouldBe true
          _ = userOtpRowsAll shouldBe List(userOtpRow)
          _ = userActionAttemptRowsAll.map(_.attempts) shouldBe List(Attempts.assume(6))
          _ = mailHogResponse.total shouldBe 1
        } yield ()
      }

      "fail with a BadRequest when the passcode is wrong, keeping the passcode and counting the try" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            userOtpRow     = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otp = Otp.assume("ABC123"),
              otpType = OtpType.UserArchive,
              data = None,
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

            userTokenRowRefresh = arbitrarySample[UserTokenRow]
              .copy(userID = userDetailsRow.userID, tokenType = TokenType.RefreshToken)

            _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRowRefresh))

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserArchiveVerifyPutRequest = smithy.UserManagementUserArchiveVerifyPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = "XYZ789",
            )

            userManagementUserArchiveVerifyPutResponse <- gatewayClient
              .userManagementUserArchiveVerifyPut[smithy.BadRequest](
                userManagementUserArchiveVerifyPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserArchiveVerifyPutResponse.code shouldBe StatusCode.BadRequest
            _ = userManagementUserArchiveVerifyPutResponse.body.left.value shouldBe smithy.BadRequest()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            mailHogResponse <- mailHogClient.readInbox()

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll.map(_.attempts) shouldBe List(Attempts.assume(2))
            _ = mailHogResponse.total shouldBe 0

            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = userTokenRowsAll shouldBe List(userTokenRowRefresh)
          } yield ()
      }

      "fail with a ValidationError when the OTP is invalid, counting nothing" in withContext { context =>
        import context.*

        for {
          instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
          userOtpRow     = arbitrarySample[UserOtpRow].copy(
            userID = userDetailsRow.userID,
            otp = Otp.assume("ABC123"),
            otpType = OtpType.UserArchive,
            data = None,
            createdAt = CreatedAt(instantNow.minusSeconds(10)),
            updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
            expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
          )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserArchiveVerifyPutRequest = smithy.UserManagementUserArchiveVerifyPutRequest(
            otpID = userOtpRow.otpID.value,
            otp = "invalid-otp",
          )

          userManagementUserArchiveVerifyPutResponse <- gatewayClient
            .userManagementUserArchiveVerifyPut[smithy.ValidationError](
              userManagementUserArchiveVerifyPutRequest,
              Some(accessJwt.accessToken),
            )

          _ = userManagementUserArchiveVerifyPutResponse.code shouldBe StatusCode.BadRequest
          _ = userManagementUserArchiveVerifyPutResponse.body.left.value shouldBe smithy.ValidationError(invalidFields =
            List(smithy.InvalidField(path = "/otp"))
          )

          userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )
          mailHogResponse <- mailHogClient.readInbox()

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
          _ = userOtpRowsAll shouldBe List(userOtpRow)
          _ = userActionAttemptRowsAll shouldBe empty
          _ = mailHogResponse.total shouldBe 0
        } yield ()
      }

      "fail with an UnauthorizedOtp and delete the passcode when it has expired, counting the try" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            userOtpRow     = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otp = Otp.assume("ABC123"),
              otpType = OtpType.UserArchive,
              data = None,
              createdAt = CreatedAt(instantNow.minusSeconds(50)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(50)),
              expiresAt = ExpiresAt(instantNow.minusSeconds(5)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

            userTokenRowRefresh = arbitrarySample[UserTokenRow]
              .copy(userID = userDetailsRow.userID, tokenType = TokenType.RefreshToken)

            _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRowRefresh))

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserArchiveVerifyPutRequest = smithy.UserManagementUserArchiveVerifyPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

            userManagementUserArchiveVerifyPutResponse <- gatewayClient
              .userManagementUserArchiveVerifyPut[smithy.UnauthorizedOtp](
                userManagementUserArchiveVerifyPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserArchiveVerifyPutResponse.code shouldBe StatusCode.Unauthorized
            _ = userManagementUserArchiveVerifyPutResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            mailHogResponse <- mailHogClient.readInbox()

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll.map(_.attempts) shouldBe List(Attempts.assume(2))
            _ = mailHogResponse.total shouldBe 0

            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = userTokenRowsAll shouldBe List(userTokenRowRefresh)
          } yield ()
      }

      "fail with an UnauthorizedOtp and delete the passcode when the tries are over the limit, even with the correct passcode" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            userOtpRow     = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otp = Otp.assume("ABC123"),
              otpType = OtpType.UserArchive,
              data = None,
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.UserArchiveVerifyOTP,
              attempts = Attempts.assume(6),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserArchiveVerifyPutRequest = smithy.UserManagementUserArchiveVerifyPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

            userManagementUserArchiveVerifyPutResponse <- gatewayClient
              .userManagementUserArchiveVerifyPut[smithy.UnauthorizedOtp](
                userManagementUserArchiveVerifyPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserArchiveVerifyPutResponse.code shouldBe StatusCode.Unauthorized
            _ = userManagementUserArchiveVerifyPutResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            mailHogResponse <- mailHogClient.readInbox()

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll.map(_.attempts) shouldBe List(Attempts.assume(7))
            _ = mailHogResponse.total shouldBe 0
          } yield ()
      }

      "fail with an UnauthorizedOtp when the OTP ID belongs to a replaced or unknown passcode, deleting and counting nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            userOtpRow     = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otp = Otp.assume("ABC123"),
              otpType = OtpType.UserArchive,
              data = None,
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )
            otpIDUnknown = arbitrarySample[OtpID]

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserArchiveVerifyPutRequest = smithy.UserManagementUserArchiveVerifyPutRequest(
              otpID = otpIDUnknown.value,
              otp = userOtpRow.otp.value,
            )

            userManagementUserArchiveVerifyPutResponse <- gatewayClient
              .userManagementUserArchiveVerifyPut[smithy.UnauthorizedOtp](
                userManagementUserArchiveVerifyPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserArchiveVerifyPutResponse.code shouldBe StatusCode.Unauthorized
            _ = userManagementUserArchiveVerifyPutResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            mailHogResponse <- mailHogClient.readInbox()

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll shouldBe empty
            _ = mailHogResponse.total shouldBe 0
          } yield ()
      }

      "fail with an UnauthorizedOtp when no archive is waiting, counting nothing" in withContext { context =>
        import context.*

        for {
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserArchiveVerifyPutRequest = smithy.UserManagementUserArchiveVerifyPutRequest(
            otpID = arbitrarySample[OtpID].value,
            otp = "ABC123",
          )

          userManagementUserArchiveVerifyPutResponse <- gatewayClient
            .userManagementUserArchiveVerifyPut[smithy.UnauthorizedOtp](
              userManagementUserArchiveVerifyPutRequest,
              Some(accessJwt.accessToken),
            )

          _ = userManagementUserArchiveVerifyPutResponse.code shouldBe StatusCode.Unauthorized
          _ = userManagementUserArchiveVerifyPutResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

          userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )
          mailHogResponse <- mailHogClient.readInbox()

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
          _ = userOtpRowsAll shouldBe empty
          _ = userActionAttemptRowsAll shouldBe empty
          _ = mailHogResponse.total shouldBe 0
        } yield ()
      }

      "fail with an UnauthorizedOtp when the OTP ID belongs to another user's archive passcode, deleting and counting nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow          = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            userDetailsRow      = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            userDetailsRowOther = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            userOtpRowOther     = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRowOther.userID,
              otp = Otp.assume("ABC123"),
              otpType = OtpType.UserArchive,
              data = None,
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowOther))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRowOther))

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserArchiveVerifyPutRequest = smithy.UserManagementUserArchiveVerifyPutRequest(
              otpID = userOtpRowOther.otpID.value,
              otp = userOtpRowOther.otp.value,
            )

            userManagementUserArchiveVerifyPutResponse <- gatewayClient
              .userManagementUserArchiveVerifyPut[smithy.UnauthorizedOtp](
                userManagementUserArchiveVerifyPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserArchiveVerifyPutResponse.code shouldBe StatusCode.Unauthorized
            _ = userManagementUserArchiveVerifyPutResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            mailHogResponse <- mailHogClient.readInbox()

            _ = userDetailsRowsAll should contain theSameElementsAs List(userDetailsRow, userDetailsRowOther)
            _ = userOtpRowsAll shouldBe List(userOtpRowOther)
            _ = userActionAttemptRowsAll shouldBe empty
            _ = mailHogResponse.total shouldBe 0
          } yield ()
      }

      "fail with an UnauthorizedOtp when the OTP ID belongs to the user's own passcode of another type, deleting and counting nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            userOtpRowPhoneNumberChange = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otp = Otp.assume("ABC123"),
              otpType = OtpType.PhoneNumberChange,
              data = Some(UserOtpData.PhoneNumberChange(arbitrarySample[PhoneNumber])),
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRowPhoneNumberChange))

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserArchiveVerifyPutRequest = smithy.UserManagementUserArchiveVerifyPutRequest(
              otpID = userOtpRowPhoneNumberChange.otpID.value,
              otp = userOtpRowPhoneNumberChange.otp.value,
            )

            userManagementUserArchiveVerifyPutResponse <- gatewayClient
              .userManagementUserArchiveVerifyPut[smithy.UnauthorizedOtp](
                userManagementUserArchiveVerifyPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserArchiveVerifyPutResponse.code shouldBe StatusCode.Unauthorized
            _ = userManagementUserArchiveVerifyPutResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            mailHogResponse <- mailHogClient.readInbox()

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRowPhoneNumberChange)
            _ = userActionAttemptRowsAll shouldBe empty
            _ = mailHogResponse.total shouldBe 0
          } yield ()
      }

      "fail with a Forbidden when the user owns an active organization again, keeping the passcode and counting the try" in withContext {
        context =>
          import context.*

          for {
            instantNow             = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            userDetailsRow         = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
            organizationUserRow    = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRow.userID,
              userRole = OrganizationUserRole.Owner,
            )
            userOtpRow = arbitrarySample[UserOtpRow].copy(
              userID = userDetailsRow.userID,
              otp = Otp.assume("ABC123"),
              otpType = OtpType.UserArchive,
              data = None,
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRow)
              } yield ()
            )
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))

            userTokenRowRefresh = arbitrarySample[UserTokenRow]
              .copy(userID = userDetailsRow.userID, tokenType = TokenType.RefreshToken)

            _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRowRefresh))

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserArchiveVerifyPutRequest = smithy.UserManagementUserArchiveVerifyPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

            userManagementUserArchiveVerifyPutResponse <- gatewayClient
              .userManagementUserArchiveVerifyPut[smithy.Forbidden](
                userManagementUserArchiveVerifyPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserArchiveVerifyPutResponse.code shouldBe StatusCode.Forbidden
            _ = userManagementUserArchiveVerifyPutResponse.body.left.value shouldBe smithy.Forbidden()

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            mailHogResponse <- mailHogClient.readInbox()

            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll.map(_.attempts) shouldBe List(Attempts.assume(2))
            _ = organizationUserRowsAll shouldBe List(organizationUserRow)
            _ = mailHogResponse.total shouldBe 0

            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = userTokenRowsAll shouldBe List(userTokenRowRefresh)
          } yield ()
      }

    }

    "PUT /user-management/user/sign-out" should {
      "successfully delete all of the user's stored tokens, keeping another user's tokens, the profile, passcodes and counters and sending no email" in withContext {
        context =>
          import context.*

          for {
            userDetailsRow       = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            userOtpRow           = arbitrarySample[UserOtpRow].copy(userID = userDetailsRow.userID)
            userActionAttemptRow = arbitrarySample[UserActionAttemptRow].copy(userID = userDetailsRow.userID)
            userTokenRowRefresh  = arbitrarySample[UserTokenRow]
              .copy(userID = userDetailsRow.userID, tokenType = TokenType.RefreshToken)
            userTokenRowResetPassword = arbitrarySample[UserTokenRow]
              .copy(userID = userDetailsRow.userID, tokenType = TokenType.ResetPasswordToken)
            userIDOther              = arbitrarySample[UserID]
            userTokenRowRefreshOther = arbitrarySample[UserTokenRow]
              .copy(userID = userIDOther, tokenType = TokenType.RefreshToken)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
            )
            _ <- postgresClient.executeQuery(
              for {
                _ <- userTokenQueries.insertUserToken(userTokenRowRefresh)
                _ <- userTokenQueries.insertUserToken(userTokenRowResetPassword)
                _ <- userTokenQueries.insertUserToken(userTokenRowRefreshOther)
              } yield ()
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserSignOutPutResponse <- gatewayClient
              .userManagementUserSignOutPut[smithy.InternalServerError](Some(accessJwt.accessToken))

            _ = userManagementUserSignOutPutResponse.code shouldBe StatusCode.NoContent

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll shouldBe List(userActionAttemptRow)
            _ = userTokenRowsAll shouldBe List(userTokenRowRefreshOther)

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0
          } yield ()
      }

      "successfully sign out a user with no stored tokens" in withContext { context =>
        import context.*

        for {
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserSignOutPutResponse <- gatewayClient
            .userManagementUserSignOutPut[smithy.InternalServerError](Some(accessJwt.accessToken))

          _ = userManagementUserSignOutPutResponse.code shouldBe StatusCode.NoContent

          userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userTokenRowsAll   <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
          _ = userTokenRowsAll shouldBe empty
        } yield ()
      }

      "successfully sign out again with the same access token" in withContext { context =>
        import context.*

        for {
          userDetailsRow      = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
          userTokenRowRefresh = arbitrarySample[UserTokenRow]
            .copy(userID = userDetailsRow.userID, tokenType = TokenType.RefreshToken)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRowRefresh))

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserSignOutPutResponseFirst <- gatewayClient
            .userManagementUserSignOutPut[smithy.InternalServerError](Some(accessJwt.accessToken))
          userManagementUserSignOutPutResponseSecond <- gatewayClient
            .userManagementUserSignOutPut[smithy.InternalServerError](Some(accessJwt.accessToken))

          _ = userManagementUserSignOutPutResponseFirst.code shouldBe StatusCode.NoContent
          _ = userManagementUserSignOutPutResponseSecond.code shouldBe StatusCode.NoContent

          userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userTokenRowsAll   <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
          _ = userTokenRowsAll shouldBe empty
        } yield ()
      }
    }

    "PUT /user-management/user/password" should {
      "successfully change the password, replace the user's tokens with one new refresh token, clear the try count and send the confirmation email" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            passwordOld    = Password.assume("PasswordOld1!")
            passwordNew    = Password.assume("PasswordNew2!")
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)

            passwordHashOld <- passwordService.hashPassword(passwordOld)

            userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(
              userID = userDetailsRow.userID,
              passwordHash = passwordHashOld,
              createdAt = CreatedAt(instantNow.minusSeconds(60)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(60)),
            )
            userActionAttemptRowPasswordChange = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PasswordChange,
              attempts = Attempts.assume(2),
            )
            userTokenRowRefresh = arbitrarySample[UserTokenRow]
              .copy(userID = userDetailsRow.userID, tokenType = TokenType.RefreshToken)
            userTokenRowResetPassword = arbitrarySample[UserTokenRow]
              .copy(userID = userDetailsRow.userID, tokenType = TokenType.ResetPasswordToken)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userCredentialsQueries.insertUserCredentials(userCredentialsRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowPasswordChange)
            )
            _ <- postgresClient.executeQuery(
              for {
                _ <- userTokenQueries.insertUserToken(userTokenRowRefresh)
                _ <- userTokenQueries.insertUserToken(userTokenRowResetPassword)
              } yield ()
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPasswordPutRequest = smithy.UserManagementUserPasswordPutRequest(
              passwordOld = passwordOld.value,
              passwordNew = passwordNew.value,
            )

            userManagementUserPasswordPutResponse <- gatewayClient
              .userManagementUserPasswordPut[smithy.InternalServerError](
                userManagementUserPasswordPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPasswordPutResponse.code shouldBe StatusCode.Ok
            _ = userManagementUserPasswordPutResponse.body.value.accessTokenExpiresInSeconds shouldBe
              15.minutes.toSeconds

            authedUserAccess <- jwtService.verifyAccessToken(
              AccessToken.assume(userManagementUserPasswordPutResponse.body.value.accessToken)
            )
            authedUserRefresh <- jwtService.verifyRefreshToken(
              RefreshToken.assume(userManagementUserPasswordPutResponse.body.value.refreshToken)
            )

            _ = authedUserAccess.userID shouldBe userDetailsRow.userID
            _ = authedUserRefresh.userID shouldBe userDetailsRow.userID

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 1

            userDetailsRowsAll       <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userCredentialsRowsAll   <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userCredentialsRowsAll should have size 1
            _ = userCredentialsRowsAll.head shouldBe userCredentialsRow.copy(
              passwordHash = userCredentialsRowsAll.head.passwordHash,
              updatedAt = userCredentialsRowsAll.head.updatedAt,
            )
            _ = userCredentialsRowsAll.head.updatedAt shouldNot equal(userCredentialsRow.updatedAt)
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

            isPasswordNewVerified <- passwordService.verifyPassword(
              passwordNew,
              userCredentialsRowsAll.head.passwordHash,
            )
            isPasswordOldVerified <- passwordService.verifyPassword(
              passwordOld,
              userCredentialsRowsAll.head.passwordHash,
            )

            _ = isPasswordNewVerified shouldBe true
            _ = isPasswordOldVerified shouldBe false
          } yield ()
      }

      "successfully change the password when the new password is the same as the old one" in withContext { context =>
        import context.*

        for {
          instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          passwordOld    = Password.assume("PasswordOld1!")
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)

          passwordHashOld <- passwordService.hashPassword(passwordOld)

          userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(
            userID = userDetailsRow.userID,
            passwordHash = passwordHashOld,
            createdAt = CreatedAt(instantNow.minusSeconds(60)),
            updatedAt = UpdatedAt(instantNow.minusSeconds(60)),
          )
          userTokenRowRefresh = arbitrarySample[UserTokenRow]
            .copy(userID = userDetailsRow.userID, tokenType = TokenType.RefreshToken)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(userCredentialsQueries.insertUserCredentials(userCredentialsRow))
          _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRowRefresh))

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserPasswordPutRequest = smithy.UserManagementUserPasswordPutRequest(
            passwordOld = passwordOld.value,
            passwordNew = passwordOld.value,
          )

          userManagementUserPasswordPutResponse <- gatewayClient
            .userManagementUserPasswordPut[smithy.InternalServerError](
              userManagementUserPasswordPutRequest,
              Some(accessJwt.accessToken),
            )

          _ = userManagementUserPasswordPutResponse.code shouldBe StatusCode.Ok

          authedUserRefresh <- jwtService.verifyRefreshToken(
            RefreshToken.assume(userManagementUserPasswordPutResponse.body.value.refreshToken)
          )

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 1

          userCredentialsRowsAll <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)
          userTokenRowsAll       <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

          _ = userCredentialsRowsAll should have size 1
          _ = userCredentialsRowsAll.head shouldBe userCredentialsRow.copy(
            passwordHash = userCredentialsRowsAll.head.passwordHash,
            updatedAt = userCredentialsRowsAll.head.updatedAt,
          )
          _ = userCredentialsRowsAll.head.updatedAt shouldNot equal(userCredentialsRow.updatedAt)
          _ = userTokenRowsAll shouldBe List(
            UserTokenRow(
              tokenID = authedUserRefresh.tokenID,
              userID = userDetailsRow.userID,
              tokenType = TokenType.RefreshToken,
              createdAt = userTokenRowsAll.head.createdAt,
              expiresAt = userTokenRowsAll.head.expiresAt,
            )
          )

          isPasswordOldVerified <- passwordService.verifyPassword(
            passwordOld,
            userCredentialsRowsAll.head.passwordHash,
          )

          _ = isPasswordOldVerified shouldBe true
        } yield ()
      }

      "successfully change the password on the last allowed try" in withContext { context =>
        import context.*

        for {
          instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          passwordOld    = Password.assume("PasswordOld1!")
          passwordNew    = Password.assume("PasswordNew2!")
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)

          passwordHashOld <- passwordService.hashPassword(passwordOld)

          userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(
            userID = userDetailsRow.userID,
            passwordHash = passwordHashOld,
          )
          userActionAttemptRowPasswordChange = arbitrarySample[UserActionAttemptRow].copy(
            userID = userDetailsRow.userID,
            actionAttemptType = ActionAttemptType.PasswordChange,
            attempts = Attempts.assume(10),
            updatedAt = UpdatedAt(instantNow),
          )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(userCredentialsQueries.insertUserCredentials(userCredentialsRow))
          _ <- postgresClient.executeQuery(
            userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowPasswordChange)
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserPasswordPutRequest = smithy.UserManagementUserPasswordPutRequest(
            passwordOld = passwordOld.value,
            passwordNew = passwordNew.value,
          )

          userManagementUserPasswordPutResponse <- gatewayClient
            .userManagementUserPasswordPut[smithy.InternalServerError](
              userManagementUserPasswordPutRequest,
              Some(accessJwt.accessToken),
            )

          _ = userManagementUserPasswordPutResponse.code shouldBe StatusCode.Ok

          userCredentialsRowsAll   <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )

          _ = userCredentialsRowsAll should have size 1
          _ = userActionAttemptRowsAll shouldBe empty

          isPasswordNewVerified <- passwordService.verifyPassword(
            passwordNew,
            userCredentialsRowsAll.head.passwordHash,
          )

          _ = isPasswordNewVerified shouldBe true
        } yield ()
      }

      "successfully change the password once the block has lapsed" in withContext { context =>
        import context.*

        for {
          instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          passwordOld    = Password.assume("PasswordOld1!")
          passwordNew    = Password.assume("PasswordNew2!")
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)

          passwordHashOld <- passwordService.hashPassword(passwordOld)

          userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(
            userID = userDetailsRow.userID,
            passwordHash = passwordHashOld,
          )
          userActionAttemptRowPasswordChange = arbitrarySample[UserActionAttemptRow].copy(
            userID = userDetailsRow.userID,
            actionAttemptType = ActionAttemptType.PasswordChange,
            attempts = Attempts.assume(11),
            updatedAt = UpdatedAt(instantNow.minusSeconds(16.minutes.toSeconds)),
          )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(userCredentialsQueries.insertUserCredentials(userCredentialsRow))
          _ <- postgresClient.executeQuery(
            userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowPasswordChange)
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserPasswordPutRequest = smithy.UserManagementUserPasswordPutRequest(
            passwordOld = passwordOld.value,
            passwordNew = passwordNew.value,
          )

          userManagementUserPasswordPutResponse <- gatewayClient
            .userManagementUserPasswordPut[smithy.InternalServerError](
              userManagementUserPasswordPutRequest,
              Some(accessJwt.accessToken),
            )

          _ = userManagementUserPasswordPutResponse.code shouldBe StatusCode.Ok

          userCredentialsRowsAll   <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )

          _ = userCredentialsRowsAll should have size 1
          _ = userActionAttemptRowsAll shouldBe empty

          isPasswordNewVerified <- passwordService.verifyPassword(
            passwordNew,
            userCredentialsRowsAll.head.passwordHash,
          )

          _ = isPasswordNewVerified shouldBe true
        } yield ()
      }

      "successfully change the password while the sign-in counter is over its limit, leaving that counter untouched" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            passwordOld    = Password.assume("PasswordOld1!")
            passwordNew    = Password.assume("PasswordNew2!")
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)

            passwordHashOld <- passwordService.hashPassword(passwordOld)

            userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(
              userID = userDetailsRow.userID,
              passwordHash = passwordHashOld,
            )
            userActionAttemptRowSignIn = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.SignIn,
              attempts = Attempts.assume(12),
              updatedAt = UpdatedAt(instantNow),
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userCredentialsQueries.insertUserCredentials(userCredentialsRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowSignIn)
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPasswordPutRequest = smithy.UserManagementUserPasswordPutRequest(
              passwordOld = passwordOld.value,
              passwordNew = passwordNew.value,
            )

            userManagementUserPasswordPutResponse <- gatewayClient
              .userManagementUserPasswordPut[smithy.InternalServerError](
                userManagementUserPasswordPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPasswordPutResponse.code shouldBe StatusCode.Ok

            userCredentialsRowsAll   <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userCredentialsRowsAll should have size 1
            _ = userActionAttemptRowsAll shouldBe List(userActionAttemptRowSignIn)

            isPasswordNewVerified <- passwordService.verifyPassword(
              passwordNew,
              userCredentialsRowsAll.head.passwordHash,
            )

            _ = isPasswordNewVerified shouldBe true
          } yield ()
      }

      "fail with a BadRequest when the old password is wrong, counting the try and keeping the password and the tokens" in withContext {
        context =>
          import context.*

          for {
            passwordOld    = Password.assume("PasswordOld1!")
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)

            passwordHashOld <- passwordService.hashPassword(passwordOld)

            userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(
              userID = userDetailsRow.userID,
              passwordHash = passwordHashOld,
            )
            userTokenRowRefresh = arbitrarySample[UserTokenRow]
              .copy(userID = userDetailsRow.userID, tokenType = TokenType.RefreshToken)
            userTokenRowResetPassword = arbitrarySample[UserTokenRow]
              .copy(userID = userDetailsRow.userID, tokenType = TokenType.ResetPasswordToken)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userCredentialsQueries.insertUserCredentials(userCredentialsRow))
            _ <- postgresClient.executeQuery(
              for {
                _ <- userTokenQueries.insertUserToken(userTokenRowRefresh)
                _ <- userTokenQueries.insertUserToken(userTokenRowResetPassword)
              } yield ()
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPasswordPutRequest = smithy.UserManagementUserPasswordPutRequest(
              passwordOld = "PasswordWrong3!",
              passwordNew = "PasswordNew2!",
            )

            userManagementUserPasswordPutResponse <- gatewayClient
              .userManagementUserPasswordPut[smithy.BadRequest](
                userManagementUserPasswordPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPasswordPutResponse.code shouldBe StatusCode.BadRequest
            _ = userManagementUserPasswordPutResponse.body.left.value shouldBe smithy.BadRequest()

            userCredentialsRowsAll   <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = userCredentialsRowsAll shouldBe List(userCredentialsRow)
            _ = userActionAttemptRowsAll should have size 1
            _ = userActionAttemptRowsAll.head shouldBe UserActionAttemptRow(
              actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PasswordChange,
              attempts = Attempts.assume(2),
              createdAt = userActionAttemptRowsAll.head.createdAt,
              updatedAt = userActionAttemptRowsAll.head.updatedAt,
            )
            _ = userTokenRowsAll should contain theSameElementsAs List(userTokenRowRefresh, userTokenRowResetPassword)

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0
          } yield ()
      }

      "fail with a ValidationError when the new password breaks the rules, counting and changing nothing" in withContext {
        context =>
          import context.*

          for {
            passwordOld    = Password.assume("PasswordOld1!")
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)

            passwordHashOld <- passwordService.hashPassword(passwordOld)

            userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(
              userID = userDetailsRow.userID,
              passwordHash = passwordHashOld,
            )
            userTokenRowRefresh = arbitrarySample[UserTokenRow]
              .copy(userID = userDetailsRow.userID, tokenType = TokenType.RefreshToken)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userCredentialsQueries.insertUserCredentials(userCredentialsRow))
            _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRowRefresh))

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPasswordPutRequest = smithy.UserManagementUserPasswordPutRequest(
              passwordOld = passwordOld.value,
              passwordNew = "short",
            )

            userManagementUserPasswordPutResponse <- gatewayClient
              .userManagementUserPasswordPut[smithy.ValidationError](
                userManagementUserPasswordPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPasswordPutResponse.code shouldBe StatusCode.BadRequest
            _ = userManagementUserPasswordPutResponse.body.left.value shouldBe
              smithy.ValidationError(invalidFields = List(smithy.InvalidField(path = "/passwordNew")))

            userCredentialsRowsAll   <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = userCredentialsRowsAll shouldBe List(userCredentialsRow)
            _ = userActionAttemptRowsAll shouldBe empty
            _ = userTokenRowsAll shouldBe List(userTokenRowRefresh)

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0
          } yield ()
      }

      "fail with a ValidationError when the old password breaks the rules, counting and changing nothing" in withContext {
        context =>
          import context.*

          for {
            passwordOld    = Password.assume("PasswordOld1!")
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)

            passwordHashOld <- passwordService.hashPassword(passwordOld)

            userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(
              userID = userDetailsRow.userID,
              passwordHash = passwordHashOld,
            )
            userTokenRowRefresh = arbitrarySample[UserTokenRow]
              .copy(userID = userDetailsRow.userID, tokenType = TokenType.RefreshToken)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userCredentialsQueries.insertUserCredentials(userCredentialsRow))
            _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRowRefresh))

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPasswordPutRequest = smithy.UserManagementUserPasswordPutRequest(
              passwordOld = "short",
              passwordNew = "PasswordNew2!",
            )

            userManagementUserPasswordPutResponse <- gatewayClient
              .userManagementUserPasswordPut[smithy.ValidationError](
                userManagementUserPasswordPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPasswordPutResponse.code shouldBe StatusCode.BadRequest
            _ = userManagementUserPasswordPutResponse.body.left.value shouldBe
              smithy.ValidationError(invalidFields = List(smithy.InvalidField(path = "/passwordOld")))

            userCredentialsRowsAll   <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = userCredentialsRowsAll shouldBe List(userCredentialsRow)
            _ = userActionAttemptRowsAll shouldBe empty
            _ = userTokenRowsAll shouldBe List(userTokenRowRefresh)

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0
          } yield ()
      }

      "fail with a TooManyRequests while blocked, even with the right old password, counting the try and keeping the password and the tokens" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            passwordOld    = Password.assume("PasswordOld1!")
            passwordNew    = Password.assume("PasswordNew2!")
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)

            passwordHashOld <- passwordService.hashPassword(passwordOld)

            userCredentialsRow = arbitrarySample[UserCredentialsRow].copy(
              userID = userDetailsRow.userID,
              passwordHash = passwordHashOld,
            )
            userActionAttemptRowPasswordChange = arbitrarySample[UserActionAttemptRow].copy(
              userID = userDetailsRow.userID,
              actionAttemptType = ActionAttemptType.PasswordChange,
              attempts = Attempts.assume(11),
              updatedAt = UpdatedAt(instantNow.minusSeconds(60)),
            )
            userTokenRowRefresh = arbitrarySample[UserTokenRow]
              .copy(userID = userDetailsRow.userID, tokenType = TokenType.RefreshToken)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userCredentialsQueries.insertUserCredentials(userCredentialsRow))
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRowPasswordChange)
            )
            _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRowRefresh))

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPasswordPutRequest = smithy.UserManagementUserPasswordPutRequest(
              passwordOld = passwordOld.value,
              passwordNew = passwordNew.value,
            )

            userManagementUserPasswordPutResponse <- gatewayClient
              .userManagementUserPasswordPut[smithy.TooManyRequests](
                userManagementUserPasswordPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPasswordPutResponse.code shouldBe StatusCode.TooManyRequests
            _ = userManagementUserPasswordPutResponse.body.left.value shouldBe smithy.TooManyRequests()

            userCredentialsRowsAll   <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = userCredentialsRowsAll shouldBe List(userCredentialsRow)
            _ = userActionAttemptRowsAll shouldBe List(
              userActionAttemptRowPasswordChange.copy(
                attempts = Attempts.assume(12),
                updatedAt = userActionAttemptRowsAll.head.updatedAt,
              )
            )
            _ = userActionAttemptRowsAll.head.updatedAt shouldNot equal(userActionAttemptRowPasswordChange.updatedAt)
            _ = userTokenRowsAll shouldBe List(userTokenRowRefresh)

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0
          } yield ()
      }
    }

    "middleware" should {
      "fail with an Unauthorized when the access token is missing on every endpoint" in withContext { context =>
        import context.*

        for {
          userManagementUserPutRequest            = smithy.UserManagementUserPutRequest(fullName = "Full Name")
          userManagementUserPhoneNumberPutRequest =
            arbitrarySample[smithy.UserManagementUserPhoneNumberPutRequest]
          userManagementUserPhoneNumberVerifyPutRequest =
            arbitrarySample[smithy.UserManagementUserPhoneNumberVerifyPutRequest]

          userManagementUserArchiveVerifyPutRequest =

            arbitrarySample[smithy.UserManagementUserArchiveVerifyPutRequest]
          userManagementUserPasswordPutRequest = arbitrarySample[smithy.UserManagementUserPasswordPutRequest]

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.userManagementUserGet[smithy.Unauthorized](None),
              gatewayClient.userManagementUserPut[smithy.Unauthorized](userManagementUserPutRequest, None),
              gatewayClient.userManagementUserPhoneNumberPut[smithy.Unauthorized](
                userManagementUserPhoneNumberPutRequest,
                None,
              ),
              gatewayClient.userManagementUserPhoneNumberVerifyPut[smithy.Unauthorized](
                userManagementUserPhoneNumberVerifyPutRequest,
                None,
              ),
              gatewayClient.userManagementUserArchivePut[smithy.Unauthorized](None),
              gatewayClient.userManagementUserArchiveVerifyPut[smithy.Unauthorized](
                userManagementUserArchiveVerifyPutRequest,
                None,
              ),
              gatewayClient.userManagementUserSignOutPut[smithy.Unauthorized](None),
              gatewayClient.userManagementUserPasswordPut[smithy.Unauthorized](
                userManagementUserPasswordPutRequest,
                None,
              ),
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.Unauthorized)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.Unauthorized()))

          userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll     <- postgresClient.executeQuery(
            userOtpQueries.getAllUserOtpsTesting
          )
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )

          _ = userDetailsRowsAll shouldBe empty
          _ = userOtpRowsAll shouldBe empty
          _ = userActionAttemptRowsAll shouldBe empty
        } yield ()
      }

      "fail with an Unauthorized when the access token is invalid on every endpoint" in withContext { context =>
        import context.*

        for {
          userManagementUserPutRequest            = smithy.UserManagementUserPutRequest(fullName = "Full Name")
          userManagementUserPhoneNumberPutRequest =
            arbitrarySample[smithy.UserManagementUserPhoneNumberPutRequest]
          userManagementUserPhoneNumberVerifyPutRequest =
            arbitrarySample[smithy.UserManagementUserPhoneNumberVerifyPutRequest]
          accessTokenInvalid = AccessToken("invalidtoken")

          userManagementUserArchiveVerifyPutRequest =

            arbitrarySample[smithy.UserManagementUserArchiveVerifyPutRequest]
          userManagementUserPasswordPutRequest = arbitrarySample[smithy.UserManagementUserPasswordPutRequest]

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.userManagementUserGet[smithy.Unauthorized](Some(accessTokenInvalid)),
              gatewayClient.userManagementUserPut[smithy.Unauthorized](
                userManagementUserPutRequest,
                Some(accessTokenInvalid),
              ),
              gatewayClient.userManagementUserPhoneNumberPut[smithy.Unauthorized](
                userManagementUserPhoneNumberPutRequest,
                Some(accessTokenInvalid),
              ),
              gatewayClient.userManagementUserPhoneNumberVerifyPut[smithy.Unauthorized](
                userManagementUserPhoneNumberVerifyPutRequest,
                Some(accessTokenInvalid),
              ),
              gatewayClient.userManagementUserArchivePut[smithy.Unauthorized](Some(accessTokenInvalid)),
              gatewayClient.userManagementUserArchiveVerifyPut[smithy.Unauthorized](
                userManagementUserArchiveVerifyPutRequest,
                Some(accessTokenInvalid),
              ),
              gatewayClient.userManagementUserSignOutPut[smithy.Unauthorized](Some(accessTokenInvalid)),
              gatewayClient.userManagementUserPasswordPut[smithy.Unauthorized](
                userManagementUserPasswordPutRequest,
                Some(accessTokenInvalid),
              ),
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.Unauthorized)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.Unauthorized()))

          userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll     <- postgresClient.executeQuery(
            userOtpQueries.getAllUserOtpsTesting
          )
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )

          _ = userDetailsRowsAll shouldBe empty
          _ = userOtpRowsAll shouldBe empty
          _ = userActionAttemptRowsAll shouldBe empty
        } yield ()
      }

      "fail with an Unauthorized when a stored refresh token is sent as the access token on every endpoint" in withContext {
        context =>
          import context.*

          for {
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

            refreshJwt <- jwtService.generateRefreshToken(userDetailsRow.userID)

            userTokenRow = arbitrarySample[UserTokenRow].copy(
              tokenID = refreshJwt.tokenID,
              userID = userDetailsRow.userID,
              tokenType = TokenType.RefreshToken,
              expiresAt = refreshJwt.expiresAt,
            )

            _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRow))

            userManagementUserPutRequest            = smithy.UserManagementUserPutRequest(fullName = "Full Name")
            userManagementUserPhoneNumberPutRequest =
              arbitrarySample[smithy.UserManagementUserPhoneNumberPutRequest]
            userManagementUserPhoneNumberVerifyPutRequest =
              arbitrarySample[smithy.UserManagementUserPhoneNumberVerifyPutRequest]
            userManagementUserArchiveVerifyPutRequest =
              arbitrarySample[smithy.UserManagementUserArchiveVerifyPutRequest]
            userManagementUserPasswordPutRequest = arbitrarySample[smithy.UserManagementUserPasswordPutRequest]
            accessTokenRefresh                   = AccessToken.assume(refreshJwt.refreshToken.value)

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.userManagementUserGet[smithy.Unauthorized](Some(accessTokenRefresh)),
                gatewayClient.userManagementUserPut[smithy.Unauthorized](
                  userManagementUserPutRequest,
                  Some(accessTokenRefresh),
                ),
                gatewayClient.userManagementUserPhoneNumberPut[smithy.Unauthorized](
                  userManagementUserPhoneNumberPutRequest,
                  Some(accessTokenRefresh),
                ),
                gatewayClient.userManagementUserPhoneNumberVerifyPut[smithy.Unauthorized](
                  userManagementUserPhoneNumberVerifyPutRequest,
                  Some(accessTokenRefresh),
                ),
                gatewayClient.userManagementUserArchivePut[smithy.Unauthorized](Some(accessTokenRefresh)),
                gatewayClient.userManagementUserArchiveVerifyPut[smithy.Unauthorized](
                  userManagementUserArchiveVerifyPutRequest,
                  Some(accessTokenRefresh),
                ),
                gatewayClient.userManagementUserSignOutPut[smithy.Unauthorized](Some(accessTokenRefresh)),
                gatewayClient.userManagementUserPasswordPut[smithy.Unauthorized](
                  userManagementUserPasswordPutRequest,
                  Some(accessTokenRefresh),
                ),
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.Unauthorized)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.Unauthorized()))

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe empty
            _ = userTokenRowsAll shouldBe List(userTokenRow)
          } yield ()
      }

      "fail with an Unauthorized when a stored reset password token is sent as the access token on every endpoint" in withContext {
        context =>
          import context.*

          for {
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

            resetPasswordJwt <- jwtService.generateResetPasswordToken(userDetailsRow.userID)

            userTokenRow = arbitrarySample[UserTokenRow].copy(
              tokenID = resetPasswordJwt.tokenID,
              userID = userDetailsRow.userID,
              tokenType = TokenType.ResetPasswordToken,
              expiresAt = resetPasswordJwt.expiresAt,
            )

            _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRow))

            userManagementUserPutRequest            = smithy.UserManagementUserPutRequest(fullName = "Full Name")
            userManagementUserPhoneNumberPutRequest =
              arbitrarySample[smithy.UserManagementUserPhoneNumberPutRequest]
            userManagementUserPhoneNumberVerifyPutRequest =
              arbitrarySample[smithy.UserManagementUserPhoneNumberVerifyPutRequest]
            userManagementUserArchiveVerifyPutRequest =
              arbitrarySample[smithy.UserManagementUserArchiveVerifyPutRequest]
            userManagementUserPasswordPutRequest = arbitrarySample[smithy.UserManagementUserPasswordPutRequest]
            accessTokenResetPassword             = AccessToken.assume(resetPasswordJwt.resetPasswordToken.value)

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.userManagementUserGet[smithy.Unauthorized](Some(accessTokenResetPassword)),
                gatewayClient.userManagementUserPut[smithy.Unauthorized](
                  userManagementUserPutRequest,
                  Some(accessTokenResetPassword),
                ),
                gatewayClient.userManagementUserPhoneNumberPut[smithy.Unauthorized](
                  userManagementUserPhoneNumberPutRequest,
                  Some(accessTokenResetPassword),
                ),
                gatewayClient.userManagementUserPhoneNumberVerifyPut[smithy.Unauthorized](
                  userManagementUserPhoneNumberVerifyPutRequest,
                  Some(accessTokenResetPassword),
                ),
                gatewayClient.userManagementUserArchivePut[smithy.Unauthorized](Some(accessTokenResetPassword)),
                gatewayClient.userManagementUserArchiveVerifyPut[smithy.Unauthorized](
                  userManagementUserArchiveVerifyPutRequest,
                  Some(accessTokenResetPassword),
                ),
                gatewayClient.userManagementUserSignOutPut[smithy.Unauthorized](Some(accessTokenResetPassword)),
                gatewayClient.userManagementUserPasswordPut[smithy.Unauthorized](
                  userManagementUserPasswordPutRequest,
                  Some(accessTokenResetPassword),
                ),
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.Unauthorized)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.Unauthorized()))

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )
            userTokenRowsAll <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe empty
            _ = userTokenRowsAll shouldBe List(userTokenRow)
          } yield ()
      }

      "fail with a Forbidden when the user has not finished onboarding on every endpoint" in withContext { context =>
        import context.*

        for {
          instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          onboardStageInvalid <- Random
            .shuffle(OnboardStage.values.toList diff OnboardStage.completedStages)
            .map(_.head)
          phoneNumber = PhoneNumber(
            PhoneRegion.assume("CY"),
            PhoneCountryCode.assume("+357"),
            PhoneNationalNumber.assume("99135215"),
            PhoneNumberE164.assume("+35799135215"),
          )
          phoneNumberNew = PhoneNumber(
            PhoneRegion.assume("GB"),
            PhoneCountryCode.assume("+44"),
            PhoneNationalNumber.assume("7734737752"),
            PhoneNumberE164.assume("+447734737752"),
          )
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(
            fullName = Some(FullName.assume("Full Name")),
            phoneNumber = Some(phoneNumber),
            onboardStage = onboardStageInvalid,
          )
          userOtpRow = arbitrarySample[UserOtpRow].copy(
            userID = userDetailsRow.userID,
            otpType = OtpType.PhoneNumberChange,
            data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
            createdAt = CreatedAt(instantNow.minusSeconds(10)),
            updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
            expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
          )
          userCredentialsRow  = arbitrarySample[UserCredentialsRow].copy(userID = userDetailsRow.userID)
          userTokenRowRefresh = arbitrarySample[UserTokenRow]
            .copy(userID = userDetailsRow.userID, tokenType = TokenType.RefreshToken)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(
            userOtpQueries.insertUserOtp(userOtpRow)
          )
          _ <- postgresClient.executeQuery(userCredentialsQueries.insertUserCredentials(userCredentialsRow))
          _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRowRefresh))

          userManagementUserPutRequest            = smithy.UserManagementUserPutRequest(fullName = "Full Name New")
          userManagementUserPhoneNumberPutRequest = smithy.UserManagementUserPhoneNumberPutRequest(
            phoneNumber = smithy.PhoneNumberRequest(
              phoneNationalNumber = phoneNumberNew.phoneNationalNumber.value,
              phoneCountryCode = phoneNumberNew.phoneCountryCode.value,
            )
          )
          userManagementUserPhoneNumberVerifyPutRequest =
            smithy.UserManagementUserPhoneNumberVerifyPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserArchiveVerifyPutRequest =

            arbitrarySample[smithy.UserManagementUserArchiveVerifyPutRequest]
          userManagementUserPasswordPutRequest = arbitrarySample[smithy.UserManagementUserPasswordPutRequest]

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.userManagementUserGet[smithy.Forbidden](Some(accessJwt.accessToken)),
              gatewayClient.userManagementUserPut[smithy.Forbidden](
                userManagementUserPutRequest,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.userManagementUserPhoneNumberPut[smithy.Forbidden](
                userManagementUserPhoneNumberPutRequest,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.userManagementUserPhoneNumberVerifyPut[smithy.Forbidden](
                userManagementUserPhoneNumberVerifyPutRequest,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.userManagementUserArchivePut[smithy.Forbidden](Some(accessJwt.accessToken)),
              gatewayClient.userManagementUserArchiveVerifyPut[smithy.Forbidden](
                userManagementUserArchiveVerifyPutRequest,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.userManagementUserSignOutPut[smithy.Forbidden](Some(accessJwt.accessToken)),
              gatewayClient.userManagementUserPasswordPut[smithy.Forbidden](
                userManagementUserPasswordPutRequest,
                Some(accessJwt.accessToken),
              ),
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.Forbidden)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.Forbidden()))

          userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll     <- postgresClient.executeQuery(
            userOtpQueries.getAllUserOtpsTesting
          )
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )
          userCredentialsRowsAll <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)
          userTokenRowsAll       <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
          _ = userOtpRowsAll shouldBe List(userOtpRow)
          _ = userActionAttemptRowsAll shouldBe empty
          _ = userCredentialsRowsAll shouldBe List(userCredentialsRow)
          _ = userTokenRowsAll shouldBe List(userTokenRowRefresh)
        } yield ()
      }

      "fail with an InternalServerError when the user details do not exist on every endpoint" in withContext {
        context =>
          import context.*

          for {
            userID = arbitrarySample[UserID]

            userManagementUserPutRequest            = smithy.UserManagementUserPutRequest(fullName = "Full Name")
            userManagementUserPhoneNumberPutRequest =
              arbitrarySample[smithy.UserManagementUserPhoneNumberPutRequest]
            userManagementUserPhoneNumberVerifyPutRequest =
              arbitrarySample[smithy.UserManagementUserPhoneNumberVerifyPutRequest]

            accessJwt <- jwtService.generateAccessToken(userID)

            userManagementUserArchiveVerifyPutRequest =

              arbitrarySample[smithy.UserManagementUserArchiveVerifyPutRequest]
            userManagementUserPasswordPutRequest = arbitrarySample[smithy.UserManagementUserPasswordPutRequest]

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.userManagementUserGet[smithy.InternalServerError](Some(accessJwt.accessToken)),
                gatewayClient.userManagementUserPut[smithy.InternalServerError](
                  userManagementUserPutRequest,
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.userManagementUserPhoneNumberPut[smithy.InternalServerError](
                  userManagementUserPhoneNumberPutRequest,
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.userManagementUserPhoneNumberVerifyPut[smithy.InternalServerError](
                  userManagementUserPhoneNumberVerifyPutRequest,
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.userManagementUserArchivePut[smithy.InternalServerError](Some(accessJwt.accessToken)),
                gatewayClient.userManagementUserArchiveVerifyPut[smithy.InternalServerError](
                  userManagementUserArchiveVerifyPutRequest,
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.userManagementUserSignOutPut[smithy.InternalServerError](Some(accessJwt.accessToken)),
                gatewayClient.userManagementUserPasswordPut[smithy.InternalServerError](
                  userManagementUserPasswordPutRequest,
                  Some(accessJwt.accessToken),
                ),
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.InternalServerError)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.InternalServerError()))

            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll shouldBe empty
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
          userID              = userDetailsRowArchived.userID
          userCredentialsRow  = arbitrarySample[UserCredentialsRow].copy(userID = userID)
          userTokenRowRefresh = arbitrarySample[UserTokenRow]
            .copy(userID = userID, tokenType = TokenType.RefreshToken)

          userManagementUserPutRequest            = smithy.UserManagementUserPutRequest(fullName = "Full Name")
          userManagementUserPhoneNumberPutRequest =
            arbitrarySample[smithy.UserManagementUserPhoneNumberPutRequest]
          userManagementUserPhoneNumberVerifyPutRequest =
            arbitrarySample[smithy.UserManagementUserPhoneNumberVerifyPutRequest]

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowArchived))
          _ <- postgresClient.executeQuery(userCredentialsQueries.insertUserCredentials(userCredentialsRow))
          _ <- postgresClient.executeQuery(userTokenQueries.insertUserToken(userTokenRowRefresh))

          accessJwt <- jwtService.generateAccessToken(userID)

          userManagementUserArchiveVerifyPutRequest =

            arbitrarySample[smithy.UserManagementUserArchiveVerifyPutRequest]
          userManagementUserPasswordPutRequest = arbitrarySample[smithy.UserManagementUserPasswordPutRequest]

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.userManagementUserGet[smithy.InternalServerError](Some(accessJwt.accessToken)),
              gatewayClient.userManagementUserPut[smithy.InternalServerError](
                userManagementUserPutRequest,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.userManagementUserPhoneNumberPut[smithy.InternalServerError](
                userManagementUserPhoneNumberPutRequest,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.userManagementUserPhoneNumberVerifyPut[smithy.InternalServerError](
                userManagementUserPhoneNumberVerifyPutRequest,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.userManagementUserArchivePut[smithy.InternalServerError](Some(accessJwt.accessToken)),
              gatewayClient.userManagementUserArchiveVerifyPut[smithy.InternalServerError](
                userManagementUserArchiveVerifyPutRequest,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.userManagementUserSignOutPut[smithy.InternalServerError](Some(accessJwt.accessToken)),
              gatewayClient.userManagementUserPasswordPut[smithy.InternalServerError](
                userManagementUserPasswordPutRequest,
                Some(accessJwt.accessToken),
              ),
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.InternalServerError)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.InternalServerError()))

          userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)
          userOtpRowsAll     <- postgresClient.executeQuery(
            userOtpQueries.getAllUserOtpsTesting
          )
          userActionAttemptRowsAll <- postgresClient.executeQuery(
            userActionAttemptQueries.getAllUserActionAttemptsTesting
          )
          userCredentialsRowsAll <- postgresClient.executeQuery(userCredentialsQueries.getAllUserCredentialsTesting)
          userTokenRowsAll       <- postgresClient.executeQuery(userTokenQueries.getAllUserTokensTesting)

          _ = userDetailsRowsAll shouldBe List(userDetailsRowArchived)
          _ = userOtpRowsAll shouldBe empty
          _ = userActionAttemptRowsAll shouldBe empty
          _ = userCredentialsRowsAll shouldBe List(userCredentialsRow)
          _ = userTokenRowsAll shouldBe List(userTokenRowRefresh)
        } yield ()
      }
    }
  }
}
