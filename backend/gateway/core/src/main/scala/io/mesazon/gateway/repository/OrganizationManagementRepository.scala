package io.mesazon.gateway.repository

import cats.data.NonEmptyList
import io.github.gaelrenoux.tranzactio.DatabaseOps
import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.repository.OrganizationManagementRepository.*
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.repository.queries.*
import io.mesazon.generator.IDGenerator
import org.typelevel.doobie.Transactor
import zio.*

trait OrganizationManagementRepository {
  def getOrganization(
      organizationID: OrganizationID
  ): IO[ServiceError, Option[OrganizationWithUsersRow]]

  def insertOrganization(
      userID: UserID,
      name: OrganizationName,
      slug: OrganizationSlug,
      tagline: Option[OrganizationTagline],
      emails: List[OrganizationEmailEntry],
      phoneNumbers: List[OrganizationPhoneNumberEntry],
      organizationStage: OrganizationStage,
      addresses: List[OrganizationAddressEntry],
      registrationNumber: Option[OrganizationRegistrationNumber],
      taxID: Option[OrganizationTaxID],
      vatID: Option[OrganizationVatID],
  ): IO[ServiceError, OrganizationID]

  def updateOrganization(
      organizationID: OrganizationID,
      organizationStageOptUpdate: Option[OrganizationStage] = None,
      nameOptUpdate: Option[OrganizationName] = None,
      slugOptUpdate: Option[OrganizationSlug] = None,
      taglineOptUpdate: Option[Option[OrganizationTagline]] = None,
      emailsOptUpdate: Option[List[OrganizationEmailEntry]] = None,
      phoneNumbersOptUpdate: Option[List[OrganizationPhoneNumberEntry]] = None,
      addressesOptUpdate: Option[List[OrganizationAddressEntry]] = None,
      registrationNumberOptUpdate: Option[Option[OrganizationRegistrationNumber]] = None,
      taxIDOptUpdate: Option[Option[OrganizationTaxID]] = None,
      vatIDOptUpdate: Option[Option[OrganizationVatID]] = None,
      logoImageAssetOptUpdate: Option[OrganizationLogoImageAsset] = None,
      organizationUserUpdateInputs: List[OrganizationUserUpdateInput],
      organizationUserArchiveInputs: List[OrganizationUserArchiveInput],
  ): IO[ServiceError, Unit]

  def getOrganizationUsers(
      organizationID: OrganizationID,
      userIDs: NonEmptyChunk[UserID],
  ): IO[ServiceError, List[OrganizationUserRow]]

  def getUserOrganizations(
      userID: UserID
  ): IO[ServiceError, List[OrganizationAndUserDetailsRow]]

  def isUniqueOrganizationSlug(
      slug: OrganizationSlug,
      organizationIDOpt: Option[OrganizationID],
  ): IO[ServiceError, Boolean]

  def updateOrganizationOwner(
      organizationID: OrganizationID,
      userIDOwner: UserID,
      userIDOwnerNew: UserID,
  ): IO[ServiceError, Unit]

  def archiveOrganizationUser(
      organizationID: OrganizationID,
      userID: UserID,
  ): IO[ServiceError, Unit]

  def archiveOrganization(
      organizationID: OrganizationID,
      userID: UserID,
  ): IO[ServiceError, Unit]
}

object OrganizationManagementRepository {

  case class OrganizationUserUpdateInput(
      userID: UserID,
      userRole: OrganizationUserRole,
  )

  case class OrganizationUserArchiveInput(
      userID: UserID
  )

  private final class OrganizationManagementRepositoryImpl(
      database: DatabaseOps.ServiceOps[Transactor[Task]],
      organizationManagementQueries: OrganizationManagementQueries,
      timeProvider: TimeProvider,
      idGenerator: IDGenerator,
  ) extends OrganizationManagementRepository {

    override def getOrganization(
        organizationID: OrganizationID
    ): IO[ServiceError, Option[OrganizationWithUsersRow]] =
      database
        .transactionOrWiden(organizationManagementQueries.getOrganizationWithUsersRow(organizationID))
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to get organization by ID: [$organizationID]",
            e,
          )
        )

    override def insertOrganization(
        userID: UserID,
        name: OrganizationName,
        slug: OrganizationSlug,
        tagline: Option[OrganizationTagline],
        emails: List[OrganizationEmailEntry],
        phoneNumbers: List[OrganizationPhoneNumberEntry],
        organizationStage: OrganizationStage,
        addresses: List[OrganizationAddressEntry],
        registrationNumber: Option[OrganizationRegistrationNumber],
        taxID: Option[OrganizationTaxID],
        vatID: Option[OrganizationVatID],
    ): IO[ServiceError, OrganizationID] = for {
      instantNow         <- timeProvider.instantNow
      organizationID     <- generateOrganizationID
      organizationUserID <- generateOrganizationUserID
      organizationDetailsRow = OrganizationDetailsRow(
        organizationID,
        name,
        slug,
        tagline,
        emails,
        phoneNumbers,
        organizationStage,
        addresses,
        registrationNumber,
        taxID,
        vatID,
        None,
        isArchived = false,
        CreatedAt(instantNow),
        UpdatedAt(instantNow),
      )
      _ <- database
        .transactionOrWiden(
          for {
            _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
            organizationUserRow = OrganizationUserRow(
              organizationID,
              organizationUserID,
              userID,
              OrganizationUserRole.Owner,
              isArchived = false,
              CreatedAt(instantNow),
              UpdatedAt(instantNow),
            )
            _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRow)
          } yield ()
        )
        .mapError(
          catchUniqueConstraintViolation(
            s"Failed to insert organization with ID: [$organizationID]",
            uniqueConstraintViolationMessage,
          )
        )
    } yield organizationID

    override def updateOrganization(
        organizationID: OrganizationID,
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
        organizationUserUpdateInputs: List[OrganizationUserUpdateInput],
        organizationUserArchiveInputs: List[OrganizationUserArchiveInput],
    ): IO[ServiceError, Unit] = for {
      instantNow <- timeProvider.instantNow
      updatedAt = UpdatedAt(instantNow)
      _ <- database.transactionOrWiden {
        for {
          _ <- organizationManagementQueries.updateOrganizationDetailsRow(
            organizationID,
            updatedAt,
            organizationStageOptUpdate,
            nameOptUpdate,
            slugOptUpdate,
            taglineOptUpdate,
            emailsOptUpdate,
            phoneNumbersOptUpdate,
            addressesOptUpdate,
            registrationNumberOptUpdate,
            taxIDOptUpdate,
            vatIDOptUpdate,
            logoImageAssetOptUpdate,
          )
          _ <- ZIO.foreachDiscard(NonEmptyList.fromList(organizationUserUpdateInputs))(
            organizationManagementQueries.updateOrganizationUserRows(organizationID, _, updatedAt)
          )
          _ <- ZIO.foreachDiscard(NonEmptyList.fromList(organizationUserArchiveInputs.map(_.userID)))(
            organizationManagementQueries.archiveOrganizationUserRows(organizationID, _, updatedAt)
          )
        } yield ()
      }.mapError(
        catchUniqueConstraintViolation(
          s"Failed to update organization with ID: [$organizationID]",
          uniqueConstraintViolationMessage,
        )
      )
    } yield ()

    override def getOrganizationUsers(
        organizationID: OrganizationID,
        userIDs: NonEmptyChunk[UserID],
    ): IO[ServiceError, List[OrganizationUserRow]] =
      database
        .transactionOrWiden(
          organizationManagementQueries
            .getOrganizationUserRowsByUserIDs(organizationID, NonEmptyList(userIDs.head, userIDs.tail.toList))
        )
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to get organization users: [$organizationID], [$userIDs]",
            e,
          )
        )

    override def getUserOrganizations(
        userID: UserID
    ): IO[ServiceError, List[OrganizationAndUserDetailsRow]] =
      database
        .transactionOrWiden(organizationManagementQueries.getUserOrganizationRows(userID))
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to get organizations for userID: [$userID]",
            e,
          )
        )

    override def isUniqueOrganizationSlug(
        slug: OrganizationSlug,
        organizationIDOpt: Option[OrganizationID],
    ): IO[ServiceError, Boolean] =
      database
        .transactionOrWiden(organizationManagementQueries.isUniqueOrganizationSlug(slug, organizationIDOpt))
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to check slug uniqueness for slug: [$slug]",
            e,
          )
        )

    override def updateOrganizationOwner(
        organizationID: OrganizationID,
        userIDOwner: UserID,
        userIDOwnerNew: UserID,
    ): IO[ServiceError, Unit] = for {
      instantNow <- timeProvider.instantNow
      _          <- database.transactionOrWiden {
        for {
          organizationUserRowOwnerOpt <- organizationManagementQueries.lockOrganizationUserRowOwner(
            organizationID,
            userIDOwner,
          )
          organizationUserRowOwner <- ZIO
            .fromOption(organizationUserRowOwnerOpt)
            .orElseFail(
              ServiceError.ForbiddenError.InvalidAction(
                "updateOrganizationOwner",
                s"User [$userIDOwner] is not the owner of organization [$organizationID]",
              )
            )
          organizationUserRowsOwnerNew <- organizationManagementQueries.lockOrganizationUserRowsByUserIDs(
            organizationID,
            NonEmptyList.one(userIDOwnerNew),
          )
          organizationUserRowOwnerNew <- ZIO
            .fromOption(organizationUserRowsOwnerNew.headOption)
            .orElseFail(
              ServiceError.ForbiddenError.InvalidAction(
                "updateOrganizationOwner",
                s"User [$userIDOwnerNew] is not a current user of organization [$organizationID]",
              )
            )
          _ <- ZIO.when(organizationUserRowOwnerNew.userRole == OrganizationUserRole.Owner)(
            ZIO.fail(
              ServiceError.ForbiddenError.InvalidAction(
                "updateOrganizationOwner",
                s"User [$userIDOwnerNew] is already the owner of organization [$organizationID]",
              )
            )
          )
          _ <- organizationManagementQueries.updateOrganizationUserRowRole(
            organizationID,
            organizationUserRowOwner.organizationUserID,
            OrganizationUserRole.Admin,
            UpdatedAt(instantNow),
          )
          _ <- organizationManagementQueries.updateOrganizationUserRowRole(
            organizationID,
            organizationUserRowOwnerNew.organizationUserID,
            OrganizationUserRole.Owner,
            UpdatedAt(instantNow),
          )
        } yield ()
      }.mapError {
        case serviceError: ServiceError => serviceError
        case throwable                  =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to update owner of organization with ID: [$organizationID]",
            throwable,
          )
      }
    } yield ()

    override def archiveOrganizationUser(
        organizationID: OrganizationID,
        userID: UserID,
    ): IO[ServiceError, Unit] = for {
      instantNow <- timeProvider.instantNow
      _          <- database.transactionOrWiden {
        for {
          organizationUserRows <- organizationManagementQueries.lockOrganizationUserRowsByUserIDs(
            organizationID,
            NonEmptyList.one(userID),
          )
          organizationUserRow <- ZIO
            .fromOption(organizationUserRows.headOption)
            .orElseFail(organizationUserNotFoundError(organizationID, userID))
          _ <- ZIO.when(organizationUserRow.userRole == OrganizationUserRole.Owner)(
            ZIO.fail(
              ServiceError.ForbiddenError.InvalidAction(
                "archiveOrganizationUser",
                s"User [$userID] is the owner of organization [$organizationID] and cannot leave; hand over ownership first",
              )
            )
          )
          _ <- organizationManagementQueries.archiveOrganizationUserRows(
            organizationID,
            NonEmptyList.one(organizationUserRow.userID),
            UpdatedAt(instantNow),
          )
        } yield ()
      }.mapError {
        case serviceError: ServiceError => serviceError
        case throwable                  =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to archive organization user: [$organizationID], [$userID]",
            throwable,
          )
      }
    } yield ()

    override def archiveOrganization(
        organizationID: OrganizationID,
        userID: UserID,
    ): IO[ServiceError, Unit] = for {
      instantNow <- timeProvider.instantNow
      _          <- database.transactionOrWiden {
        for {
          organizationUserRowOwnerOpt <- organizationManagementQueries.lockOrganizationUserRowOwner(
            organizationID,
            userID,
          )
          _ <- ZIO.when(organizationUserRowOwnerOpt.isEmpty)(
            ZIO.fail(
              ServiceError.ForbiddenError.InvalidAction(
                "archiveOrganization",
                s"User [$userID] is not the owner of organization [$organizationID]",
              )
            )
          )
          _ <- organizationManagementQueries.archiveOrganizationDetailsRow(organizationID, UpdatedAt(instantNow))
        } yield ()
      }.mapError {
        case serviceError: ServiceError => serviceError
        case throwable                  =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to archive organization with ID: [$organizationID]",
            throwable,
          )
      }
    } yield ()

    private val uniqueConstraintViolationMessage: PartialFunction[String, String] = {
      case "uq_organization_details_slug" => "An organization with the given slug already exists"
    }

    private def organizationUserNotFoundError(
        organizationID: OrganizationID,
        userID: UserID,
    ): ServiceError.InternalServerError.UnexpectedError =
      ServiceError.InternalServerError.UnexpectedError(
        s"Organization user not found for organization ID: [$organizationID] and user ID: [$userID]"
      )

    private def generateOrganizationID: IO[ServiceError, OrganizationID] =
      idGenerator.generateID
        .map(OrganizationID.either)
        .flatMap(
          ZIO
            .fromEither(_)
            .mapError(e =>
              ServiceError.InternalServerError.UnexpectedError(s"Failed to construct organizationID: [$e]")
            )
        )

    private def generateOrganizationUserID: IO[ServiceError, OrganizationUserID] =
      idGenerator.generateID
        .map(OrganizationUserID.either)
        .flatMap(
          ZIO
            .fromEither(_)
            .mapError(e =>
              ServiceError.InternalServerError.UnexpectedError(s"Failed to construct organizationUserID: [$e]")
            )
        )
  }

  val live = ZLayer.derive[OrganizationManagementRepositoryImpl].project[OrganizationManagementRepository](identity)
}
