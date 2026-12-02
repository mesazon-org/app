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

final class UserManagementQueries(config: RepositoryConfig) {

  private val frSchema           = Fragment.const(config.schema)
  private val frUserDetailsTable = Fragment.const(config.userDetailsTable)
  private val frTable            = frSchema ++ fr0"." ++ frUserDetailsTable

  val frUserDetailsFields =
    fr"""
        |user_id,
        |email,
        |full_name,
        |phone_region,
        |phone_country_code,
        |phone_national_number,
        |phone_number_e164,
        |onboard_stage,
        |is_archived,
        |created_at,
        |updated_at
         """.stripMargin

  def insertUserDetails(userDetailsRow: UserDetailsRow): TranzactIO[Unit] =
    tzio {
      val q =
        fr"INSERT INTO" ++ frTable ++
          fr"(" ++ frUserDetailsFields ++ fr")" ++
          fr"VALUES (" ++ fr"$userDetailsRow" ++ fr")"

      q.update.run.void
    }

  def updateUserDetails(
      userID: UserID,
      onboardStageOptUpdate: Option[OnboardStage],
      updatedAtUpdate: UpdatedAt,
      fullNameOptUpdate: Option[FullName] = None,
      phoneNumberOptUpdate: Option[PhoneNumber] = None,
  ): TranzactIO[Unit] = {
    val updates = NonEmptyList.of(
      fr"updated_at = $updatedAtUpdate"
    ) ++ List(
      onboardStageOptUpdate.map(v => fr"onboard_stage = $v"),
      fullNameOptUpdate.map(v => fr"full_name = $v"),
      phoneNumberOptUpdate.map(v => fr"phone_region = ${v.phoneRegion}"),
      phoneNumberOptUpdate.map(v => fr"phone_country_code = ${v.phoneCountryCode}"),
      phoneNumberOptUpdate.map(v => fr"phone_national_number = ${v.phoneNationalNumber}"),
      phoneNumberOptUpdate.map(v => fr"phone_number_e164 = ${v.phoneNumberE164}"),
    ).flatten

    tzio {
      val q =
        fr"UPDATE" ++ frTable ++
          set(updates) ++
          whereAnd(fr"user_id = $userID", fr"is_archived = false")

      q.update.run.void
    }
  }

  def archiveUserDetails(userID: UserID, updatedAtUpdate: UpdatedAt): TranzactIO[Unit] =
    tzio {
      val q =
        fr"UPDATE" ++ frTable ++
          set(
            NonEmptyList.of(
              fr"is_archived = true",
              fr"updated_at = $updatedAtUpdate",
            )
          ) ++
          whereAnd(fr"user_id = $userID", fr"is_archived = false")

      q.update.run.void
    }

  def getUserDetails(userID: UserID): TranzactIO[Option[UserDetailsRow]] =
    tzio {
      val q =
        fr"SELECT" ++ frUserDetailsFields ++
          fr"FROM" ++ frTable ++
          whereAnd(fr"user_id = $userID", fr"is_archived = false")

      q.query[UserDetailsRow].option
    }

  def getUserDetailsByUserIDs(userIDs: NonEmptyList[UserID]): TranzactIO[List[UserDetailsRow]] =
    tzio {
      val q =
        fr"SELECT" ++ frUserDetailsFields ++
          fr"FROM" ++ frTable ++
          whereAnd(in(fr"user_id", userIDs), fr"is_archived = false") ++
          fr"ORDER BY user_id ASC"

      q.query[UserDetailsRow].to[List]
    }

  def getUserDetailsByEmail(email: Email): TranzactIO[Option[UserDetailsRow]] =
    tzio {
      val q =
        fr"SELECT" ++ frUserDetailsFields ++
          fr"FROM" ++ frTable ++
          whereAnd(fr"email = $email", fr"is_archived = false")

      q.query[UserDetailsRow].option
    }

  def isUniqueUserPhoneNumber(phoneNumberE164: PhoneNumberE164): TranzactIO[Boolean] =
    tzio {
      val q =
        fr"SELECT NOT EXISTS (SELECT 1 FROM" ++ frTable ++
          whereAnd(fr"phone_number_e164 = $phoneNumberE164", fr"is_archived = false") ++
          fr")"

      q.query[Boolean].unique
    }

  // Testing
  def getAllUserDetailsTesting: TranzactIO[List[UserDetailsRow]] =
    tzio {
      val q =
        fr"SELECT" ++ frUserDetailsFields ++
          fr"FROM" ++ frTable

      q.query[UserDetailsRow].to[List]
    }
}

object UserManagementQueries {
  val live = ZLayer.derive[UserManagementQueries]
}
