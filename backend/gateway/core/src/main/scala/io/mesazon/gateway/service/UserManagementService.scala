package io.mesazon.gateway.service

import io.github.iltotore.iron.chimney.given
import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.clients.TwilioClient
import io.mesazon.gateway.config.UserManagementConfig
import io.mesazon.gateway.repository.*
import io.mesazon.gateway.state.AuthState
import io.mesazon.gateway.utils.OtpGenerator
import io.mesazon.gateway.validation.service.UserManagementRequestValidator
import io.mesazon.gateway.{smithy, HttpErrorHandler}
import io.scalaland.chimney.dsl.*
import zio.*

object UserManagementService {

  private final class UserManagementServiceImpl(
      userManagementConfig: UserManagementConfig,
      authState: AuthState,
      userDetailsRepository: UserDetailsRepository,
      userOtpRepository: UserOtpRepository,
      userActionAttemptRepository: UserActionAttemptRepository,
      twilioClient: TwilioClient,
      timeProvider: TimeProvider,
      otpGenerator: OtpGenerator,
      userManagementRequestValidator: UserManagementRequestValidator,
  ) extends smithy.UserManagementService[ServiceTask] {

    /** HTTP GET /user-management/user */
    override def userManagementUserGet(): ServiceTask[smithy.UserManagementUserGetResponse] =
      for {
        authedUser     <- authState.get
        userDetailsRow <- userDetailsRepository
          .getUserDetails(authedUser.userID)
          .someOrFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"User details not found for userID: [${authedUser.userID}]"
            )
          )
        fullName <- ZIO
          .fromOption(userDetailsRow.fullName)
          .orElseFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"Full name not found for userID: [${authedUser.userID}]"
            )
          )
        phoneNumber <- ZIO
          .fromOption(userDetailsRow.phoneNumber)
          .orElseFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"Phone number not found for userID: [${authedUser.userID}]"
            )
          )
      } yield userDetailsRow
        .into[smithy.UserManagementUserGetResponse]
        .withFieldConst(_.fullName, fullName.value)
        .withFieldConst(_.phoneNumber, phoneNumber.transformInto[smithy.PhoneNumberRequest])
        .transform

    /** HTTP PUT /user-management/user */
    override def userManagementUserPut(
        userManagementUserPutRequestSmithy: smithy.UserManagementUserPutRequest
    ): ServiceTask[Unit] =
      for {
        authedUser                   <- authState.get
        userManagementUserPutRequest <- userManagementRequestValidator
          .validatedUserManagementUserPutRequest(userManagementUserPutRequestSmithy)
        _ <- userDetailsRepository.updateUserDetailsOptional(
          authedUser.userID,
          fullNameOptUpdate = Some(userManagementUserPutRequest.fullName),
        )
      } yield ()

    /** HTTP PUT /user-management/user/phone-number */
    override def userManagementUserPhoneNumberPut(
        userManagementUserPhoneNumberPutRequestSmithy: smithy.UserManagementUserPhoneNumberPutRequest
    ): ServiceTask[smithy.UserManagementUserPhoneNumberPutResponse] =
      for {
        authedUser                              <- authState.get
        userManagementUserPhoneNumberPutRequest <- userManagementRequestValidator
          .validatedUserManagementUserPhoneNumberPutRequest(userManagementUserPhoneNumberPutRequestSmithy)
        phoneNumber = userManagementUserPhoneNumberPutRequest.phoneNumber
        userDetailsRow <- userDetailsRepository
          .getUserDetails(authedUser.userID)
          .someOrFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"User details not found for userID: [${authedUser.userID}]"
            )
          )
        phoneNumberCurrent <- ZIO
          .fromOption(userDetailsRow.phoneNumber)
          .orElseFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"Phone number not found for userID: [${authedUser.userID}]"
            )
          )
        _ <- ZIO.when(phoneNumber.phoneNumberE164 == phoneNumberCurrent.phoneNumberE164)(
          ZIO.fail(
            ServiceError.BadRequestError.ValidationError(
              List(
                ServiceError.BadRequestError.InvalidFieldError(
                  "phoneNumber",
                  "The phone number is already on this account",
                  List(phoneNumber.phoneNumberE164.value),
                )
              )
            )
          )
        )
        userOtpRowOpt <- userOtpRepository.getUserOtpByUserID(authedUser.userID, OtpType.PhoneNumberChange)
        instantNow    <- timeProvider.instantNow
        _             <- ZIO.foreachDiscard(userOtpRowOpt) { userOtpRow =>
          val otpResendAllowedAt = userOtpRow.createdAt.value
            .plusSeconds(userManagementConfig.otpPhoneNumberChangeResendAtOffset.toSeconds)
          ZIO.when(instantNow.isBefore(otpResendAllowedAt))(
            ZIO.fail(
              ServiceError.TooManyRequestsError.OtpResendNotAllowedError(
                authedUser.userID,
                OtpType.PhoneNumberChange,
                otpResendAllowedAt,
              )
            )
          )
        }
        // getAndIncreaseUserActionAttempt returns the counter as it was before this request, so `attempts` is this
        // request's 1-based number within the window and `createdAt` is when the window's first request was counted
        userActionAttemptRowRequestCounted <- userActionAttemptRepository.getAndIncreaseUserActionAttempt(
          authedUser.userID,
          ActionAttemptType.PhoneNumberChangeRequest,
        )
        userActionAttemptRowRequest <-
          if (
            instantNow.isBefore(
              userActionAttemptRowRequestCounted.createdAt.value
                .plusSeconds(userManagementConfig.phoneNumberChangeRequestAttemptsWindow.toSeconds)
            )
          ) ZIO.succeed(userActionAttemptRowRequestCounted)
          else
            userActionAttemptRepository.deleteUserActionAttempt(
              authedUser.userID,
              ActionAttemptType.PhoneNumberChangeRequest,
            ) *> userActionAttemptRepository.getAndIncreaseUserActionAttempt(
              authedUser.userID,
              ActionAttemptType.PhoneNumberChangeRequest,
            )
        _ <- ZIO.when(
          userActionAttemptRowRequest.attempts.value > userManagementConfig.phoneNumberChangeRequestMaxAttempts
        )(
          ZIO.fail(
            ServiceError.TooManyRequestsError.OtpRequestLimitReachedError(
              authedUser.userID,
              OtpType.PhoneNumberChange,
              userManagementConfig.phoneNumberChangeRequestMaxAttempts,
              userActionAttemptRowRequest.createdAt.value
                .plusSeconds(userManagementConfig.phoneNumberChangeRequestAttemptsWindow.toSeconds),
            )
          )
        )
        _ <- userActionAttemptRepository.deleteUserActionAttempt(
          authedUser.userID,
          ActionAttemptType.PhoneNumberChangeVerifyOTP,
        )
        otp <- otpGenerator.generateOtp
        _   <- ZIO.unlessDiscard(userManagementConfig.isDev)(
          twilioClient
            .sendOtpSms(phoneNumber.phoneNumberE164, otp)
            .retry(
              Schedule.recurs(userManagementConfig.sendPhoneNumberChangeOtpMaxRetries) && Schedule
                .exponential(userManagementConfig.sendPhoneNumberChangeOtpRetryDelay)
            )
        )
        userOtpRow <- userOtpRepository.upsertUserOtp(
          authedUser.userID,
          OtpType.PhoneNumberChange,
          otp,
          ExpiresAt(instantNow.plusSeconds(userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds)),
          Some(UserOtpData.PhoneNumberChange(phoneNumber)),
        )
      } yield smithy.UserManagementUserPhoneNumberPutResponse(
        otpID = userOtpRow.otpID.value,
        otpExpiresInSeconds = userManagementConfig.otpPhoneNumberChangeExpiresAtOffset.toSeconds,
        otpResendInSeconds = userManagementConfig.otpPhoneNumberChangeResendAtOffset.toSeconds,
      )

    /** HTTP PUT /user-management/user/phone-number/verify */
    override def userManagementUserPhoneNumberVerifyPut(
        userManagementUserPhoneNumberVerifyPutRequestSmithy: smithy.UserManagementUserPhoneNumberVerifyPutRequest
    ): ServiceTask[Unit] =
      for {
        authedUser                                    <- authState.get
        userManagementUserPhoneNumberVerifyPutRequest <- userManagementRequestValidator
          .validatedUserManagementUserPhoneNumberVerifyPutRequest(
            userManagementUserPhoneNumberVerifyPutRequestSmithy
          )
        userOtpRow <- userOtpRepository
          .getUserOtp(
            userManagementUserPhoneNumberVerifyPutRequest.otpID,
            authedUser.userID,
            OtpType.PhoneNumberChange,
          )
          .someOrFail(
            ServiceError.UnauthorizedError.OtpVerificationFailedError(
              s"No OTP found for otpID: [${userManagementUserPhoneNumberVerifyPutRequest.otpID}]"
            )
          )
        userActionAttemptRow <- userActionAttemptRepository.getAndIncreaseUserActionAttempt(
          userID = authedUser.userID,
          actionAttemptType = ActionAttemptType.PhoneNumberChangeVerifyOTP,
        )
        _ <-
          if (userActionAttemptRow.attempts.value > userManagementConfig.otpVerifyAttemptsMaxRetries)
            userOtpRepository
              .deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, userOtpRow.otpType)
              .catchAllCause(cause =>
                ZIO.logErrorCause(
                  s"Failed to delete phone number change OTP for otpID: [${userOtpRow.otpID}], userID: [${authedUser.userID}]",
                  cause,
                )
              ) *> ZIO.fail(
              ServiceError.UnauthorizedError.OtpVerificationFailedError(
                s"OTP validation attempts exceeded for otpID: [${userOtpRow.otpID}]: attempts [${userActionAttemptRow.attempts.value}] reached max [${userManagementConfig.otpVerifyAttemptsMaxRetries}]"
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
                  s"Failed to delete phone number change OTP for otpID: [${userOtpRow.otpID}], userID: [${authedUser.userID}]",
                  cause,
                )
              ) *> ZIO.fail(
              ServiceError.UnauthorizedError.OtpVerificationFailedError(
                s"Expired OTP provided for otpID: [${userOtpRow.otpID}]"
              )
            )
          else if (
            userOtpRow.otp == userManagementUserPhoneNumberVerifyPutRequest.otp || verifyOtpInDev(
              userManagementUserPhoneNumberVerifyPutRequest.otp,
              userManagementConfig.isDev,
            )
          )
            for {
              phoneNumber <- ZIO
                .fromOption(userOtpRow.data.collect { case UserOtpData.PhoneNumberChange(phoneNumber) =>
                  phoneNumber
                })
                .orElseFail(
                  ServiceError.InternalServerError.UnexpectedError(
                    s"Phone number change OTP has no phone number for otpID: [${userOtpRow.otpID}]"
                  )
                )
              _ <- userDetailsRepository
                .updateUserDetailsOptional(
                  authedUser.userID,
                  phoneNumberOptUpdate = Some(phoneNumber),
                )
                .catchSome { case uniqueConstraintViolation: ServiceError.ConflictError.UniqueConstraintViolation =>
                  userOtpRepository
                    .deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, OtpType.PhoneNumberChange)
                    .catchAllCause(cause =>
                      ZIO.logErrorCause(
                        s"Failed to delete phone number change OTP for otpID: [${userOtpRow.otpID}], userID: [${authedUser.userID}]",
                        cause,
                      )
                    ) *> ZIO.fail(uniqueConstraintViolation)
                }
              _ <- userOtpRepository
                .deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, OtpType.PhoneNumberChange)
                .catchAllCause(cause =>
                  ZIO.logErrorCause(
                    s"Failed to delete phone number change OTP for otpID: [${userOtpRow.otpID}], userID: [${authedUser.userID}]",
                    cause,
                  )
                )
              _ <- userActionAttemptRepository
                .deleteUserActionAttempt(authedUser.userID, ActionAttemptType.PhoneNumberChangeVerifyOTP)
                .catchAllCause(cause =>
                  ZIO.logErrorCause(
                    s"Failed to delete phone number change OTP attempts for userID: [${authedUser.userID}]",
                    cause,
                  )
                )
            } yield ()
          else
            ZIO.fail(
              ServiceError.BadRequestError.OtpVerifyError(
                s"Wrong OTP provided for otpID: [${userManagementUserPhoneNumberVerifyPutRequest.otpID}]"
              )
            )
      } yield ()
  }

  private def observed(
      userManagementService: smithy.UserManagementService[ServiceTask]
  ): smithy.UserManagementService[Task] =
    new smithy.UserManagementService[Task] {

      /** HTTP GET /user-management/user */
      override def userManagementUserGet(): Task[smithy.UserManagementUserGetResponse] =
        HttpErrorHandler.errorResponseHandler(
          userManagementService.userManagementUserGet()
        )

      /** HTTP PUT /user-management/user */
      override def userManagementUserPut(
          userManagementUserPutRequestSmithy: smithy.UserManagementUserPutRequest
      ): Task[Unit] =
        HttpErrorHandler.errorResponseHandler(
          userManagementService.userManagementUserPut(userManagementUserPutRequestSmithy)
        )

      /** HTTP PUT /user-management/user/phone-number */
      override def userManagementUserPhoneNumberPut(
          userManagementUserPhoneNumberPutRequestSmithy: smithy.UserManagementUserPhoneNumberPutRequest
      ): Task[smithy.UserManagementUserPhoneNumberPutResponse] =
        HttpErrorHandler.errorResponseHandler(
          userManagementService.userManagementUserPhoneNumberPut(
            userManagementUserPhoneNumberPutRequestSmithy
          )
        )

      /** HTTP PUT /user-management/user/phone-number/verify */
      override def userManagementUserPhoneNumberVerifyPut(
          userManagementUserPhoneNumberVerifyPutRequestSmithy: smithy.UserManagementUserPhoneNumberVerifyPutRequest
      ): Task[Unit] =
        HttpErrorHandler.errorResponseHandler(
          userManagementService.userManagementUserPhoneNumberVerifyPut(
            userManagementUserPhoneNumberVerifyPutRequestSmithy
          )
        )
    }

  val local = ZLayer.derive[UserManagementServiceImpl].project[smithy.UserManagementService[ServiceTask]](identity)

  val live = local >>> ZLayer.fromFunction(observed)
}
