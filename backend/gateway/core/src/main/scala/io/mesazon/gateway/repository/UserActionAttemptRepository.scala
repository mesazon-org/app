package io.mesazon.gateway.repository

import io.github.gaelrenoux.tranzactio.DatabaseOps
import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.repository.queries.*
import io.mesazon.generator.IDGenerator
import org.typelevel.doobie.Transactor
import zio.*

trait UserActionAttemptRepository {
  def getAndIncreaseUserActionAttempt(
      userID: UserID,
      actionAttemptType: ActionAttemptType,
  ): IO[ServiceError, UserActionAttemptRow]

  def resetUserActionAttempt(
      actionAttemptID: ActionAttemptID,
      userID: UserID,
      actionAttemptType: ActionAttemptType,
  ): IO[ServiceError, UserActionAttemptRow]

  def decreaseUserActionAttempt(
      userID: UserID,
      actionAttemptType: ActionAttemptType,
  ): IO[ServiceError, Unit]

  def deleteUserActionAttempt(
      userID: UserID,
      actionAttemptType: ActionAttemptType,
  ): IO[ServiceError, Unit]
}

object UserActionAttemptRepository {

  private final class UserActionAttemptRepositoryImpl(
      database: DatabaseOps.ServiceOps[Transactor[Task]],
      userActionAttemptQueries: UserActionAttemptQueries,
      timeProvider: TimeProvider,
      idGenerator: IDGenerator,
  ) extends UserActionAttemptRepository {

    private lazy val attemptsFirst = Attempts.applyUnsafe(1)

    override def getAndIncreaseUserActionAttempt(
        userID: UserID,
        actionAttemptType: ActionAttemptType,
    ): IO[ServiceError, UserActionAttemptRow] = for {
      instantNow      <- timeProvider.instantNow
      actionAttemptID <- idGenerator.generateID
        .map(ActionAttemptID.either)
        .flatMap(
          ZIO
            .fromEither(_)
            .mapError(e =>
              ServiceError.InternalServerError.UnexpectedError(s"Failed to construct actionAttemptID: [$e]")
            )
        )
      userActionAttemptRow = UserActionAttemptRow(
        actionAttemptID,
        userID,
        actionAttemptType,
        attemptsFirst,
        CreatedAt(instantNow),
        UpdatedAt(instantNow),
      )
      userActionAttemptRowOld <- database
        .transactionOrWiden(
          userActionAttemptQueries
            .getAndIncrease(userActionAttemptRow)
        )
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to get and increase user action attempt for user ID: [$userID] and action attempt type: [$actionAttemptType]",
            e,
          )
        )
    } yield userActionAttemptRowOld

    override def resetUserActionAttempt(
        actionAttemptID: ActionAttemptID,
        userID: UserID,
        actionAttemptType: ActionAttemptType,
    ): IO[ServiceError, UserActionAttemptRow] = for {
      instantNow         <- timeProvider.instantNow
      actionAttemptIDNew <- idGenerator.generateID
        .map(ActionAttemptID.either)
        .flatMap(
          ZIO
            .fromEither(_)
            .mapError(e =>
              ServiceError.InternalServerError.UnexpectedError(s"Failed to construct actionAttemptID: [$e]")
            )
        )
      userActionAttemptRow = UserActionAttemptRow(
        actionAttemptIDNew,
        userID,
        actionAttemptType,
        attemptsFirst,
        CreatedAt(instantNow),
        UpdatedAt(instantNow),
      )
      userActionAttemptRowResetOpt <- database
        .transactionOrWiden(
          userActionAttemptQueries
            .reset(actionAttemptID, userActionAttemptRow)
        )
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to reset user action attempt for user ID: [$userID] and action attempt type: [$actionAttemptType]",
            e,
          )
        )
      userActionAttemptRowReset <- userActionAttemptRowResetOpt match {
        case Some(userActionAttemptRowRestarted) => ZIO.succeed(userActionAttemptRowRestarted)
        case None                                => getAndIncreaseUserActionAttempt(userID, actionAttemptType)
      }
    } yield userActionAttemptRowReset

    override def decreaseUserActionAttempt(
        userID: UserID,
        actionAttemptType: ActionAttemptType,
    ): IO[ServiceError, Unit] = for {
      instantNow <- timeProvider.instantNow
      _          <- database
        .transactionOrWiden(
          userActionAttemptQueries.decrease(userID, actionAttemptType, UpdatedAt(instantNow))
        )
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to decrease user action attempt for user ID: [$userID] and action attempt type: [$actionAttemptType]",
            e,
          )
        )
    } yield ()

    override def deleteUserActionAttempt(
        userID: UserID,
        actionAttemptType: ActionAttemptType,
    ): IO[ServiceError, Unit] = database
      .transactionOrWiden(
        userActionAttemptQueries.delete(userID, actionAttemptType)
      )
      .mapError(e =>
        ServiceError.InternalServerError.RepositoryError(
          s"Failed to delete user action attempt for user ID: [$userID] and action attempt type: [$actionAttemptType]",
          e,
        )
      )

  }

  val live = ZLayer.derive[UserActionAttemptRepositoryImpl].project[UserActionAttemptRepository](identity)
}
