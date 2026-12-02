package io.mesazon.gateway.unit.service

import io.mesazon.domain.gateway.*
import io.mesazon.gateway.repository.AuthorizationRepository
import io.mesazon.gateway.repository.domain.{OrganizationAccessRow, OrganizationUserRow, UserAccessRow, UserDetailsRow}
import io.mesazon.gateway.service.JwtService.AuthedUserAccess
import io.mesazon.gateway.service.{AuthorizationService, JwtService, ServiceTask}
import io.mesazon.gateway.state.AuthState
import io.mesazon.gateway.utils.{RepositoryArbitraries, TokenArbitraries}
import io.mesazon.testkit.base.{GatewayArbitraries, ZWordSpecBase}
import org.http4s.*
import org.http4s.headers.Authorization
import org.typelevel.ci.CIString
import zio.*

class AuthorizationServiceSpec extends ZWordSpecBase, RepositoryArbitraries, GatewayArbitraries, TokenArbitraries {

  "AuthorizationService" when {
    "authorize" should {
      "return a successful response for non required completed stage" in withContext { context =>
        import context.*

        for {
          authedUser  = arbitrarySample[AuthedUser]
          accessToken = arbitrarySample[AccessToken]

          authedUserAccess = arbitrarySample[AuthedUserAccess].copy(
            userID = authedUser.userID
          )

          _ = inSequence(
            jwtServiceMock.verifyAccessToken
              .expects(accessToken)
              .returningZIO(authedUserAccess)
              .once(),
            authStateMock.set.expects(authedUser).returnsZIOUnit.once(),
          )

          request = Request[Task](Method.POST, Uri.unsafeFromString("localhost"))
            .withHeaders(Authorization(Credentials.Token(AuthScheme.Bearer, accessToken.value)))

          response <- authorizationService
            .auth(request, requiresCompletedOnboardStage = false, organizationUserRolesAllowedOpt = None)
            .either

          _ = response shouldBe Right(())
        } yield ()
      }

      "return a successful response for required completed stage" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          authedUser = arbitrarySample[AuthedUser]
            .copy(userID = userDetailsRow.userID)
          accessToken = arbitrarySample[AccessToken]

          authedUserAccess = arbitrarySample[AuthedUserAccess].copy(
            userID = authedUser.userID
          )

          _ = inSequence(
            jwtServiceMock.verifyAccessToken
              .expects(accessToken)
              .returningZIO(authedUserAccess)
              .once(),
            authorizationRepositoryMock.getUserAccess
              .expects(authedUser.userID)
              .returningZIO(Some(UserAccessRow(userDetailsRow.onboardStage)))
              .once(),
            authStateMock.set.expects(authedUser).returnsZIOUnit.once(),
          )

          request = Request[Task](Method.POST, Uri.unsafeFromString("localhost"))
            .withHeaders(Authorization(Credentials.Token(AuthScheme.Bearer, accessToken.value)))

          response <- authorizationService
            .auth(request, requiresCompletedOnboardStage = true, organizationUserRolesAllowedOpt = None)
            .either

          _ = response shouldBe Right(())
        } yield ()
      }

      "fail with InvalidOnboardStage when user has not completed required onboard stage" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.values.toList diff OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          authedUser = arbitrarySample[AuthedUser]
            .copy(userID = userDetailsRow.userID)
          accessToken = arbitrarySample[AccessToken]

          authedUserAccess = arbitrarySample[AuthedUserAccess].copy(
            userID = authedUser.userID
          )

          _ = inSequence(
            jwtServiceMock.verifyAccessToken
              .expects(accessToken)
              .returningZIO(authedUserAccess)
              .once(),
            authorizationRepositoryMock.getUserAccess
              .expects(authedUser.userID)
              .returningZIO(Some(UserAccessRow(userDetailsRow.onboardStage)))
              .once(),
          )

          request = Request[Task](Method.POST, Uri.unsafeFromString("localhost"))
            .withHeaders(Authorization(Credentials.Token(AuthScheme.Bearer, accessToken.value)))

          authResult <- authorizationService
            .auth(request, requiresCompletedOnboardStage = true, organizationUserRolesAllowedOpt = None)
            .either
          serviceError = authResult.left.value

          _ = serviceError shouldBe a[ServiceError.ForbiddenError.InvalidOnboardStage]
          _ = serviceError.asInstanceOf[
            ServiceError.ForbiddenError.InvalidOnboardStage
          ] shouldBe ServiceError.ForbiddenError.InvalidOnboardStage(
            userID = userDetailsRow.userID,
            onboardStageUser = userDetailsRow.onboardStage,
            onboardStagesAllowed = OnboardStage.completedStages,
          )
        } yield ()
      }

      "fail with Unexpected when user details are not found for required completed stage" in withContext { context =>
        import context.*

        for {
          authedUser  = arbitrarySample[AuthedUser]
          accessToken = arbitrarySample[AccessToken]

          authedUserAccess = arbitrarySample[AuthedUserAccess].copy(
            userID = authedUser.userID
          )

          _ = inSequence(
            jwtServiceMock.verifyAccessToken
              .expects(accessToken)
              .returningZIO(authedUserAccess)
              .once(),
            authorizationRepositoryMock.getUserAccess
              .expects(authedUser.userID)
              .returningZIO(None)
              .once(),
          )

          request = Request[Task](Method.POST, Uri.unsafeFromString("localhost"))
            .withHeaders(Authorization(Credentials.Token(AuthScheme.Bearer, accessToken.value)))

          authResult <- authorizationService
            .auth(request, requiresCompletedOnboardStage = true, organizationUserRolesAllowedOpt = None)
            .either
          serviceError = authResult.left.value

          _ = serviceError shouldBe a[ServiceError.InternalServerError.UnexpectedError]
          _ = serviceError.asInstanceOf[
            ServiceError.InternalServerError.UnexpectedError
          ] shouldBe ServiceError.InternalServerError.UnexpectedError(
            s"User details not found for user ID: ${authedUser.userID} or their account is archived"
          )
        } yield ()
      }

      "return a successful response when user has an allowed organization role" in withContext { context =>
        import context.*

        for {
          authedUser  = arbitrarySample[AuthedUser]
          accessToken = arbitrarySample[AccessToken]

          authedUserAccess = arbitrarySample[AuthedUserAccess].copy(
            userID = authedUser.userID
          )

          organizationUserRolesAllowed = OrganizationUserRole.adminRoles
          organizationUserRole <- Random.shuffle(organizationUserRolesAllowed).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow].copy(
            userID = authedUser.userID,
            userRole = organizationUserRole,
          )

          _ = inSequence(
            jwtServiceMock.verifyAccessToken
              .expects(accessToken)
              .returningZIO(authedUserAccess)
              .once(),
            authorizationRepositoryMock.getOrganizationAccess
              .expects(organizationUserRow.organizationID, authedUser.userID)
              .returningZIO(
                Some(
                  OrganizationAccessRow(
                    onboardStage = arbitrarySample[OnboardStage],
                    isArchived = Some(false),
                    userRole = Some(organizationUserRow.userRole),
                  )
                )
              )
              .once(),
            authStateMock.set.expects(authedUser).returnsZIOUnit.once(),
          )

          request = Request[Task](Method.POST, Uri.unsafeFromString("localhost"))
            .withHeaders(
              Authorization(Credentials.Token(AuthScheme.Bearer, accessToken.value)),
              Header.Raw(CIString("X-Organization-ID"), organizationUserRow.organizationID.value.toString),
            )

          response <- authorizationService
            .auth(
              request,
              requiresCompletedOnboardStage = false,
              organizationUserRolesAllowedOpt = Some(organizationUserRolesAllowed),
            )
            .either

          _ = response shouldBe Right(())
        } yield ()
      }

      "fail with HeaderMissingError when organization roles are required but header is missing" in withContext {
        context =>
          import context.*

          for {
            authedUser  = arbitrarySample[AuthedUser]
            accessToken = arbitrarySample[AccessToken]

            authedUserAccess = arbitrarySample[AuthedUserAccess].copy(
              userID = authedUser.userID
            )

            _ = inSequence(
              jwtServiceMock.verifyAccessToken
                .expects(accessToken)
                .returningZIO(authedUserAccess)
                .once()
            )

            request = Request[Task](Method.POST, Uri.unsafeFromString("localhost"))
              .withHeaders(Authorization(Credentials.Token(AuthScheme.Bearer, accessToken.value)))

            authResult <- authorizationService
              .auth(
                request,
                requiresCompletedOnboardStage = false,
                organizationUserRolesAllowedOpt = Some(OrganizationUserRole.adminRoles),
              )
              .either
            serviceError = authResult.left.value

            _ = serviceError shouldBe ServiceError.BadRequestError.HeaderMissingError(
              AuthorizationService.OrganizationIDHeader.toString
            )
          } yield ()
      }

      "fail with UnexpectedError when the organization header is not a valid" in withContext { context =>
        import context.*

        for {
          accessToken = arbitrarySample[AccessToken]

          request = Request[Task](Method.POST, Uri.unsafeFromString("localhost"))
            .withHeaders(
              Authorization(Credentials.Token(AuthScheme.Bearer, accessToken.value)),
              Header.Raw(CIString("X-Organization-ID"), "not-a-uuid"),
            )

          authResult <- authorizationService
            .auth(
              request,
              requiresCompletedOnboardStage = false,
              organizationUserRolesAllowedOpt = Some(OrganizationUserRole.adminRoles),
            )
            .either
          serviceError = authResult.left.value

          _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
            "Failed to apply OrganizationID from header [Some(not-a-uuid)]: Invalid UUID format error: [Invalid UUID string: not-a-uuid]"
          )
        } yield ()
      }

      "fail with UnexpectedError when user is not assigned to the organization" in withContext { context =>
        import context.*

        for {
          authedUser     = arbitrarySample[AuthedUser]
          accessToken    = arbitrarySample[AccessToken]
          organizationID = arbitrarySample[OrganizationID]

          authedUserAccess = arbitrarySample[AuthedUserAccess].copy(
            userID = authedUser.userID
          )

          organizationUserRolesAllowed = OrganizationUserRole.adminRoles

          _ = inSequence(
            jwtServiceMock.verifyAccessToken
              .expects(accessToken)
              .returningZIO(authedUserAccess)
              .once(),
            authorizationRepositoryMock.getOrganizationAccess
              .expects(organizationID, authedUser.userID)
              .returningZIO(
                Some(
                  OrganizationAccessRow(
                    onboardStage = arbitrarySample[OnboardStage],
                    isArchived = Some(false),
                    userRole = None,
                  )
                )
              )
              .once(),
          )

          request = Request[Task](Method.POST, Uri.unsafeFromString("localhost"))
            .withHeaders(
              Authorization(Credentials.Token(AuthScheme.Bearer, accessToken.value)),
              Header.Raw(CIString("X-Organization-ID"), organizationID.value.toString),
            )

          authResult <- authorizationService
            .auth(
              request,
              requiresCompletedOnboardStage = false,
              organizationUserRolesAllowedOpt = Some(organizationUserRolesAllowed),
            )
            .either
          serviceError = authResult.left.value

          _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
            s"Organization user not found for organization ID: [$organizationID] and user ID: [${authedUser.userID}]"
          )
        } yield ()
      }

      "fail with InvalidOrganizationRole when user is assigned to the organization with a disallowed role" in withContext {
        context =>
          import context.*

          for {
            authedUser  = arbitrarySample[AuthedUser]
            accessToken = arbitrarySample[AccessToken]

            authedUserAccess = arbitrarySample[AuthedUserAccess].copy(
              userID = authedUser.userID
            )

            organizationUserRolesAllowed = OrganizationUserRole.adminRoles
            organizationUserRow          = arbitrarySample[OrganizationUserRow].copy(
              userID = authedUser.userID,
              userRole = OrganizationUserRole.User,
            )

            _ = inSequence(
              jwtServiceMock.verifyAccessToken
                .expects(accessToken)
                .returningZIO(authedUserAccess)
                .once(),
              authorizationRepositoryMock.getOrganizationAccess
                .expects(organizationUserRow.organizationID, authedUser.userID)
                .returningZIO(
                  Some(
                    OrganizationAccessRow(
                      onboardStage = arbitrarySample[OnboardStage],
                      isArchived = Some(false),
                      userRole = Some(organizationUserRow.userRole),
                    )
                  )
                )
                .once(),
            )

            request = Request[Task](Method.POST, Uri.unsafeFromString("localhost"))
              .withHeaders(
                Authorization(Credentials.Token(AuthScheme.Bearer, accessToken.value)),
                Header.Raw(CIString("X-Organization-ID"), organizationUserRow.organizationID.value.toString),
              )

            authResult <- authorizationService
              .auth(
                request,
                requiresCompletedOnboardStage = false,
                organizationUserRolesAllowedOpt = Some(organizationUserRolesAllowed),
              )
              .either
            serviceError = authResult.left.value

            _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidOrganizationRole(
              organizationUserRow.organizationID,
              authedUser.userID,
              organizationUserRow.userRole,
              organizationUserRolesAllowed,
            )
          } yield ()
      }

      "return a successful response for an organization-scoped request with a completed onboard stage and an allowed role" in withContext {
        context =>
          import context.*

          for {
            authedUser     = arbitrarySample[AuthedUser]
            accessToken    = arbitrarySample[AccessToken]
            organizationID = arbitrarySample[OrganizationID]

            authedUserAccess = arbitrarySample[AuthedUserAccess].copy(
              userID = authedUser.userID
            )

            organizationUserRolesAllowed = OrganizationUserRole.adminRoles
            onboardStage         <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            organizationUserRole <- Random.shuffle(organizationUserRolesAllowed).map(_.head)

            _ = inSequence(
              jwtServiceMock.verifyAccessToken
                .expects(accessToken)
                .returningZIO(authedUserAccess)
                .once(),
              authorizationRepositoryMock.getOrganizationAccess
                .expects(organizationID, authedUser.userID)
                .returningZIO(
                  Some(
                    OrganizationAccessRow(
                      onboardStage = onboardStage,
                      isArchived = Some(false),
                      userRole = Some(organizationUserRole),
                    )
                  )
                )
                .once(),
              authStateMock.set.expects(authedUser).returnsZIOUnit.once(),
            )

            request = Request[Task](Method.POST, Uri.unsafeFromString("localhost"))
              .withHeaders(
                Authorization(Credentials.Token(AuthScheme.Bearer, accessToken.value)),
                Header.Raw(CIString("X-Organization-ID"), organizationID.value.toString),
              )

            response <- authorizationService
              .auth(
                request,
                requiresCompletedOnboardStage = true,
                organizationUserRolesAllowedOpt = Some(organizationUserRolesAllowed),
              )
              .either

            _ = response shouldBe Right(())
          } yield ()
      }

      "fail with OrganizationArchived when the organization is archived" in withContext { context =>
        import context.*

        for {
          authedUser     = arbitrarySample[AuthedUser]
          accessToken    = arbitrarySample[AccessToken]
          organizationID = arbitrarySample[OrganizationID]

          authedUserAccess = arbitrarySample[AuthedUserAccess].copy(
            userID = authedUser.userID
          )

          organizationUserRolesAllowed = OrganizationUserRole.adminRoles
          onboardStage         <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          organizationUserRole <- Random.shuffle(organizationUserRolesAllowed).map(_.head)

          _ = inSequence(
            jwtServiceMock.verifyAccessToken
              .expects(accessToken)
              .returningZIO(authedUserAccess)
              .once(),
            authorizationRepositoryMock.getOrganizationAccess
              .expects(organizationID, authedUser.userID)
              .returningZIO(
                Some(
                  OrganizationAccessRow(
                    onboardStage = onboardStage,
                    isArchived = Some(true),
                    userRole = Some(organizationUserRole),
                  )
                )
              )
              .once(),
          )

          request = Request[Task](Method.POST, Uri.unsafeFromString("localhost"))
            .withHeaders(
              Authorization(Credentials.Token(AuthScheme.Bearer, accessToken.value)),
              Header.Raw(CIString("X-Organization-ID"), organizationID.value.toString),
            )

          authResult <- authorizationService
            .auth(
              request,
              requiresCompletedOnboardStage = true,
              organizationUserRolesAllowedOpt = Some(organizationUserRolesAllowed),
            )
            .either
          serviceError = authResult.left.value

          _ = serviceError shouldBe ServiceError.ForbiddenError.OrganizationArchived(organizationID)
        } yield ()
      }

      "fail with InvalidOnboardStage before the archived check for an organization-scoped request" in withContext {
        context =>
          import context.*

          for {
            authedUser     = arbitrarySample[AuthedUser]
            accessToken    = arbitrarySample[AccessToken]
            organizationID = arbitrarySample[OrganizationID]

            authedUserAccess = arbitrarySample[AuthedUserAccess].copy(
              userID = authedUser.userID
            )

            organizationUserRolesAllowed = OrganizationUserRole.adminRoles
            onboardStage <-
              Random.shuffle(OnboardStage.values.toList diff OnboardStage.completedStages).map(_.head)
            organizationUserRole <- Random.shuffle(organizationUserRolesAllowed).map(_.head)

            _ = inSequence(
              jwtServiceMock.verifyAccessToken
                .expects(accessToken)
                .returningZIO(authedUserAccess)
                .once(),
              authorizationRepositoryMock.getOrganizationAccess
                .expects(organizationID, authedUser.userID)
                .returningZIO(
                  Some(
                    OrganizationAccessRow(
                      onboardStage = onboardStage,
                      isArchived = Some(true),
                      userRole = Some(organizationUserRole),
                    )
                  )
                )
                .once(),
            )

            request = Request[Task](Method.POST, Uri.unsafeFromString("localhost"))
              .withHeaders(
                Authorization(Credentials.Token(AuthScheme.Bearer, accessToken.value)),
                Header.Raw(CIString("X-Organization-ID"), organizationID.value.toString),
              )

            authResult <- authorizationService
              .auth(
                request,
                requiresCompletedOnboardStage = true,
                organizationUserRolesAllowedOpt = Some(organizationUserRolesAllowed),
              )
              .either
            serviceError = authResult.left.value

            _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidOnboardStage(
              userID = authedUser.userID,
              onboardStageUser = onboardStage,
              onboardStagesAllowed = OnboardStage.completedStages,
            )
          } yield ()
      }

      "fail with Unexpected when user details are not found for an organization-scoped request" in withContext {
        context =>
          import context.*

          for {
            authedUser     = arbitrarySample[AuthedUser]
            accessToken    = arbitrarySample[AccessToken]
            organizationID = arbitrarySample[OrganizationID]

            authedUserAccess = arbitrarySample[AuthedUserAccess].copy(
              userID = authedUser.userID
            )

            organizationUserRolesAllowed = OrganizationUserRole.adminRoles

            _ = inSequence(
              jwtServiceMock.verifyAccessToken
                .expects(accessToken)
                .returningZIO(authedUserAccess)
                .once(),
              authorizationRepositoryMock.getOrganizationAccess
                .expects(organizationID, authedUser.userID)
                .returningZIO(None)
                .once(),
            )

            request = Request[Task](Method.POST, Uri.unsafeFromString("localhost"))
              .withHeaders(
                Authorization(Credentials.Token(AuthScheme.Bearer, accessToken.value)),
                Header.Raw(CIString("X-Organization-ID"), organizationID.value.toString),
              )

            authResult <- authorizationService
              .auth(
                request,
                requiresCompletedOnboardStage = true,
                organizationUserRolesAllowedOpt = Some(organizationUserRolesAllowed),
              )
              .either
            serviceError = authResult.left.value

            _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
              s"User details not found for user ID: ${authedUser.userID} or their account is archived"
            )
          } yield ()
      }

      "fail with UnexpectedError when the organization does not exist" in withContext { context =>
        import context.*

        for {
          authedUser     = arbitrarySample[AuthedUser]
          accessToken    = arbitrarySample[AccessToken]
          organizationID = arbitrarySample[OrganizationID]

          authedUserAccess = arbitrarySample[AuthedUserAccess].copy(
            userID = authedUser.userID
          )

          organizationUserRolesAllowed = OrganizationUserRole.adminRoles
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)

          _ = inSequence(
            jwtServiceMock.verifyAccessToken
              .expects(accessToken)
              .returningZIO(authedUserAccess)
              .once(),
            authorizationRepositoryMock.getOrganizationAccess
              .expects(organizationID, authedUser.userID)
              .returningZIO(
                Some(
                  OrganizationAccessRow(
                    onboardStage = onboardStage,
                    isArchived = None,
                    userRole = None,
                  )
                )
              )
              .once(),
          )

          request = Request[Task](Method.POST, Uri.unsafeFromString("localhost"))
            .withHeaders(
              Authorization(Credentials.Token(AuthScheme.Bearer, accessToken.value)),
              Header.Raw(CIString("X-Organization-ID"), organizationID.value.toString),
            )

          authResult <- authorizationService
            .auth(
              request,
              requiresCompletedOnboardStage = true,
              organizationUserRolesAllowedOpt = Some(organizationUserRolesAllowed),
            )
            .either
          serviceError = authResult.left.value

          _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
            s"Organization user not found for organization ID: [$organizationID] and user ID: [${authedUser.userID}]"
          )
        } yield ()
      }

      "fail with HeaderMissingError before any repository read when the organization header is missing" in withContext {
        context =>
          import context.*

          for {
            authedUser  = arbitrarySample[AuthedUser]
            accessToken = arbitrarySample[AccessToken]

            authedUserAccess = arbitrarySample[AuthedUserAccess].copy(
              userID = authedUser.userID
            )

            _ = inSequence(
              jwtServiceMock.verifyAccessToken
                .expects(accessToken)
                .returningZIO(authedUserAccess)
                .once()
            )

            request = Request[Task](Method.POST, Uri.unsafeFromString("localhost"))
              .withHeaders(Authorization(Credentials.Token(AuthScheme.Bearer, accessToken.value)))

            authResult <- authorizationService
              .auth(
                request,
                requiresCompletedOnboardStage = true,
                organizationUserRolesAllowedOpt = Some(OrganizationUserRole.adminRoles),
              )
              .either
            serviceError = authResult.left.value

            _ = serviceError shouldBe ServiceError.BadRequestError.HeaderMissingError(
              AuthorizationService.OrganizationIDHeader.toString
            )
          } yield ()
      }

      "fail with HeaderMissingError and no onboard stage check for a user who has not finished onboarding and sends no organization header" in withContext {
        context =>
          import context.*

          for {
            authedUser  = arbitrarySample[AuthedUser]
            accessToken = arbitrarySample[AccessToken]

            authedUserAccess = arbitrarySample[AuthedUserAccess].copy(
              userID = authedUser.userID
            )

            _ = inSequence(
              jwtServiceMock.verifyAccessToken
                .expects(accessToken)
                .returningZIO(authedUserAccess)
                .once()
            )

            request = Request[Task](Method.POST, Uri.unsafeFromString("localhost"))
              .withHeaders(Authorization(Credentials.Token(AuthScheme.Bearer, accessToken.value)))

            authResult <- authorizationService
              .auth(
                request,
                requiresCompletedOnboardStage = true,
                organizationUserRolesAllowedOpt = Some(OrganizationUserRole.adminRoles),
              )
              .either
            serviceError = authResult.left.value

            _ = serviceError shouldBe ServiceError.BadRequestError.HeaderMissingError(
              AuthorizationService.OrganizationIDHeader.toString
            )
          } yield ()
      }

      "fail with AuthHeaderMissingError when the authorization header is missing for non required completed stage" in withContext {
        context =>
          import context.*

          for {
            request = Request[Task](Method.POST, Uri.unsafeFromString("localhost"))
            //          .withHeaders(Authorization(Credentials.Token(AuthScheme.Bearer, token))) //  Missing Authorization header

            authResult <- authorizationService
              .auth(request, requiresCompletedOnboardStage = false, organizationUserRolesAllowedOpt = None)
              .either
            serviceError = authResult.left.value

            _ = serviceError shouldBe ServiceError.UnauthorizedError.AuthHeaderMissingError(
              s"${Authorization.name}: ${AuthScheme.Bearer}"
            )
          } yield ()
      }
    }
  }

  private final case class Context(
      authStateMock: AuthState,
      jwtServiceMock: JwtService,
      authorizationRepositoryMock: AuthorizationRepository,
      authorizationService: AuthorizationService[ServiceTask],
  )

  private def withContext[A](f: Context => Task[A]): A =
    ZIO
      .serviceWithZIO[Context](f)
      .provide(
        ZLayer.fromFunction(Context.apply),
        ZLayer.succeed(mock[AuthState]),
        ZLayer.succeed(mock[JwtService]),
        ZLayer.succeed(mock[AuthorizationRepository]),
        AuthorizationService.local,
      )
      .zioValue
}
