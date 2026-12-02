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
        // Runs unconditionally, before the OTP branch, so a colliding phone number is rejected via the
        // uq_user_details_phone_number constraint before anything else on this request happens - regardless of
        // whether the OTP below ends up reused or freshly generated. The unique-constraint check is otherwise
        // never race-safe to pre-check separately, so this real write both persists the details and doubles as
        // the conflict check.
        _ <- userManagementRepository.updateUserDetails(
          authedUser.userID,
          OnboardStage.PhoneVerification,
          Some(onboardDetailsPostRequest.fullName),
          Some(onboardDetailsPostRequest.phoneNumber),
        )
        instantNow    <- timeProvider.instantNow
        userOtpRowOpt <- userOtpRepository.getUserOtpByUserID(authedUser.userID, OtpType.PhoneVerification)
        (userOtpRowNew, otpExpiresInSeconds) <- userOtpRowOpt match {
          case Some(userOtpRow)
              if userOtpRow.expiresAt.value
                .minusSeconds(userOnboardConfig.otpPhoneVerificationResendCooldown.toSeconds)
                .isAfter(instantNow) =>
            val otpExpiresInSeconds = userOtpRow.expiresAt.value.getEpochSecond - instantNow.getEpochSecond
            ZIO.succeed((userOtpRow, otpExpiresInSeconds))
          case _ =>
            for {
              otp        <- otpGenerator.generateOtp
              userOtpRow <- userOtpRepository.upsertUserOtp(
                authedUser.userID,
                OtpType.PhoneVerification,
                otp,
                ExpiresAt(instantNow.plusSeconds(userOnboardConfig.otpPhoneVerificationExpiresAtOffset.toSeconds)),
                None,
              )
              _ <- userActionAttemptRepository.deleteUserActionAttempt(
                authedUser.userID,
                ActionAttemptType.PhoneVerificationVerifyOTP,
              )
              _ <- ZIO.unlessDiscard(userOnboardConfig.isDev)(
                twilioClient
                  .sendOtpSms(onboardDetailsPostRequest.phoneNumber.phoneNumberE164, userOtpRow.otp)
                  .retry(
                    Schedule.recurs(userOnboardConfig.sendPhoneVerificationOtpMaxRetries) && Schedule
                      .exponential(userOnboardConfig.sendPhoneVerificationOtpRetryDelay)
                  )
              )
            } yield (userOtpRow, userOnboardConfig.otpPhoneVerificationExpiresAtOffset.toSeconds)
        }
      } yield smithy.OnboardDetailsPostResponse(
        onboardStage = smithy.OnboardStage.PhoneVerification,
        otpID = userOtpRowNew.otpID.value,
        otpExpiresInSeconds = otpExpiresInSeconds,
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
          .getUserOtp(onboardVerifyPhoneNumberPostRequest.otpID, authedUser.userID, OtpType.PhoneVerification)
          .someOrFail(
            ServiceError.UnauthorizedError
              .OtpVerificationFailedError(s"No OTP found for otpID: [${onboardVerifyPhoneNumberPostRequest.otpID}]")
          )
        userActionAttemptRow <- userActionAttemptRepository.getAndIncreaseUserActionAttempt(
          userID = authedUser.userID,
          actionAttemptType = ActionAttemptType.PhoneVerificationVerifyOTP,
        )
        _ <-
          if (userActionAttemptRow.attempts.value > userOnboardConfig.otpVerifyAttemptsMaxRetries)
            userOtpRepository
              .deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, userOtpRow.otpType) *> ZIO.fail(
              ServiceError.UnauthorizedError.OtpVerificationFailedError(
                s"OTP validation attempts exceeded for otpID: [${userOtpRow.otpID}]: attempts [${userActionAttemptRow.attempts.value}] reached max [${userOnboardConfig.otpVerifyAttemptsMaxRetries}]"
              )
            )
          else ZIO.unit
        instantNow <- timeProvider.instantNow
        _          <-
          if (userOtpRow.expiresAt.value.isBefore(instantNow))
            userOtpRepository.deleteUserOtp(
              userOtpRow.otpID,
              userOtpRow.userID,
              userOtpRow.otpType,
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
            userManagementRepository.updateUserDetails(
              authedUser.userID,
              OnboardStage.PhoneVerified,
            ) *> userOtpRepository.deleteUserOtp(
              userOtpRow.otpID,
              userOtpRow.userID,
              OtpType.PhoneVerification,
            ) *> userActionAttemptRepository.deleteUserActionAttempt(
              authedUser.userID,
              ActionAttemptType.PhoneVerificationVerifyOTP,
            )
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
            .getUserOtpByUserID(authedUser.userID, OtpType.PhoneVerification)
            .someOrFail(
              ServiceError.UnauthorizedError.OtpVerificationFailedError(
                s"No OTP found for userID: [${authedUser.userID}] and otpType: [${OtpType.PhoneVerification}]"
              )
            )
        instantNow <- timeProvider.instantNow
        _          <-
          if (
            userOtpRow.expiresAt.value
              .minusSeconds(userOnboardConfig.otpPhoneVerificationResendCooldown.toSeconds)
              .isBefore(instantNow)
          )
            userOtpRepository
              .deleteUserOtp(userOtpRow.otpID, userDetailsRow.userID, OtpType.PhoneVerification) *> ZIO.fail(
              ServiceError.UnauthorizedError.OtpVerificationFailedError(
                s"OTP expired for otpID: [${userOtpRow.otpID}]"
              )
            )
          else ZIO.unit
      } yield smithy.OnboardVerifyPhoneNumberGetResponse(
        otpID = userOtpRow.otpID.value,
        otpExpiresInSeconds = userOtpRow.expiresAt.value.getEpochSecond - instantNow.getEpochSecond,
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
