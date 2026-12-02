package io.mesazon.gateway.it

import com.dimafeng.testcontainers.ExposedService
import io.github.gaelrenoux.tranzactio.DbException
import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.config.*
import io.mesazon.gateway.repository.UserManagementRepository
import io.mesazon.gateway.repository.domain.{UserDetailsRow, UserOtpRow}
import io.mesazon.gateway.repository.queries.{UserManagementQueries, UserOtpQueries}
import io.mesazon.gateway.utils.*
import io.mesazon.generator.IDGenerator
import io.mesazon.test.postgresql.*
import io.mesazon.test.postgresql.PostgreSQLTestClient.PostgreSQLTestClientConfig
import io.mesazon.testkit.base.*
import zio.*

import java.time.Instant
import java.time.temporal.ChronoUnit

class UserManagementRepositorySpec extends ZWordSpecBase, RepositoryArbitraries, DockerComposeBase {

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
      postgresClient
        .truncateTable(repositoryConfig.schema, repositoryConfig.userDetailsTable, repositoryConfig.userOtpTable)
        .zioValue
    }
  }

  "UserManagementRepository" when {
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

        val userDetailsRowInsert = userManagementRepository.insertUserDetails(email, onboardStage).zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll should have size 1
        userDetailsRowsAll.head shouldBe userDetailsRowInsert
        userDetailsRowsAll.head shouldBe
          UserDetailsRow(
            userID = userID,
            email = email,
            fullName = None,
            phoneNumber = None,
            onboardStage = onboardStage,
            isArchived = false,
            createdAt = CreatedAt(instantNow),
            updatedAt = UpdatedAt(instantNow),
          )
      }

      "fail with a UniqueConstraintViolation when the email already belongs to a user, even an archived one" in new TestContext {
        val userDetailsRowArchived = arbitrarySample[UserDetailsRow].copy(isArchived = true)
        val userID                 = arbitrarySample[UserID]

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

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowArchived)).zioValue

        val serviceError = userManagementRepository
          .insertUserDetails(userDetailsRowArchived.email, userDetailsRowArchived.onboardStage)
          .zioError

        serviceError shouldBe a[ServiceError.ConflictError.UniqueConstraintViolation]
        serviceError.message shouldBe "The email given already belongs to a different account"
        serviceError.underlying.value shouldBe a[DbException]

        val userDetailsRowsAll =
          postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll shouldBe List(userDetailsRowArchived)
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

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow)).zioValue

        val onboardStageUpdate   = arbitrarySample[OnboardStage]
        val fullNameOptUpdate    = arbitrarySample[Option[FullName]]
        val phoneNumberOptUpdate = arbitrarySample[Option[PhoneNumber]]

        userManagementRepository
          .updateUserDetails(
            userID = userDetailsRow.userID,
            onboardStageUpdate = onboardStageUpdate,
            fullNameOptUpdate = fullNameOptUpdate,
            phoneNumberOptUpdate = phoneNumberOptUpdate,
          )
          .zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll should have size 1
        userDetailsRowsAll.head.userID shouldBe userDetailsRow.userID
        userDetailsRowsAll.head.email shouldBe userDetailsRow.email
        userDetailsRowsAll.head.createdAt shouldBe userDetailsRow.createdAt
        userDetailsRowsAll.head.updatedAt should not be userDetailsRow.updatedAt
        userDetailsRowsAll.head shouldBe userDetailsRow.copy(
          onboardStage = onboardStageUpdate,
          fullName = fullNameOptUpdate orElse userDetailsRow.fullName,
          phoneNumber = phoneNumberOptUpdate orElse userDetailsRow.phoneNumber,
          updatedAt = UpdatedAt(instantNowUpdated),
        )
      }

      "change nothing for a user that does not exist" in new TestContext {
        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once()
        )

        val userDetailsRowOther = arbitrarySample[UserDetailsRow]

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowOther)).zioValue

        val userID               = arbitrarySample[UserID]
        val onboardStageUpdate   = arbitrarySample[OnboardStage]
        val fullNameOptUpdate    = arbitrarySample[Option[FullName]]
        val phoneNumberOptUpdate = arbitrarySample[Option[PhoneNumber]]

        userManagementRepository
          .updateUserDetails(
            userID = userID,
            onboardStageUpdate = onboardStageUpdate,
            fullNameOptUpdate = fullNameOptUpdate,
            phoneNumberOptUpdate = phoneNumberOptUpdate,
          )
          .zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll shouldBe List(userDetailsRowOther)
      }

      "change nothing for an archived user" in new TestContext {
        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow.plusSeconds(10))
            .once()
        )

        val userDetailsRowArchived = arbitrarySample[UserDetailsRow].copy(isArchived = true)

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowArchived)).zioValue

        userManagementRepository
          .updateUserDetails(
            userID = userDetailsRowArchived.userID,
            onboardStageUpdate = arbitrarySample[OnboardStage],
            fullNameOptUpdate = Some(FullName.assume("Full Name Updated")),
          )
          .zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll shouldBe List(userDetailsRowArchived)
      }

      "take the phone number of an archived user" in new TestContext {
        val phoneNumberArchived = arbitrarySample[PhoneNumber]
        val instantNowUpdated   = instantNow.plusSeconds(10)

        val userDetailsRowArchived = arbitrarySample[UserDetailsRow]
          .copy(
            email = Email.assume("archived@example.com"),
            phoneNumber = Some(phoneNumberArchived),
            isArchived = true,
          )
        val userDetailsRowTarget = arbitrarySample[UserDetailsRow]
          .copy(
            email = Email.assume("target@example.com"),
            phoneNumber = None,
          )

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNowUpdated)
            .once()
        )

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowArchived)).zioValue
        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowTarget)).zioValue

        userManagementRepository
          .updateUserDetails(
            userID = userDetailsRowTarget.userID,
            onboardStageUpdate = userDetailsRowTarget.onboardStage,
            phoneNumberOptUpdate = Some(phoneNumberArchived),
          )
          .zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll should contain theSameElementsAs List(
          userDetailsRowArchived,
          userDetailsRowTarget.copy(phoneNumber = Some(phoneNumberArchived), updatedAt = UpdatedAt(instantNowUpdated)),
        )
      }

      "fail with ConflictError when the phone number given already belongs to a different user, even when that user was never phone-verified" in new TestContext {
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

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowExisting)).zioValue
        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowTarget)).zioValue

        val serviceError = userManagementRepository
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
          postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting).zioValue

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

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow)).zioValue

        userManagementRepository
          .updateUserDetails(
            userID = userDetailsRow.userID,
            onboardStageUpdate = userDetailsRow.onboardStage,
            phoneNumberOptUpdate = Some(phoneNumberOwn),
          )
          .zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll should have size 1
        userDetailsRowsAll.head shouldBe userDetailsRow.copy(updatedAt = UpdatedAt(instantNowUpdated))
      }
    }

    "updateUserDetailsOptional" should {
      "update the full name, leaving the onboard stage and phone number unchanged" in new TestContext {
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(
            fullName = Some(FullName.assume("Full Name")),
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

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow)).zioValue

        val fullNameUpdate = FullName.assume("Full Name Updated")

        userManagementRepository
          .updateUserDetailsOptional(
            userID = userDetailsRow.userID,
            fullNameOptUpdate = Some(fullNameUpdate),
          )
          .zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll should have size 1
        userDetailsRowsAll.head shouldBe userDetailsRow.copy(
          fullName = Some(fullNameUpdate),
          updatedAt = UpdatedAt(instantNowUpdated),
        )
        userDetailsRowsAll.head.fullName shouldNot equal(userDetailsRow.fullName)
      }

      "update the phone number, leaving the onboard stage and full name unchanged" in new TestContext {
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(
            phoneNumber = Some(
              PhoneNumber(
                PhoneRegion.assume("CY"),
                PhoneCountryCode.assume("+357"),
                PhoneNationalNumber.assume("99135215"),
                PhoneNumberE164.assume("+35799135215"),
              )
            ),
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

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow)).zioValue

        val phoneNumberUpdate = PhoneNumber(
          PhoneRegion.assume("GB"),
          PhoneCountryCode.assume("+44"),
          PhoneNationalNumber.assume("7734737752"),
          PhoneNumberE164.assume("+447734737752"),
        )

        userManagementRepository
          .updateUserDetailsOptional(
            userID = userDetailsRow.userID,
            phoneNumberOptUpdate = Some(phoneNumberUpdate),
          )
          .zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll should have size 1
        userDetailsRowsAll.head shouldBe userDetailsRow.copy(
          phoneNumber = Some(phoneNumberUpdate),
          updatedAt = UpdatedAt(instantNowUpdated),
        )
        userDetailsRowsAll.head.phoneNumber shouldNot equal(userDetailsRow.phoneNumber)
      }

      "update the onboard stage when one is given, leaving the full name and phone number unchanged" in new TestContext {
        val userDetailsRow = arbitrarySample[UserDetailsRow]
          .copy(
            onboardStage = OnboardStage.PhoneVerification,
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

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow)).zioValue

        val onboardStageUpdate = OnboardStage.PhoneVerified

        userManagementRepository
          .updateUserDetailsOptional(
            userID = userDetailsRow.userID,
            onboardStageOptUpdate = Some(onboardStageUpdate),
          )
          .zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll should have size 1
        userDetailsRowsAll.head shouldBe userDetailsRow.copy(
          onboardStage = onboardStageUpdate,
          updatedAt = UpdatedAt(instantNowUpdated),
        )
        userDetailsRowsAll.head.onboardStage shouldNot equal(userDetailsRow.onboardStage)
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

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow)).zioValue

        userManagementRepository
          .updateUserDetailsOptional(
            userID = userDetailsRow.userID
          )
          .zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll should have size 1
        userDetailsRowsAll.head shouldBe userDetailsRow.copy(
          updatedAt = UpdatedAt(instantNowUpdated)
        )
      }

      "change nothing for a user that does not exist" in new TestContext {
        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once()
        )

        val userDetailsRowOther = arbitrarySample[UserDetailsRow]

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowOther)).zioValue

        val userID                = arbitrarySample[UserID]
        val onboardStageOptUpdate = arbitrarySample[Option[OnboardStage]]
        val fullNameOptUpdate     = arbitrarySample[Option[FullName]]
        val phoneNumberOptUpdate  = arbitrarySample[Option[PhoneNumber]]

        userManagementRepository
          .updateUserDetailsOptional(
            userID = userID,
            onboardStageOptUpdate = onboardStageOptUpdate,
            fullNameOptUpdate = fullNameOptUpdate,
            phoneNumberOptUpdate = phoneNumberOptUpdate,
          )
          .zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll shouldBe List(userDetailsRowOther)
      }

      "change nothing for an archived user" in new TestContext {
        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow.plusSeconds(10))
            .once()
        )

        val userDetailsRowArchived = arbitrarySample[UserDetailsRow].copy(isArchived = true)

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowArchived)).zioValue

        userManagementRepository
          .updateUserDetailsOptional(
            userID = userDetailsRowArchived.userID,
            fullNameOptUpdate = Some(FullName.assume("Full Name Updated")),
          )
          .zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll shouldBe List(userDetailsRowArchived)
      }

      "fail with a UniqueConstraintViolation when the phone number given already belongs to a different user, leaving both rows unchanged" in new TestContext {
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

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowExisting)).zioValue
        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowTarget)).zioValue

        val serviceError = userManagementRepository
          .updateUserDetailsOptional(
            userID = userDetailsRowTarget.userID,
            phoneNumberOptUpdate = Some(phoneNumberExisting),
          )
          .zioError

        serviceError shouldBe a[ServiceError.ConflictError.UniqueConstraintViolation]
        serviceError.message shouldBe "The phone number given already belongs to a different account"
        serviceError.underlying.value shouldBe a[DbException]

        val userDetailsRowsAll =
          postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll should contain theSameElementsAs List(userDetailsRowExisting, userDetailsRowTarget)
      }
    }

    "archiveUserDetails" should {
      "archive the user, moving only the archived flag and the update time" in new TestContext {
        val instantNowUpdated = instantNow.plusSeconds(10)
        val userDetailsRow    = arbitrarySample[UserDetailsRow]
          .copy(createdAt = CreatedAt(instantNow), updatedAt = UpdatedAt(instantNow))
        val userDetailsRowOther = arbitrarySample[UserDetailsRow]

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNowUpdated)
            .once()
        )

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow)).zioValue
        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowOther)).zioValue

        userManagementRepository.archiveUserDetails(userDetailsRow.userID).zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll should contain theSameElementsAs List(
          userDetailsRow.copy(isArchived = true, updatedAt = UpdatedAt(instantNowUpdated)),
          userDetailsRowOther,
        )
      }

      "change nothing for a user that is already archived" in new TestContext {
        val userDetailsRowArchived = arbitrarySample[UserDetailsRow].copy(isArchived = true)

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow.plusSeconds(10))
            .once()
        )

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowArchived)).zioValue

        userManagementRepository.archiveUserDetails(userDetailsRowArchived.userID).zioValue

        val userDetailsRowsAll =
          postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting).zioValue

        userDetailsRowsAll shouldBe List(userDetailsRowArchived)
      }
    }

    "getUserDetails" should {
      "successfully get existing details for a user by user ID" in new TestContext {
        val userDetailsRow = arbitrarySample[UserDetailsRow]

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow)).zioValue

        val userDetailsRowOptGet = userManagementRepository
          .getUserDetails(userID = userDetailsRow.userID)
          .zioValue

        userDetailsRowOptGet shouldBe Some(userDetailsRow)
      }

      "return None for an archived user" in new TestContext {
        val userDetailsRowArchived = arbitrarySample[UserDetailsRow].copy(isArchived = true)

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowArchived)).zioValue

        userManagementRepository.getUserDetails(userDetailsRowArchived.userID).zioValue shouldBe None
      }

      "return None when there are no user details for the given user ID" in new TestContext {
        val userID = arbitrarySample[UserID]

        val userDetailsRowOptGet = userManagementRepository
          .getUserDetails(userID)
          .zioValue

        userDetailsRowOptGet shouldBe None
      }
    }

    "getUserDetailsByEmail" should {
      "successfully get existing user details for a user by email" in new TestContext {
        val userDetailsRow = arbitrarySample[UserDetailsRow]

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow)).zioValue

        val userDetailsRowOptGet = userManagementRepository
          .getUserDetailsByEmail(email = userDetailsRow.email)
          .zioValue

        userDetailsRowOptGet shouldBe Some(userDetailsRow)
      }

      "return None for an archived user's email" in new TestContext {
        val userDetailsRowArchived = arbitrarySample[UserDetailsRow].copy(isArchived = true)

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowArchived)).zioValue

        userManagementRepository.getUserDetailsByEmail(userDetailsRowArchived.email).zioValue shouldBe None
      }

      "return None when there are no details for the given email" in new TestContext {
        val email = arbitrarySample[Email]

        val userDetailsRowOptGet = userManagementRepository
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

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow1)).zioValue
        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow2)).zioValue
        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowOther)).zioValue

        val userDetailsRows = userManagementRepository
          .getUserDetailsByUserIDs(
            NonEmptyChunk(userDetailsRow1.userID, userIDUnknown, userDetailsRow2.userID, userDetailsRow1.userID)
          )
          .zioValue

        userDetailsRows should contain theSameElementsAs List(userDetailsRow1, userDetailsRow2)
      }

      "leave out archived users" in new TestContext {
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(
          email = Email.assume("user1@example.com"),
          phoneNumber = None,
        )
        val userDetailsRowArchived = arbitrarySample[UserDetailsRow].copy(
          email = Email.assume("archived@example.com"),
          phoneNumber = None,
          isArchived = true,
        )

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow)).zioValue
        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowArchived)).zioValue

        userManagementRepository
          .getUserDetailsByUserIDs(NonEmptyChunk(userDetailsRow.userID, userDetailsRowArchived.userID))
          .zioValue shouldBe List(userDetailsRow)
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

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowsExpected(2))).zioValue
        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowsExpected(0))).zioValue
        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowsExpected(1))).zioValue

        val userDetailsRows = userManagementRepository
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
      "return false when a non-archived user holds the number" in new TestContext {
        val phoneNumber = PhoneNumber(
          PhoneRegion.assume("CY"),
          PhoneCountryCode.assume("+357"),
          PhoneNationalNumber.assume("99135215"),
          PhoneNumberE164.assume("+35799135215"),
        )
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(phoneNumber = Some(phoneNumber))

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow)).zioValue

        userManagementRepository.isUniqueUserPhoneNumber(phoneNumber.phoneNumberE164).zioValue shouldBe false
      }

      "return true when no user holds the number" in new TestContext {
        val phoneNumber = PhoneNumber(
          PhoneRegion.assume("CY"),
          PhoneCountryCode.assume("+357"),
          PhoneNationalNumber.assume("99135215"),
          PhoneNumberE164.assume("+35799135215"),
        )
        val phoneNumberOther = PhoneNumber(
          PhoneRegion.assume("GB"),
          PhoneCountryCode.assume("+44"),
          PhoneNationalNumber.assume("7734737752"),
          PhoneNumberE164.assume("+447734737752"),
        )
        val userDetailsRowOther = arbitrarySample[UserDetailsRow].copy(phoneNumber = Some(phoneNumberOther))

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowOther)).zioValue

        userManagementRepository.isUniqueUserPhoneNumber(phoneNumber.phoneNumberE164).zioValue shouldBe true
      }

      "return true when only an archived user holds the number" in new TestContext {
        val phoneNumber = PhoneNumber(
          PhoneRegion.assume("CY"),
          PhoneCountryCode.assume("+357"),
          PhoneNationalNumber.assume("99135215"),
          PhoneNumberE164.assume("+35799135215"),
        )
        val userDetailsRowArchived = arbitrarySample[UserDetailsRow].copy(
          phoneNumber = Some(phoneNumber),
          isArchived = true,
        )

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowArchived)).zioValue

        userManagementRepository.isUniqueUserPhoneNumber(phoneNumber.phoneNumberE164).zioValue shouldBe true
      }

      "return true when the number is only pending in a phone-change passcode" in new TestContext {
        val phoneNumber = PhoneNumber(
          PhoneRegion.assume("CY"),
          PhoneCountryCode.assume("+357"),
          PhoneNationalNumber.assume("99135215"),
          PhoneNumberE164.assume("+35799135215"),
        )
        val phoneNumberNew = PhoneNumber(
          PhoneRegion.assume("GB"),
          PhoneCountryCode.assume("+44"),
          PhoneNationalNumber.assume("7734737752"),
          PhoneNumberE164.assume("+447734737752"),
        )
        val userDetailsRow = arbitrarySample[UserDetailsRow].copy(phoneNumber = Some(phoneNumber))
        val userOtpRow     = arbitrarySample[UserOtpRow].copy(
          userID = userDetailsRow.userID,
          otpType = OtpType.PhoneNumberChange,
          data = Some(UserOtpData.PhoneNumberChange(phoneNumberNew)),
        )

        postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow)).zioValue
        postgresClient.executeQuery(userOtpQueries.insertUserOtp(userOtpRow)).zioValue

        userManagementRepository.isUniqueUserPhoneNumber(phoneNumberNew.phoneNumberE164).zioValue shouldBe true
      }
    }
  }

  trait TestContext {
    val instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)

    val repositoryConfig = RepositoryConfig(
      schema = "local_schema",
      userDetailsTable = "user_details",
      userOtpTable = "user_otp",
    )

    val postgreSQLTestClientConfig = withContainers(PostgreSQLTestClientConfig.from(_))

    val postgresClient = ZIO
      .service[PostgreSQLTestClient]
      .provide(PostgreSQLTestClient.live, ZLayer.succeed(postgreSQLTestClientConfig))
      .zioValue

    val userManagementQueries =
      ZIO
        .service[UserManagementQueries]
        .provide(UserManagementQueries.live, ZLayer.succeed(repositoryConfig))
        .zioValue

    val userOtpQueries =
      ZIO
        .service[UserOtpQueries]
        .provide(UserOtpQueries.live, ZLayer.succeed(repositoryConfig))
        .zioValue

    val timeProviderMock = mock[TimeProvider]
    val idGeneratorMock  = mock[IDGenerator]

    val userManagementRepository = ZIO
      .service[UserManagementRepository]
      .provide(
        UserManagementRepository.live,
        postgresClient.databaseLive,
        ZLayer.succeed(timeProviderMock),
        ZLayer.succeed(idGeneratorMock),
        ZLayer.succeed(userManagementQueries),
      )
      .zioValue
  }
}
