package io.mesazon.gateway.service

import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.clients.{EmailClient, TwilioClient}
import io.mesazon.gateway.config.UserOnboardConfig
import io.mesazon.gateway.repository.*
import io.mesazon.gateway.state.*
import io.mesazon.gateway.utils.*
import io.mesazon.gateway.validation.service.*
import io.mesazon.gateway.{smithy, HttpErrorHandler}
import zio.*

object UserOnboardService {

  private final class UserOnboardServiceImpl(
      userOnboardConfig: UserOnboardConfig,
      authState: AuthState,
      userCredentialsRepository: UserCredentialsRepository,
      userManagementRepository: UserManagementRepository,
      userOtpRepository: UserOtpRepository,
      userActionAttemptRepository: UserActionAttemptRepository,
      emailClient: EmailClient,
      twilioClient: TwilioClient,
      timeProvider: TimeProvider,
      otpGenerator: OtpGenerator,
      passwordService: PasswordService,
      userOnboardRequestValidator: UserOnboardRequestValidator,
  ) extends smithy.UserOnboardService[ServiceTask] {

    private inline val OtpResendInSecondsMinimum = 0L

    /** HTTP POST /onboard/password */
    override def onboardPasswordPost(
        onboardPasswordPostRequestSmithy: smithy.OnboardPasswordPostRequest
    ): ServiceTask[smithy.OnboardPasswordPostResponse] =
      for {
        authedUser                 <- authState.get
        onboardPasswordPostRequest <- userOnboardRequestValidator
          .validatedOnboardPasswordPostRequest(onboardPasswordPostRequestSmithy)
        userDetailsRow <- userManagementRepository
          .getUserDetails(authedUser.userID)
          .someOrFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"User details not found for userID: [${authedUser.userID}] or the user is archived"
            )
          )
        _ <- verifyOnboardStage(
          userID = authedUser.userID,
          onboardStageUser = userDetailsRow.onboardStage,
          onboardStagesAllowed = List(OnboardStage.EmailVerified),
        )
        passwordHash <- passwordService.hashPassword(onboardPasswordPostRequest.password)
        _            <- userCredentialsRepository.insertUserCredentials(authedUser.userID, passwordHash)
        _            <- userManagementRepository.updateUserDetails(authedUser.userID, OnboardStage.PasswordProvided)
        _            <- emailClient
          .sendWelcomeEmail(userDetailsRow.email)
          .retry(
            Schedule.recurs(userOnboardConfig.sendWelcomeEmailMaxRetries) && Schedule
              .exponential(userOnboardConfig.sendWelcomeEmailRetryDelay)
          )
          .catchAllCause(cause =>
            ZIO.logWarning(
              s"Failed to send welcome email after onboarding completed for userID=${authedUser.userID}, email=${userDetailsRow.email}"
            ) *> ZIO.logDebugCause("Welcome email send failure cause", cause)
          )
      } yield smithy.OnboardPasswordPostResponse(smithy.OnboardStage.PasswordProvided)

    /** HTTP POST /onboard/details */
    override def onboardDetailsPost(
        onboardDetailsPostRequestSmithy: smithy.OnboardDetailsPostRequest
    ): ServiceTask[smithy.OnboardDetailsPostResponse] =
      for {
        authedUser                <- authState.get
        onboardDetailsPostRequest <- userOnboardRequestValidator
          .validatedOnboardDetailsPostRequest(onboardDetailsPostRequestSmithy)
        userDetailsRow <- userManagementRepository
          .getUserDetails(authedUser.userID)
          .someOrFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"User details not found for userID: [${authedUser.userID}] or the user is archived"
            )
          )
        _ <- verifyOnboardStage(
          userID = userDetailsRow.userID,
          onboardStageUser = userDetailsRow.onboardStage,
          onboardStagesAllowed = OnboardStage.onboardDetailsStages,
        )
        userOtpRowOpt <- userOtpRepository.getUserOtpByUserID(authedUser.userID, OtpType.PhoneNumberOnboard)
        instantNow    <- timeProvider.instantNow
        _             <- ZIO.foreachDiscard(userOtpRowOpt) { userOtpRow =>
          val otpResendAllowedAt = userOtpRow.createdAt.value
            .plusSeconds(userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds)
          val otpNearlyExpiredAt = userOtpRow.expiresAt.value
            .minusMillis(userOnboardConfig.otpPhoneNumberOnboardExpiryMargin.toMillis)
          ZIO.when(instantNow.isBefore(otpResendAllowedAt) && instantNow.isBefore(otpNearlyExpiredAt))(
            ZIO.fail(
              ServiceError.TooManyRequestsError.OtpResendNotAllowedError(
                authedUser.userID,
                OtpType.PhoneNumberOnboard,
                otpResendAllowedAt,
              )
            )
          )
        }
        userActionAttemptRowRequestCounted <- userActionAttemptRepository.getAndIncreaseUserActionAttempt(
          authedUser.userID,
          ActionAttemptType.PhoneNumberOnboardRequest,
        )
        userActionAttemptRowRequest <-
          if (
            instantNow.isBefore(
              userActionAttemptRowRequestCounted.createdAt.value
                .plusSeconds(userOnboardConfig.phoneNumberOnboardRequestAttemptsWindow.toSeconds)
            )
          ) ZIO.succeed(userActionAttemptRowRequestCounted)
          else
            userActionAttemptRepository.resetUserActionAttempt(
              userActionAttemptRowRequestCounted.actionAttemptID,
              authedUser.userID,
              ActionAttemptType.PhoneNumberOnboardRequest,
            )
        _ <- ZIO.when(
          userActionAttemptRowRequest.attempts.value > userOnboardConfig.phoneNumberOnboardRequestMaxAttempts
        )(
          ZIO.fail(
            ServiceError.TooManyRequestsError.OtpRequestLimitReachedError(
              authedUser.userID,
              OtpType.PhoneNumberOnboard,
              userOnboardConfig.phoneNumberOnboardRequestMaxAttempts,
              userActionAttemptRowRequest.createdAt.value
                .plusSeconds(userOnboardConfig.phoneNumberOnboardRequestAttemptsWindow.toSeconds),
            )
          )
        )
        _ <- userManagementRepository.updateUserDetails(
          authedUser.userID,
          OnboardStage.PhoneVerification,
          fullNameOptUpdate = Some(onboardDetailsPostRequest.fullName),
        )
        otp      <- otpGenerator.generateOtp
        isUnique <- userManagementRepository.isUniqueUserPhoneNumber(
          onboardDetailsPostRequest.phoneNumber.phoneNumberE164
        )
        _ <- ZIO.unlessDiscard(userOnboardConfig.isDev || !isUnique)(
          twilioClient
            .sendOtpSms(onboardDetailsPostRequest.phoneNumber.phoneNumberE164, otp)
            .retry(
              Schedule.recurs(userOnboardConfig.sendPhoneNumberOnboardOtpMaxRetries) && Schedule
                .exponential(userOnboardConfig.sendPhoneNumberOnboardOtpRetryDelay)
            )
        )
        _ <- userActionAttemptRepository.deleteUserActionAttempt(
          authedUser.userID,
          ActionAttemptType.PhoneNumberOnboardVerifyOTP,
        )
        userOtpRow <- userOtpRepository.upsertUserOtp(
          authedUser.userID,
          OtpType.PhoneNumberOnboard,
          otp,
          ExpiresAt(instantNow.plusSeconds(userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds)),
          Some(UserOtpData.PhoneNumberOnboard(onboardDetailsPostRequest.phoneNumber)),
        )
      } yield smithy.OnboardDetailsPostResponse(
        onboardStage = smithy.OnboardStage.PhoneVerification,
        otpID = userOtpRow.otpID.value,
        otpExpiresInSeconds = userOnboardConfig.otpPhoneNumberOnboardExpiresAtOffset.toSeconds,
        otpResendInSeconds = userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds,
      )

    /** HTTP POST /onboard/verify/phone-number */
    override def onboardVerifyPhoneNumberPost(
        onboardVerifyPhoneNumberPostRequestSmithy: smithy.OnboardVerifyPhoneNumberPostRequest
    ): ServiceTask[smithy.OnboardVerifyPhoneNumberPostResponse] =
      for {
        authedUser                          <- authState.get
        onboardVerifyPhoneNumberPostRequest <- userOnboardRequestValidator
          .validatedOnboardVerifyPhoneNumberPostRequest(onboardVerifyPhoneNumberPostRequestSmithy)
        userDetailsRow <- userManagementRepository
          .getUserDetails(authedUser.userID)
          .someOrFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"User details not found for userID: [${authedUser.userID}] or the user is archived"
            )
          )
        _ <- verifyOnboardStage(
          userID = userDetailsRow.userID,
          onboardStageUser = userDetailsRow.onboardStage,
          onboardStagesAllowed = OnboardStage.onboardVerifyPhoneNumberStages,
        )
        userOtpRow <- userOtpRepository
          .getUserOtp(onboardVerifyPhoneNumberPostRequest.otpID, authedUser.userID, OtpType.PhoneNumberOnboard)
          .someOrFail(
            ServiceError.UnauthorizedError
              .OtpVerificationFailedError(s"No OTP found for otpID: [${onboardVerifyPhoneNumberPostRequest.otpID}]")
          )
        userActionAttemptRow <- userActionAttemptRepository.getAndIncreaseUserActionAttempt(
          userID = authedUser.userID,
          actionAttemptType = ActionAttemptType.PhoneNumberOnboardVerifyOTP,
        )
        _ <-
          if (userActionAttemptRow.attempts.value > userOnboardConfig.otpVerifyAttemptsMaxRetries)
            userOtpRepository
              .deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, userOtpRow.otpType)
              .catchAllCause(cause =>
                ZIO.logErrorCause(
                  s"Failed to delete phone number onboard OTP for otpID: [${userOtpRow.otpID}], userID: [${authedUser.userID}]",
                  cause,
                )
              ) *> ZIO.fail(
              ServiceError.UnauthorizedError.OtpVerificationFailedError(
                s"OTP validation attempts exceeded for otpID: [${userOtpRow.otpID}]: attempts [${userActionAttemptRow.attempts.value}] reached max [${userOnboardConfig.otpVerifyAttemptsMaxRetries}]"
              )
            )
          else ZIO.unit
        instantNow <- timeProvider.instantNow
        _          <-
          if (userOtpRow.expiresAt.value.isBefore(instantNow))
            userOtpRepository
              .deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, userOtpRow.otpType)
              .catchAllCause(cause =>
                ZIO.logErrorCause(
                  s"Failed to delete phone number onboard OTP for otpID: [${userOtpRow.otpID}], userID: [${authedUser.userID}]",
                  cause,
                )
              ) *> ZIO.fail(
              ServiceError.UnauthorizedError
                .OtpVerificationFailedError(
                  s"Expired OTP provided for otpID: [${onboardVerifyPhoneNumberPostRequest.otpID}]"
                )
            )
          else if (
            userOtpRow.otp == onboardVerifyPhoneNumberPostRequest.otp || verifyOtpInDev(
              onboardVerifyPhoneNumberPostRequest.otp,
              userOnboardConfig.isDev,
            )
          )
            for {
              phoneNumber <- ZIO
                .fromOption(userOtpRow.data.collect { case UserOtpData.PhoneNumberOnboard(phoneNumber) =>
                  phoneNumber
                })
                .orElseFail(
                  ServiceError.InternalServerError.UnexpectedError(
                    s"Phone number onboard OTP has no phone number for otpID: [${userOtpRow.otpID}]"
                  )
                )
              _ <- userManagementRepository
                .updateUserDetails(
                  authedUser.userID,
                  OnboardStage.PhoneVerified,
                  phoneNumberOptUpdate = Some(phoneNumber),
                )
                .catchSome { case uniqueConstraintViolation: ServiceError.ConflictError.UniqueConstraintViolation =>
                  userOtpRepository
                    .deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, OtpType.PhoneNumberOnboard)
                    .catchAllCause(cause =>
                      ZIO.logErrorCause(
                        s"Failed to delete phone number onboard OTP for otpID: [${userOtpRow.otpID}], userID: [${authedUser.userID}]",
                        cause,
                      )
                    ) *> ZIO.fail(uniqueConstraintViolation)
                }
              _ <- userOtpRepository
                .deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, OtpType.PhoneNumberOnboard)
                .catchAllCause(cause =>
                  ZIO.logErrorCause(
                    s"Failed to delete phone number onboard OTP for otpID: [${userOtpRow.otpID}], userID: [${authedUser.userID}]",
                    cause,
                  )
                )
              _ <- userActionAttemptRepository
                .deleteUserActionAttempt(authedUser.userID, ActionAttemptType.PhoneNumberOnboardVerifyOTP)
                .catchAllCause(cause =>
                  ZIO.logErrorCause(
                    s"Failed to delete phone number onboard OTP attempts for userID: [${authedUser.userID}]",
                    cause,
                  )
                )
            } yield ()
          else
            ZIO.fail(
              ServiceError.BadRequestError
                .OtpVerifyError(s"Wrong OTP provided for otpID: [${onboardVerifyPhoneNumberPostRequest.otpID}]")
            )
      } yield smithy.OnboardVerifyPhoneNumberPostResponse(
        onboardStage = smithy.OnboardStage.PhoneVerified
      )

    /** HTTP GET /onboard/verify/phone-number */
    override def onboardVerifyPhoneNumberGet(): ServiceTask[smithy.OnboardVerifyPhoneNumberGetResponse] =
      for {
        authedUser     <- authState.get
        userDetailsRow <- userManagementRepository
          .getUserDetails(authedUser.userID)
          .someOrFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"User details not found for userID: [${authedUser.userID}] or the user is archived"
            )
          )
        _ <- verifyOnboardStage(
          userID = userDetailsRow.userID,
          onboardStageUser = userDetailsRow.onboardStage,
          onboardStagesAllowed = OnboardStage.onboardVerifyPhoneNumberStages,
        )
        userOtpRow <-
          userOtpRepository
            .getUserOtpByUserID(authedUser.userID, OtpType.PhoneNumberOnboard)
            .someOrFail(
              ServiceError.UnauthorizedError.OtpVerificationFailedError(
                s"No OTP found for userID: [${authedUser.userID}] and otpType: [${OtpType.PhoneNumberOnboard}]"
              )
            )
        instantNow <- timeProvider.instantNow
        otpNearlyExpiredAt = userOtpRow.expiresAt.value
          .minusMillis(userOnboardConfig.otpPhoneNumberOnboardExpiryMargin.toMillis)
        _ <-
          if (!instantNow.isBefore(otpNearlyExpiredAt))
            userOtpRepository
              .deleteUserOtp(userOtpRow.otpID, userDetailsRow.userID, OtpType.PhoneNumberOnboard)
              .catchAllCause(cause =>
                ZIO.logErrorCause(
                  s"Failed to delete phone number onboard OTP for otpID: [${userOtpRow.otpID}], userID: [${authedUser.userID}]",
                  cause,
                )
              ) *> ZIO.fail(
              ServiceError.UnauthorizedError.OtpVerificationFailedError(
                s"OTP expired or nearly expired for otpID: [${userOtpRow.otpID}]"
              )
            )
          else ZIO.unit
      } yield smithy.OnboardVerifyPhoneNumberGetResponse(
        otpID = userOtpRow.otpID.value,
        otpExpiresInSeconds = userOtpRow.expiresAt.value.getEpochSecond - instantNow.getEpochSecond,
        otpResendInSeconds = math.max(
          OtpResendInSecondsMinimum,
          userOtpRow.createdAt.value
            .plusSeconds(userOnboardConfig.otpPhoneNumberOnboardResendAtOffset.toSeconds)
            .getEpochSecond - instantNow.getEpochSecond,
        ),
      )
  }

  private def observed(userOnboardService: smithy.UserOnboardService[ServiceTask]): smithy.UserOnboardService[Task] =
    new smithy.UserOnboardService[Task] {
      override def onboardPasswordPost(
          onboardPasswordPostRequestSmithy: smithy.OnboardPasswordPostRequest
      ): Task[smithy.OnboardPasswordPostResponse] =
        HttpErrorHandler.errorResponseHandler(
          userOnboardService.onboardPasswordPost(onboardPasswordPostRequestSmithy)
        )

      /** HTTP POST /onboard/details */
      override def onboardDetailsPost(
          onboardDetailsPostRequestSmithy: smithy.OnboardDetailsPostRequest
      ): Task[smithy.OnboardDetailsPostResponse] =
        HttpErrorHandler.errorResponseHandler(
          userOnboardService.onboardDetailsPost(onboardDetailsPostRequestSmithy)
        )

      /** HTTP POST /onboard/verify/phone-number */
      override def onboardVerifyPhoneNumberPost(
          onboardVerifyPhoneNumberPostRequestSmithy: smithy.OnboardVerifyPhoneNumberPostRequest
      ): Task[smithy.OnboardVerifyPhoneNumberPostResponse] =
        HttpErrorHandler.errorResponseHandler(
          userOnboardService.onboardVerifyPhoneNumberPost(onboardVerifyPhoneNumberPostRequestSmithy)
        )

      /** HTTP GET /onboard/verify/phone-number */
      override def onboardVerifyPhoneNumberGet(): Task[smithy.OnboardVerifyPhoneNumberGetResponse] =
        HttpErrorHandler.errorResponseHandler(
          userOnboardService.onboardVerifyPhoneNumberGet()
        )
    }

  val local = ZLayer.derive[UserOnboardServiceImpl].project[smithy.UserOnboardService[ServiceTask]](identity)

  val live = local >>> ZLayer.fromFunction(observed)
}
