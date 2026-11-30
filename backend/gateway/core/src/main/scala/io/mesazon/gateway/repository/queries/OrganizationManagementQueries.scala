package io.mesazon.gateway.repository.queries

import cats.data.NonEmptyList
import cats.syntax.all.*
import io.github.gaelrenoux.tranzactio.doobie.*
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.config.RepositoryConfig
import io.mesazon.gateway.repository.OrganizationManagementRepository.*
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.repository.queries.OrganizationManagementQueries.*
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import org.typelevel.doobie.postgres.implicits.*
import org.typelevel.doobie.util.fragments.*
import zio.*

final class OrganizationManagementQueries(
    config: RepositoryConfig
) {

  private val organizationDetailsColumnNames: List[String] = List(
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
  )

  private val organizationUserColumnNames: List[String] = List(
    "organization_id",
    "organization_user_id",
    "user_id",
    "user_role",
    "is_archived",
    "created_at",
    "updated_at",
  )

  private val frSchema                   = Fragment.const(config.schema)
  private val frOrganizationDetailsTable = frSchema ++ fr0"." ++ Fragment.const(config.organizationDetailsTable)
  private val frOrganizationUserTable    = frSchema ++ fr0"." ++ Fragment.const(config.organizationUserTable)

  private val frOrganizationDetailsFields = Fragment.const(organizationDetailsColumnNames.mkString(", "))
  private val frOrganizationUserFields    = Fragment.const(organizationUserColumnNames.mkString(", "))

  private val frOrganizationDetailsFieldsQualified =
    Fragment.const(organizationDetailsColumnNames.map(columnName => s"d.$columnName").mkString(", "))
  private val frOrganizationUserFieldsQualified =
    Fragment.const(organizationUserColumnNames.map(columnName => s"ou.$columnName").mkString(", "))

  private def frOrganizationUserUpdateValues(organizationUserUpdateInput: OrganizationUserUpdateInput): Fragment =
    fr0"(" ++ List(
      fr0"${organizationUserUpdateInput.userID}::uuid",
      fr0"${organizationUserUpdateInput.userRole}::text",
    ).intercalate(fr",") ++ fr0")"

  def getOrganizationWithUsersRow(
      organizationID: OrganizationID
  ): TranzactIO[Option[OrganizationWithUsersRow]] =
    tzio {
      val q =
        fr"SELECT" ++ frOrganizationDetailsFieldsQualified ++ fr"," ++ frOrganizationUserFieldsQualified ++
          fr"FROM" ++ frOrganizationDetailsTable ++ fr"d" ++
          fr"LEFT JOIN" ++ frOrganizationUserTable ++ fr"ou" ++
          fr"ON ou.organization_id = d.organization_id AND ou.is_archived = false" ++
          whereAnd(fr"d.organization_id = $organizationID") ++
          fr"ORDER BY ou.user_id ASC"

      q.query[OrganizationWithUserJoinedRow]
        .to[List]
        .map(organizationWithUserJoinedRows =>
          organizationWithUserJoinedRows.headOption.map(organizationWithUserJoinedRow =>
            OrganizationWithUsersRow(
              organizationWithUserJoinedRow.organizationDetailsRow,
              organizationWithUserJoinedRows.flatMap(_.organizationUserRow),
            )
          )
        )
    }

  def insertOrganizationDetailsRow(organizationDetailsRow: OrganizationDetailsRow): TranzactIO[Unit] =
    tzio {
      val q =
        fr"INSERT INTO" ++ frOrganizationDetailsTable ++
          fr"(" ++ frOrganizationDetailsFields ++ fr")" ++
          fr"VALUES (" ++ fr"$organizationDetailsRow" ++ fr")"
      q.update.run.void
    }

  def updateOrganizationDetailsRow(
      organizationID: OrganizationID,
      updatedAt: UpdatedAt,
      organizationStageOptUpdate: Option[OrganizationStage],
      nameOptUpdate: Option[OrganizationName],
      slugOptUpdate: Option[OrganizationSlug],
      taglineOptUpdate: Option[Option[OrganizationTagline]],
      emailsOptUpdate: Option[List[OrganizationEmailEntry]],
      phoneNumbersOptUpdate: Option[List[OrganizationPhoneNumberEntry]],
      addressesOptUpdate: Option[List[OrganizationAddressEntry]],
      registrationNumberOptUpdate: Option[Option[OrganizationRegistrationNumber]],
      taxIDOptUpdate: Option[Option[OrganizationTaxID]],
      vatIDOptUpdate: Option[Option[OrganizationVatID]],
      logoImageAssetOptUpdate: Option[OrganizationLogoImageAsset],
  ): TranzactIO[Int] = {
    val updates = NonEmptyList.of(
      fr"updated_at = $updatedAt"
    ) ++ List(
      organizationStageOptUpdate.map(v => fr"organization_stage = $v"),
      nameOptUpdate.map(v => fr"name = $v"),
      slugOptUpdate.map(v => fr"slug = $v"),
      taglineOptUpdate.map(v => fr"tagline = $v"),
      emailsOptUpdate.map(v => fr"emails = $v"),
      phoneNumbersOptUpdate.map(v => fr"phone_numbers = $v"),
      addressesOptUpdate.map(v => fr"addresses = $v"),
      registrationNumberOptUpdate.map(v => fr"registration_number = $v"),
      taxIDOptUpdate.map(v => fr"tax_id = $v"),
      vatIDOptUpdate.map(v => fr"vat_id = $v"),
      logoImageAssetOptUpdate.map(v => fr"image_original_s3_bucket_key = ${v.value.imageOriginalS3BucketKey}"),
      logoImageAssetOptUpdate.map(v => fr"image_normalized_s3_bucket_key = ${v.value.imageNormalizedS3BucketKey}"),
      logoImageAssetOptUpdate.map(v => fr"image_original_file_name = ${v.value.imageOriginalFileName}"),
    ).flatten

    tzio {
      val q =
        fr"UPDATE" ++ frOrganizationDetailsTable ++
          set(updates) ++
          whereAnd(fr"organization_id = $organizationID", fr"is_archived = false")

      q.update.run
    }
  }

  def isUniqueOrganizationSlug(slug: OrganizationSlug, organizationIDOpt: Option[OrganizationID]): TranzactIO[Boolean] =
    tzio {
      val q =
        fr"SELECT NOT EXISTS (SELECT 1 FROM" ++ frOrganizationDetailsTable ++
          whereAndOpt(
            Some(fr"slug = $slug"),
            organizationIDOpt.map(organizationID => fr"organization_id <> $organizationID"),
          ) ++
          fr")"

      q.query[Boolean].unique
    }

  def archiveOrganizationDetailsRow(organizationID: OrganizationID, updatedAt: UpdatedAt): TranzactIO[Int] =
    tzio {
      val q =
        fr"UPDATE" ++ frOrganizationDetailsTable ++
          set(fr"is_archived = true", fr"updated_at = $updatedAt") ++
          whereAnd(fr"organization_id = $organizationID", fr"is_archived = false")

      q.update.run
    }

  def getOrganizationUserRowsByUserIDs(
      organizationID: OrganizationID,
      userIDs: NonEmptyList[UserID],
  ): TranzactIO[List[OrganizationUserRow]] =
    tzio {
      val q =
        fr"SELECT" ++ frOrganizationUserFields ++
          fr"FROM" ++ frOrganizationUserTable ++
          whereAnd(
            fr"organization_id = $organizationID",
            in(fr"user_id", userIDs),
            fr"is_archived = false",
          ) ++
          fr"ORDER BY user_id ASC"

      q.query[OrganizationUserRow].to[List]
    }

  def lockOrganizationUserRowOwner(
      organizationID: OrganizationID,
      userID: UserID,
  ): TranzactIO[Option[OrganizationUserRow]] =
    tzio {
      val q =
        fr"SELECT" ++ frOrganizationUserFields ++
          fr"FROM" ++ frOrganizationUserTable ++
          whereAnd(
            fr"organization_id = $organizationID",
            fr"user_id = $userID",
            fr"user_role = ${OrganizationUserRole.Owner}",
            fr"is_archived = false",
          ) ++
          fr"FOR UPDATE"

      q.query[OrganizationUserRow].option
    }

  def lockOrganizationUserRowsByUserIDs(
      organizationID: OrganizationID,
      userIDs: NonEmptyList[UserID],
  ): TranzactIO[List[OrganizationUserRow]] =
    tzio {
      val q =
        fr"SELECT" ++ frOrganizationUserFields ++
          fr"FROM" ++ frOrganizationUserTable ++
          whereAnd(
            fr"organization_id = $organizationID",
            in(fr"user_id", userIDs),
            fr"is_archived = false",
          ) ++
          fr"ORDER BY user_id ASC FOR UPDATE"

      q.query[OrganizationUserRow].to[List]
    }

  def getUserOrganizationRows(
      userID: UserID
  ): TranzactIO[List[OrganizationAndUserDetailsRow]] =
    tzio {
      val q =
        fr"SELECT d.organization_id, d.name, d.slug, ou.user_role, d.image_normalized_s3_bucket_key" ++
          fr"FROM" ++ frOrganizationUserTable ++ fr"ou" ++
          fr"INNER JOIN" ++ frOrganizationDetailsTable ++ fr"d" ++
          fr"ON d.organization_id = ou.organization_id" ++
          whereAnd(fr"ou.user_id = $userID", fr"ou.is_archived = false", fr"d.is_archived = false") ++
          fr"ORDER BY ou.created_at DESC, ou.organization_id ASC"

      q.query[OrganizationAndUserDetailsRow].to[List]
    }

  def insertOrganizationUserRow(organizationUserRow: OrganizationUserRow): TranzactIO[Unit] =
    tzio {
      val q =
        fr"INSERT INTO" ++ frOrganizationUserTable ++
          fr"(" ++ frOrganizationUserFields ++ fr")" ++
          fr"VALUES (" ++ fr"$organizationUserRow" ++ fr")"

      q.update.run.void
    }

  def updateOrganizationUserRowRole(
      organizationID: OrganizationID,
      organizationUserID: OrganizationUserID,
      userRole: OrganizationUserRole,
      updatedAt: UpdatedAt,
  ): TranzactIO[Int] =
    tzio {
      val q =
        fr"UPDATE" ++ frOrganizationUserTable ++
          set(fr"user_role = $userRole", fr"updated_at = $updatedAt") ++
          whereAnd(
            fr"organization_id = $organizationID",
            fr"organization_user_id = $organizationUserID",
            fr"is_archived = false",
          )

      q.update.run
    }

  def updateOrganizationUserRows(
      organizationID: OrganizationID,
      organizationUserUpdateInputs: NonEmptyList[OrganizationUserUpdateInput],
      updatedAt: UpdatedAt,
  ): TranzactIO[Unit] =
    tzio {
      val frAllValues = organizationUserUpdateInputs.map(frOrganizationUserUpdateValues).intercalate(fr",")

      val q =
        fr"UPDATE" ++ frOrganizationUserTable ++ fr"AS t" ++
          fr"SET user_role = v.user_role, updated_at = $updatedAt" ++
          fr"FROM (VALUES" ++ frAllValues ++ fr") AS v (user_id, user_role)" ++
          whereAnd(
            fr"t.user_id = v.user_id",
            fr"t.organization_id = $organizationID",
            fr"t.is_archived = false",
            fr"t.user_role <> ${OrganizationUserRole.Owner}",
            fr"t.user_role <> v.user_role",
          )

      q.update.run.void
    }

  def archiveOrganizationUserRows(
      organizationID: OrganizationID,
      userIDs: NonEmptyList[UserID],
      updatedAt: UpdatedAt,
  ): TranzactIO[Int] =
    tzio {
      val q =
        fr"UPDATE" ++ frOrganizationUserTable ++
          set(fr"is_archived = true", fr"updated_at = $updatedAt") ++
          whereAnd(
            fr"organization_id = $organizationID",
            in(fr"user_id", userIDs),
            fr"is_archived = false",
            fr"user_role <> ${OrganizationUserRole.Owner}",
          )

      q.update.run
    }

  // Testing
  def getAllOrganizationDetailsRowsTesting: TranzactIO[List[OrganizationDetailsRow]] =
    tzio {
      val q =
        fr"SELECT" ++ frOrganizationDetailsFields ++
          fr"FROM" ++ frOrganizationDetailsTable

      q.query[OrganizationDetailsRow].to[List]
    }

  def getAllOrganizationUserRowsTesting: TranzactIO[List[OrganizationUserRow]] =
    tzio {
      val q =
        fr"SELECT" ++ frOrganizationUserFields ++
          fr"FROM" ++ frOrganizationUserTable

      q.query[OrganizationUserRow].to[List]
    }
}

object OrganizationManagementQueries {

  private case class OrganizationWithUserJoinedRow(
      organizationDetailsRow: OrganizationDetailsRow,
      organizationUserRow: Option[OrganizationUserRow],
  )

  val live = ZLayer.derive[OrganizationManagementQueries]
}
