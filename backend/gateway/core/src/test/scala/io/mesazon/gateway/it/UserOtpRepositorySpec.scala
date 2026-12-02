package io.mesazon.gateway.it

import com.dimafeng.testcontainers.ExposedService
import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.config.*
import io.mesazon.gateway.repository.UserOtpRepository
import io.mesazon.gateway.repository.domain.UserOtpRow
import io.mesazon.gateway.repository.queries.UserOtpQueries
import io.mesazon.gateway.utils.*
import io.mesazon.generator.IDGenerator
import io.mesazon.test.postgresql.*
import io.mesazon.test.postgresql.PostgreSQLTestClient.PostgreSQLTestClientConfig
import io.mesazon.testkit.base.*
import org.scalacheck.Gen
import zio.*

import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

class UserOtpRepositorySpec extends ZWordSpecBase, RepositoryArbitraries, DockerComposeBase {

  override def dockerComposeFile: String = "./src/test/resources/compose/repository.yaml"

  override def exposedServices: Set[ExposedService] = PostgreSQLTestClient.ExposedServices

  override def beforeAll(): Unit = {
    super.beforeAll()

    val context = new TestContext {}
    import context.*

    eventually {
      postgresClient
        .checkIfTableExists(repositoryConfig.schema, repositoryConfig.userOtpTable)
        .zioValue shouldBe true
    }
  }

  override def beforeEach(): Unit = {
    super.beforeEach()

    val context = new TestContext {}
    import context.*

    eventually {
      postgresClient.truncateTable(repositoryConfig.schema, repositoryConfig.userOtpTable).zioValue
    }
  }

  "UserOtpRepository" when {
    "upsertUserOtp" should {
      "successfully insert a new OTP for a user and return the inserted row" in new TestContext {
        val otpID = arbitrarySample[OtpID]

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(otpID.value)
            .once(),
        )

        val userOtpRow = arbitrarySample[UserOtpRow]

        val userOtpRowUpsert = userOtpRepository
          .upsertUserOtp(
            userID = userOtpRow.userID,
            otp = userOtpRow.otp,
            otpType = userOtpRow.otpType,
            expiresAt = userOtpRow.expiresAt,
            data = userOtpRow.data,
          )
          .zioValue

        val userOtpRowsAll =
          postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting).zioValue

        userOtpRowsAll should have size 1
        userOtpRowsAll.head shouldBe userOtpRowUpsert
        userOtpRowsAll.head shouldBe userOtpRow.copy(
          otpID = otpID,
          createdAt = CreatedAt(instantNow),
          updatedAt = UpdatedAt(instantNow),
        )
      }

      "insert a phone number change OTP with its pending phone number, stored with a type discriminator, and return the inserted row" in new TestContext {
        val otpID = arbitrarySample[OtpID]

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(otpID.value)
            .once(),
        )

        val phoneNumber = arbitrarySample[PhoneNumber]
        val userOtpRow  = arbitrarySample[UserOtpRow].copy(
          otpType = OtpType.PhoneNumberChange,
          data = Some(UserOtpData.PhoneNumberChange(phoneNumber)),
        )

        val userOtpRowUpsert = userOtpRepository
          .upsertUserOtp(
            userID = userOtpRow.userID,
            otp = userOtpRow.otp,
            otpType = OtpType.PhoneNumberChange,
            expiresAt = userOtpRow.expiresAt,
            data = Some(UserOtpData.PhoneNumberChange(phoneNumber)),
          )
          .zioValue

        val userOtpRowsAll =
          postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting).zioValue

        userOtpRowsAll should have size 1
        userOtpRowsAll.head shouldBe userOtpRowUpsert
        userOtpRowsAll.head shouldBe userOtpRow.copy(
          otpID = otpID,
          createdAt = CreatedAt(instantNow),
          updatedAt = UpdatedAt(instantNow),
        )
        userOtpRowsAll.head.data shouldBe Some(UserOtpData.PhoneNumberChange(phoneNumber))

        val userOtpDataJsonAll =
          postgresClient.executeQuery(userOtpQueries.getAllUserOtpDataJsonTesting).zioValue

        userOtpDataJsonAll shouldBe List(
          s"""{"type": "PhoneNumberChange", "phoneNumber": {"phoneRegion": "${phoneNumber.phoneRegion}", "phoneNumberE164": "${phoneNumber.phoneNumberE164}", "phoneCountryCode": "${phoneNumber.phoneCountryCode}", "phoneNationalNumber": "${phoneNumber.phoneNationalNumber}"}}"""
        )
      }

      "insert a phone number onboard OTP with its pending phone number, stored with a type discriminator, and return the inserted row" in new TestContext {
        val otpID = arbitrarySample[OtpID]

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(otpID.value)
            .once(),
        )

        val phoneNumber = arbitrarySample[PhoneNumber]
        val userOtpRow  = arbitrarySample[UserOtpRow].copy(
          otpType = OtpType.PhoneNumberOnboard,
          data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
        )

        val userOtpRowUpsert = userOtpRepository
          .upsertUserOtp(
            userID = userOtpRow.userID,
            otp = userOtpRow.otp,
            otpType = OtpType.PhoneNumberOnboard,
            expiresAt = userOtpRow.expiresAt,
            data = Some(UserOtpData.PhoneNumberOnboard(phoneNumber)),
          )
          .zioValue

        val userOtpRowsAll =
          postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting).zioValue

        userOtpRowsAll should have size 1
        userOtpRowsAll.head shouldBe userOtpRowUpsert
        userOtpRowsAll.head shouldBe userOtpRow.copy(
          otpID = otpID,
          createdAt = CreatedAt(instantNow),
          updatedAt = UpdatedAt(instantNow),
        )
        userOtpRowsAll.head.data shouldBe Some(UserOtpData.PhoneNumberOnboard(phoneNumber))

        val userOtpDataJsonAll =
          postgresClient.executeQuery(userOtpQueries.getAllUserOtpDataJsonTesting).zioValue

        userOtpDataJsonAll shouldBe List(
          s"""{"type": "PhoneNumberOnboard", "phoneNumber": {"phoneRegion": "${phoneNumber.phoneRegion}", "phoneNumberE164": "${phoneNumber.phoneNumberE164}", "phoneCountryCode": "${phoneNumber.phoneCountryCode}", "phoneNationalNumber": "${phoneNumber.phoneNationalNumber}"}}"""
        )
      }

      "insert an email verification OTP under the email stand-in with its email, stored with a type discriminator, and return the inserted row" in new TestContext {
        val otpID = arbitrarySample[OtpID]

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(otpID.value)
            .once(),
        )

        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
        val userOtpRow  = arbitrarySample[UserOtpRow].copy(
          userID = userIDEmail,
          otpType = OtpType.EmailVerification,
          data = Some(UserOtpData.EmailVerification(email)),
        )

        val userOtpRowUpsert = userOtpRepository
          .upsertUserOtp(
            userID = userIDEmail,
            otp = userOtpRow.otp,
            otpType = OtpType.EmailVerification,
            expiresAt = userOtpRow.expiresAt,
            data = Some(UserOtpData.EmailVerification(email)),
          )
          .zioValue

        val userOtpRowsAll =
          postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting).zioValue

        userOtpRowsAll should have size 1
        userOtpRowsAll.head shouldBe userOtpRowUpsert
        userOtpRowsAll.head shouldBe userOtpRow.copy(
          otpID = otpID,
          createdAt = CreatedAt(instantNow),
          updatedAt = UpdatedAt(instantNow),
        )
        userOtpRowsAll.head.data shouldBe Some(UserOtpData.EmailVerification(email))

        val userOtpDataJsonAll =
          postgresClient.executeQuery(userOtpQueries.getAllUserOtpDataJsonTesting).zioValue

        userOtpDataJsonAll shouldBe List(s"""{"type": "EmailVerification", "email": "$email"}""")
      }

      "insert a forgot password OTP under the email stand-in with its email, stored with a type discriminator, and return the inserted row" in new TestContext {
        val otpID = arbitrarySample[OtpID]

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(otpID.value)
            .once(),
        )

        val email       = arbitrarySample[Email]
        val userIDEmail = UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))
        val userOtpRow  = arbitrarySample[UserOtpRow].copy(
          userID = userIDEmail,
          otpType = OtpType.ForgotPassword,
          data = Some(UserOtpData.ForgotPassword(email)),
        )

        val userOtpRowUpsert = userOtpRepository
          .upsertUserOtp(
            userID = userIDEmail,
            otp = userOtpRow.otp,
            otpType = OtpType.ForgotPassword,
            expiresAt = userOtpRow.expiresAt,
            data = Some(UserOtpData.ForgotPassword(email)),
          )
          .zioValue

        val userOtpRowsAll =
          postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting).zioValue

        userOtpRowsAll should have size 1
        userOtpRowsAll.head shouldBe userOtpRowUpsert
        userOtpRowsAll.head shouldBe userOtpRow.copy(
          otpID = otpID,
          createdAt = CreatedAt(instantNow),
          updatedAt = UpdatedAt(instantNow),
        )
        userOtpRowsAll.head.data shouldBe Some(UserOtpData.ForgotPassword(email))

        val userOtpDataJsonAll =
          postgresClient.executeQuery(userOtpQueries.getAllUserOtpDataJsonTesting).zioValue

        userOtpDataJsonAll shouldBe List(s"""{"type": "ForgotPassword", "email": "$email"}""")
      }

      "insert an OTP without data and return the inserted row" in new TestContext {
        val otpID = arbitrarySample[OtpID]

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(otpID.value)
            .once(),
        )

        val otpType = arbitrarySample(
          Gen.oneOf(OtpType.values.toList diff List(OtpType.PhoneNumberChange, OtpType.PhoneNumberOnboard))
        )
        val userOtpRow = arbitrarySample[UserOtpRow].copy(otpType = otpType, data = None)

        val userOtpRowUpsert = userOtpRepository
          .upsertUserOtp(
            userID = userOtpRow.userID,
            otp = userOtpRow.otp,
            otpType = otpType,
            expiresAt = userOtpRow.expiresAt,
            data = None,
          )
          .zioValue

        val userOtpRowsAll =
          postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting).zioValue

        userOtpRowsAll should have size 1
        userOtpRowsAll.head shouldBe userOtpRowUpsert
        userOtpRowsAll.head shouldBe userOtpRow.copy(
          otpID = otpID,
          createdAt = CreatedAt(instantNow),
          updatedAt = UpdatedAt(instantNow),
        )
        userOtpRowsAll.head.data shouldBe None
      }

      "successfully upsert an existing OTP for a user and return the updated row" in new TestContext {
        val otpID             = arbitrarySample[OtpID]
        val instantNowUpdated = instantNow.plusSeconds(10)

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNowUpdated)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(otpID.value)
            .once(),
        )

        val userOtpRow = arbitrarySample[UserOtpRow]

        postgresClient
          .executeQuery(
            userOtpQueries.insertUserOtp(userOtpRow)
          )
          .zioValue

        val expiresAtUpdate = ExpiresAt(userOtpRow.expiresAt.value.plusSeconds(1))
        val otpUpdate       = arbitrarySample[Otp]

        val userOtpRowUpsert = userOtpRepository
          .upsertUserOtp(
            userID = userOtpRow.userID,
            otp = otpUpdate,
            otpType = userOtpRow.otpType,
            expiresAt = expiresAtUpdate,
            data = userOtpRow.data,
          )
          .zioValue

        val userOtpRowsAll =
          postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting).zioValue

        userOtpRowsAll should have size 1
        userOtpRowsAll.head.userID shouldBe userOtpRow.userID
        userOtpRowsAll.head.otpID should not be userOtpRow.otpID
        userOtpRowsAll.head.otp should not be userOtpRow.otp
        userOtpRowsAll.head.otpType shouldBe userOtpRow.otpType
        userOtpRowsAll.head.createdAt should not be userOtpRow.createdAt
        userOtpRowsAll.head.updatedAt should not be userOtpRow.updatedAt
        userOtpRowsAll.head.expiresAt should not be userOtpRow.expiresAt
        userOtpRowsAll.head shouldBe userOtpRowUpsert
        userOtpRowsAll.head shouldBe userOtpRow.copy(
          otpID = otpID,
          otp = otpUpdate,
          createdAt = CreatedAt(instantNowUpdated),
          expiresAt = expiresAtUpdate,
          updatedAt = UpdatedAt(instantNowUpdated),
        )
      }

      "replace a pending phone number change OTP with a new OTP ID, creation time, expiry and phone number, keeping one row" in new TestContext {
        val otpID             = arbitrarySample[OtpID]
        val instantNowUpdated = instantNow.plusSeconds(10)

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNowUpdated)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(otpID.value)
            .once(),
        )

        val phoneNumber = PhoneNumber(
          PhoneRegion.assume("CY"),
          PhoneCountryCode.assume("+357"),
          PhoneNationalNumber.assume("99135215"),
          PhoneNumberE164.assume("+35799135215"),
        )
        val phoneNumberUpdate = PhoneNumber(
          PhoneRegion.assume("GB"),
          PhoneCountryCode.assume("+44"),
          PhoneNationalNumber.assume("7734737752"),
          PhoneNumberE164.assume("+447734737752"),
        )
        val userOtpRow = arbitrarySample[UserOtpRow].copy(
          otpType = OtpType.PhoneNumberChange,
          data = Some(UserOtpData.PhoneNumberChange(phoneNumber)),
          createdAt = CreatedAt(instantNow),
          updatedAt = UpdatedAt(instantNow),
          expiresAt = ExpiresAt(instantNow.plusSeconds(1)),
        )
        val otpUpdate       = arbitrarySample[Otp]
        val expiresAtUpdate = ExpiresAt(instantNowUpdated.plusSeconds(1))

        postgresClient
          .executeQuery(
            userOtpQueries.insertUserOtp(userOtpRow)
          )
          .zioValue

        val userOtpRowUpsert = userOtpRepository
          .upsertUserOtp(
            userID = userOtpRow.userID,
            otp = otpUpdate,
            otpType = OtpType.PhoneNumberChange,
            expiresAt = expiresAtUpdate,
            data = Some(UserOtpData.PhoneNumberChange(phoneNumberUpdate)),
          )
          .zioValue

        val userOtpRowsAll =
          postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting).zioValue

        userOtpRowsAll should have size 1
        userOtpRowsAll.head shouldBe userOtpRowUpsert
        userOtpRowsAll.head shouldBe UserOtpRow(
          otpID = otpID,
          userID = userOtpRow.userID,
          otp = otpUpdate,
          otpType = OtpType.PhoneNumberChange,
          data = Some(UserOtpData.PhoneNumberChange(phoneNumberUpdate)),
          createdAt = CreatedAt(instantNowUpdated),
          updatedAt = UpdatedAt(instantNowUpdated),
          expiresAt = expiresAtUpdate,
        )
        userOtpRowsAll.head.createdAt shouldNot equal(userOtpRow.createdAt)
        userOtpRowsAll.head.expiresAt shouldNot equal(userOtpRow.expiresAt)
        userOtpRowsAll.head.data shouldNot equal(userOtpRow.data)
      }
    }

    "getUserOtp" should {
      "successfully get an existing OTP for a user by OTP ID, User ID and OTP type" in new TestContext {
        val userOtpRow = arbitrarySample[UserOtpRow]

        postgresClient
          .executeQuery(
            userOtpQueries.insertUserOtp(userOtpRow)
          )
          .zioValue

        val userOtpRowOptGet = userOtpRepository
          .getUserOtp(userOtpRow.otpID, userOtpRow.userID, userOtpRow.otpType)
          .zioValue

        userOtpRowOptGet shouldBe Some(userOtpRow)
      }

      "return None when there is no OTP for the given OTP ID, User ID and OTP type" in new TestContext {
        val otpID   = arbitrarySample[OtpID]
        val userID  = arbitrarySample[UserID]
        val otpType = arbitrarySample[OtpType]

        val userOtpRowOptGet = userOtpRepository
          .getUserOtp(otpID, userID, otpType)
          .zioValue

        userOtpRowOptGet shouldBe None
      }
    }

    "getUserOtpByOtpID" should {
      "successfully retrieve an existing OTP for a user by OTP ID and OTP type" in new TestContext {
        val userOtpRow = arbitrarySample[UserOtpRow]

        postgresClient
          .executeQuery(
            userOtpQueries.insertUserOtp(userOtpRow)
          )
          .zioValue

        val userOtpRowOptGet = userOtpRepository
          .getUserOtpByOtpID(otpID = userOtpRow.otpID, otpType = userOtpRow.otpType)
          .zioValue

        userOtpRowOptGet shouldBe Some(userOtpRow)
      }

      "return None when there is no OTP for the given OTP ID and OTP type" in new TestContext {
        val otpID   = arbitrarySample[OtpID]
        val otpType = arbitrarySample[OtpType]

        val userOtpRowOptGet = userOtpRepository
          .getUserOtpByOtpID(otpID, otpType)
          .zioValue

        userOtpRowOptGet shouldBe None
      }
    }

    "getUserOtpByUserID" should {
      "successfully retrieve an existing OTP for a user by user ID and OTP type" in new TestContext {
        val userOtpRow = arbitrarySample[UserOtpRow]

        postgresClient
          .executeQuery(
            userOtpQueries.insertUserOtp(userOtpRow)
          )
          .zioValue

        val userOtpRowOptGet = userOtpRepository
          .getUserOtpByUserID(userID = userOtpRow.userID, otpType = userOtpRow.otpType)
          .zioValue

        userOtpRowOptGet shouldBe Some(userOtpRow)
      }

      "return None when there is no OTP for the given user ID and OTP type" in new TestContext {
        val userID  = arbitrarySample[UserID]
        val otpType = arbitrarySample[OtpType]

        val userOtpRowOptGet = userOtpRepository
          .getUserOtpByUserID(userID, otpType)
          .zioValue

        userOtpRowOptGet shouldBe None
      }
    }

    "deleteUserOtp" should {
      "successfully delete an existing OTP for a user" in new TestContext {
        val userOtpRow = arbitrarySample[UserOtpRow]

        postgresClient
          .executeQuery(
            userOtpQueries.insertUserOtp(userOtpRow)
          )
          .zioValue

        userOtpRepository
          .deleteUserOtp(
            otpID = userOtpRow.otpID,
            userID = userOtpRow.userID,
            otpType = userOtpRow.otpType,
          )
          .zioValue

        val userOtpRowsAll =
          postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting).zioValue

        userOtpRowsAll shouldBe empty
      }

      "successfully delete a non existin user OTP" in new TestContext {
        val userOtpRow = arbitrarySample[UserOtpRow]

        userOtpRepository
          .deleteUserOtp(
            otpID = userOtpRow.otpID,
            userID = userOtpRow.userID,
            otpType = userOtpRow.otpType,
          )
          .zioValue

        val userOtpRowsAll =
          postgresClient.executeQuery(userOtpQueries.getAllUserOtpsTesting).zioValue

        userOtpRowsAll shouldBe empty
      }
    }
  }

  trait TestContext {
    val instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)

    val repositoryConfig = RepositoryConfig(
      schema = "local_schema",
      userOtpTable = "user_otp",
    )

    val postgreSQLTestClientConfig = withContainers(PostgreSQLTestClientConfig.from(_))

    val postgresClient = ZIO
      .service[PostgreSQLTestClient]
      .provide(PostgreSQLTestClient.live, ZLayer.succeed(postgreSQLTestClientConfig))
      .zioValue

    val userOtpQueries =
      ZIO
        .service[UserOtpQueries]
        .provide(UserOtpQueries.live, ZLayer.succeed(repositoryConfig))
        .zioValue

    val timeProviderMock = mock[TimeProvider]
    val idGeneratorMock  = mock[IDGenerator]

    val userOtpRepository = ZIO
      .service[UserOtpRepository]
      .provide(
        UserOtpRepository.live,
        postgresClient.databaseLive,
        ZLayer.succeed(userOtpQueries),
        ZLayer.succeed(idGeneratorMock),
        ZLayer.succeed(timeProviderMock),
      )
      .zioValue
  }
}
