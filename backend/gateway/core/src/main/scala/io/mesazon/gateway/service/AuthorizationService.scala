package io.mesazon.gateway.service

import cats.syntax.all.*
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.HttpErrorHandler
import io.mesazon.gateway.repository.*
import io.mesazon.gateway.state.*
import io.mesazon.gateway.tapir.TapirTask
import org.http4s.*
import org.http4s.headers.Authorization
import org.typelevel.ci.CIString
import zio.*

trait AuthorizationService[F[_]] {
  def auth(
      request: Request[Task],
      requiresCompletedOnboardStage: Boolean,
      organizationUserRolesAllowedOpt: Option[List[OrganizationUserRole]],
  ): F[Unit]

  def auth(
      accessToken: AccessToken,
      requiresCompletedOnboardStage: Boolean,
      organizationIDOpt: Option[OrganizationID],
      organizationUserRolesAllowedOpt: Option[List[OrganizationUserRole]],
  ): F[Unit]
}

object AuthorizationService {

  val OrganizationIDHeader = CIString("X-Organization-ID")

  private final class AuthorizationServiceImpl(
      authState: AuthState,
      jwtService: JwtService,
      authorizationRepository: AuthorizationRepository,
  ) extends AuthorizationService[ServiceTask] {

    private def verifyCompletedOnboardStage(
        userID: UserID,
        requiresCompletedOnboardStage: Boolean,
    ): ServiceTask[Unit] =
      ZIO.whenDiscard(requiresCompletedOnboardStage)(
        for {
          userAccessRow <- authorizationRepository
            .getUserAccess(userID)
            .someOrFail(
              ServiceError.InternalServerError
                .UnexpectedError(s"User details not found for user ID: $userID or their account is archived")
            )
          _ <- verifyOnboardStage(userID, userAccessRow.onboardStage, OnboardStage.completedStages)
        } yield ()
      )

    private def verifyOrganizationAccess(
        userID: UserID,
        organizationID: OrganizationID,
        requiresCompletedOnboardStage: Boolean,
        organizationRolesAllowed: List[OrganizationUserRole],
    ): ServiceTask[Unit] =
      for {
        organizationAccessRow <- authorizationRepository
          .getOrganizationAccess(organizationID, userID)
          .someOrFail(
            ServiceError.InternalServerError
              .UnexpectedError(s"User details not found for user ID: $userID or their account is archived")
          )
        _ <- ZIO.whenDiscard(requiresCompletedOnboardStage)(
          verifyOnboardStage(userID, organizationAccessRow.onboardStage, OnboardStage.completedStages)
        )
        _ <- ZIO.whenDiscard(organizationAccessRow.isArchived.contains(true))(
          ZIO.fail(ServiceError.ForbiddenError.OrganizationArchived(organizationID))
        )
        organizationUserRole <- ZIO
          .fromOption(organizationAccessRow.userRole)
          .orElseFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"Organization user not found for organization ID: [$organizationID] and user ID: [$userID]"
            )
          )
        _ <- ZIO.unlessDiscard(organizationRolesAllowed.contains(organizationUserRole))(
          ZIO.fail(
            ServiceError.ForbiddenError
              .InvalidOrganizationRole(organizationID, userID, organizationUserRole, organizationRolesAllowed)
          )
        )
      } yield ()

    override def auth(
        request: Request[Task],
        requiresCompletedOnboardStage: Boolean,
        organizationUserRolesAllowedOpt: Option[List[OrganizationUserRole]],
    ): ServiceTask[Unit] =
      for {
        maybeBearerToken = request.headers
          .get[`Authorization`]
          .collect { case Authorization(Credentials.Token(AuthScheme.Bearer, token)) => token }
        accessTokenRaw <- ZIO
          .getOrFailWith(
            ServiceError.UnauthorizedError.AuthHeaderMissingError(s"${Authorization.name}: ${AuthScheme.Bearer}")
          )(
            maybeBearerToken
          )
        accessToken <- ZIO
          .fromEither(AccessToken.either(accessTokenRaw))
          .mapError(error =>
            ServiceError.InternalServerError.UnexpectedError(s"Failed to apply AccessToken [$accessTokenRaw]: $error")
          )
        organizationIDOptRaw = request.headers.get(OrganizationIDHeader).map(_.head.value)
        organizationIDOpt <- ZIO
          .fromEither(organizationIDOptRaw.traverse(OrganizationID.eitherFromString))
          .mapError(error =>
            ServiceError.InternalServerError.UnexpectedError(
              s"Failed to apply OrganizationID from header [$organizationIDOptRaw]: $error"
            )
          )
        _ <- auth(accessToken, requiresCompletedOnboardStage, organizationIDOpt, organizationUserRolesAllowedOpt)
      } yield ()

    override def auth(
        accessToken: AccessToken,
        requiresCompletedOnboardStage: Boolean,
        organizationIDOpt: Option[OrganizationID],
        organizationUserRolesAllowedOpt: Option[List[OrganizationUserRole]],
    ): ServiceTask[Unit] =
      for {
        authedUserAccess <- jwtService.verifyAccessToken(accessToken)
        _                <- (organizationUserRolesAllowedOpt, organizationIDOpt) match {
          case (Some(organizationUserRolesAllowed), Some(organizationID)) =>
            verifyOrganizationAccess(
              authedUserAccess.userID,
              organizationID,
              requiresCompletedOnboardStage,
              organizationUserRolesAllowed,
            )
          case (Some(_), None) =>
            ZIO.fail(ServiceError.BadRequestError.HeaderMissingError(OrganizationIDHeader.toString))
          case (None, _) =>
            verifyCompletedOnboardStage(authedUserAccess.userID, requiresCompletedOnboardStage)
        }
        _ <- authState.set(AuthedUser(authedUserAccess.userID))
      } yield ()

  }

  private def observedSmithy(service: AuthorizationService[ServiceTask]): AuthorizationService[Task] =
    new AuthorizationService[Task] {
      override def auth(
          request: Request[Task],
          requiresCompletedOnboardStage: Boolean,
          organizationUserRolesAllowedOpt: Option[List[OrganizationUserRole]],
      ): Task[Unit] =
        HttpErrorHandler.errorResponseHandler(
          service.auth(request, requiresCompletedOnboardStage, organizationUserRolesAllowedOpt)
        )

      override def auth(
          accessToken: AccessToken,
          requiresCompletedOnboardStage: Boolean,
          organizationIDOpt: Option[OrganizationID],
          organizationUserRolesAllowedOpt: Option[List[OrganizationUserRole]],
      ): Task[Unit] =
        HttpErrorHandler.errorResponseHandler(
          service.auth(accessToken, requiresCompletedOnboardStage, organizationIDOpt, organizationUserRolesAllowedOpt)
        )
    }

  private def observedTapir(service: AuthorizationService[ServiceTask]): AuthorizationService[TapirTask] =
    new AuthorizationService[TapirTask] {
      override def auth(
          request: Request[Task],
          requiresCompletedOnboardStage: Boolean,
          organizationUserRolesAllowedOpt: Option[List[OrganizationUserRole]],
      ): TapirTask[Unit] =
        HttpErrorHandler.errorResponseHandlerTapir(
          service.auth(request, requiresCompletedOnboardStage, organizationUserRolesAllowedOpt)
        )

      override def auth(
          accessToken: AccessToken,
          requiresCompletedOnboardStage: Boolean,
          organizationIDOpt: Option[OrganizationID],
          organizationUserRolesAllowedOpt: Option[List[OrganizationUserRole]],
      ): TapirTask[Unit] =
        HttpErrorHandler.errorResponseHandlerTapir(
          service.auth(accessToken, requiresCompletedOnboardStage, organizationIDOpt, organizationUserRolesAllowedOpt)
        )
    }

  val local = ZLayer.derive[AuthorizationServiceImpl].project[AuthorizationService[ServiceTask]](identity)

  val smithy = local >>> ZLayer.fromFunction(observedSmithy)

  val tapir = local >>> ZLayer.fromFunction(observedTapir)
}
