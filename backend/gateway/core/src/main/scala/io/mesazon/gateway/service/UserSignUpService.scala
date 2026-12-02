package io.mesazon.gateway.service

import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.clients.EmailClient
import io.mesazon.gateway.config.UserSignUpConfig
import io.mesazon.gateway.repository.*
import io.mesazon.gateway.utils.*
import io.mesazon.gateway.validation.service.*
import io.mesazon.gateway.{smithy, HttpErrorHandler}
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
      userSignUpRequestValidator: UserSignUpRequestValidator,
  ) extends smithy.UserSignUpService[ServiceTask] {

    private inline val OtpResendInSecondsMinimum = 0L

    /** HTTP POST /signup/email */
    override def signUpEmailPost(
        signUpEmailPostRequestSmithy: smithy.SignUpEmailPostRequest
    ): ServiceTask[smithy.SignUpEmailPostResponse] =
      for {
        _                      <- ZIO.logDebug(s"Signing up user with email: $signUpEmailPostRequestSmithy")
        signUpEmailPostRequest <- userSignUpRequestValidator.validatedSignUpEmailPostRequest(
          signUpEmailPostRequestSmithy
        )
        email       = signUpEmailPostRequest.email
        userIDEmail = userIDFromEmail(email)
        userOtpRowOpt <- userOtpRepository.getUserOtpByUserID(userIDEmail, OtpType.EmailVerification)
        instantNow    <- timeProvider.instantNow
        userOtpRowWaitingOpt = userOtpRowOpt.filter(userOtpRow =>
          instantNow.isBefore(
            userOtpRow.createdAt.value.plusSeconds(userSignUpConfig.otpEmailVerificationResendAtOffset.toSeconds)
          )
        )
        signUpEmailPostResponse <- userOtpRowWaitingOpt match {
          case Some(userOtpRowWaiting) =>
            ZIO.succeed(
              smithy.SignUpEmailPostResponse(
                otpID = userOtpRowWaiting.otpID.value,
                otpExpiresInSeconds = userOtpRowWaiting.expiresAt.value.getEpochSecond - instantNow.getEpochSecond,
                otpResendInSeconds = math.max(
                  OtpResendInSecondsMinimum,
                  userOtpRowWaiting.createdAt.value
                    .plusSeconds(userSignUpConfig.otpEmailVerificationResendAtOffset.toSeconds)
                    .getEpochSecond - instantNow.getEpochSecond,
                ),
              )
            )
          case None =>
            for {
              userActionAttemptRowRequestCounted <- userActionAttemptRepository.getAndIncreaseUserActionAttempt(
                userIDEmail,
                ActionAttemptType.EmailVerificationRequest,
              )
              userActionAttemptRowRequest <-
                if (
                  instantNow.isBefore(
                    userActionAttemptRowRequestCounted.createdAt.value
                      .plusSeconds(userSignUpConfig.emailVerificationRequestAttemptsWindow.toSeconds)
                  )
                ) ZIO.succeed(userActionAttemptRowRequestCounted)
                else
                  userActionAttemptRepository.resetUserActionAttempt(
                    userActionAttemptRowRequestCounted.actionAttemptID,
                    userIDEmail,
                    ActionAttemptType.EmailVerificationRequest,
                  )
              _ <- ZIO.when(
                userActionAttemptRowRequest.attempts.value > userSignUpConfig.emailVerificationRequestMaxAttempts
              )(
                ZIO.fail(
                  ServiceError.TooManyRequestsError.EmailOtpRequestLimitReachedError(
                    email,
                    OtpType.EmailVerification,
                    userSignUpConfig.emailVerificationRequestMaxAttempts,
                    userActionAttemptRowRequest.createdAt.value
                      .plusSeconds(userSignUpConfig.emailVerificationRequestAttemptsWindow.toSeconds),
                  )
                )
              )
              otp               <- otpGenerator.generateOtp
              userDetailsRowOpt <- userManagementRepository.getUserDetailsByEmail(email)
              isOtpEmailAllowed = userDetailsRowOpt.forall(userDetailsRow =>
                OnboardStage.signUpEmailStages.contains(userDetailsRow.onboardStage)
              )
              _ <- ZIO.whenDiscard(isOtpEmailAllowed)(
                emailClient
                  .sendEmailVerificationEmail(email, otp)
                  .retry(
                    Schedule.recurs(userSignUpConfig.sendEmailVerificationEmailMaxRetries) && Schedule
                      .exponential(userSignUpConfig.sendEmailVerificationEmailRetryDelay)
                  )
                  .tapError(_ =>
                    userActionAttemptRepository
                      .decreaseUserActionAttempt(userIDEmail, ActionAttemptType.EmailVerificationRequest)
                      .catchAllCause(cause =>
                        ZIO.logErrorCause(
                          s"Failed to decrease email verification request attempts after a failed send for email: [$email]",
                          cause,
                        )
                      )
                  )
              )
              _ <- userActionAttemptRepository.deleteUserActionAttempt(
                userIDEmail,
                ActionAttemptType.EmailVerificationVerifyOTP,
              )
              userOtpRow <- userOtpRepository.upsertUserOtp(
                userIDEmail,
                OtpType.EmailVerification,
                otp,
                ExpiresAt(instantNow.plusSeconds(userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds)),
                Some(UserOtpData.EmailVerification(email)),
              )
            } yield smithy.SignUpEmailPostResponse(
              otpID = userOtpRow.otpID.value,
              otpExpiresInSeconds = userSignUpConfig.otpEmailVerificationExpiresAtOffset.toSeconds,
              otpResendInSeconds = userSignUpConfig.otpEmailVerificationResendAtOffset.toSeconds,
            )
        }
      } yield signUpEmailPostResponse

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
        userActionAttemptRow <- userActionAttemptRepository.getAndIncreaseUserActionAttempt(
          userID = userOtpRow.userID,
          actionAttemptType = ActionAttemptType.EmailVerificationVerifyOTP,
        )
        _ <- ZIO.when(userActionAttemptRow.attempts.value > userSignUpConfig.otpVerifyAttemptsMaxRetries)(
          userOtpRepository
            .deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, userOtpRow.otpType)
            .catchAllCause(cause =>
              ZIO.logErrorCause(s"Failed to delete email verification OTP for otpID: [${userOtpRow.otpID}]", cause)
            ) *> ZIO.fail(
            ServiceError.BadRequestError.OtpVerifyError(
              s"OTP validation attempts exceeded for otpID: [${userOtpRow.otpID}]: attempts [${userActionAttemptRow.attempts.value}] reached max [${userSignUpConfig.otpVerifyAttemptsMaxRetries}]"
            )
          )
        )
        instantNow <- timeProvider.instantNow
        _          <- ZIO.when(userOtpRow.expiresAt.value.isBefore(instantNow))(
          userOtpRepository
            .deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, userOtpRow.otpType)
            .catchAllCause(cause =>
              ZIO.logErrorCause(s"Failed to delete email verification OTP for otpID: [${userOtpRow.otpID}]", cause)
            ) *> ZIO.fail(
            ServiceError.BadRequestError.OtpVerifyError(s"Expired OTP provided for otpID: [${userOtpRow.otpID}]")
          )
        )
        _ <- ZIO.unless(
          userOtpRow.otp == signUpVerifyEmailPostRequest.otp || verifyOtpInDev(
            signUpVerifyEmailPostRequest.otp,
            userSignUpConfig.isDev,
          )
        )(
          ZIO.fail(ServiceError.BadRequestError.OtpVerifyError(s"Wrong OTP provided for otpID: [${userOtpRow.otpID}]"))
        )
        email <- ZIO
          .fromOption(userOtpRow.data.collect { case UserOtpData.EmailVerification(email) => email })
          .orElseFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"Email verification OTP has no email for otpID: [${userOtpRow.otpID}]"
            )
          )
        userDetailsRowOpt <- userManagementRepository.getUserDetailsByEmail(email)
        userDetailsRow    <- userDetailsRowOpt match {
          case Some(userDetailsRowExisting)
              if OnboardStage.signUpEmailStages.contains(userDetailsRowExisting.onboardStage) =>
            ZIO.succeed(userDetailsRowExisting)
          case Some(_) =>
            ZIO.fail(
              ServiceError.BadRequestError.OtpVerifyError(
                s"Email is registered for email verification otpID: [${userOtpRow.otpID}]"
              )
            )
          case None =>
            userManagementRepository
              .insertUserDetails(email, OnboardStage.EmailVerified)
              .catchSome { case uniqueConstraintViolation: ServiceError.ConflictError.UniqueConstraintViolation =>
                val otpVerifyErrorMessage =
                  s"Email is held by an archived user or was signed up by a concurrent verify for email verification otpID: [${userOtpRow.otpID}]"
                ZIO.logWarningCause(otpVerifyErrorMessage, Cause.fail(uniqueConstraintViolation)) *>
                  ZIO.fail(ServiceError.BadRequestError.OtpVerifyError(otpVerifyErrorMessage))
              }
        }
        _ <- userOtpRepository
          .deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, userOtpRow.otpType)
          .catchAllCause(cause =>
            ZIO.logErrorCause(s"Failed to delete email verification OTP for otpID: [${userOtpRow.otpID}]", cause)
          )
        _ <- userActionAttemptRepository
          .deleteUserActionAttempt(userOtpRow.userID, ActionAttemptType.EmailVerificationVerifyOTP)
          .catchAllCause(cause =>
            ZIO.logErrorCause(
              s"Failed to delete email verification OTP attempts for otpID: [${userOtpRow.otpID}]",
              cause,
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
      service: smithy.UserSignUpService[ServiceTask],
      userSignUpConfig: UserSignUpConfig,
  ): smithy.UserSignUpService[Task] =
    new smithy.UserSignUpService[Task] {

      /** HTTP POST /signup/email */
      override def signUpEmailPost(
          signUpEmailPostRequestSmithy: smithy.SignUpEmailPostRequest
      ): Task[smithy.SignUpEmailPostResponse] =
        withMinResponseTime(userSignUpConfig.emailVerificationRequestMinResponseTime)(
          HttpErrorHandler
            .errorResponseHandler(service.signUpEmailPost(signUpEmailPostRequestSmithy))
        )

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
