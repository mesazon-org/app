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

      postgresClient.truncateTable(
        repositoryConfig.schema,
        repositoryConfig.userDetailsTable,
        repositoryConfig.userOtpTable,
        repositoryConfig.userActionAttemptTable,
      )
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

          _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))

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

          userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
        } yield ()
      }

      "successfully return the current phone number, not the pending one, while a phone number change is waiting" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            fullName       = FullName.assume("Full Name")
            phoneNumber    = arbitrarySample[PhoneNumber]
            phoneNumberNew = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == phoneNumber)
              .next()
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

            _ = phoneNumberNew shouldNot equal(phoneNumber)

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))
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

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            phoneNumber    = arbitrarySample[PhoneNumber]
            phoneNumberNew = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == phoneNumber)
              .next()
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

            _ = phoneNumberNew shouldNot equal(phoneNumber)

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))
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

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))

            userManagementUserPutRequest = smithy.UserManagementUserPutRequest(fullName = "Full Name")

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPutResponse <- gatewayClient.userManagementUserPut[smithy.InternalServerError](
              userManagementUserPutRequest,
              Some(accessJwt.accessToken),
            )

            _ = userManagementUserPutResponse.code shouldBe StatusCode.NoContent

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)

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

          _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))

          userManagementUserPutRequest = smithy.UserManagementUserPutRequest(fullName = "")

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserPutResponse <- gatewayClient.userManagementUserPut[smithy.ValidationError](
            userManagementUserPutRequest,
            Some(accessJwt.accessToken),
          )

          _ = userManagementUserPutResponse.code shouldBe StatusCode.BadRequest
          _ = userManagementUserPutResponse.body.left.value shouldBe smithy.ValidationError(fields = List("fullName"))

          userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)

          _ = userDetailsRowsAll shouldBe List(userDetailsRow)
        } yield ()
      }
    }

    "PUT /user-management/user/phone-number-change" should {
      "successfully text a passcode for a number no other account has, storing the pending change and keeping the current number" in withContext {
        context =>
          import context.*

          for {
            instantNow                                 = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpPhoneNumberChangeExpiresAtOffsetSeconds = 45L
            otpPhoneNumberChangeResendAtOffsetSeconds  = 30L
            phoneNumber                                = arbitrarySample[PhoneNumber]
            phoneNumberNew                             = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == phoneNumber)
              .next()
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )

            _ = phoneNumberNew shouldNot equal(phoneNumber)

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))

            userManagementUserPhoneNumberChangePutRequest = smithy.UserManagementUserPhoneNumberChangePutRequest(
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberNew.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberNew.phoneCountryCode.value,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberChangePutResponse <- gatewayClient
              .userManagementUserPhoneNumberChangePut[smithy.InternalServerError](
                userManagementUserPhoneNumberChangePutRequest,
                Some(accessJwt.accessToken),
              )

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userManagementUserPhoneNumberChangePutResponse.code shouldBe StatusCode.Ok
            _ = userManagementUserPhoneNumberChangePutResponse.body.value shouldBe
              smithy.UserManagementUserPhoneNumberChangePutResponse(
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
            _ = userOtpRowsAll.head.createdAt.value.isBefore(instantNow) shouldBe false
            _ = ChronoUnit.SECONDS.between(
              userOtpRowsAll.head.createdAt.value,
              userOtpRowsAll.head.expiresAt.value,
            ) shouldBe (otpPhoneNumberChangeExpiresAtOffsetSeconds +- 1L)
            _ = userActionAttemptRowsAll shouldBe empty
          } yield ()
      }

      "successfully text a new passcode for a different number once the resend timer has run out, replacing the pending change and resetting the wrong-try counter" in withContext {
        context =>
          import context.*

          for {
            instantNow                                 = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpPhoneNumberChangeExpiresAtOffsetSeconds = 45L
            otpPhoneNumberChangeResendAtOffsetSeconds  = 30L
            phoneNumber                                = arbitrarySample[PhoneNumber]
            phoneNumberPending                         = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == phoneNumber)
              .next()
            phoneNumberNew = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(phoneNumberSampled => Set(phoneNumber, phoneNumberPending).contains(phoneNumberSampled))
              .next()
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

            _ = List(phoneNumber, phoneNumberPending, phoneNumberNew).distinct should have size 3

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
            )

            userManagementUserPhoneNumberChangePutRequest = smithy.UserManagementUserPhoneNumberChangePutRequest(
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberNew.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberNew.phoneCountryCode.value,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberChangePutResponse <- gatewayClient
              .userManagementUserPhoneNumberChangePut[smithy.InternalServerError](
                userManagementUserPhoneNumberChangePutRequest,
                Some(accessJwt.accessToken),
              )

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userManagementUserPhoneNumberChangePutResponse.code shouldBe StatusCode.Ok
            _ = userManagementUserPhoneNumberChangePutResponse.body.value shouldBe
              smithy.UserManagementUserPhoneNumberChangePutResponse(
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
            _ = userOtpRowsAll.head.createdAt.value.isBefore(instantNow) shouldBe false
            _ = ChronoUnit.SECONDS.between(
              userOtpRowsAll.head.createdAt.value,
              userOtpRowsAll.head.expiresAt.value,
            ) shouldBe (otpPhoneNumberChangeExpiresAtOffsetSeconds +- 1L)
            _ = userActionAttemptRowsAll shouldBe empty
          } yield ()
      }

      "successfully text a new passcode once the pending passcode has expired, replacing the pending change" in withContext {
        context =>
          import context.*

          for {
            instantNow                                 = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpPhoneNumberChangeExpiresAtOffsetSeconds = 45L
            otpPhoneNumberChangeResendAtOffsetSeconds  = 30L
            phoneNumber                                = arbitrarySample[PhoneNumber]
            phoneNumberNew                             = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == phoneNumber)
              .next()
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

            _ = phoneNumberNew shouldNot equal(phoneNumber)

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )

            userManagementUserPhoneNumberChangePutRequest = smithy.UserManagementUserPhoneNumberChangePutRequest(
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberNew.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberNew.phoneCountryCode.value,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberChangePutResponse <- gatewayClient
              .userManagementUserPhoneNumberChangePut[smithy.InternalServerError](
                userManagementUserPhoneNumberChangePutRequest,
                Some(accessJwt.accessToken),
              )

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )

            _ = userManagementUserPhoneNumberChangePutResponse.code shouldBe StatusCode.Ok
            _ = userManagementUserPhoneNumberChangePutResponse.body.value shouldBe
              smithy.UserManagementUserPhoneNumberChangePutResponse(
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
            _ = userOtpRowsAll.head.expiresAt.value.isAfter(instantNow) shouldBe true
          } yield ()
      }

      "successfully return the waiting passcode's ID and remaining timers when asked again for a different number before the resend timer runs out, changing nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow                                 = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            otpPhoneNumberChangeExpiresAtOffsetSeconds = 45L
            phoneNumber                                = arbitrarySample[PhoneNumber]
            phoneNumberPending                         = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == phoneNumber)
              .next()
            phoneNumberNew = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(phoneNumberSampled => Set(phoneNumber, phoneNumberPending).contains(phoneNumberSampled))
              .next()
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

            _ = List(phoneNumber, phoneNumberPending, phoneNumberNew).distinct should have size 3

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
            )

            userManagementUserPhoneNumberChangePutRequest = smithy.UserManagementUserPhoneNumberChangePutRequest(
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberNew.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberNew.phoneCountryCode.value,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberChangePutResponse <- gatewayClient
              .userManagementUserPhoneNumberChangePut[smithy.InternalServerError](
                userManagementUserPhoneNumberChangePutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberChangePutResponse.code shouldBe StatusCode.Ok
            _ = userManagementUserPhoneNumberChangePutResponse.body.value.otpID shouldBe
              userOtpRow.otpID.value
            _ = userManagementUserPhoneNumberChangePutResponse.body.value.otpExpiresInSeconds shouldBe (35L +- 1L)
            _ = userManagementUserPhoneNumberChangePutResponse.body.value.otpResendInSeconds shouldBe (20L +- 1L)

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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

      "successfully text a passcode for a number another account is only waiting to confirm, leaving that account's pending change" in withContext {
        context =>
          import context.*

          for {
            instantNow       = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            phoneNumber      = arbitrarySample[PhoneNumber]
            phoneNumberOther = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == phoneNumber)
              .next()
            phoneNumberNew = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(phoneNumberSampled => Set(phoneNumber, phoneNumberOther).contains(phoneNumberSampled))
              .next()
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

            _ = List(phoneNumber, phoneNumberOther, phoneNumberNew).distinct should have size 3

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRowOther))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRowOther)
            )

            userManagementUserPhoneNumberChangePutRequest = smithy.UserManagementUserPhoneNumberChangePutRequest(
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberNew.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberNew.phoneCountryCode.value,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberChangePutResponse <- gatewayClient
              .userManagementUserPhoneNumberChangePut[smithy.InternalServerError](
                userManagementUserPhoneNumberChangePutRequest,
                Some(accessJwt.accessToken),
              )

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userOtpRow = userOtpRowsAll.find(_.userID == userDetailsRow.userID).value

            _ = userManagementUserPhoneNumberChangePutResponse.code shouldBe StatusCode.Ok
            _ = userManagementUserPhoneNumberChangePutResponse.body.value.otpID shouldBe
              userOtpRow.otpID.value
            _ = userDetailsRowsAll should contain theSameElementsAs List(userDetailsRow, userDetailsRowOther)
            _ = userOtpRowsAll should contain theSameElementsAs List(
              userOtpRowOther,
              userOtpRow,
            )
            _ = userOtpRow.data shouldBe Some(UserOtpData.PhoneNumberChange(phoneNumberNew))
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

          _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))

          userManagementUserPhoneNumberChangePutRequest = smithy.UserManagementUserPhoneNumberChangePutRequest(
            phoneNumber = smithy.PhoneNumberRequest(phoneNationalNumber = "invalid-phone", phoneCountryCode = "XX")
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserPhoneNumberChangePutResponse <- gatewayClient
            .userManagementUserPhoneNumberChangePut[smithy.ValidationError](
              userManagementUserPhoneNumberChangePutRequest,
              Some(accessJwt.accessToken),
            )

          _ = userManagementUserPhoneNumberChangePutResponse.code shouldBe StatusCode.BadRequest
          _ = userManagementUserPhoneNumberChangePutResponse.body.left.value shouldBe smithy.ValidationError(
            fields = List("phoneNationalNumber")
          )

          userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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

      "fail with a ValidationError when the number is already on the account, storing nothing" in withContext {
        context =>
          import context.*

          for {
            phoneNumber    = arbitrarySample[PhoneNumber]
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(
              fullName = Some(FullName.assume("Full Name")),
              phoneNumber = Some(phoneNumber),
              onboardStage = OnboardStage.PhoneVerified,
            )

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))

            userManagementUserPhoneNumberChangePutRequest = smithy.UserManagementUserPhoneNumberChangePutRequest(
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumber.phoneNationalNumber.value,
                phoneCountryCode = phoneNumber.phoneCountryCode.value,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberChangePutResponse <- gatewayClient
              .userManagementUserPhoneNumberChangePut[smithy.ValidationError](
                userManagementUserPhoneNumberChangePutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberChangePutResponse.code shouldBe StatusCode.BadRequest
            _ = userManagementUserPhoneNumberChangePutResponse.body.left.value shouldBe smithy.ValidationError(
              fields = List("phoneNumber")
            )

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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

      "fail with a Conflict when the number belongs to a different account that has not finished onboarding, storing nothing" in withContext {
        context =>
          import context.*

          for {
            phoneNumber      = arbitrarySample[PhoneNumber]
            phoneNumberOther = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == phoneNumber)
              .next()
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

            _ = phoneNumberOther shouldNot equal(phoneNumber)

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRowOther))

            userManagementUserPhoneNumberChangePutRequest = smithy.UserManagementUserPhoneNumberChangePutRequest(
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberOther.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberOther.phoneCountryCode.value,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberChangePutResponse <- gatewayClient
              .userManagementUserPhoneNumberChangePut[smithy.Conflict](
                userManagementUserPhoneNumberChangePutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberChangePutResponse.code shouldBe StatusCode.Conflict
            _ = userManagementUserPhoneNumberChangePutResponse.body.left.value shouldBe smithy.Conflict(message =
              "The phone number given already belongs to a different account"
            )

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll should contain theSameElementsAs List(userDetailsRow, userDetailsRowOther)
            _ = userOtpRowsAll shouldBe empty
            _ = userActionAttemptRowsAll shouldBe empty
          } yield ()
      }

      "fail with a Conflict when the number belongs to a different account even before the resend timer runs out, leaving the pending change" in withContext {
        context =>
          import context.*

          for {
            instantNow       = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            phoneNumber      = arbitrarySample[PhoneNumber]
            phoneNumberOther = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == phoneNumber)
              .next()
            phoneNumberPending = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(phoneNumberSampled => Set(phoneNumber, phoneNumberOther).contains(phoneNumberSampled))
              .next()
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
              data = Some(UserOtpData.PhoneNumberChange(phoneNumberPending)),
              createdAt = CreatedAt(instantNow.minusSeconds(10)),
              updatedAt = UpdatedAt(instantNow.minusSeconds(10)),
              expiresAt = ExpiresAt(instantNow.plusSeconds(35)),
            )

            _ = List(phoneNumber, phoneNumberOther, phoneNumberPending).distinct should have size 3

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRowOther))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )

            userManagementUserPhoneNumberChangePutRequest = smithy.UserManagementUserPhoneNumberChangePutRequest(
              phoneNumber = smithy.PhoneNumberRequest(
                phoneNationalNumber = phoneNumberOther.phoneNationalNumber.value,
                phoneCountryCode = phoneNumberOther.phoneCountryCode.value,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberChangePutResponse <- gatewayClient
              .userManagementUserPhoneNumberChangePut[smithy.Conflict](
                userManagementUserPhoneNumberChangePutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberChangePutResponse.code shouldBe StatusCode.Conflict
            _ = userManagementUserPhoneNumberChangePutResponse.body.left.value shouldBe smithy.Conflict(message =
              "The phone number given already belongs to a different account"
            )

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
            userOtpRowsAll     <- postgresClient.executeQuery(
              userOtpQueries.getAllUserOtpsTesting
            )
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll should contain theSameElementsAs List(userDetailsRow, userDetailsRowOther)
            _ = userOtpRowsAll shouldBe List(userOtpRow)
            _ = userActionAttemptRowsAll shouldBe empty
          } yield ()
      }
    }

    "PUT /user-management/user/phone-number-change/confirm" should {
      "successfully switch the account to the new number, deleting the pending change and the wrong-try counter" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            phoneNumber    = arbitrarySample[PhoneNumber]
            phoneNumberNew = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == phoneNumber)
              .next()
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

            _ = phoneNumberNew shouldNot equal(phoneNumber)

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
            )

            userManagementUserPhoneNumberChangeConfirmPutRequest =
              smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = userOtpRow.otp.value,
              )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberChangeConfirmPutResponse <- gatewayClient
              .userManagementUserPhoneNumberChangeConfirmPut[smithy.InternalServerError](
                userManagementUserPhoneNumberChangeConfirmPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberChangeConfirmPutResponse.code shouldBe StatusCode.NoContent

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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

      "successfully switch the account to the new number on the last allowed attempt" in withContext { context =>
        import context.*

        for {
          instantNow                  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          otpVerifyAttemptsMaxRetries = 5
          phoneNumber                 = arbitrarySample[PhoneNumber]
          phoneNumberNew              = Iterator
            .continually(arbitrarySample[PhoneNumber])
            .dropWhile(_ == phoneNumber)
            .next()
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

          _ = phoneNumberNew shouldNot equal(phoneNumber)

          _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(
            userOtpQueries.insertUserOtp(userOtpRow)
          )
          _ <- postgresClient.executeQuery(
            userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
          )

          userManagementUserPhoneNumberChangeConfirmPutRequest =
            smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserPhoneNumberChangeConfirmPutResponse <- gatewayClient
            .userManagementUserPhoneNumberChangeConfirmPut[smithy.InternalServerError](
              userManagementUserPhoneNumberChangeConfirmPutRequest,
              Some(accessJwt.accessToken),
            )

          _ = userManagementUserPhoneNumberChangeConfirmPutResponse.code shouldBe StatusCode.NoContent

          userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            phoneNumber    = arbitrarySample[PhoneNumber]
            phoneNumberNew = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == phoneNumber)
              .next()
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
            otpWrong = Iterator.continually(arbitrarySample[Otp]).dropWhile(_ == userOtpRow.otp).next()

            _ = phoneNumberNew shouldNot equal(phoneNumber)
            _ = otpWrong shouldNot equal(userOtpRow.otp)

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )

            userManagementUserPhoneNumberChangeConfirmPutRequest =
              smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = otpWrong.value,
              )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberChangeConfirmPutResponse <- gatewayClient
              .userManagementUserPhoneNumberChangeConfirmPut[smithy.BadRequest](
                userManagementUserPhoneNumberChangeConfirmPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberChangeConfirmPutResponse.code shouldBe StatusCode.BadRequest
            _ = userManagementUserPhoneNumberChangeConfirmPutResponse.body.left.value shouldBe smithy.BadRequest()

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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
          instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          phoneNumber    = arbitrarySample[PhoneNumber]
          phoneNumberNew = Iterator
            .continually(arbitrarySample[PhoneNumber])
            .dropWhile(_ == phoneNumber)
            .next()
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

          _ = phoneNumberNew shouldNot equal(phoneNumber)

          _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(
            userOtpQueries.insertUserOtp(userOtpRow)
          )

          userManagementUserPhoneNumberChangeConfirmPutRequest =
            smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = "invalidotp",
            )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          userManagementUserPhoneNumberChangeConfirmPutResponse <- gatewayClient
            .userManagementUserPhoneNumberChangeConfirmPut[smithy.ValidationError](
              userManagementUserPhoneNumberChangeConfirmPutRequest,
              Some(accessJwt.accessToken),
            )

          _ = userManagementUserPhoneNumberChangeConfirmPutResponse.code shouldBe StatusCode.BadRequest
          _ = userManagementUserPhoneNumberChangeConfirmPutResponse.body.left.value shouldBe
            smithy.ValidationError(fields = List("otp"))

          userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            phoneNumber    = arbitrarySample[PhoneNumber]
            phoneNumberNew = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == phoneNumber)
              .next()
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

            _ = phoneNumberNew shouldNot equal(phoneNumber)

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )

            userManagementUserPhoneNumberChangeConfirmPutRequest =
              smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = userOtpRow.otp.value,
              )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberChangeConfirmPutResponse <- gatewayClient
              .userManagementUserPhoneNumberChangeConfirmPut[smithy.UnauthorizedOtp](
                userManagementUserPhoneNumberChangeConfirmPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberChangeConfirmPutResponse.code shouldBe StatusCode.Unauthorized
            _ = userManagementUserPhoneNumberChangeConfirmPutResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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
            phoneNumber                 = arbitrarySample[PhoneNumber]
            phoneNumberNew              = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == phoneNumber)
              .next()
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

            _ = phoneNumberNew shouldNot equal(phoneNumber)

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )
            _ <- postgresClient.executeQuery(
              userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
            )

            userManagementUserPhoneNumberChangeConfirmPutRequest =
              smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = userOtpRow.otp.value,
              )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberChangeConfirmPutResponse <- gatewayClient
              .userManagementUserPhoneNumberChangeConfirmPut[smithy.UnauthorizedOtp](
                userManagementUserPhoneNumberChangeConfirmPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberChangeConfirmPutResponse.code shouldBe StatusCode.Unauthorized
            _ = userManagementUserPhoneNumberChangeConfirmPutResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            phoneNumber    = arbitrarySample[PhoneNumber]
            phoneNumberNew = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == phoneNumber)
              .next()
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

            _ = phoneNumberNew shouldNot equal(phoneNumber)
            _ = otpIDReplaced shouldNot equal(userOtpRow.otpID)

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )

            userManagementUserPhoneNumberChangeConfirmPutRequest =
              smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest(
                otpID = otpIDReplaced.value,
                otp = userOtpRow.otp.value,
              )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberChangeConfirmPutResponse <- gatewayClient
              .userManagementUserPhoneNumberChangeConfirmPut[smithy.UnauthorizedOtp](
                userManagementUserPhoneNumberChangeConfirmPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberChangeConfirmPutResponse.code shouldBe StatusCode.Unauthorized
            _ = userManagementUserPhoneNumberChangeConfirmPutResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))

            userManagementUserPhoneNumberChangeConfirmPutRequest =
              arbitrarySample[smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest]

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberChangeConfirmPutResponse <- gatewayClient
              .userManagementUserPhoneNumberChangeConfirmPut[smithy.UnauthorizedOtp](
                userManagementUserPhoneNumberChangeConfirmPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberChangeConfirmPutResponse.code shouldBe StatusCode.Unauthorized
            _ = userManagementUserPhoneNumberChangeConfirmPutResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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

      "fail with an UnauthorizedOtp when the OTP ID belongs to another account's pending change, deleting and counting nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow       = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            phoneNumber      = arbitrarySample[PhoneNumber]
            phoneNumberOther = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == phoneNumber)
              .next()
            phoneNumberNew = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(phoneNumberSampled => Set(phoneNumber, phoneNumberOther).contains(phoneNumberSampled))
              .next()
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

            _ = List(phoneNumber, phoneNumberOther, phoneNumberNew).distinct should have size 3
            _ = userOtpRowOther.otpID shouldNot equal(userOtpRow.otpID)

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRowOther))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRowOther)
            )

            userManagementUserPhoneNumberChangeConfirmPutRequest =
              smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest(
                otpID = userOtpRowOther.otpID.value,
                otp = userOtpRowOther.otp.value,
              )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberChangeConfirmPutResponse <- gatewayClient
              .userManagementUserPhoneNumberChangeConfirmPut[smithy.UnauthorizedOtp](
                userManagementUserPhoneNumberChangeConfirmPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberChangeConfirmPutResponse.code shouldBe StatusCode.Unauthorized
            _ = userManagementUserPhoneNumberChangeConfirmPutResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRowOtherType))

            userManagementUserPhoneNumberChangeConfirmPutRequest =
              smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest(
                otpID = userOtpRowOtherType.otpID.value,
                otp = userOtpRowOtherType.otp.value,
              )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberChangeConfirmPutResponse <- gatewayClient
              .userManagementUserPhoneNumberChangeConfirmPut[smithy.UnauthorizedOtp](
                userManagementUserPhoneNumberChangeConfirmPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberChangeConfirmPutResponse.code shouldBe StatusCode.Unauthorized
            _ = userManagementUserPhoneNumberChangeConfirmPutResponse.body.left.value shouldBe smithy.UnauthorizedOtp()

            userDetailsRowsAll       <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
            userOtpRowsAll           <- postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting)
            userActionAttemptRowsAll <- postgresClient.executeQuery(
              userActionAttemptQueries.getAllUserActionAttemptsTesting
            )

            _ = userDetailsRowsAll shouldBe List(userDetailsRow)
            _ = userOtpRowsAll shouldBe List(userOtpRowOtherType)
            _ = userActionAttemptRowsAll shouldBe empty
          } yield ()
      }

      "fail with a Conflict when the number was taken by another account since the request, keeping the current number and deleting the pending change" in withContext {
        context =>
          import context.*

          for {
            instantNow     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            phoneNumber    = arbitrarySample[PhoneNumber]
            phoneNumberNew = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == phoneNumber)
              .next()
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

            _ = phoneNumberNew shouldNot equal(phoneNumber)

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRowOther))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow)
            )

            userManagementUserPhoneNumberChangeConfirmPutRequest =
              smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest(
                otpID = userOtpRow.otpID.value,
                otp = userOtpRow.otp.value,
              )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            userManagementUserPhoneNumberChangeConfirmPutResponse <- gatewayClient
              .userManagementUserPhoneNumberChangeConfirmPut[smithy.Conflict](
                userManagementUserPhoneNumberChangeConfirmPutRequest,
                Some(accessJwt.accessToken),
              )

            _ = userManagementUserPhoneNumberChangeConfirmPutResponse.code shouldBe StatusCode.Conflict
            _ = userManagementUserPhoneNumberChangeConfirmPutResponse.body.left.value shouldBe smithy.Conflict(message =
              "The phone number given already belongs to a different account"
            )

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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

      "fail with a Conflict for one of two accounts confirming the same number at the same time, switching only the other" in withContext {
        context =>
          import context.*

          for {
            instantNow   = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            phoneNumber1 = arbitrarySample[PhoneNumber]
            phoneNumber2 = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(_ == phoneNumber1)
              .next()
            phoneNumberNew = Iterator
              .continually(arbitrarySample[PhoneNumber])
              .dropWhile(phoneNumberSampled => Set(phoneNumber1, phoneNumber2).contains(phoneNumberSampled))
              .next()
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

            _ = List(phoneNumber1, phoneNumber2, phoneNumberNew).distinct should have size 3

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow1))
            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow2))
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow1)
            )
            _ <- postgresClient.executeQuery(
              userOtpQueries.insertUserOtp(userOtpRow2)
            )

            userManagementUserPhoneNumberChangeConfirmPutRequest1 =
              smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest(
                otpID = userOtpRow1.otpID.value,
                otp = userOtpRow1.otp.value,
              )
            userManagementUserPhoneNumberChangeConfirmPutRequest2 =
              smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest(
                otpID = userOtpRow2.otpID.value,
                otp = userOtpRow2.otp.value,
              )

            accessJwt1 <- jwtService.generateAccessToken(userDetailsRow1.userID)
            accessJwt2 <- jwtService.generateAccessToken(userDetailsRow2.userID)

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.userManagementUserPhoneNumberChangeConfirmPut[smithy.Conflict](
                  userManagementUserPhoneNumberChangeConfirmPutRequest1,
                  Some(accessJwt1.accessToken),
                ),
                gatewayClient.userManagementUserPhoneNumberChangeConfirmPut[smithy.Conflict](
                  userManagementUserPhoneNumberChangeConfirmPutRequest2,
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

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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

    "middleware" should {
      "fail with an Unauthorized when the access token is missing on every endpoint" in withContext { context =>
        import context.*

        for {
          userManagementUserPutRequest                  = smithy.UserManagementUserPutRequest(fullName = "Full Name")
          userManagementUserPhoneNumberChangePutRequest =
            arbitrarySample[smithy.UserManagementUserPhoneNumberChangePutRequest]
          userManagementUserPhoneNumberChangeConfirmPutRequest =
            arbitrarySample[smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest]

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.userManagementUserGet[smithy.Unauthorized](None),
              gatewayClient.userManagementUserPut[smithy.Unauthorized](userManagementUserPutRequest, None),
              gatewayClient.userManagementUserPhoneNumberChangePut[smithy.Unauthorized](
                userManagementUserPhoneNumberChangePutRequest,
                None,
              ),
              gatewayClient.userManagementUserPhoneNumberChangeConfirmPut[smithy.Unauthorized](
                userManagementUserPhoneNumberChangeConfirmPutRequest,
                None,
              ),
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(4)(StatusCode.Unauthorized)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(4)(Some(smithy.Unauthorized()))

          userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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
          userManagementUserPutRequest                  = smithy.UserManagementUserPutRequest(fullName = "Full Name")
          userManagementUserPhoneNumberChangePutRequest =
            arbitrarySample[smithy.UserManagementUserPhoneNumberChangePutRequest]
          userManagementUserPhoneNumberChangeConfirmPutRequest =
            arbitrarySample[smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest]
          accessTokenInvalid = AccessToken("invalidtoken")

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.userManagementUserGet[smithy.Unauthorized](Some(accessTokenInvalid)),
              gatewayClient.userManagementUserPut[smithy.Unauthorized](
                userManagementUserPutRequest,
                Some(accessTokenInvalid),
              ),
              gatewayClient.userManagementUserPhoneNumberChangePut[smithy.Unauthorized](
                userManagementUserPhoneNumberChangePutRequest,
                Some(accessTokenInvalid),
              ),
              gatewayClient.userManagementUserPhoneNumberChangeConfirmPut[smithy.Unauthorized](
                userManagementUserPhoneNumberChangeConfirmPutRequest,
                Some(accessTokenInvalid),
              ),
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(4)(StatusCode.Unauthorized)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(4)(Some(smithy.Unauthorized()))

          userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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

      "fail with a Forbidden when the user has not finished onboarding on every endpoint" in withContext { context =>
        import context.*

        for {
          instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          onboardStageInvalid <- Random
            .shuffle(OnboardStage.values.toList diff OnboardStage.completedStages)
            .map(_.head)
          phoneNumber    = arbitrarySample[PhoneNumber]
          phoneNumberNew = Iterator
            .continually(arbitrarySample[PhoneNumber])
            .dropWhile(_ == phoneNumber)
            .next()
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

          _ = phoneNumberNew shouldNot equal(phoneNumber)

          _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(
            userOtpQueries.insertUserOtp(userOtpRow)
          )

          userManagementUserPutRequest = smithy.UserManagementUserPutRequest(fullName = "Full Name New")
          userManagementUserPhoneNumberChangePutRequest = smithy.UserManagementUserPhoneNumberChangePutRequest(
            phoneNumber = smithy.PhoneNumberRequest(
              phoneNationalNumber = phoneNumberNew.phoneNationalNumber.value,
              phoneCountryCode = phoneNumberNew.phoneCountryCode.value,
            )
          )
          userManagementUserPhoneNumberChangeConfirmPutRequest =
            smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest(
              otpID = userOtpRow.otpID.value,
              otp = userOtpRow.otp.value,
            )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.userManagementUserGet[smithy.Forbidden](Some(accessJwt.accessToken)),
              gatewayClient.userManagementUserPut[smithy.Forbidden](
                userManagementUserPutRequest,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.userManagementUserPhoneNumberChangePut[smithy.Forbidden](
                userManagementUserPhoneNumberChangePutRequest,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.userManagementUserPhoneNumberChangeConfirmPut[smithy.Forbidden](
                userManagementUserPhoneNumberChangeConfirmPutRequest,
                Some(accessJwt.accessToken),
              ),
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(4)(StatusCode.Forbidden)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(4)(Some(smithy.Forbidden()))

          userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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

      "fail with an InternalServerError when the user details do not exist on every endpoint" in withContext {
        context =>
          import context.*

          for {
            userID = arbitrarySample[UserID]

            userManagementUserPutRequest                  = smithy.UserManagementUserPutRequest(fullName = "Full Name")
            userManagementUserPhoneNumberChangePutRequest =
              arbitrarySample[smithy.UserManagementUserPhoneNumberChangePutRequest]
            userManagementUserPhoneNumberChangeConfirmPutRequest =
              arbitrarySample[smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest]

            accessJwt <- jwtService.generateAccessToken(userID)

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.userManagementUserGet[smithy.InternalServerError](Some(accessJwt.accessToken)),
                gatewayClient.userManagementUserPut[smithy.InternalServerError](
                  userManagementUserPutRequest,
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.userManagementUserPhoneNumberChangePut[smithy.InternalServerError](
                  userManagementUserPhoneNumberChangePutRequest,
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.userManagementUserPhoneNumberChangeConfirmPut[smithy.InternalServerError](
                  userManagementUserPhoneNumberChangeConfirmPutRequest,
                  Some(accessJwt.accessToken),
                ),
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(4)(StatusCode.InternalServerError)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(4)(Some(smithy.InternalServerError()))

            userDetailsRowsAll <- postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting)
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
    }
  }
}
