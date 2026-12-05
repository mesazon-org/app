package io.mesazon.gateway.repository.queries

import cats.data.NonEmptyList
import cats.syntax.all.*
import io.github.gaelrenoux.tranzactio.doobie.*
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.config.RepositoryConfig
import io.mesazon.gateway.repository.domain.*
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import org.typelevel.doobie.postgres.implicits.*
import org.typelevel.doobie.util.fragments.*
import zio.*

final class UserActionAttemptQueries(
    config: RepositoryConfig
) {

  private val frSchema                 = Fragment.const(config.schema)
  private val frUserActionAttemptTable = Fragment.const(config.userActionAttemptTable)
  private val frTable                  = frSchema ++ fr0"." ++ frUserActionAttemptTable

  val frUserActionAttemptFields =
    fr"""
        |action_attempt_id,
        |user_id,
        |action_attempt_type,
        |attempts,
        |created_at,
        |updated_at
         """.stripMargin

  private def frWhereUserIDAndActionAttemptType(userID: UserID, actionAttemptType: ActionAttemptType): Fragment =
    whereAnd(
      fr"user_id = $userID",
      fr"action_attempt_type = $actionAttemptType",
    )

  def getAndIncrease(userActionAttemptRow: UserActionAttemptRow): TranzactIO[UserActionAttemptRow] =
    tzio {
      val upsertLock =
        fr"INSERT INTO" ++ frTable ++ fr"AS t (" ++ frUserActionAttemptFields ++ fr")" ++
          fr"VALUES (" ++ fr"$userActionAttemptRow" ++ fr")" ++
          fr"ON CONFLICT (user_id, action_attempt_type) DO UPDATE" ++
          set(fr"attempts = t.attempts") ++
          fr"RETURNING" ++ frUserActionAttemptFields

      val update =
        fr"UPDATE" ++ frTable ++
          set(
            NonEmptyList.of(
              fr"attempts = attempts + 1",
              fr"updated_at = ${userActionAttemptRow.updatedAt}",
            )
          ) ++
          frWhereUserIDAndActionAttemptType(userActionAttemptRow.userID, userActionAttemptRow.actionAttemptType)

      for {
        userActionAttemptRowOld <- upsertLock.query[UserActionAttemptRow].unique
        _                       <- update.update.run
      } yield userActionAttemptRowOld
    }

  def reset(
      actionAttemptID: ActionAttemptID,
      userActionAttemptRow: UserActionAttemptRow,
  ): TranzactIO[Option[UserActionAttemptRow]] =
    tzio {
      val q =
        fr"UPDATE" ++ frTable ++
          set(
            NonEmptyList.of(
              fr"action_attempt_id = ${userActionAttemptRow.actionAttemptID}",
              fr"attempts = ${userActionAttemptRow.attempts} + 1",
              fr"created_at = ${userActionAttemptRow.createdAt}",
              fr"updated_at = ${userActionAttemptRow.updatedAt}",
            )
          ) ++
          whereAnd(
            fr"user_id = ${userActionAttemptRow.userID}",
            fr"action_attempt_type = ${userActionAttemptRow.actionAttemptType}",
            fr"action_attempt_id = $actionAttemptID",
          ) ++
          fr"RETURNING action_attempt_id, user_id, action_attempt_type, attempts - 1, created_at, updated_at"

      q.query[UserActionAttemptRow].option
    }

  def decrease(userID: UserID, actionAttemptType: ActionAttemptType, updatedAt: UpdatedAt): TranzactIO[Unit] =
    tzio {
      val q =
        fr"UPDATE" ++ frTable ++
          set(
            NonEmptyList.of(
              fr"attempts = attempts - 1",
              fr"updated_at = $updatedAt",
            )
          ) ++
          whereAnd(
            fr"user_id = $userID",
            fr"action_attempt_type = $actionAttemptType",
            fr"attempts > 1",
          )

      q.update.run.void
    }

  def delete(userID: UserID, actionAttemptType: ActionAttemptType): TranzactIO[Unit] =
    tzio {
      val q =
        fr"DELETE FROM" ++ frTable ++
          frWhereUserIDAndActionAttemptType(userID, actionAttemptType)

      q.update.run.void
    }

  // Testing
  def getAllUserActionAttemptsTesting: TranzactIO[List[UserActionAttemptRow]] =
    tzio {
      val q =
        fr"SELECT" ++ frUserActionAttemptFields ++
          fr"FROM" ++ frTable

      q.query[UserActionAttemptRow].to[List]
    }

  def insertUserActionAttemptTesting(userActionAttemptRow: UserActionAttemptRow): TranzactIO[Unit] =
    tzio {
      val q =
        fr"INSERT INTO" ++ frTable ++
          fr"(" ++ frUserActionAttemptFields ++ fr")" ++
          fr"VALUES (" ++ fr"$userActionAttemptRow" ++ fr")"

      q.update.run.void
    }
}

object UserActionAttemptQueries {

  val live = ZLayer.derive[UserActionAttemptQueries]
}
