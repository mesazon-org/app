package io.mesazon.gateway.it

import com.dimafeng.testcontainers.ExposedService
import io.github.gaelrenoux.tranzactio.DbException
import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.config.*
import io.mesazon.gateway.repository.UserDetailsRepository
import io.mesazon.gateway.repository.domain.UserDetailsRow
import io.mesazon.gateway.repository.queries.UserDetailsQueries
import io.mesazon.gateway.utils.*
import io.mesazon.generator.IDGenerator
import io.mesazon.test.postgresql.*
import io.mesazon.test.postgresql.PostgreSQLTestClient.PostgreSQLTestClientConfig
import io.mesazon.testkit.base.*
import zio.*

import java.time.Instant
import java.time.temporal.ChronoUnit

class UserDetailsRepositorySpec extends ZWordSpecBase, RepositoryArbitraries, DockerComposeBase {

  override def dockerComposeFile: String = "./src/test/resources/compose/repository.yaml"

  override def exposedServices: Set[ExposedService] = PostgreSQLTestClient.ExposedServices

  override def beforeAll(): Unit = {
    super.beforeAll()

    val context = new TestContext {}
    import context.*

    eventually {
      postgresClient
        .checkIfTableExists(repositoryConfig.schema, repositoryConfig.userDetailsTable)
        .zioValue shouldBe true
    }
  }

  override def beforeEach(): Unit = {
    super.beforeEach()

    val context = new TestContext {}
    import context.*

    eventually {
      postgresClient.truncateTable(repositoryConfig.schema, repositoryConfig.userDetailsTable).zioValue
    }
  }

  "UserDetailsRepository" when {
    "insertUserDetails" should {
      "successfully insert new details for a user" in new TestContext {
        val userID = arbitrarySample[UserID]

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(userID.value)
            .once(),
        )

        val email        = arbitrarySample[Email]
        val onboardStage = arbitrarySample[OnboardStage]

        val userDetailsRowInsert = userDetailsRepository.insertUserDetails(email, onboardStage).zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll should have size 1
        userDetailsRowsAll.head shouldBe userDetailsRowInsert
        userDetailsRowsAll.head shouldBe
          UserDetailsRow(
            userID = userID,
            email = email,
            fullName = None,
            phoneNumber = None,
            onboardStage = onboardStage,
            createdAt = CreatedAt(instantNow),
            updatedAt = UpdatedAt(instantNow),
          )
      }

      "fail to insert details for already existing email" in new TestContext {
        val userDetailsRow = arbitrarySample[UserDetailsRow]

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(userDetailsRow.userID.value)
            .once(),
        )

        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow)).zioValue

        val serviceError =
          userDetailsRepository.insertUserDetails(userDetailsRow.email, userDetailsRow.onboardStage).zioError

        serviceError.message shouldBe s"Failed to insertUserDetails: [${userDetailsRow.email}], [${userDetailsRow.onboardStage}]"
        serviceError.underlying.value shouldBe a[DbException]
      }
    }

    "updateUserDetails" should {
      "successfully update existing details for a user" in new TestContext {
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(
            createdAt = CreatedAt(instantNow),
            updatedAt = UpdatedAt(instantNow),
          )

        val instantNowUpdated = instantNow.plusSeconds(10)
        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNowUpdated)
            .once()
        )

        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow)).zioValue

        val onboardStageUpdate   = arbitrarySample[OnboardStage]
        val fullNameOptUpdate    = arbitrarySample[Option[FullName]]
        val phoneNumberOptUpdate = arbitrarySample[Option[PhoneNumber]]

        val userDetailsRowUpdate = userDetailsRepository
          .updateUserDetails(
            userID = userDetailsRow.userID,
            onboardStageUpdate = onboardStageUpdate,
            fullNameOptUpdate = fullNameOptUpdate,
            phoneNumberOptUpdate = phoneNumberOptUpdate,
          )
          .zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll should have size 1
        userDetailsRowsAll.head.userID shouldBe userDetailsRow.userID
        userDetailsRowsAll.head.email shouldBe userDetailsRow.email
        userDetailsRowsAll.head.createdAt shouldBe userDetailsRow.createdAt
        userDetailsRowsAll.head.updatedAt should not be userDetailsRow.updatedAt
        userDetailsRowsAll.head shouldBe userDetailsRowUpdate
        userDetailsRowsAll.head shouldBe userDetailsRow.copy(
          onboardStage = onboardStageUpdate,
          fullName = fullNameOptUpdate orElse userDetailsRow.fullName,
          phoneNumber = phoneNumberOptUpdate orElse userDetailsRow.phoneNumber,
          updatedAt = UpdatedAt(instantNowUpdated),
        )
      }

      "fail to update details for a not existing user" in new TestContext {
        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once()
        )

        val userID               = arbitrarySample[UserID]
        val onboardStageUpdate   = arbitrarySample[OnboardStage]
        val fullNameOptUpdate    = arbitrarySample[Option[FullName]]
        val phoneNumberOptUpdate = arbitrarySample[Option[PhoneNumber]]

        val serviceError = userDetailsRepository
          .updateUserDetails(
            userID = userID,
            onboardStageUpdate = onboardStageUpdate,
            fullNameOptUpdate = fullNameOptUpdate,
            phoneNumberOptUpdate = phoneNumberOptUpdate,
          )
          .zioError

        serviceError.underlying.value shouldBe a[DbException]
        serviceError.message shouldBe s"Failed to updateUserDetails: [$userID], [$onboardStageUpdate], [$fullNameOptUpdate], [$phoneNumberOptUpdate]"
      }

      "fail with ConflictError when the phone number given already belongs to a different account, even when that account was never phone-verified" in new TestContext {
        val phoneNumberExisting = arbitrarySample[PhoneNumber]

        val onboardStageExistingNotVerified =
          Random.shuffle(OnboardStage.values.toList diff List(OnboardStage.PhoneVerified)).zioValue.head

        val userDetailsRowExisting = arbitrarySample[UserDetailsRow]
          .copy(phoneNumber = Some(phoneNumberExisting), onboardStage = onboardStageExistingNotVerified)
        val userDetailsRowTarget = arbitrarySample[UserDetailsRow]
          .copy(phoneNumber = None)

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once()
        )

        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRowExisting)).zioValue
        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRowTarget)).zioValue

        val serviceError = userDetailsRepository
          .updateUserDetails(
            userID = userDetailsRowTarget.userID,
            onboardStageUpdate = userDetailsRowTarget.onboardStage,
            phoneNumberOptUpdate = Some(phoneNumberExisting),
          )
          .zioError

        serviceError shouldBe a[ServiceError.ConflictError.UniqueConstraintViolation]
        serviceError.message shouldBe "The phone number given already belongs to a different account"
        serviceError.underlying.value shouldBe a[DbException]

        val userDetailsRowsAll =
          postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll should contain theSameElementsAs List(userDetailsRowExisting, userDetailsRowTarget)
      }

      "succeed when updating a user to the phone number it already holds" in new TestContext {
        val phoneNumberOwn = arbitrarySample[PhoneNumber]

        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(
            createdAt = CreatedAt(instantNow),
            updatedAt = UpdatedAt(instantNow),
            phoneNumber = Some(phoneNumberOwn),
          )

        val instantNowUpdated = instantNow.plusSeconds(10)
        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNowUpdated)
            .once()
        )

        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow)).zioValue

        val userDetailsRowUpdate = userDetailsRepository
          .updateUserDetails(
            userID = userDetailsRow.userID,
            onboardStageUpdate = userDetailsRow.onboardStage,
            phoneNumberOptUpdate = Some(phoneNumberOwn),
          )
          .zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll should have size 1
        userDetailsRowsAll.head shouldBe userDetailsRowUpdate
        userDetailsRowsAll.head shouldBe userDetailsRow.copy(updatedAt = UpdatedAt(instantNowUpdated))
      }
    }

    "updateUserDetailsOptional" should {
      "update the full name, leaving the onboard stage and phone number unchanged" in new TestContext {
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(
            createdAt = CreatedAt(instantNow),
            updatedAt = UpdatedAt(instantNow),
          )

        val instantNowUpdated = instantNow.plusSeconds(10)
        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNowUpdated)
            .once()
        )

        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow)).zioValue

        val fullNameUpdate = arbitrarySample[FullName]

        userDetailsRepository
          .updateUserDetailsOptional(
            userID = userDetailsRow.userID,
            fullNameOptUpdate = Some(fullNameUpdate),
          )
          .zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll should have size 1
        userDetailsRowsAll.head shouldBe userDetailsRow.copy(
          fullName = Some(fullNameUpdate),
          updatedAt = UpdatedAt(instantNowUpdated),
        )
      }

      "update the phone number, leaving the onboard stage and full name unchanged" in new TestContext {
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(
            createdAt = CreatedAt(instantNow),
            updatedAt = UpdatedAt(instantNow),
          )

        val instantNowUpdated = instantNow.plusSeconds(10)
        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNowUpdated)
            .once()
        )

        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow)).zioValue

        val phoneNumberUpdate = arbitrarySample[PhoneNumber]

        userDetailsRepository
          .updateUserDetailsOptional(
            userID = userDetailsRow.userID,
            phoneNumberOptUpdate = Some(phoneNumberUpdate),
          )
          .zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll should have size 1
        userDetailsRowsAll.head shouldBe userDetailsRow.copy(
          phoneNumber = Some(phoneNumberUpdate),
          updatedAt = UpdatedAt(instantNowUpdated),
        )
      }

      "leave the onboard stage unchanged when no onboard stage is given, moving only the update time" in new TestContext {
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(
            createdAt = CreatedAt(instantNow),
            updatedAt = UpdatedAt(instantNow),
          )

        val instantNowUpdated = instantNow.plusSeconds(10)
        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNowUpdated)
            .once()
        )

        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow)).zioValue

        userDetailsRepository
          .updateUserDetailsOptional(
            userID = userDetailsRow.userID
          )
          .zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll should have size 1
        userDetailsRowsAll.head shouldBe userDetailsRow.copy(
          updatedAt = UpdatedAt(instantNowUpdated)
        )
      }

      "fail with a UniqueConstraintViolation when the phone number given already belongs to a different account, leaving both rows unchanged" in new TestContext {
        val phoneNumberExisting = arbitrarySample[PhoneNumber]

        val userDetailsRowExisting = arbitrarySample[UserDetailsRow]
          .copy(
            email = Email.assume("user1@example.com"),
            phoneNumber = Some(phoneNumberExisting),
          )
        val userDetailsRowTarget = arbitrarySample[UserDetailsRow]
          .copy(
            email = Email.assume("user2@example.com"),
            phoneNumber = None,
          )

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once()
        )

        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRowExisting)).zioValue
        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRowTarget)).zioValue

        val serviceError = userDetailsRepository
          .updateUserDetailsOptional(
            userID = userDetailsRowTarget.userID,
            phoneNumberOptUpdate = Some(phoneNumberExisting),
          )
          .zioError

        serviceError shouldBe a[ServiceError.ConflictError.UniqueConstraintViolation]
        serviceError.message shouldBe "The phone number given already belongs to a different account"
        serviceError.underlying.value shouldBe a[DbException]

        val userDetailsRowsAll =
          postgresClient.executeQuery(userDetailsQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll should contain theSameElementsAs List(userDetailsRowExisting, userDetailsRowTarget)
      }
    }

    "getUserDetails" should {
      "successfully get existing details for a user by user ID" in new TestContext {
        val userDetailsRow = arbitrarySample[UserDetailsRow]

        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow)).zioValue

        val userDetailsRowOptGet = userDetailsRepository
          .getUserDetails(userID = userDetailsRow.userID)
          .zioValue

        userDetailsRowOptGet shouldBe Some(userDetailsRow)
      }

      "return None when there are no user details for the given user ID" in new TestContext {
        val userID = arbitrarySample[UserID]

        val userDetailsRowOptGet = userDetailsRepository
          .getUserDetails(userID)
          .zioValue

        userDetailsRowOptGet shouldBe None
      }
    }

    "getUserDetailsByEmail" should {
      "successfully get existing user details for a user by email" in new TestContext {
        val userDetailsRow = arbitrarySample[UserDetailsRow]

        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow)).zioValue

        val userDetailsRowOptGet = userDetailsRepository
          .getUserDetailsByEmail(email = userDetailsRow.email)
          .zioValue

        userDetailsRowOptGet shouldBe Some(userDetailsRow)
      }

      "return None when there are no details for the given email" in new TestContext {
        val email = arbitrarySample[Email]

        val userDetailsRowOptGet = userDetailsRepository
          .getUserDetailsByEmail(email)
          .zioValue

        userDetailsRowOptGet shouldBe None
      }
    }

    "getUserDetailsByUserIDs" should {
      "successfully get the details of each requested person once, leaving out people without details" in new TestContext {
        val userDetailsRow1 = arbitrarySample[UserDetailsRow].copy(
          email = Email.assume("user1@example.com"),
          phoneNumber = None,
        )
        val userDetailsRow2 = arbitrarySample[UserDetailsRow].copy(
          email = Email.assume("user2@example.com"),
          phoneNumber = None,
        )
        val userDetailsRowOther = arbitrarySample[UserDetailsRow].copy(
          email = Email.assume("other@example.com"),
          phoneNumber = None,
        )
        val userIDUnknown = arbitrarySample[UserID]

        List(userDetailsRow1.userID, userDetailsRow2.userID, userDetailsRowOther.userID, userIDUnknown).distinct should
          have size 4

        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow1)).zioValue
        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow2)).zioValue
        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRowOther)).zioValue

        val userDetailsRows = userDetailsRepository
          .getUserDetailsByUserIDs(
            NonEmptyChunk(userDetailsRow1.userID, userIDUnknown, userDetailsRow2.userID, userDetailsRow1.userID)
          )
          .zioValue

        userDetailsRows should contain theSameElementsAs List(userDetailsRow1, userDetailsRow2)
      }

      "return the requested people's details in user ID order" in new TestContext {
        val userDetailsRow1 = arbitrarySample[UserDetailsRow].copy(
          email = Email.assume("user1@example.com"),
          phoneNumber = None,
        )
        val userDetailsRow2 = arbitrarySample[UserDetailsRow].copy(
          email = Email.assume("user2@example.com"),
          phoneNumber = None,
        )
        val userDetailsRow3 = arbitrarySample[UserDetailsRow].copy(
          email = Email.assume("user3@example.com"),
          phoneNumber = None,
        )
        val userDetailsRowsExpected =
          List(userDetailsRow1, userDetailsRow2, userDetailsRow3).sortBy(_.userID.value.toString)

        userDetailsRowsExpected.map(_.userID).distinct should have size 3

        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRowsExpected(2))).zioValue
        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRowsExpected(0))).zioValue
        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRowsExpected(1))).zioValue

        val userDetailsRows = userDetailsRepository
          .getUserDetailsByUserIDs(
            NonEmptyChunk(
              userDetailsRowsExpected(1).userID,
              userDetailsRowsExpected(2).userID,
              userDetailsRowsExpected(0).userID,
            )
          )
          .zioValue

        userDetailsRows shouldBe userDetailsRowsExpected
      }
    }

    "isUniqueUserPhoneNumber" should {
      "return true when no user uses the phone number" in new TestContext {
        val phoneNumber      = arbitrarySample[PhoneNumber]
        val phoneNumberOther = Iterator
          .continually(arbitrarySample[PhoneNumber])
          .dropWhile(_ == phoneNumber)
          .next()
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(phoneNumber = Some(phoneNumberOther))

        phoneNumberOther shouldNot equal(phoneNumber)

        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow)).zioValue

        val isPhoneNumberUnique = userDetailsRepository
          .isUniqueUserPhoneNumber(phoneNumber.phoneNumberE164, None)
          .zioValue

        isPhoneNumberUnique shouldBe true
      }

      "return false when a user uses the phone number" in new TestContext {
        val phoneNumber    = arbitrarySample[PhoneNumber]
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(phoneNumber = Some(phoneNumber))

        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow)).zioValue

        val isPhoneNumberUnique = userDetailsRepository
          .isUniqueUserPhoneNumber(phoneNumber.phoneNumberE164, None)
          .zioValue

        isPhoneNumberUnique shouldBe false
      }

      "return true when only the excluded user uses the phone number" in new TestContext {
        val phoneNumber    = arbitrarySample[PhoneNumber]
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(phoneNumber = Some(phoneNumber))

        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow)).zioValue

        val isPhoneNumberUnique = userDetailsRepository
          .isUniqueUserPhoneNumber(phoneNumber.phoneNumberE164, Some(userDetailsRow.userID))
          .zioValue

        isPhoneNumberUnique shouldBe true
      }

      "return false when another user uses the phone number and a user is excluded" in new TestContext {
        val phoneNumber      = arbitrarySample[PhoneNumber]
        val phoneNumberOther = Iterator
          .continually(arbitrarySample[PhoneNumber])
          .dropWhile(_ == phoneNumber)
          .next()
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(
          email = Email.assume("user1@example.com"),
          phoneNumber = Some(phoneNumber),
        )
        val userDetailsRowOther = arbitrarySample[UserDetailsRow].copy(
          email = Email.assume("user2@example.com"),
          phoneNumber = Some(phoneNumberOther),
        )

        phoneNumberOther shouldNot equal(phoneNumber)
        userDetailsRowOther.userID shouldNot equal(userDetailsRow.userID)

        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow)).zioValue
        postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRowOther)).zioValue

        val isPhoneNumberUnique = userDetailsRepository
          .isUniqueUserPhoneNumber(phoneNumberOther.phoneNumberE164, Some(userDetailsRow.userID))
          .zioValue

        isPhoneNumberUnique shouldBe false
      }
    }
  }

  trait TestContext {
    val instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)

    val repositoryConfig = RepositoryConfig(
      schema = "local_schema",
      userDetailsTable = "user_details",
    )

    val postgreSQLTestClientConfig = withContainers(PostgreSQLTestClientConfig.from(_))

    val postgresClient = ZIO
      .service[PostgreSQLTestClient]
      .provide(PostgreSQLTestClient.live, ZLayer.succeed(postgreSQLTestClientConfig))
      .zioValue

    val userDetailsQueries =
      ZIO
        .service[UserDetailsQueries]
        .provide(UserDetailsQueries.live, ZLayer.succeed(repositoryConfig))
        .zioValue

    val timeProviderMock = mock[TimeProvider]
    val idGeneratorMock  = mock[IDGenerator]

    val userDetailsRepository = ZIO
      .service[UserDetailsRepository]
      .provide(
        UserDetailsRepository.live,
        postgresClient.databaseLive,
        ZLayer.succeed(timeProviderMock),
        ZLayer.succeed(idGeneratorMock),
        ZLayer.succeed(userDetailsQueries),
      )
      .zioValue
  }
}
