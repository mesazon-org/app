package io.mesazon.gateway.service

import io.github.iltotore.iron.chimney.given
import io.mesazon.domain.gateway.*
import io.mesazon.domain.to
import io.mesazon.gateway.clients.{EmailClient, S3ClientOrganizationMedia}
import io.mesazon.gateway.config.OrganizationManagementConfig
import io.mesazon.gateway.repository.*
import io.mesazon.gateway.repository.OrganizationManagementRepository.*
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.state.AuthState
import io.mesazon.gateway.validation.service.OrganizationManagementRequestValidator
import io.mesazon.gateway.{smithy, HttpErrorHandler}
import io.scalaland.chimney.dsl.*
import zio.*

import java.util.UUID

object OrganizationManagementService {

  private final class OrganizationManagementServiceImpl(
      organizationManagementConfig: OrganizationManagementConfig,
      authState: AuthState,
      organizationManagementRepository: OrganizationManagementRepository,
      userManagementRepository: UserManagementRepository,
      emailClient: EmailClient,
      s3ClientOrganizationMedia: S3ClientOrganizationMedia,
      organizationManagementRequestValidator: OrganizationManagementRequestValidator,
  ) extends smithy.OrganizationManagementService[ServiceTask] {

    private def verifyOrganizationUserUpdate(
        organizationID: OrganizationID,
        organizationUserRowRequesting: OrganizationUserRow,
        organizationUserRowByUserID: Map[UserID, OrganizationUserRow],
        organizationUserUpdate: OrganizationUserUpdate,
    ): IO[ServiceError, Unit] =
      if (organizationUserUpdate.userID == organizationUserRowRequesting.userID)
        ZIO.fail(
          ServiceError.ForbiddenError.InvalidAction(
            "updateOrganization",
            s"User [${organizationUserUpdate.userID}] cannot change their own role",
          )
        )
      else
        organizationUserRowByUserID.get(organizationUserUpdate.userID) match {
          case None =>
            ZIO.fail(
              ServiceError.ForbiddenError.InvalidAction(
                "updateOrganization",
                s"User [${organizationUserUpdate.userID}] is not a current user of organization [$organizationID] or the user is archived",
              )
            )
          case Some(organizationUserRow) if organizationUserRow.userRole == OrganizationUserRole.Owner =>
            ZIO.fail(
              ServiceError.ForbiddenError.InvalidAction(
                "updateOrganization",
                s"User [${organizationUserUpdate.userID}] is the owner of organization [$organizationID]; ownership moves only by handover",
              )
            )
          case Some(organizationUserRow)
              if organizationUserRowRequesting.userRole == OrganizationUserRole.Admin &&
                organizationUserRow.userRole == OrganizationUserRole.Admin =>
            ZIO.fail(
              ServiceError.ForbiddenError.InvalidAction(
                "updateOrganization",
                s"An admin cannot change the role of another admin [${organizationUserUpdate.userID}]",
              )
            )
          case Some(_) => ZIO.unit
        }

    private def verifyOrganizationUserArchive(
        organizationID: OrganizationID,
        organizationUserRowRequesting: OrganizationUserRow,
        organizationUserRowByUserID: Map[UserID, OrganizationUserRow],
        userIDArchive: UserID,
    ): IO[ServiceError, Unit] =
      organizationUserRowByUserID.get(userIDArchive) match {
        case None =>
          ZIO.fail(
            ServiceError.ForbiddenError.InvalidAction(
              "updateOrganization",
              s"User [$userIDArchive] is not a current user of organization [$organizationID] or the user is archived",
            )
          )
        case Some(organizationUserRow) if organizationUserRow.userRole == OrganizationUserRole.Owner =>
          ZIO.fail(
            ServiceError.ForbiddenError.InvalidAction(
              "updateOrganization",
              s"User [$userIDArchive] is the owner of organization [$organizationID] and cannot be removed",
            )
          )
        case Some(organizationUserRow)
            if organizationUserRowRequesting.userRole == OrganizationUserRole.Admin &&
              organizationUserRow.userRole == OrganizationUserRole.Admin =>
          ZIO.fail(
            ServiceError.ForbiddenError.InvalidAction(
              "updateOrganization",
              s"An admin cannot remove another admin [$userIDArchive]",
            )
          )
        case Some(_) => ZIO.unit
      }

    /** **Required Onboard Stage:** **COMPLETED**
      *
      * HTTP POST /organization-management/organization
      */
    override def organizationManagementOrganizationPost(
        organizationManagementOrganizationPostRequestSmithy: smithy.OrganizationManagementOrganizationPostRequest
    ): ServiceTask[smithy.OrganizationManagementOrganizationPostResponse] = for {
      authedUser                                    <- authState.get
      organizationManagementOrganizationPostRequest <- organizationManagementRequestValidator
        .validatedOrganizationManagementOrganizationPostRequest(
          organizationManagementOrganizationPostRequestSmithy
        )
      userDetailsRow <- userManagementRepository
        .getUserDetails(authedUser.userID)
        .someOrFail(
          ServiceError.InternalServerError.UnexpectedError(
            s"User details not found for userID: [${authedUser.userID}] or the user is archived"
          )
        )
      organizationID <- organizationManagementRepository
        .insertOrganization(
          authedUser.userID,
          organizationManagementOrganizationPostRequest.name,
          organizationManagementOrganizationPostRequest.slug,
          organizationManagementOrganizationPostRequest.tagline,
          organizationManagementOrganizationPostRequest.emails,
          organizationManagementOrganizationPostRequest.phoneNumbers,
          OrganizationStage.DetailsProvided,
          organizationManagementOrganizationPostRequest.addresses,
          organizationManagementOrganizationPostRequest.registrationNumber,
          organizationManagementOrganizationPostRequest.taxID,
          organizationManagementOrganizationPostRequest.vatID,
        )
      _ <- emailClient
        .sendOrganizationCreatedEmail(
          userDetailsRow.email,
          organizationManagementOrganizationPostRequest.name,
        )
        .retry(
          Schedule.recurs(organizationManagementConfig.sendOrganizationCreatedEmailMaxRetries) && Schedule
            .exponential(organizationManagementConfig.sendOrganizationCreatedEmailRetryDelay)
        )
        .catchAllCause(cause =>
          ZIO.logErrorCause(
            s"Failed to send organization created email for userID: [${authedUser.userID}]",
            cause,
          )
        )
    } yield smithy.OrganizationManagementOrganizationPostResponse(organizationID.value)

    /** **Required Onboard Stage:** **COMPLETED**
      *
      * HTTP GET /organization-management/organization
      */
    override def organizationManagementOrganizationGet(
        organizationID: UUID
    ): ServiceTask[smithy.OrganizationManagementOrganizationGetResponse] = for {
      organizationWithUsersRow <- organizationManagementRepository
        .getOrganization(OrganizationID(organizationID))
        .someOrFail(
          ServiceError.InternalServerError.UnexpectedError(
            s"Organization not found for organizationID: [$organizationID]"
          )
        )
      userIDs <- ZIO
        .fromOption(NonEmptyChunk.fromIterableOption(organizationWithUsersRow.organizationUserRows.map(_.userID)))
        .orElseFail(
          ServiceError.InternalServerError.UnexpectedError(
            s"Organization users not found for organizationID: [$organizationID]"
          )
        )
      userDetailsRows <- userManagementRepository.getUserDetailsByUserIDs(userIDs)
      organizationUserRowByUserID = organizationWithUsersRow.organizationUserRows
        .map(organizationUserRow => organizationUserRow.userID -> organizationUserRow)
        .toMap
      organizationUsersSmithy <- ZIO.foreach(userDetailsRows)(userDetailsRow =>
        for {
          organizationUserRow <- ZIO
            .fromOption(organizationUserRowByUserID.get(userDetailsRow.userID))
            .orElseFail(
              ServiceError.InternalServerError.UnexpectedError(
                s"Organization user not found for organization ID: [$organizationID] and user ID: [${userDetailsRow.userID}]"
              )
            )
          fullName <- ZIO
            .fromOption(userDetailsRow.fullName)
            .orElseFail(
              ServiceError.InternalServerError.UnexpectedError(
                s"Full name not found for userID: [${userDetailsRow.userID}]"
              )
            )
        } yield smithy.OrganizationUser(
          userID = userDetailsRow.userID.value,
          fullName = fullName.value,
          email = userDetailsRow.email.value,
          userRole = organizationUserRow.userRole.transformInto[smithy.OrganizationUserRole],
        )
      )
      organizationLogoUrlOpt <- ZIO.foreach(organizationWithUsersRow.organizationDetailsRow.logoImageAsset)(
        organizationLogoImageAsset =>
          s3ClientOrganizationMedia.genMediaUrl(
            organizationLogoImageAsset.value.imageNormalizedS3BucketKey.to[S3BucketKey]
          )
      )
    } yield organizationWithUsersRow.organizationDetailsRow
      .into[smithy.OrganizationManagementOrganizationGetResponse]
      .withFieldConst(_.logoUrl, organizationLogoUrlOpt.map(_.value))
      .withFieldConst(_.users, organizationUsersSmithy)
      .transform

    /** **Required Onboard Stage:** **COMPLETED**
      *
      * HTTP PUT /organization-management/organization
      */
    override def organizationManagementOrganizationPut(
        organizationID: UUID,
        organizationManagementOrganizationPutRequestSmithy: smithy.OrganizationManagementOrganizationPutRequest,
    ): ServiceTask[Unit] = for {
      authedUser                                   <- authState.get
      organizationManagementOrganizationPutRequest <- organizationManagementRequestValidator
        .validatedOrganizationManagementOrganizationPutRequest(
          organizationManagementOrganizationPutRequestSmithy,
          authedUser.userID,
        )
      userIDsArchive          = organizationManagementOrganizationPutRequest.usersArchive.toSet
      organizationUserUpdates = organizationManagementOrganizationPutRequest.usersUpdate
        .filterNot(organizationUserUpdate => userIDsArchive.contains(organizationUserUpdate.userID))
      userIDs = NonEmptyChunk(
        authedUser.userID,
        (organizationUserUpdates.map(_.userID) ++
          organizationManagementOrganizationPutRequest.usersArchive)*
      ).distinct
      organizationUserRows <- organizationManagementRepository.getOrganizationUsers(
        OrganizationID(organizationID),
        userIDs,
      )
      userDetailsRows <- userManagementRepository.getUserDetailsByUserIDs(userIDs)
      userDetailsRowUserIDs       = userDetailsRows.map(_.userID).toSet
      organizationUserRowByUserID = organizationUserRows
        .filter(organizationUserRow => userDetailsRowUserIDs.contains(organizationUserRow.userID))
        .map(organizationUserRow => organizationUserRow.userID -> organizationUserRow)
        .toMap
      organizationUserRowRequesting <- ZIO
        .fromOption(organizationUserRowByUserID.get(authedUser.userID))
        .orElseFail(
          ServiceError.InternalServerError.UnexpectedError(
            s"Organization user not found for organization ID: [$organizationID] and user ID: [${authedUser.userID}] or the user is archived"
          )
        )
      _ <- ZIO.foreachDiscard(organizationUserUpdates)(organizationUserUpdate =>
        verifyOrganizationUserUpdate(
          OrganizationID(organizationID),
          organizationUserRowRequesting,
          organizationUserRowByUserID,
          organizationUserUpdate,
        )
      )
      _ <- ZIO.foreachDiscard(organizationManagementOrganizationPutRequest.usersArchive)(userIDArchive =>
        verifyOrganizationUserArchive(
          OrganizationID(organizationID),
          organizationUserRowRequesting,
          organizationUserRowByUserID,
          userIDArchive,
        )
      )
      _ <- organizationManagementRepository.updateOrganization(
        organizationID = OrganizationID(organizationID),
        nameOptUpdate = organizationManagementOrganizationPutRequest.name,
        slugOptUpdate = organizationManagementOrganizationPutRequest.slug,
        taglineOptUpdate = organizationManagementOrganizationPutRequest.tagline,
        emailsOptUpdate = organizationManagementOrganizationPutRequest.emails,
        phoneNumbersOptUpdate = organizationManagementOrganizationPutRequest.phoneNumbers,
        addressesOptUpdate = organizationManagementOrganizationPutRequest.addresses,
        registrationNumberOptUpdate = organizationManagementOrganizationPutRequest.registrationNumber,
        taxIDOptUpdate = organizationManagementOrganizationPutRequest.taxID,
        vatIDOptUpdate = organizationManagementOrganizationPutRequest.vatID,
        organizationUserUpdateInputs = organizationUserUpdates.map(organizationUserUpdate =>
          OrganizationUserUpdateInput(organizationUserUpdate.userID, organizationUserUpdate.userRole)
        ),
        organizationUserArchiveInputs =
          organizationManagementOrganizationPutRequest.usersArchive.map(OrganizationUserArchiveInput(_)),
      )
    } yield ()

    /** **Required Onboard Stage:** **COMPLETED**
      *
      * HTTP GET /organization-management/organization/uniqueness
      */
    override def organizationManagementOrganizationUniquenessGet(
        organizationID: UUID,
        slug: Option[String],
    ): ServiceTask[smithy.OrganizationManagementOrganizationUniquenessGetResponse] = for {
      organizationManagementOrganizationUniquenessGetRequest <- organizationManagementRequestValidator
        .validatedOrganizationManagementOrganizationUniquenessGetRequest(
          smithy.OrganizationManagementOrganizationUniquenessGetInput(organizationID, slug)
        )
      isSlugUnique <- organizationManagementRepository.isUniqueOrganizationSlug(
        organizationManagementOrganizationUniquenessGetRequest.slug,
        Some(OrganizationID(organizationID)),
      )
    } yield smithy.OrganizationManagementOrganizationUniquenessGetResponse(isSlugUnique)

    /** **Required Onboard Stage:** **COMPLETED**
      *
      * HTTP GET /organization-management/public/organization/uniqueness
      */
    override def organizationManagementPublicOrganizationUniquenessGet(
        slug: Option[String]
    ): ServiceTask[smithy.OrganizationManagementPublicOrganizationUniquenessGetResponse] = for {
      organizationManagementPublicOrganizationUniquenessGetRequest <- organizationManagementRequestValidator
        .validatedOrganizationManagementPublicOrganizationUniquenessGetRequest(
          smithy.OrganizationManagementPublicOrganizationUniquenessGetInput(slug)
        )
      isSlugUnique <- organizationManagementRepository.isUniqueOrganizationSlug(
        organizationManagementPublicOrganizationUniquenessGetRequest.slug,
        None,
      )
    } yield smithy.OrganizationManagementPublicOrganizationUniquenessGetResponse(isSlugUnique)

    /** **Required Onboard Stage:** **COMPLETED**
      *
      * HTTP PUT /organization-management/organization/owner
      */
    override def organizationManagementOrganizationOwnerPut(
        organizationID: UUID,
        organizationManagementOrganizationOwnerPutRequestSmithy: smithy.OrganizationManagementOrganizationOwnerPutRequest,
    ): ServiceTask[Unit] = for {
      authedUser <- authState.get
      userIDOwnerNew = UserID(organizationManagementOrganizationOwnerPutRequestSmithy.userID)
      _ <- ZIO.when(userIDOwnerNew == authedUser.userID)(
        ZIO.fail(
          ServiceError.BadRequestError.ValidationError(
            List(
              ServiceError.BadRequestError.InvalidFieldError(
                FieldInfo.fromPathSegments("userID"),
                "Cannot hand over ownership to yourself",
                List(userIDOwnerNew.value.toString),
              )
            )
          )
        )
      )
      _ <- userManagementRepository
        .getUserDetails(userIDOwnerNew)
        .someOrFail(
          ServiceError.ForbiddenError.InvalidAction(
            "updateOrganizationOwner",
            s"User [$userIDOwnerNew] is not a current user of organization [$organizationID] or the user is archived",
          )
        )
      _ <- organizationManagementRepository.updateOrganizationOwner(
        OrganizationID(organizationID),
        authedUser.userID,
        userIDOwnerNew,
      )
    } yield ()

    /** **Required Onboard Stage:** **COMPLETED**
      *
      * HTTP PUT /organization-management/organization/user/leave
      */
    override def organizationManagementOrganizationUserLeavePut(organizationID: UUID): ServiceTask[Unit] = for {
      authedUser <- authState.get
      _ <- organizationManagementRepository.archiveOrganizationUser(OrganizationID(organizationID), authedUser.userID)
    } yield ()

    /** **Required Onboard Stage:** **COMPLETED**
      *
      * HTTP PUT /organization-management/organization/archive
      */
    override def organizationManagementOrganizationArchivePut(organizationID: UUID): ServiceTask[Unit] = for {
      authedUser <- authState.get
      _ <- organizationManagementRepository.archiveOrganization(OrganizationID(organizationID), authedUser.userID)
    } yield ()
  }

  def observed(
      service: smithy.OrganizationManagementService[ServiceTask]
  ): smithy.OrganizationManagementService[Task] =
    new smithy.OrganizationManagementService[Task] {

      /** **Required Onboard Stage:** **COMPLETED**
        *
        * HTTP POST /organization-management/organization
        */
      override def organizationManagementOrganizationPost(
          organizationManagementOrganizationPostRequestSmithy: smithy.OrganizationManagementOrganizationPostRequest
      ): Task[smithy.OrganizationManagementOrganizationPostResponse] =
        HttpErrorHandler
          .errorResponseHandler(
            service.organizationManagementOrganizationPost(organizationManagementOrganizationPostRequestSmithy)
          )

      /** **Required Onboard Stage:** **COMPLETED**
        *
        * HTTP GET /organization-management/organization
        */
      override def organizationManagementOrganizationGet(
          organizationID: UUID
      ): Task[smithy.OrganizationManagementOrganizationGetResponse] =
        HttpErrorHandler.errorResponseHandler(service.organizationManagementOrganizationGet(organizationID))

      /** **Required Onboard Stage:** **COMPLETED**
        *
        * HTTP PUT /organization-management/organization
        */
      override def organizationManagementOrganizationPut(
          organizationID: UUID,
          organizationManagementOrganizationPutRequestSmithy: smithy.OrganizationManagementOrganizationPutRequest,
      ): Task[Unit] =
        HttpErrorHandler.errorResponseHandler(
          service.organizationManagementOrganizationPut(
            organizationID,
            organizationManagementOrganizationPutRequestSmithy,
          )
        )

      /** **Required Onboard Stage:** **COMPLETED**
        *
        * HTTP GET /organization-management/organization/uniqueness
        */
      override def organizationManagementOrganizationUniquenessGet(
          organizationID: UUID,
          slug: Option[String],
      ): Task[smithy.OrganizationManagementOrganizationUniquenessGetResponse] =
        HttpErrorHandler.errorResponseHandler(
          service.organizationManagementOrganizationUniquenessGet(organizationID, slug)
        )

      /** **Required Onboard Stage:** **COMPLETED**
        *
        * HTTP GET /organization-management/public/organization/uniqueness
        */
      override def organizationManagementPublicOrganizationUniquenessGet(
          slug: Option[String]
      ): Task[smithy.OrganizationManagementPublicOrganizationUniquenessGetResponse] =
        HttpErrorHandler.errorResponseHandler(service.organizationManagementPublicOrganizationUniquenessGet(slug))

      /** **Required Onboard Stage:** **COMPLETED**
        *
        * HTTP PUT /organization-management/organization/owner
        */
      override def organizationManagementOrganizationOwnerPut(
          organizationID: UUID,
          organizationManagementOrganizationOwnerPutRequestSmithy: smithy.OrganizationManagementOrganizationOwnerPutRequest,
      ): Task[Unit] =
        HttpErrorHandler.errorResponseHandler(
          service.organizationManagementOrganizationOwnerPut(
            organizationID,
            organizationManagementOrganizationOwnerPutRequestSmithy,
          )
        )

      /** **Required Onboard Stage:** **COMPLETED**
        *
        * HTTP PUT /organization-management/organization/user/leave
        */
      override def organizationManagementOrganizationUserLeavePut(organizationID: UUID): Task[Unit] =
        HttpErrorHandler.errorResponseHandler(service.organizationManagementOrganizationUserLeavePut(organizationID))

      /** **Required Onboard Stage:** **COMPLETED**
        *
        * HTTP PUT /organization-management/organization/archive
        */
      override def organizationManagementOrganizationArchivePut(organizationID: UUID): Task[Unit] =
        HttpErrorHandler.errorResponseHandler(service.organizationManagementOrganizationArchivePut(organizationID))
    }

  val local = ZLayer
    .derive[OrganizationManagementServiceImpl]
    .project[smithy.OrganizationManagementService[ServiceTask]](identity)

  val live = local >>> ZLayer.fromFunction(observed)
}
