package io.mesazon.gateway.it

import com.dimafeng.testcontainers.ExposedService
import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.config.*
import io.mesazon.gateway.repository.*
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.repository.queries.*
import io.mesazon.gateway.utils.*
import io.mesazon.generator.IDGenerator
import io.mesazon.test.postgresql.*
import io.mesazon.test.postgresql.PostgreSQLTestClient.PostgreSQLTestClientConfig
import io.mesazon.testkit.base.*
import zio.*

import java.time.Instant
import java.time.temporal.ChronoUnit

class UserActionAttemptRepositorySpec extends ZWordSpecBase, RepositoryArbitraries, DockerComposeBase {

  override def dockerComposeFile: String = "./src/test/resources/compose/repository.yaml"

  override def exposedServices: Set[ExposedService] = PostgreSQLTestClient.ExposedServices

  override def beforeAll(): Unit = {
    super.beforeAll()

    val context = new TestContext {}
    import context.*

    eventually {
      postgresClient
        .checkIfTableExists(repositoryConfig.schema, repositoryConfig.userActionAttemptTable)
        .zioValue shouldBe true
    }
  }

  override def beforeEach(): Unit = {
    super.beforeEach()

    val context = new TestContext {}
    import context.*

    eventually {
      postgresClient.truncateTable(repositoryConfig.schema, repositoryConfig.userActionAttemptTable).zioValue
    }
  }

  "UserActionAttemptRepository" when {
    "getAndIncreaseUserActionAttempt" should {
      "successfully insert new action attempt for a user and action type" in new TestContext {
        val userID            = arbitrarySample[UserID]
        val actionAttemptType = arbitrarySample[ActionAttemptType]

        val actionAttemptID = arbitrarySample[ActionAttemptID]

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(actionAttemptID.value)
            .once(),
        )

        val userActionAttemptRowGet = userActionAttemptRepository
          .getAndIncreaseUserActionAttempt(userID, actionAttemptType)
          .zioValue

        val userActionAttemptRowsAll =
          postgresClient.executeQuery(userActionAttemptQueries.getAllUserActionAttemptsTesting).zioValue

        userActionAttemptRowGet shouldBe UserActionAttemptRow(
          actionAttemptID = actionAttemptID,
          userID = userID,
          actionAttemptType = actionAttemptType,
          attempts = Attempts.assume(1),
          createdAt = CreatedAt(instantNow),
          updatedAt = UpdatedAt(instantNow),
        )

        userActionAttemptRowsAll should have size 1
        userActionAttemptRowsAll.head shouldBe userActionAttemptRowGet.copy(attempts = Attempts.assume(2))
      }

      "successfully get old record and increase existing action attempt count for a user and action type" in new TestContext {
        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            createdAt = CreatedAt(instantNow),
            updatedAt = UpdatedAt(instantNow),
          )

        val actionAttemptID2 = arbitrarySample[ActionAttemptID]
        val instantNowUpdate = instantNow.plusSeconds(10)

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNowUpdate)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(actionAttemptID2.value)
            .once(),
        )

        postgresClient
          .executeQuery(
            userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
          )
          .zioValue

        val userActionAttemptRowGet = userActionAttemptRepository
          .getAndIncreaseUserActionAttempt(userActionAttemptRow.userID, userActionAttemptRow.actionAttemptType)
          .zioValue

        userActionAttemptRowGet shouldBe userActionAttemptRow

        val userActionAttemptRowsAll =
          postgresClient.executeQuery(userActionAttemptQueries.getAllUserActionAttemptsTesting).zioValue

        userActionAttemptRowsAll should have size 1

        userActionAttemptRowsAll.head.actionAttemptID shouldBe userActionAttemptRow.actionAttemptID
        userActionAttemptRowsAll.head.userID shouldBe userActionAttemptRow.userID
        userActionAttemptRowsAll.head.actionAttemptType shouldBe userActionAttemptRow.actionAttemptType
        userActionAttemptRowsAll.head.attempts should not be userActionAttemptRow.attempts
        userActionAttemptRowsAll.head.createdAt shouldBe userActionAttemptRow.createdAt
        userActionAttemptRowsAll.head.updatedAt should not be userActionAttemptRow.updatedAt

        userActionAttemptRowsAll.head shouldBe userActionAttemptRow.copy(
          attempts = Attempts.assume(userActionAttemptRow.attempts.value + 1),
          updatedAt = UpdatedAt(instantNowUpdate),
        )
      }

      "return attempts 1, 2 and 3 for three consecutive attempts from no previous attempt" in new TestContext {
        val userID            = arbitrarySample[UserID]
        val actionAttemptType = arbitrarySample[ActionAttemptType]

        val actionAttemptID1 = arbitrarySample[ActionAttemptID]
        val actionAttemptID2 = arbitrarySample[ActionAttemptID]
        val actionAttemptID3 = arbitrarySample[ActionAttemptID]
        val instantNow2      = instantNow.plusSeconds(1)
        val instantNow3      = instantNow.plusSeconds(2)

        val userActionAttemptRowExpected1 = UserActionAttemptRow(
          actionAttemptID = actionAttemptID1,
          userID = userID,
          actionAttemptType = actionAttemptType,
          attempts = Attempts.assume(1),
          createdAt = CreatedAt(instantNow),
          updatedAt = UpdatedAt(instantNow),
        )
        val userActionAttemptRowExpected2 = userActionAttemptRowExpected1.copy(attempts = Attempts.assume(2))
        val userActionAttemptRowExpected3 = userActionAttemptRowExpected1.copy(
          attempts = Attempts.assume(3),
          updatedAt = UpdatedAt(instantNow2),
        )
        val userActionAttemptRowStoredExpected = userActionAttemptRowExpected1.copy(
          attempts = Attempts.assume(4),
          updatedAt = UpdatedAt(instantNow3),
        )

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(actionAttemptID1.value)
            .once(),
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow2)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(actionAttemptID2.value)
            .once(),
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow3)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(actionAttemptID3.value)
            .once(),
        )

        userActionAttemptRepository
          .getAndIncreaseUserActionAttempt(userID, actionAttemptType)
          .zioValue shouldBe userActionAttemptRowExpected1

        userActionAttemptRepository
          .getAndIncreaseUserActionAttempt(userID, actionAttemptType)
          .zioValue shouldBe userActionAttemptRowExpected2

        userActionAttemptRepository
          .getAndIncreaseUserActionAttempt(userID, actionAttemptType)
          .zioValue shouldBe userActionAttemptRowExpected3

        postgresClient
          .executeQuery(userActionAttemptQueries.getAllUserActionAttemptsTesting)
          .zioValue shouldBe List(userActionAttemptRowStoredExpected)
      }

      "start again at attempt 1 with a new row when the counter was deleted since the previous attempt" in new TestContext {
        val userID            = arbitrarySample[UserID]
        val actionAttemptType = arbitrarySample[ActionAttemptType]

        val actionAttemptID1 = arbitrarySample[ActionAttemptID]
        val actionAttemptID2 = arbitrarySample[ActionAttemptID]
        val instantNow2      = instantNow.plusSeconds(1)

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(actionAttemptID1.value)
            .once(),
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow2)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(actionAttemptID2.value)
            .once(),
        )

        val userActionAttemptRowExpected2 = UserActionAttemptRow(
          actionAttemptID = actionAttemptID2,
          userID = userID,
          actionAttemptType = actionAttemptType,
          attempts = Attempts.assume(1),
          createdAt = CreatedAt(instantNow2),
          updatedAt = UpdatedAt(instantNow2),
        )

        userActionAttemptRepository
          .getAndIncreaseUserActionAttempt(userID, actionAttemptType)
          .zioValue shouldBe userActionAttemptRowExpected2.copy(
          actionAttemptID = actionAttemptID1,
          createdAt = CreatedAt(instantNow),
          updatedAt = UpdatedAt(instantNow),
        )

        postgresClient.executeQuery(userActionAttemptQueries.delete(userID, actionAttemptType)).zioValue

        userActionAttemptRepository
          .getAndIncreaseUserActionAttempt(userID, actionAttemptType)
          .zioValue shouldBe userActionAttemptRowExpected2

        postgresClient
          .executeQuery(userActionAttemptQueries.getAllUserActionAttemptsTesting)
          .zioValue shouldBe List(userActionAttemptRowExpected2.copy(attempts = Attempts.assume(2)))
      }

      "return attempts 1 to 10, each once, for ten parallel attempts from no previous attempt" in new TestContext {
        val userID               = arbitrarySample[UserID]
        val actionAttemptType    = arbitrarySample[ActionAttemptType]
        val attemptsParallel     = 10
        val actionAttemptIDs     = List.fill(attemptsParallel)(arbitrarySample[ActionAttemptID])
        val actionAttemptIDQueue =
          Queue.unbounded[ActionAttemptID].tap(_.offerAll(actionAttemptIDs)).zioValue

        (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).repeated(attemptsParallel)
        (() => idGeneratorMock.generateID)
          .expects()
          .returns(actionAttemptIDQueue.take.map(_.value))
          .repeated(attemptsParallel)

        val userActionAttemptRepositoryShared = userActionAttemptRepository

        val userActionAttemptRowsGet = ZIO
          .foreachPar(1 to attemptsParallel)(_ =>
            userActionAttemptRepositoryShared.getAndIncreaseUserActionAttempt(userID, actionAttemptType)
          )
          .zioValue

        val userActionAttemptRowsAll =
          postgresClient.executeQuery(userActionAttemptQueries.getAllUserActionAttemptsTesting).zioValue

        userActionAttemptRowsAll should have size 1
        actionAttemptIDs should contain(userActionAttemptRowsAll.head.actionAttemptID)

        val userActionAttemptRowExpected = UserActionAttemptRow(
          actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
          userID = userID,
          actionAttemptType = actionAttemptType,
          attempts = Attempts.assume(1),
          createdAt = CreatedAt(instantNow),
          updatedAt = UpdatedAt(instantNow),
        )

        userActionAttemptRowsGet should contain theSameElementsAs (1 to attemptsParallel).map(attempts =>
          userActionAttemptRowExpected.copy(attempts = Attempts.assume(attempts))
        )

        userActionAttemptRowsAll shouldBe List(
          userActionAttemptRowExpected.copy(attempts = Attempts.assume(attemptsParallel + 1))
        )
      }
    }

    "resetUserActionAttempt" should {
      "start a new counter at attempt 1 when the user has no counter for the action type" in new TestContext {
        val userID                 = arbitrarySample[UserID]
        val actionAttemptType      = arbitrarySample[ActionAttemptType]
        val actionAttemptIDCurrent = arbitrarySample[ActionAttemptID]

        val actionAttemptIDReset   = arbitrarySample[ActionAttemptID]
        val actionAttemptIDCounted = arbitrarySample[ActionAttemptID]

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(actionAttemptIDReset.value)
            .once(),
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(actionAttemptIDCounted.value)
            .once(),
        )

        val userActionAttemptRowReset = userActionAttemptRepository
          .resetUserActionAttempt(actionAttemptIDCurrent, userID, actionAttemptType)
          .zioValue

        val userActionAttemptRowsAll =
          postgresClient.executeQuery(userActionAttemptQueries.getAllUserActionAttemptsTesting).zioValue

        userActionAttemptRowReset shouldBe UserActionAttemptRow(
          actionAttemptID = actionAttemptIDCounted,
          userID = userID,
          actionAttemptType = actionAttemptType,
          attempts = Attempts.assume(1),
          createdAt = CreatedAt(instantNow),
          updatedAt = UpdatedAt(instantNow),
        )

        userActionAttemptRowsAll shouldBe List(userActionAttemptRowReset.copy(attempts = Attempts.assume(2)))
      }

      "restart an existing counter at attempt 1 with a new window start when it is still the counter read" in new TestContext {
        val createdAtExisting    = instantNow.minusSeconds(3600)
        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            attempts = Attempts.assume(5),
            createdAt = CreatedAt(createdAtExisting),
            updatedAt = UpdatedAt(createdAtExisting),
          )

        val actionAttemptID = arbitrarySample[ActionAttemptID]

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(actionAttemptID.value)
            .once(),
        )

        postgresClient
          .executeQuery(
            userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
          )
          .zioValue

        val userActionAttemptRowReset = userActionAttemptRepository
          .resetUserActionAttempt(
            userActionAttemptRow.actionAttemptID,
            userActionAttemptRow.userID,
            userActionAttemptRow.actionAttemptType,
          )
          .zioValue

        val userActionAttemptRowsAll =
          postgresClient.executeQuery(userActionAttemptQueries.getAllUserActionAttemptsTesting).zioValue

        userActionAttemptRowReset shouldBe UserActionAttemptRow(
          actionAttemptID = actionAttemptID,
          userID = userActionAttemptRow.userID,
          actionAttemptType = userActionAttemptRow.actionAttemptType,
          attempts = Attempts.assume(1),
          createdAt = CreatedAt(instantNow),
          updatedAt = UpdatedAt(instantNow),
        )

        userActionAttemptRowsAll shouldBe List(userActionAttemptRowReset.copy(attempts = Attempts.assume(2)))
        userActionAttemptRowsAll.head.attempts shouldNot equal(userActionAttemptRow.attempts)
        userActionAttemptRowsAll.head.createdAt shouldNot equal(userActionAttemptRow.createdAt)
      }

      "count the request in the counter's current window, keeping its window start, when the counter is no longer the one read" in new TestContext {
        val createdAtExisting    = instantNow.minusSeconds(60)
        val actionAttemptIDStale = arbitrarySample[ActionAttemptID]
        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            attempts = Attempts.assume(3),
            createdAt = CreatedAt(createdAtExisting),
            updatedAt = UpdatedAt(createdAtExisting),
          )

        val actionAttemptIDReset   = arbitrarySample[ActionAttemptID]
        val actionAttemptIDCounted = arbitrarySample[ActionAttemptID]

        inSequence(
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(actionAttemptIDReset.value)
            .once(),
          (() => timeProviderMock.instantNow)
            .expects()
            .returningZIO(instantNow)
            .once(),
          (() => idGeneratorMock.generateID)
            .expects()
            .returningZIO(actionAttemptIDCounted.value)
            .once(),
        )

        postgresClient
          .executeQuery(
            userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
          )
          .zioValue

        val userActionAttemptRowReset = userActionAttemptRepository
          .resetUserActionAttempt(
            actionAttemptIDStale,
            userActionAttemptRow.userID,
            userActionAttemptRow.actionAttemptType,
          )
          .zioValue

        val userActionAttemptRowsAll =
          postgresClient.executeQuery(userActionAttemptQueries.getAllUserActionAttemptsTesting).zioValue

        userActionAttemptRowReset shouldBe userActionAttemptRow

        userActionAttemptRowsAll shouldBe List(
          userActionAttemptRow.copy(attempts = Attempts.assume(4), updatedAt = UpdatedAt(instantNow))
        )
      }

      "restart the counter once and count every request once for ten parallel resets of the same window" in new TestContext {
        val createdAtExisting    = instantNow.minusSeconds(3600)
        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            attempts = Attempts.assume(5),
            createdAt = CreatedAt(createdAtExisting),
            updatedAt = UpdatedAt(createdAtExisting),
          )
        val resetsParallel       = 10
        val callsRepository      = 2 * resetsParallel - 1
        val actionAttemptIDs     = List.fill(callsRepository)(arbitrarySample[ActionAttemptID])
        val actionAttemptIDQueue =
          Queue.unbounded[ActionAttemptID].tap(_.offerAll(actionAttemptIDs)).zioValue

        (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).repeated(callsRepository)
        (() => idGeneratorMock.generateID)
          .expects()
          .returns(actionAttemptIDQueue.take.map(_.value))
          .repeated(callsRepository)

        postgresClient
          .executeQuery(
            userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
          )
          .zioValue

        val userActionAttemptRepositoryShared = userActionAttemptRepository

        val userActionAttemptRowsReset = ZIO
          .foreachPar(1 to resetsParallel)(_ =>
            userActionAttemptRepositoryShared.resetUserActionAttempt(
              userActionAttemptRow.actionAttemptID,
              userActionAttemptRow.userID,
              userActionAttemptRow.actionAttemptType,
            )
          )
          .zioValue

        val userActionAttemptRowsAll =
          postgresClient.executeQuery(userActionAttemptQueries.getAllUserActionAttemptsTesting).zioValue

        userActionAttemptRowsAll should have size 1
        actionAttemptIDs should contain(userActionAttemptRowsAll.head.actionAttemptID)

        val userActionAttemptRowExpected = UserActionAttemptRow(
          actionAttemptID = userActionAttemptRowsAll.head.actionAttemptID,
          userID = userActionAttemptRow.userID,
          actionAttemptType = userActionAttemptRow.actionAttemptType,
          attempts = Attempts.assume(1),
          createdAt = CreatedAt(instantNow),
          updatedAt = UpdatedAt(instantNow),
        )

        userActionAttemptRowsReset should contain theSameElementsAs (1 to resetsParallel).map(attempts =>
          userActionAttemptRowExpected.copy(attempts = Attempts.assume(attempts))
        )

        userActionAttemptRowsAll shouldBe List(
          userActionAttemptRowExpected.copy(attempts = Attempts.assume(resetsParallel + 1))
        )
      }
    }

    "decreaseUserActionAttempt" should {
      "decrease the count by one, keeping the window start" in new TestContext {
        val createdAtExisting    = instantNow.minusSeconds(3600)
        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            attempts = Attempts.assume(3),
            createdAt = CreatedAt(createdAtExisting),
            updatedAt = UpdatedAt(createdAtExisting),
          )

        (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once()

        postgresClient
          .executeQuery(
            userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
          )
          .zioValue

        userActionAttemptRepository
          .decreaseUserActionAttempt(userActionAttemptRow.userID, userActionAttemptRow.actionAttemptType)
          .zioValue

        val userActionAttemptRowsAll =
          postgresClient.executeQuery(userActionAttemptQueries.getAllUserActionAttemptsTesting).zioValue

        userActionAttemptRowsAll shouldBe List(
          userActionAttemptRow.copy(attempts = Attempts.assume(2), updatedAt = UpdatedAt(instantNow))
        )
        userActionAttemptRowsAll.head.attempts shouldNot equal(userActionAttemptRow.attempts)
      }

      "leave a counter that holds no counted request unchanged" in new TestContext {
        val createdAtExisting    = instantNow.minusSeconds(3600)
        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]
          .copy(
            attempts = Attempts.assume(1),
            createdAt = CreatedAt(createdAtExisting),
            updatedAt = UpdatedAt(createdAtExisting),
          )

        (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once()

        postgresClient
          .executeQuery(
            userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
          )
          .zioValue

        userActionAttemptRepository
          .decreaseUserActionAttempt(userActionAttemptRow.userID, userActionAttemptRow.actionAttemptType)
          .zioValue

        val userActionAttemptRowsAll =
          postgresClient.executeQuery(userActionAttemptQueries.getAllUserActionAttemptsTesting).zioValue

        userActionAttemptRowsAll shouldBe List(userActionAttemptRow)
      }

      "change nothing when the user has no counter for the action type" in new TestContext {
        val userID            = arbitrarySample[UserID]
        val actionAttemptType = arbitrarySample[ActionAttemptType]

        (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).once()

        userActionAttemptRepository
          .decreaseUserActionAttempt(userID, actionAttemptType)
          .zioValue

        val userActionAttemptRowsAll =
          postgresClient.executeQuery(userActionAttemptQueries.getAllUserActionAttemptsTesting).zioValue

        userActionAttemptRowsAll shouldBe empty
      }
    }

    "deleteUserActionAttempt" should {
      "successfully delete existing action attempt for a user and action type" in new TestContext {
        val userActionAttemptRow = arbitrarySample[UserActionAttemptRow]

        postgresClient
          .executeQuery(
            userActionAttemptQueries.insertUserActionAttemptTesting(userActionAttemptRow)
          )
          .zioValue

        userActionAttemptRepository
          .deleteUserActionAttempt(userActionAttemptRow.userID, userActionAttemptRow.actionAttemptType)
          .zioValue

        val userActionAttemptRowsAll =
          postgresClient.executeQuery(userActionAttemptQueries.getAllUserActionAttemptsTesting).zioValue

        userActionAttemptRowsAll shouldBe empty
      }

      "successfully delete non existing action attempt for a user and action type" in new TestContext {
        val userID            = arbitrarySample[UserID]
        val actionAttemptType = arbitrarySample[ActionAttemptType]

        userActionAttemptRepository
          .deleteUserActionAttempt(userID, actionAttemptType)
          .zioValue

        val userActionAttemptRowsAll =
          postgresClient.executeQuery(userActionAttemptQueries.getAllUserActionAttemptsTesting).zioValue

        userActionAttemptRowsAll shouldBe empty
      }
    }
  }

  trait TestContext {
    val instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)

    val repositoryConfig = RepositoryConfig(
      schema = "local_schema",
      userActionAttemptTable = "user_action_attempt",
    )

    val postgreSQLTestClientConfig = withContainers(PostgreSQLTestClientConfig.from(_))

    val postgresClient = ZIO
      .service[PostgreSQLTestClient]
      .provide(PostgreSQLTestClient.live, ZLayer.succeed(postgreSQLTestClientConfig))
      .zioValue
    val userActionAttemptQueries =
      ZIO
        .service[UserActionAttemptQueries]
        .provide(UserActionAttemptQueries.live, ZLayer.succeed(repositoryConfig))
        .zioValue

    val timeProviderMock = mock[TimeProvider]
    val idGeneratorMock  = mock[IDGenerator]

    def userActionAttemptRepository = ZIO
      .service[UserActionAttemptRepository]
      .provide(
        UserActionAttemptRepository.live,
        postgresClient.databaseLive,
        ZLayer.succeed(userActionAttemptQueries),
        ZLayer.succeed(timeProviderMock),
        ZLayer.succeed(idGeneratorMock),
      )
      .zioValue
  }
}
