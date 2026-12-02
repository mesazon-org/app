package io.mesazon.gateway.service

import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.clients.EmailClient
import io.mesazon.gateway.config.UserSignUpConfig
import io.mesazon.gateway.repository.*
import io.mesazon.gateway.utils.*
import io.mesazon.gateway.validation.service.*
import io.mesazon.gateway.{smithy, HttpErrorHandler}
import io.mesazon.generator.IDGenerator
import zio.*

object UserSignUpService {

  private final class UserSignUpServiceImpl(
      userSignUpConfig: UserSignUpConfig,
      userOtpRepository: UserOtpRepository,
      userTokenRepository: UserTokenRepository,
      userManagementRepository: UserManagementRepository,
      userActionAttemptRepository: UserActionAttemptRepository,
      jwtService: JwtService,
      timeProvider: TimeProvider,
      emailClient: EmailClient,
      otpGenerator: OtpGenerator,
      idGenerator: IDGenerator,
      userSignUpRequestValidator: UserSignUpRequestValidator,
  ) extends smithy.UserSignUpService[ServiceTask] {

    /** HTTP POST /signup/email */
    override def signUpEmailPost(
        signUpEmailPostRequestSmithy: smithy.SignUpEmailPostRequest
    ): ServiceTask[smithy.SignUpEmailPostResponse] =
      for {
        _                      <- ZIO.logDebug(s"Signing up user with email: $signUpEmailPostRequestSmithy")
        signUpEmailPostRequest <- userSignUpRequestValidator.validatedSignUpEmailPostRequest(
          signUpEmailPostRequestSmithy
        )
        userDetailsRowOpt <- userManagementRepository.getUserDetailsByEmail(signUpEmailPostRequest.email)
        userOtpRowOpt     <- ZIO
          .foreach(userDetailsRowOpt)(userDetailsRow =>
            userOtpRepository.getUserOtpByUserID(
              userDetailsRow.userID,
              OtpType.EmailVerification,
            )
          )
          .map(_.flatten)
        otpID <- userDetailsRowOpt match {
          case Some(userDetailsRowExisting)
              if OnboardStage.signUpEmailStages.contains(userDetailsRowExisting.onboardStage) =>
            for {
              instantNow <- timeProvider.instantNow
              isEmptyOrExpiredOrExpiringSoon = userOtpRowOpt.forall(
                _.expiresAt.value
                  .minusSeconds(userSignUpConfig.otpEmailVerificationResendCooldown.toSeconds)
                  .isBefore(instantNow)
              )
              userActionAttemptRowOpt <-
                if (isEmptyOrExpiredOrExpiringSoon)
                  userActionAttemptRepository
                    .deleteUserActionAttempt(
                      userDetailsRowExisting.userID,
                      ActionAttemptType.EmailVerificationOtpLifetime,
                    )
                    .as(Option.empty)
                else
                  userActionAttemptRepository
                    .getAndIncreaseUserActionAttempt(
                      userDetailsRowExisting.userID,
                      ActionAttemptType.EmailVerificationOtpLifetime,
                    )
                    .map(Option.apply)
              isOtpResendAttemptsExceeded = userActionAttemptRowOpt.exists(
                _.attempts.value > userSignUpConfig.otpEmailVerificationResendAttemptsMaxRetries
              )
              _ <- ZIO.whenDiscard(isOtpResendAttemptsExceeded)(
                userActionAttemptRepository.deleteUserActionAttempt(
                  userDetailsRowExisting.userID,
                  ActionAttemptType.EmailVerificationOtpLifetime,
                )
              )
              treatAsGenuinelyNewOtp = isEmptyOrExpiredOrExpiringSoon || isOtpResendAttemptsExceeded
              _ <- ZIO.whenDiscard(treatAsGenuinelyNewOtp)(
                userActionAttemptRepository.deleteUserActionAttempt(
                  userDetailsRowExisting.userID,
                  ActionAttemptType.EmailVerificationVerifyOTP,
                )
              )
              _ <- userManagementRepository.updateUserDetails(
                userDetailsRowExisting.userID,
                OnboardStage.EmailVerification,
              )
              otpNew <-
                if (treatAsGenuinelyNewOtp) otpGenerator.generateOtp
                else userOtpRowOpt.map(_.otp).fold(otpGenerator.generateOtp)(ZIO.succeed(_))
              expiresAtNew <-
                timeProvider.instantNow
                  .map(_.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds))
                  .map(ExpiresAt.assume)
              userOtpRowNew <- userOtpRepository.upsertUserOtp(
                userDetailsRowExisting.userID,
                OtpType.EmailVerification,
                otpNew,
                expiresAtNew,
                None,
              )
              _ <- ZIO.whenDiscard(treatAsGenuinelyNewOtp)(
                emailClient
                  .sendEmailVerificationEmail(userDetailsRowExisting.email, userOtpRowNew.otp)
                  .retry(
                    Schedule.recurs(userSignUpConfig.sendEmailVerificationEmailMaxRetries) && Schedule
                      .exponential(userSignUpConfig.sendEmailVerificationEmailRetryDelay)
                  )
              )
            } yield userOtpRowNew.otpID
          case None =>
            for {
              userDetailsRowNewOpt <- userManagementRepository
                .insertUserDetails(signUpEmailPostRequest.email, OnboardStage.EmailVerification)
                .map(Option.apply)
                .catchSome { case _: ServiceError.ConflictError.UniqueConstraintViolation => ZIO.none }
              otpID <- userDetailsRowNewOpt match {
                case Some(userDetailsRowNew) =>
                  for {
                    expiresAtNew <- timeProvider.instantNow
                      .map(_.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds))
                      .map(ExpiresAt.assume)
                    otpNew        <- otpGenerator.generateOtp
                    userOtpRowNew <- userOtpRepository.upsertUserOtp(
                      userDetailsRowNew.userID,
                      OtpType.EmailVerification,
                      otpNew,
                      expiresAtNew,
                      None,
                    )
                    _ <- emailClient
                      .sendEmailVerificationEmail(userDetailsRowNew.email, otpNew)
                      .retry(
                        Schedule.recurs(userSignUpConfig.sendEmailVerificationEmailMaxRetries) && Schedule
                          .exponential(userSignUpConfig.sendEmailVerificationEmailRetryDelay)
                      )
                  } yield userOtpRowNew.otpID
                case None => idGenerator.generateID.map(OtpID.assume)
              }
            } yield otpID
          case _ => idGenerator.generateID.map(OtpID.assume)
        }
      } yield smithy.SignUpEmailPostResponse(
        otpID.value,
        userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds,
      )

    /** HTTP POST /signup/verify/email */
    override def signUpVerifyEmailPost(
        signUpVerifyEmailPostRequestSmithy: smithy.SignUpVerifyEmailPostRequest
    ): ServiceTask[smithy.SignUpVerifyEmailPostResponse] =
      for {
        _                            <- ZIO.logDebug(s"Verify email: [${signUpVerifyEmailPostRequestSmithy.otpID}]")
        signUpVerifyEmailPostRequest <- userSignUpRequestValidator.validatedSignUpVerifyEmailPostRequest(
          signUpVerifyEmailPostRequestSmithy
        )
        userOtpRow <- userOtpRepository
          .getUserOtpByOtpID(signUpVerifyEmailPostRequest.otpID, OtpType.EmailVerification)
          .someOrFail(
            ServiceError.BadRequestError.OtpVerifyError(
              s"No otp found for otpID: [${signUpVerifyEmailPostRequest.otpID}] and otpType: [${OtpType.EmailVerification}]"
            )
          )
        userDetailsRow <- userManagementRepository
          .getUserDetails(userOtpRow.userID)
          .someOrFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"No user details found for userID: [${userOtpRow.userID}] and otpID: [${userOtpRow.otpID}]"
            )
          )
        _ <- verifyOnboardStage(
          userID = userDetailsRow.userID,
          onboardStageUser = userDetailsRow.onboardStage,
          onboardStagesAllowed = OnboardStage.signUpVerifyEmailStages,
        )
        userActionAttemptRow <- userActionAttemptRepository.getAndIncreaseUserActionAttempt(
          userID = userOtpRow.userID,
          actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
        )
        _ <-
          if (userActionAttemptRow.attempts.value > userSignUpConfig.otpVerifyAttemptsMaxRetries)
            userOtpRepository
              .deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, userOtpRow.otpType) *> ZIO.fail(
              ServiceError.BadRequestError.OtpVerifyError(
                s"OTP validation attempts exceeded for otpID: [${userOtpRow.otpID}]: attempts [${userActionAttemptRow.attempts.value}] reached max [${userSignUpConfig.otpVerifyAttemptsMaxRetries}]"
              )
            )
          else ZIO.unit
        instantNow <- timeProvider.instantNow
        _          <-
          if (userOtpRow.expiresAt.value.isBefore(instantNow))
            userOtpRepository
              .deleteUserOtp(
                userOtpRow.otpID,
                userOtpRow.userID,
                userOtpRow.otpType,
              ) *> ZIO.fail(
              ServiceError.BadRequestError.OtpVerifyError(
                s"Expired OTP provided for otpID: [${userOtpRow.otpID}]"
              )
            )
          else if (
            userOtpRow.otp == signUpVerifyEmailPostRequest.otp || verifyOtpInDev(
              signUpVerifyEmailPostRequest.otp,
              userSignUpConfig.isDev,
            )
          )
            userManagementRepository
              .updateUserDetails(
                userDetailsRow.userID,
                OnboardStage.EmailVerified,
              ) *> userOtpRepository.deleteUserOtp(
              userOtpRow.otpID,
              userDetailsRow.userID,
              userOtpRow.otpType,
            ) *> userActionAttemptRepository.deleteUserActionAttempt(
              userDetailsRow.userID,
              ActionAttemptType.EmailVerificationVerifyOTP,
            )
          else
            ZIO.fail(
              ServiceError.BadRequestError.OtpVerifyError(
                s"Wrong OTP provided for otpID: [${userOtpRow.otpID}]"
              )
            )
        _          <- userTokenRepository.deleteAllUserTokens(userDetailsRow.userID)
        accessJwt  <- jwtService.generateAccessToken(userDetailsRow.userID)
        refreshJwt <- jwtService.generateRefreshToken(userDetailsRow.userID)
        _          <- userTokenRepository.upsertUserToken(
          refreshJwt.tokenID,
          userDetailsRow.userID,
          TokenType.RefreshToken,
          refreshJwt.expiresAt,
        )
      } yield smithy.SignUpVerifyEmailPostResponse(
        accessTokenExpiresInSeconds = accessJwt.expiresIn.toSeconds,
        onboardStage = smithy.OnboardStage.EmailVerified,
        refreshToken = refreshJwt.refreshToken.value,
        accessToken = accessJwt.accessToken.value,
      )
  }

  private def observed(
      service: smithy.UserSignUpService[ServiceTask]
  ): smithy.UserSignUpService[Task] =
    new smithy.UserSignUpService[Task] {

      /** HTTP POST /signup/email */
      override def signUpEmailPost(
          signUpEmailPostRequestSmithy: smithy.SignUpEmailPostRequest
      ): Task[smithy.SignUpEmailPostResponse] =
        HttpErrorHandler
          .errorResponseHandler(service.signUpEmailPost(signUpEmailPostRequestSmithy))

      /** HTTP POST /signup/verify/email */
      override def signUpVerifyEmailPost(
          signUpVerifyEmailPostRequestSmithy: smithy.SignUpVerifyEmailPostRequest
      ): Task[smithy.SignUpVerifyEmailPostResponse] =
        HttpErrorHandler
          .errorResponseHandler(service.signUpVerifyEmailPost(signUpVerifyEmailPostRequestSmithy))
    }

  val local = ZLayer.derive[UserSignUpServiceImpl].project[smithy.UserSignUpService[ServiceTask]](identity)

  val live = local >>> ZLayer.fromFunction(observed)
}
