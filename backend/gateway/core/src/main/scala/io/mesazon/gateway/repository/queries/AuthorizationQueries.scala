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

final class AuthorizationQueries(
    config: RepositoryConfig
) {

  private val frSchema                   = Fragment.const(config.schema)
  private val frUserDetailsTable         = frSchema ++ fr0"." ++ Fragment.const(config.userDetailsTable)
  private val frOrganizationDetailsTable = frSchema ++ fr0"." ++ Fragment.const(config.organizationDetailsTable)
  private val frOrganizationUserTable    = frSchema ++ fr0"." ++ Fragment.const(config.organizationUserTable)

  private val frUserDetailsFields = Fragment.const(
    List(
      "user_id",
      "email",
      "full_name",
      "phone_region",
      "phone_country_code",
      "phone_national_number",
      "phone_number_e164",
      "onboard_stage",
      "is_archived",
      "created_at",
      "updated_at",
    ).mkString(", ")
  )
  private val frOrganizationDetailsFields = Fragment.const(
    List(
      "organization_id",
      "name",
      "slug",
      "tagline",
      "emails",
      "phone_numbers",
      "organization_stage",
      "addresses",
      "registration_number",
      "tax_id",
      "vat_id",
      "image_original_s3_bucket_key",
      "image_normalized_s3_bucket_key",
      "image_original_file_name",
      "is_archived",
      "created_at",
      "updated_at",
    ).mkString(", ")
  )
  private val frOrganizationUserFields = Fragment.const(
    List(
      "organization_id",
      "organization_user_id",
      "user_id",
      "user_role",
      "is_archived",
      "created_at",
      "updated_at",
    ).mkString(", ")
  )

  def getUserAccessRow(userID: UserID): TranzactIO[Option[UserAccessRow]] =
    tzio {
      val q =
        fr"SELECT onboard_stage" ++
          fr"FROM" ++ frUserDetailsTable ++
          whereAnd(fr"user_id = $userID", fr"is_archived = false")

      q.query[UserAccessRow].option
    }

  def getOrganizationAccessRow(
      organizationID: OrganizationID,
      userID: UserID,
  ): TranzactIO[Option[OrganizationAccessRow]] =
    tzio {
      val q =
        fr"SELECT u.onboard_stage, d.is_archived, ou.user_role" ++
          fr"FROM" ++ frUserDetailsTable ++ fr"u" ++
          fr"LEFT JOIN" ++ frOrganizationDetailsTable ++ fr"d" ++
          fr"ON d.organization_id = $organizationID" ++
          fr"LEFT JOIN" ++ frOrganizationUserTable ++ fr"ou" ++
          fr"ON ou.organization_id = d.organization_id AND ou.user_id = u.user_id AND ou.is_archived = false" ++
          whereAnd(fr"u.user_id = $userID", fr"u.is_archived = false")

      q.query[OrganizationAccessRow].option
    }

  // Testing
  def insertUserOrganizationRowsTesting(
      userDetailsRow: UserDetailsRow,
      organizationDetailsRow: OrganizationDetailsRow,
      organizationUserRow: OrganizationUserRow,
  ): TranzactIO[Unit] =
    insertUserOrganizationRowsTesting(List(userDetailsRow), organizationDetailsRow, List(organizationUserRow))

  def insertUserOrganizationRowsTesting(
      userDetailsRows: List[UserDetailsRow],
      organizationDetailsRow: OrganizationDetailsRow,
      organizationUserRows: List[OrganizationUserRow],
  ): TranzactIO[Unit] =
    tzio {
      val frUserDetailsInsertOpt = NonEmptyList
        .fromList(userDetailsRows)
        .map(userDetailsRowsNonEmpty =>
          fr"INSERT INTO" ++ frUserDetailsTable ++ fr"(" ++ frUserDetailsFields ++ fr")" ++
            fr"VALUES" ++ userDetailsRowsNonEmpty
              .map(userDetailsRow => fr0"(" ++ fr"$userDetailsRow" ++ fr0")")
              .intercalate(fr",")
        )
      val frOrganizationDetailsInsert =
        fr"INSERT INTO" ++ frOrganizationDetailsTable ++ fr"(" ++ frOrganizationDetailsFields ++ fr")" ++
          fr"VALUES (" ++ fr"$organizationDetailsRow" ++ fr")"
      val frOrganizationUserInsertOpt = NonEmptyList
        .fromList(organizationUserRows)
        .map(organizationUserRowsNonEmpty =>
          fr"INSERT INTO" ++ frOrganizationUserTable ++ fr"(" ++ frOrganizationUserFields ++ fr")" ++
            fr"VALUES" ++ organizationUserRowsNonEmpty
              .map(organizationUserRow => fr0"(" ++ fr"$organizationUserRow" ++ fr0")")
              .intercalate(fr",")
        )
      val frInserts =
        frUserDetailsInsertOpt.toList ++ List(frOrganizationDetailsInsert) ++ frOrganizationUserInsertOpt.toList
      val frInsertsLeading = frInserts.init.zipWithIndex.map((frInsert, index) =>
        fr0"insert_" ++ Fragment.const0(index.toString) ++ fr" AS (" ++ frInsert ++ fr")"
      )
      val q = NonEmptyList.fromList(frInsertsLeading) match {
        case Some(frInsertsLeadingNonEmpty) =>
          fr"WITH" ++ frInsertsLeadingNonEmpty.intercalate(fr",") ++ frInserts.last
        case None => frInserts.last
      }

      q.update.run.void
    }
}

object AuthorizationQueries {

  val live = ZLayer.derive[AuthorizationQueries]
}
