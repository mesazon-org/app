package io.mesazon.gateway.service

import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.clients.*
import io.mesazon.gateway.config.*
import io.mesazon.gateway.repository.*
import io.mesazon.gateway.utils.*
import io.mesazon.gateway.validation.service.*
import io.mesazon.gateway.{smithy, HttpErrorHandler}
import zio.*

object UserForgotPasswordService {

  private final class UserForgotPasswordServiceImpl(
      userForgotPasswordConfig: UserForgotPasswordConfig,
      userManagementRepository: UserManagementRepository,
      userActionAttemptRepository: UserActionAttemptRepository,
      userOtpRepository: UserOtpRepository,
      userTokenRepository: UserTokenRepository,
      userCredentialsRepository: UserCredentialsRepository,
      passwordService: PasswordService,
      otpGenerator: OtpGenerator,
      emailClient: EmailClient,
      jwtService: JwtService,
      timeProvider: TimeProvider,
      userForgotPasswordRequestValidator: UserForgotPasswordRequestValidator,
  ) extends smithy.UserForgotPasswordService[ServiceTask] {

    private inline val OtpResendInSecondsMinimum = 0L

    /** HTTP POST /forgot/password */
    override def forgotPasswordPost(
        forgotPasswordPostRequestSmithy: smithy.ForgotPasswordPostRequest
    ): ServiceTask[smithy.ForgotPasswordPostResponse] =
      for {
        _ <- ZIO.logDebug(s"Received forgot password request: [$forgotPasswordPostRequestSmithy]")
        forgotPasswordPostRequest <- userForgotPasswordRequestValidator.validatedForgotPasswordPostRequest(
          forgotPasswordPostRequestSmithy
        )
        email       = forgotPasswordPostRequest.email
        userIDEmail = userIDFromEmail(email)
        userOtpRowOpt <- userOtpRepository.getUserOtpByUserID(userIDEmail, OtpType.ForgotPassword)
        instantNow    <- timeProvider.instantNow
        userOtpRowWaitingOpt = userOtpRowOpt.filter(userOtpRow =>
          instantNow.isBefore(
            userOtpRow.createdAt.value.plusSeconds(userForgotPasswordConfig.otpForgotPasswordResendAtOffset.toSeconds)
          )
        )
        forgotPasswordPostResponse <- userOtpRowWaitingOpt match {
          case Some(userOtpRowWaiting) =>
            ZIO.succeed(
              smithy.ForgotPasswordPostResponse(
                otpID = userOtpRowWaiting.otpID.value,
                otpExpiresInSeconds = userOtpRowWaiting.expiresAt.value.getEpochSecond - instantNow.getEpochSecond,
                otpResendInSeconds = math.max(
                  OtpResendInSecondsMinimum,
                  userOtpRowWaiting.createdAt.value
                    .plusSeconds(userForgotPasswordConfig.otpForgotPasswordResendAtOffset.toSeconds)
                    .getEpochSecond - instantNow.getEpochSecond,
                ),
              )
            )
          case None =>
            for {
              userActionAttemptRowRequestCounted <- userActionAttemptRepository.getAndIncreaseUserActionAttempt(
                userIDEmail,
                ActionAttemptType.ForgotPasswordRequest,
              )
              userActionAttemptRowRequest <-
                if (
                  instantNow.isBefore(
                    userActionAttemptRowRequestCounted.createdAt.value
                      .plusSeconds(userForgotPasswordConfig.forgotPasswordRequestAttemptsWindow.toSeconds)
                  )
                ) ZIO.succeed(userActionAttemptRowRequestCounted)
                else
                  userActionAttemptRepository.resetUserActionAttempt(
                    userActionAttemptRowRequestCounted.actionAttemptID,
                    userIDEmail,
                    ActionAttemptType.ForgotPasswordRequest,
                  )
              _ <- ZIO.when(
                userActionAttemptRowRequest.attempts.value > userForgotPasswordConfig.forgotPasswordRequestMaxAttempts
              )(
                ZIO.fail(
                  ServiceError.TooManyRequestsError.EmailOtpRequestLimitReachedError(
                    email,
                    OtpType.ForgotPassword,
                    userForgotPasswordConfig.forgotPasswordRequestMaxAttempts,
                    userActionAttemptRowRequest.createdAt.value
                      .plusSeconds(userForgotPasswordConfig.forgotPasswordRequestAttemptsWindow.toSeconds),
                  )
                )
              )
              otp               <- otpGenerator.generateOtp
              userDetailsRowOpt <- userManagementRepository.getUserDetailsByEmail(email)
              isOtpEmailAllowed = userDetailsRowOpt.exists(userDetailsRow =>
                OnboardStage.forgotPasswordAllowedStages.contains(userDetailsRow.onboardStage)
              )
              _ <- ZIO.whenDiscard(isOtpEmailAllowed)(
                emailClient
                  .sendForgotPasswordEmail(email, otp)
                  .retry(
                    Schedule.recurs(userForgotPasswordConfig.sendForgotPasswordEmailMaxRetries) && Schedule
                      .exponential(userForgotPasswordConfig.sendForgotPasswordEmailRetryDelay)
                  )
                  .tapError(_ =>
                    userActionAttemptRepository
                      .decreaseUserActionAttempt(userIDEmail, ActionAttemptType.ForgotPasswordRequest)
                      .catchAllCause(cause =>
                        ZIO.logErrorCause(
                          s"Failed to decrease forgot password request attempts for email: [$email]",
                          cause,
                        )
                      )
                  )
              )
              _ <- userActionAttemptRepository.deleteUserActionAttempt(
                userIDEmail,
                ActionAttemptType.ForgotPasswordVerifyOTP,
              )
              userOtpRow <- userOtpRepository.upsertUserOtp(
                userIDEmail,
                OtpType.ForgotPassword,
                otp,
                ExpiresAt(
                  instantNow.plusSeconds(userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds)
                ),
                Some(UserOtpData.ForgotPassword(email)),
              )
            } yield smithy.ForgotPasswordPostResponse(
              otpID = userOtpRow.otpID.value,
              otpExpiresInSeconds = userForgotPasswordConfig.otpForgotPasswordExpiresAtOffset.toSeconds,
              otpResendInSeconds = userForgotPasswordConfig.otpForgotPasswordResendAtOffset.toSeconds,
            )
        }
      } yield forgotPasswordPostResponse

    /** HTTP POST /forgot/password/verify-otp */
    override def forgotPasswordVerifyOTPPost(
        forgotPasswordVerifyOTPPostRequestSmithy: smithy.ForgotPasswordVerifyOTPPostRequest
    ): ServiceTask[smithy.ForgotPasswordVerifyOTPPostResponse] =
      for {
        _ <- ZIO.logDebug(
          s"Received forgot password verify OTP request for otpID: [${forgotPasswordVerifyOTPPostRequestSmithy.otpID}]"
        )
        forgotPasswordVerifyOTPPostRequest <- userForgotPasswordRequestValidator
          .validatedForgotPasswordVerifyOTPPostRequest(forgotPasswordVerifyOTPPostRequestSmithy)
        userOtpRow <- userOtpRepository
          .getUserOtpByOtpID(forgotPasswordVerifyOTPPostRequest.otpID, OtpType.ForgotPassword)
          .someOrFail(
            ServiceError.BadRequestError.OtpVerifyError(
              s"No OTP found for OTP ID [${forgotPasswordVerifyOTPPostRequest.otpID}] and OTP type [${OtpType.ForgotPassword}]"
            )
          )
        userActionAttemptRow <- userActionAttemptRepository.getAndIncreaseUserActionAttempt(
          userID = userOtpRow.userID,
          actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
        )
        _ <- ZIO.when(userActionAttemptRow.attempts.value > userForgotPasswordConfig.otpVerifyAttemptsMaxRetries)(
          userOtpRepository
            .deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, userOtpRow.otpType)
            .catchAllCause(cause =>
              ZIO.logErrorCause(s"Failed to delete forgot password OTP for otpID: [${userOtpRow.otpID}]", cause)
            ) *> ZIO.fail(
            ServiceError.BadRequestError.OtpVerifyError(
              s"OTP validation attempts exceeded for OTP ID [${userOtpRow.otpID}] and OTP type [${OtpType.ForgotPassword}]"
            )
          )
        )
        instantNow <- timeProvider.instantNow
        _          <- ZIO.when(userOtpRow.expiresAt.value.isBefore(instantNow))(
          userOtpRepository
            .deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, userOtpRow.otpType)
            .catchAllCause(cause =>
              ZIO.logErrorCause(s"Failed to delete forgot password OTP for otpID: [${userOtpRow.otpID}]", cause)
            ) *> ZIO.fail(
            ServiceError.BadRequestError.OtpVerifyError(
              s"Expired OTP provided for OTP ID [${userOtpRow.otpID}] and OTP type [${OtpType.ForgotPassword}]"
            )
          )
        )
        _ <- ZIO.unless(
          userOtpRow.otp == forgotPasswordVerifyOTPPostRequest.otp || verifyOtpInDev(
            forgotPasswordVerifyOTPPostRequest.otp,
            userForgotPasswordConfig.isDev,
          )
        )(
          ZIO.fail(
            ServiceError.BadRequestError.OtpVerifyError(
              s"Wrong OTP provided for OTP ID [${userOtpRow.otpID}] and OTP type [${OtpType.ForgotPassword}]"
            )
          )
        )
        email <- ZIO
          .fromOption(userOtpRow.data.collect { case UserOtpData.ForgotPassword(email) => email })
          .orElseFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"Forgot password OTP has no email for otpID: [${userOtpRow.otpID}]"
            )
          )
        userDetailsRow <- userManagementRepository
          .getUserDetailsByEmail(email)
          .map(
            _.filter(userDetailsRow => OnboardStage.forgotPasswordAllowedStages.contains(userDetailsRow.onboardStage))
          )
          .someOrFail(
            ServiceError.BadRequestError.OtpVerifyError(
              s"Email cannot recover a password for forgot password otpID: [${userOtpRow.otpID}] or the user is archived"
            )
          )
        _ <- userOtpRepository
          .deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, userOtpRow.otpType)
          .catchAllCause(cause =>
            ZIO.logErrorCause(s"Failed to delete forgot password OTP for otpID: [${userOtpRow.otpID}]", cause)
          )
        _ <- userActionAttemptRepository
          .deleteUserActionAttempt(userOtpRow.userID, ActionAttemptType.ForgotPasswordVerifyOTP)
          .catchAllCause(cause =>
            ZIO.logErrorCause(s"Failed to delete forgot password OTP attempts for otpID: [${userOtpRow.otpID}]", cause)
          )
        _                <- userTokenRepository.deleteAllUserTokens(userDetailsRow.userID)
        resetPasswordJwt <- jwtService.generateResetPasswordToken(userDetailsRow.userID)
        _                <- userTokenRepository.upsertUserToken(
          tokenID = resetPasswordJwt.tokenID,
          userID = userDetailsRow.userID,
          tokenType = TokenType.ResetPasswordToken,
          expiresAt = resetPasswordJwt.expiresAt,
        )
      } yield smithy.ForgotPasswordVerifyOTPPostResponse(
        resetPasswordToken = resetPasswordJwt.resetPasswordToken.value,
        resetPasswordTokenExpiresInSeconds = resetPasswordJwt.expiresIn.toSeconds,
      )

    /** HTTP POST /forgot/password/reset */
    override def forgotPasswordResetPost(
        forgotPasswordResetPostRequestSmithy: smithy.ForgotPasswordResetPostRequest
    ): ServiceTask[Unit] =
      for {
        _                              <- ZIO.logDebug("Received forgot password reset request")
        forgotPasswordResetPostRequest <- userForgotPasswordRequestValidator
          .validatedForgotPasswordResetPostRequest(forgotPasswordResetPostRequestSmithy)
        authedUserResetPassword <- jwtService.verifyResetPasswordToken(
          forgotPasswordResetPostRequest.resetPasswordToken
        )
        userDetailsRow <- userManagementRepository
          .getUserDetails(authedUserResetPassword.userID)
          .someOrFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"No user details found for userID: [${authedUserResetPassword.userID}] or the user is archived"
            )
          )
        _ <- verifyOnboardStage(
          userID = userDetailsRow.userID,
          onboardStageUser = userDetailsRow.onboardStage,
          onboardStagesAllowed = OnboardStage.forgotPasswordAllowedStages,
        )
        userTokenRow <- userTokenRepository
          .getUserToken(
            tokenID = authedUserResetPassword.tokenID,
            userID = authedUserResetPassword.userID,
            tokenType = TokenType.ResetPasswordToken,
          )
          .someOrFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"Reset password token not found for tokenID: [${authedUserResetPassword.tokenID}], userID: [${authedUserResetPassword.userID}] and tokenType: [${TokenType.ResetPasswordToken}]"
            )
          )
        passwordHash <- passwordService.hashPassword(forgotPasswordResetPostRequest.password)
        _            <- userCredentialsRepository.updateUserCredentials(
          userID = authedUserResetPassword.userID,
          passwordHashUpdate = passwordHash,
        )
        _ <- userTokenRepository.deleteUserToken(
          tokenID = userTokenRow.tokenID,
          userID = userTokenRow.userID,
          tokenType = TokenType.ResetPasswordToken,
        )
        _ <- emailClient
          .sendPasswordChangeConfirmationEmail(
            email = userDetailsRow.email
          )
          .retry(
            Schedule.recurs(userForgotPasswordConfig.sendPasswordChangeConfirmationEmailMaxRetries) && Schedule
              .exponential(userForgotPasswordConfig.sendPasswordChangeConfirmationEmailRetryDelay)
          )
          .catchAllCause(cause =>
            ZIO.logErrorCause(
              s"Failed to send password change confirmation email for userID: [${authedUserResetPassword.userID}]",
              cause,
            )
          )
      } yield ()
  }

  private def observed(
      service: smithy.UserForgotPasswordService[ServiceTask],
      userForgotPasswordConfig: UserForgotPasswordConfig,
  ): smithy.UserForgotPasswordService[Task] =
    new smithy.UserForgotPasswordService[Task] {
      override def forgotPasswordPost(
          forgotPasswordPostRequestSmithy: smithy.ForgotPasswordPostRequest
      ): Task[smithy.ForgotPasswordPostResponse] =
        withMinResponseTime(userForgotPasswordConfig.forgotPasswordRequestMinResponseTime)(
          HttpErrorHandler.errorResponseHandler(service.forgotPasswordPost(forgotPasswordPostRequestSmithy))
        )

      override def forgotPasswordVerifyOTPPost(
          forgotPasswordVerifyOTPPostRequestSmithy: smithy.ForgotPasswordVerifyOTPPostRequest
      ): Task[smithy.ForgotPasswordVerifyOTPPostResponse] =
        HttpErrorHandler.errorResponseHandler(
          service.forgotPasswordVerifyOTPPost(forgotPasswordVerifyOTPPostRequestSmithy)
        )

      override def forgotPasswordResetPost(
          forgotPasswordResetPostRequestSmithy: smithy.ForgotPasswordResetPostRequest
      ): Task[Unit] =
        HttpErrorHandler.errorResponseHandler(service.forgotPasswordResetPost(forgotPasswordResetPostRequestSmithy))
    }

  val local =
    ZLayer.derive[UserForgotPasswordServiceImpl].project[smithy.UserForgotPasswordService[ServiceTask]](identity)

  val live = local >>> ZLayer.fromFunction(observed)
}
