package io.mesazon.gateway.service

import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.HttpErrorHandler
import io.mesazon.gateway.config.AuthenticationConfig
import io.mesazon.gateway.repository.{UserActionAttemptRepository, UserCredentialsRepository, UserManagementRepository}
import io.mesazon.gateway.state.AuthState
import io.mesazon.gateway.validation.service.UserSignInRequestValidator
import org.http4s.headers.Authorization
import org.http4s.{BasicCredentials as Http4sBasicCredentials, *}
import zio.*

trait AuthenticationService[F[_]] {
  def auth(request: Request[Task]): F[Unit]
}

object AuthenticationService {

  private inline val PasswordDummyRaw = "DummyPassword1!"

  case class BasicCredentialsRequest(email: String, password: String)

  private final class AuthenticationServiceImpl(
      authenticationConfig: AuthenticationConfig,
      userManagementRepository: UserManagementRepository,
      userCredentialsRepository: UserCredentialsRepository,
      userActionAttemptRepository: UserActionAttemptRepository,
      passwordService: PasswordService,
      authState: AuthState,
      userSignInRequestValidator: UserSignInRequestValidator,
      timeProvider: TimeProvider,
      passwordHashDummy: PasswordHash,
  ) extends AuthenticationService[ServiceTask] {

    override def auth(request: Request[Task]): ServiceTask[Unit] =
      for {
        _ <- ZIO.logDebug("AuthenticationService: auth called")
        basicCredentialsRequestOpt = request.headers
          .get[`Authorization`]
          .collect { case Authorization(Http4sBasicCredentials(email, password)) =>
            BasicCredentialsRequest(email, password)
          }
        basicCredentialsRequest <- ZIO.getOrFailWith(
          ServiceError.UnauthorizedError.AuthHeaderMissingError(s"${Authorization.name}: ${AuthScheme.Basic}")
        )(
          basicCredentialsRequestOpt
        )
        basicCredentials <- userSignInRequestValidator.validatedBasicCredentialsRequest(basicCredentialsRequest)
        userDetailsRow   <- userManagementRepository
          .getUserDetailsByEmail(basicCredentials.email)
          .someOrElseZIO(
            passwordService.verifyPassword(basicCredentials.password, passwordHashDummy) *>
              ZIO.fail(ServiceError.UnauthorizedError.AuthenticationEmailNotFound)
          )
        _ <- verifyOnboardStage(
          userID = userDetailsRow.userID,
          onboardStageUser = userDetailsRow.onboardStage,
          onboardStagesAllowed = OnboardStage.signInAllowedStages,
        )
        userActionAttemptRow <- userActionAttemptRepository
          .getAndIncreaseUserActionAttempt(
            userDetailsRow.userID,
            ActionAttemptType.SignIn,
          )
        instantNow <- timeProvider.instantNow
        _          <-
          if (
            userActionAttemptRow.attempts.value > authenticationConfig.signInAttemptsMax &&
            userActionAttemptRow.updatedAt.value
              .plusSeconds(authenticationConfig.signInAttemptsBlockDuration.toSeconds)
              .isAfter(instantNow)
          )
            passwordService.verifyPassword(basicCredentials.password, passwordHashDummy) *> ZIO.fail(
              ServiceError.UnauthorizedError.AuthenticationTooManySignInAttempts(
                userDetailsRow.userID,
                ActionAttemptType.SignIn,
                authenticationConfig.signInAttemptsBlockDuration.toSeconds,
              )
            )
          else ZIO.unit
        userCredentialsRow <- userCredentialsRepository
          .getUserCredentials(userDetailsRow.userID)
          .someOrFail(
            ServiceError.InternalServerError.AuthenticationError(
              s"User credentials not found for userID: [${userDetailsRow.userID}], could only occur if user details exist but credentials do not"
            )
          )
        isPasswordVerified <- passwordService.verifyPassword(basicCredentials.password, userCredentialsRow.passwordHash)
        _                  <-
          if (isPasswordVerified)
            userActionAttemptRepository.deleteUserActionAttempt(userDetailsRow.userID, ActionAttemptType.SignIn)
          else ZIO.fail(ServiceError.UnauthorizedError.AuthenticationInvalidCredentials)
        _ <- authState.set(AuthedUser(userDetailsRow.userID))
      } yield ()
  }

  def observed(service: AuthenticationService[ServiceTask]): AuthenticationService[Task] =
    (request: Request[Task]) => HttpErrorHandler.errorResponseHandler(service.auth(request))

  val local = ZLayer {
    for {
      authenticationConfig        <- ZIO.service[AuthenticationConfig]
      userManagementRepository    <- ZIO.service[UserManagementRepository]
      userCredentialsRepository   <- ZIO.service[UserCredentialsRepository]
      userActionAttemptRepository <- ZIO.service[UserActionAttemptRepository]
      passwordService             <- ZIO.service[PasswordService]
      authState                   <- ZIO.service[AuthState]
      userSignInRequestValidator  <- ZIO.service[UserSignInRequestValidator]
      timeProvider                <- ZIO.service[TimeProvider]
      passwordDummy               <- ZIO
        .fromEither(Password.either(PasswordDummyRaw))
        .mapError(error => ServiceError.InternalServerError.UnexpectedError(s"Invalid dummy password: [$error]"))
      passwordHashDummy <- passwordService.hashPassword(passwordDummy)
    } yield new AuthenticationServiceImpl(
      authenticationConfig,
      userManagementRepository,
      userCredentialsRepository,
      userActionAttemptRepository,
      passwordService,
      authState,
      userSignInRequestValidator,
      timeProvider,
      passwordHashDummy,
    ): AuthenticationService[ServiceTask]
  }

  val live = local >>> ZLayer.fromFunction(observed)
}
