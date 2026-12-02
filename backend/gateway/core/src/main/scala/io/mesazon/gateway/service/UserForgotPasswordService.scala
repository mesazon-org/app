package io.mesazon.gateway.service

import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.clients.*
import io.mesazon.gateway.config.*
import io.mesazon.gateway.repository.*
import io.mesazon.gateway.utils.*
import io.mesazon.gateway.validation.service.*
import io.mesazon.gateway.{smithy, HttpErrorHandler}
import io.mesazon.generator.IDGenerator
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
      idGenerator: IDGenerator,
      emailClient: EmailClient,
      jwtService: JwtService,
      timeProvider: TimeProvider,
      userForgotPasswordRequestValidator: UserForgotPasswordRequestValidator,
  ) extends smithy.UserForgotPasswordService[ServiceTask] {

    /** HTTP POST /forgot/password */
    override def forgotPasswordPost(
        forgotPasswordPostRequestSmithy: smithy.ForgotPasswordPostRequest
    ): ServiceTask[smithy.ForgotPasswordPostResponse] = for {
      _                         <- ZIO.logDebug(s"Received forgot password request: [$forgotPasswordPostRequestSmithy]")
      forgotPasswordPostRequest <- userForgotPasswordRequestValidator.validatedForgotPasswordPostRequest(
        forgotPasswordPostRequestSmithy
      )
      userDetailsRowOpt <- userManagementRepository.getUserDetailsByEmail(forgotPasswordPostRequest.email)
      otpID             <- userDetailsRowOpt match {
        case Some(userDetailsRow) =>
          for {
            _ <- verifyOnboardStage(
              userDetailsRow.userID,
              userDetailsRow.onboardStage,
              OnboardStage.forgotPasswordAllowedStages,
            )
            userOtpRowOpt <- userOtpRepository.getUserOtpByUserID(
              userDetailsRow.userID,
              OtpType.ForgotPassword,
            )
            instantNow <- timeProvider.instantNow
            otpID      <- userOtpRowOpt match {
              case Some(userOtpRow)
                  if userOtpRow.expiresAt.value
                    .minusSeconds(userForgotPasswordConfig.otpResendCooldown.toSeconds)
                    .isAfter(instantNow) =>
                for {
                  userActionAttemptRow <- userActionAttemptRepository.getAndIncreaseUserActionAttempt(
                    userDetailsRow.userID,
                    ActionAttemptType.ForgotPassword,
                  )
                  otpID <-
                    if (userActionAttemptRow.attempts.value > userForgotPasswordConfig.otpResetAttemptsMaxRetries) {
                      // Preventing email scanning by not revealing whether the OTP is valid or not and just returning the existing OTP ID without sending email
                      // Note: This also means that if the user keeps requesting OTPs, they will keep getting the same OTP until the resend cooldown expires,
                      // which is a common practice to prevent abuse while still allowing legitimate users to receive their OTPs.
                      ZIO.succeed(userOtpRow.otpID)
                    } else
                      userOtpRepository
                        .updateUserOtp(
                          otpID = userOtpRow.otpID,
                          userID = userDetailsRow.userID,
                          otpType = OtpType.ForgotPassword,
                          expiresAtUpdate =
                            ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpExpiresAtOffset.toSeconds)),
                        )
                        .map(_.otpID)
                } yield otpID
              case _ =>
                for {
                  otpNew <- otpGenerator.generateOtp
                  expiresAt = ExpiresAt(instantNow.plusSeconds(userForgotPasswordConfig.otpExpiresAtOffset.toSeconds))
                  userOtpRow <- userOtpRepository.upsertUserOtp(
                    userID = userDetailsRow.userID,
                    otpType = OtpType.ForgotPassword,
                    otp = otpNew,
                    expiresAt = expiresAt,
                    data = None,
                  )
                  _ <- userActionAttemptRepository.deleteUserActionAttempt(
                    userID = userDetailsRow.userID,
                    actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
                  )
                  _ <- emailClient
                    .sendForgotPasswordEmail(
                      email = forgotPasswordPostRequest.email,
                      otp = userOtpRow.otp,
                    )
                    .retry(
                      Schedule.recurs(userForgotPasswordConfig.sendForgotPasswordEmailMaxRetries) && Schedule
                        .exponential(userForgotPasswordConfig.sendForgotPasswordEmailRetryDelay)
                    )
                } yield userOtpRow.otpID
            }
          } yield otpID
        case None =>
          idGenerator.generateID
            .map(OtpID.either)
            .flatMap(
              ZIO
                .fromEither(_)
                .mapError(e => ServiceError.InternalServerError.UnexpectedError(s"Failed to generate OTP ID: [$e]"))
            )
      }
    } yield smithy.ForgotPasswordPostResponse(
      otpID = otpID.value,
      otpExpiresInSeconds = userForgotPasswordConfig.otpExpiresAtOffset.toSeconds,
    )

    /** HTTP POST /forgot/password/verify-otp */
    override def forgotPasswordVerifyOTPPost(
        forgotPasswordVerifyOTPPostRequestSmithy: smithy.ForgotPasswordVerifyOTPPostRequest
    ): ServiceTask[smithy.ForgotPasswordVerifyOTPPostResponse] =
      for {
        _ <- ZIO.logDebug(
          s"Received forgot password verify OTP request for otpID: [$forgotPasswordVerifyOTPPostRequestSmithy]"
        )
        forgotPasswordVerifyOTPPostRequest <- userForgotPasswordRequestValidator
          .validatedForgotPasswordVerifyOTPPostRequest(forgotPasswordVerifyOTPPostRequestSmithy)
        userOtpRow <- userOtpRepository
          .getUserOtpByOtpID(
            forgotPasswordVerifyOTPPostRequest.otpID,
            OtpType.ForgotPassword,
          )
          .someOrFail(
            ServiceError.BadRequestError.OtpVerifyError(
              s"No OTP found for OTP ID [${forgotPasswordVerifyOTPPostRequest.otpID}] and OTP type [${OtpType.ForgotPassword}]"
            )
          )
        userDetailsRow <- userManagementRepository
          .getUserDetails(userOtpRow.userID)
          .someOrFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"No user details found for userID: [${userOtpRow.userID}] and otpID: [${userOtpRow.otpID}] or the user is archived"
            )
          )
        _ <- verifyOnboardStage(
          userID = userDetailsRow.userID,
          onboardStageUser = userDetailsRow.onboardStage,
          onboardStagesAllowed = OnboardStage.forgotPasswordAllowedStages,
        )
        userActionAttemptsRow <- userActionAttemptRepository.getAndIncreaseUserActionAttempt(
          userID = userOtpRow.userID,
          actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
        )
        _ <-
          if (userActionAttemptsRow.attempts.value > userForgotPasswordConfig.otpVerifyAttemptsMaxRetries)
            userOtpRepository.deleteUserOtp(
              otpID = userOtpRow.otpID,
              userID = userOtpRow.userID,
              otpType = userOtpRow.otpType,
            ) *> ZIO.fail(
              ServiceError.BadRequestError.OtpVerifyError(
                s"OTP validation attempts exceeded for OTP ID [${forgotPasswordVerifyOTPPostRequest.otpID}] and OTP type [${OtpType.ForgotPassword}]"
              )
            )
          else ZIO.unit
        instantNow <- timeProvider.instantNow
        _          <-
          if (userOtpRow.expiresAt.value.isBefore(instantNow))
            userOtpRepository.deleteUserOtp(
              otpID = userOtpRow.otpID,
              userID = userOtpRow.userID,
              otpType = userOtpRow.otpType,
            ) *> ZIO.fail(
              ServiceError.BadRequestError.OtpVerifyError(
                s"Expired OTP provided for OTP ID [${forgotPasswordVerifyOTPPostRequest.otpID}] and OTP type [${OtpType.ForgotPassword}]"
              )
            )
          else if (
            userOtpRow.otp == forgotPasswordVerifyOTPPostRequest.otp || verifyOtpInDev(
              forgotPasswordVerifyOTPPostRequest.otp,
              isDev = userForgotPasswordConfig.isDev,
            )
          )
            userOtpRepository.deleteUserOtp(
              otpID = forgotPasswordVerifyOTPPostRequest.otpID,
              userID = userOtpRow.userID,
              otpType = OtpType.ForgotPassword,
            ) *> userActionAttemptRepository.deleteUserActionAttempt(
              userID = userOtpRow.userID,
              actionAttemptType = ActionAttemptType.ForgotPassword,
            ) *> userActionAttemptRepository.deleteUserActionAttempt(
              userID = userOtpRow.userID,
              actionAttemptType = ActionAttemptType.ForgotPasswordVerifyOTP,
            )
          else
            ZIO.fail(
              ServiceError.BadRequestError.OtpVerifyError(
                s"Wrong OTP provided for OTP ID [${forgotPasswordVerifyOTPPostRequest.otpID}] and OTP type [${OtpType.ForgotPassword}]"
              )
            )
        _                <- userTokenRepository.deleteAllUserTokens(userDetailsRow.userID)
        resetPasswordJwt <- jwtService.generateResetPasswordToken(userDetailsRow.userID)
        _                <- userTokenRepository
          .upsertUserToken(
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

  private def observed(service: smithy.UserForgotPasswordService[ServiceTask]): smithy.UserForgotPasswordService[Task] =
    new smithy.UserForgotPasswordService[Task] {
      override def forgotPasswordPost(
          forgotPasswordPostRequestSmithy: smithy.ForgotPasswordPostRequest
      ): Task[smithy.ForgotPasswordPostResponse] =
        HttpErrorHandler.errorResponseHandler(service.forgotPasswordPost(forgotPasswordPostRequestSmithy))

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
