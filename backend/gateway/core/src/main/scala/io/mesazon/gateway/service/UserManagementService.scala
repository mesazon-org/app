package io.mesazon.gateway.service

import io.github.iltotore.iron.chimney.given
import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.clients.{EmailClient, TwilioClient}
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
      userManagementRepository: UserManagementRepository,
      userOtpRepository: UserOtpRepository,
      userActionAttemptRepository: UserActionAttemptRepository,
      organizationManagementRepository: OrganizationManagementRepository,
      userTokenRepository: UserTokenRepository,
      userCredentialsRepository: UserCredentialsRepository,
      twilioClient: TwilioClient,
      emailClient: EmailClient,
      timeProvider: TimeProvider,
      otpGenerator: OtpGenerator,
      passwordService: PasswordService,
      jwtService: JwtService,
      userManagementRequestValidator: UserManagementRequestValidator,
  ) extends smithy.UserManagementService[ServiceTask] {

    private def verifyNoActiveOrganizationOwned(userID: UserID): IO[ServiceError, Unit] =
      for {
        organizationAndUserDetailsRows <- organizationManagementRepository.getUserOrganizations(userID)
        organizationIDsOwned = organizationAndUserDetailsRows
          .filter(_.userRole == OrganizationUserRole.Owner)
          .map(_.organizationID)
        _ <- ZIO.when(organizationIDsOwned.nonEmpty)(
          ZIO.fail(
            ServiceError.ForbiddenError.InvalidAction(
              "archiveUserDetails",
              s"User [$userID] owns organizations [${organizationIDsOwned.mkString(", ")}]; hand over ownership or archive them first",
            )
          )
        )
      } yield ()

    /** HTTP GET /user-management/user */
    override def userManagementUserGet(): ServiceTask[smithy.UserManagementUserGetResponse] =
      for {
        authedUser     <- authState.get
        userDetailsRow <- userManagementRepository
          .getUserDetails(authedUser.userID)
          .someOrFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"User details not found for userID: [${authedUser.userID}] or the user is archived"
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
        _ <- userManagementRepository.updateUserDetailsOptional(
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
        userDetailsRow <- userManagementRepository
          .getUserDetails(authedUser.userID)
          .someOrFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"User details not found for userID: [${authedUser.userID}] or the user is archived"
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
                  FieldInfo.fromPathSegments("phoneNumber"),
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
          val otpNearlyExpiredAt = userOtpRow.expiresAt.value
            .minusMillis(userManagementConfig.otpPhoneNumberChangeExpiryMargin.toMillis)
          ZIO.when(instantNow.isBefore(otpResendAllowedAt) && instantNow.isBefore(otpNearlyExpiredAt))(
            ZIO.fail(
              ServiceError.TooManyRequestsError.OtpResendNotAllowedError(
                authedUser.userID,
                OtpType.PhoneNumberChange,
                otpResendAllowedAt,
              )
            )
          )
        }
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
            userActionAttemptRepository.resetUserActionAttempt(
              userActionAttemptRowRequestCounted.actionAttemptID,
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
        otp      <- otpGenerator.generateOtp
        isUnique <- userManagementRepository.isUniqueUserPhoneNumber(phoneNumber.phoneNumberE164)
        _        <- ZIO.unlessDiscard(userManagementConfig.isDev || !isUnique)(
          twilioClient
            .sendOtpSms(phoneNumber.phoneNumberE164, otp)
            .retry(
              Schedule.recurs(userManagementConfig.sendPhoneNumberChangeOtpMaxRetries) && Schedule
                .exponential(userManagementConfig.sendPhoneNumberChangeOtpRetryDelay)
            )
        )
        _ <- userActionAttemptRepository.deleteUserActionAttempt(
          authedUser.userID,
          ActionAttemptType.PhoneNumberChangeVerifyOTP,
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
              _ <- userManagementRepository
                .updateUserDetailsOptional(
                  authedUser.userID,
                  phoneNumberOptUpdate = Some(phoneNumber),
                )
                .catchSome { case uniqueConstraintViolation: ServiceError.ConflictError.UniqueConstraintViolation =>
                  userOtpRepository
                    .deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, userOtpRow.otpType)
                    .catchAllCause(cause =>
                      ZIO.logErrorCause(
                        s"Failed to delete phone number change OTP for otpID: [${userOtpRow.otpID}], userID: [${authedUser.userID}]",
                        cause,
                      )
                    ) *> ZIO.fail(uniqueConstraintViolation)
                }
              _ <- userOtpRepository
                .deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, userOtpRow.otpType)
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

    /** HTTP PUT /user-management/user/archive */
    override def userManagementUserArchivePut(): ServiceTask[smithy.UserManagementUserArchivePutResponse] =
      for {
        authedUser    <- authState.get
        _             <- verifyNoActiveOrganizationOwned(authedUser.userID)
        userOtpRowOpt <- userOtpRepository.getUserOtpByUserID(authedUser.userID, OtpType.UserArchive)
        instantNow    <- timeProvider.instantNow
        _             <- ZIO.foreachDiscard(userOtpRowOpt) { userOtpRow =>
          val otpResendAllowedAt = userOtpRow.createdAt.value
            .plusSeconds(userManagementConfig.otpUserArchiveResendAtOffset.toSeconds)
          ZIO.when(instantNow.isBefore(otpResendAllowedAt))(
            ZIO.fail(
              ServiceError.TooManyRequestsError.OtpResendNotAllowedError(
                authedUser.userID,
                OtpType.UserArchive,
                otpResendAllowedAt,
              )
            )
          )
        }
        userDetailsRow <- userManagementRepository
          .getUserDetails(authedUser.userID)
          .someOrFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"User details not found for userID: [${authedUser.userID}] or the user is archived"
            )
          )
        otp <- otpGenerator.generateOtp
        _   <- emailClient
          .sendUserArchiveOtpEmail(userDetailsRow.email, otp)
          .retry(
            Schedule.recurs(userManagementConfig.sendUserArchiveOtpEmailMaxRetries) && Schedule
              .exponential(userManagementConfig.sendUserArchiveOtpEmailRetryDelay)
          )
        _ <- userActionAttemptRepository.deleteUserActionAttempt(
          authedUser.userID,
          ActionAttemptType.UserArchiveVerifyOTP,
        )
        userOtpRow <- userOtpRepository.upsertUserOtp(
          authedUser.userID,
          OtpType.UserArchive,
          otp,
          ExpiresAt(instantNow.plusSeconds(userManagementConfig.otpUserArchiveExpiresAtOffset.toSeconds)),
          None,
        )
      } yield smithy.UserManagementUserArchivePutResponse(
        otpID = userOtpRow.otpID.value,
        otpExpiresInSeconds = userManagementConfig.otpUserArchiveExpiresAtOffset.toSeconds,
        otpResendInSeconds = userManagementConfig.otpUserArchiveResendAtOffset.toSeconds,
      )

    /** HTTP PUT /user-management/user/archive/verify */
    override def userManagementUserArchiveVerifyPut(
        userManagementUserArchiveVerifyPutRequestSmithy: smithy.UserManagementUserArchiveVerifyPutRequest
    ): ServiceTask[Unit] =
      for {
        authedUser                                <- authState.get
        userManagementUserArchiveVerifyPutRequest <- userManagementRequestValidator
          .validatedUserManagementUserArchiveVerifyPutRequest(userManagementUserArchiveVerifyPutRequestSmithy)
        userOtpRow <- userOtpRepository
          .getUserOtp(
            userManagementUserArchiveVerifyPutRequest.otpID,
            authedUser.userID,
            OtpType.UserArchive,
          )
          .someOrFail(
            ServiceError.UnauthorizedError.OtpVerificationFailedError(
              s"No OTP found for otpID: [${userManagementUserArchiveVerifyPutRequest.otpID}]"
            )
          )
        userActionAttemptRow <- userActionAttemptRepository.getAndIncreaseUserActionAttempt(
          userID = authedUser.userID,
          actionAttemptType = ActionAttemptType.UserArchiveVerifyOTP,
        )
        _ <-
          if (userActionAttemptRow.attempts.value > userManagementConfig.otpVerifyAttemptsMaxRetries)
            userOtpRepository
              .deleteUserOtp(userOtpRow.otpID, userOtpRow.userID, userOtpRow.otpType)
              .catchAllCause(cause =>
                ZIO.logErrorCause(
                  s"Failed to delete user archive OTP for otpID: [${userOtpRow.otpID}], userID: [${authedUser.userID}]",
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
                  s"Failed to delete user archive OTP for otpID: [${userOtpRow.otpID}], userID: [${authedUser.userID}]",
                  cause,
                )
              ) *> ZIO.fail(
              ServiceError.UnauthorizedError.OtpVerificationFailedError(
                s"Expired OTP provided for otpID: [${userOtpRow.otpID}]"
              )
            )
          else if (
            userOtpRow.otp == userManagementUserArchiveVerifyPutRequest.otp || verifyOtpInDev(
              userManagementUserArchiveVerifyPutRequest.otp,
              userManagementConfig.isDev,
            )
          )
            for {
              userDetailsRow <- userManagementRepository
                .getUserDetails(authedUser.userID)
                .someOrFail(
                  ServiceError.InternalServerError.UnexpectedError(
                    s"User details not found for userID: [${authedUser.userID}] or the user is archived"
                  )
                )
              _ <- verifyNoActiveOrganizationOwned(authedUser.userID)
              _ <- userTokenRepository.deleteAllUserTokens(authedUser.userID)
              _ <- userManagementRepository.archiveUserDetails(authedUser.userID)
              _ <- emailClient
                .sendUserArchivedEmail(userDetailsRow.email)
                .retry(
                  Schedule.recurs(userManagementConfig.sendUserArchivedEmailMaxRetries) && Schedule
                    .exponential(userManagementConfig.sendUserArchivedEmailRetryDelay)
                )
                .catchAllCause(cause =>
                  ZIO.logErrorCause(
                    s"Failed to send user archived email for userID: [${authedUser.userID}]",
                    cause,
                  )
                )
            } yield ()
          else
            ZIO.fail(
              ServiceError.BadRequestError.OtpVerifyError(
                s"Wrong OTP provided for otpID: [${userManagementUserArchiveVerifyPutRequest.otpID}]"
              )
            )
      } yield ()

    /** HTTP PUT /user-management/user/sign-out */
    override def userManagementUserSignOutPut(): ServiceTask[Unit] =
      for {
        authedUser <- authState.get
        _          <- userTokenRepository.deleteAllUserTokens(authedUser.userID)
      } yield ()

    /** HTTP PUT /user-management/user/password */
    override def userManagementUserPasswordPut(
        userManagementUserPasswordPutRequestSmithy: smithy.UserManagementUserPasswordPutRequest
    ): ServiceTask[smithy.UserManagementUserPasswordPutResponse] =
      for {
        authedUser                           <- authState.get
        userManagementUserPasswordPutRequest <- userManagementRequestValidator
          .validatedUserManagementUserPasswordPutRequest(userManagementUserPasswordPutRequestSmithy)
        userActionAttemptRow <- userActionAttemptRepository.getAndIncreaseUserActionAttempt(
          authedUser.userID,
          ActionAttemptType.PasswordChange,
        )
        instantNow <- timeProvider.instantNow
        _          <- ZIO.when(
          userActionAttemptRow.attempts.value > userManagementConfig.passwordChangeAttemptsMax &&
            userActionAttemptRow.updatedAt.value
              .plusSeconds(userManagementConfig.passwordChangeAttemptsBlockDuration.toSeconds)
              .isAfter(instantNow)
        )(
          ZIO.fail(
            ServiceError.TooManyRequestsError.PasswordChangeTooManyAttemptsError(
              authedUser.userID,
              ActionAttemptType.PasswordChange,
              userManagementConfig.passwordChangeAttemptsBlockDuration.toSeconds,
            )
          )
        )
        userCredentialsRow <- userCredentialsRepository
          .getUserCredentials(authedUser.userID)
          .someOrFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"User credentials not found for userID: [${authedUser.userID}]"
            )
          )
        isPasswordOldVerified <- passwordService.verifyPassword(
          userManagementUserPasswordPutRequest.passwordOld,
          userCredentialsRow.passwordHash,
        )
        _ <- ZIO.unless(isPasswordOldVerified)(
          ZIO.fail(ServiceError.BadRequestError.PasswordChangeInvalidCredentialsError(authedUser.userID))
        )
        _ <- userActionAttemptRepository.deleteUserActionAttempt(
          authedUser.userID,
          ActionAttemptType.PasswordChange,
        )
        userDetailsRow <- userManagementRepository
          .getUserDetails(authedUser.userID)
          .someOrFail(
            ServiceError.InternalServerError.UnexpectedError(
              s"User details not found for userID: [${authedUser.userID}] or the user is archived"
            )
          )
        passwordHashNew <- passwordService.hashPassword(userManagementUserPasswordPutRequest.passwordNew)
        _               <- userTokenRepository.deleteAllUserTokens(authedUser.userID)
        _               <- userCredentialsRepository.updateUserCredentials(authedUser.userID, passwordHashNew)
        accessJwt       <- jwtService.generateAccessToken(authedUser.userID)
        refreshJwt      <- jwtService.generateRefreshToken(authedUser.userID)
        _               <- userTokenRepository.upsertUserToken(
          tokenID = refreshJwt.tokenID,
          userID = authedUser.userID,
          tokenType = TokenType.RefreshToken,
          expiresAt = refreshJwt.expiresAt,
        )
        _ <- emailClient
          .sendPasswordChangeConfirmationEmail(userDetailsRow.email)
          .retry(
            Schedule.recurs(userManagementConfig.sendPasswordChangeConfirmationEmailMaxRetries) && Schedule
              .exponential(userManagementConfig.sendPasswordChangeConfirmationEmailRetryDelay)
          )
          .catchAllCause(cause =>
            ZIO.logErrorCause(
              s"Failed to send password change confirmation email for userID: [${authedUser.userID}]",
              cause,
            )
          )
      } yield smithy.UserManagementUserPasswordPutResponse(
        accessToken = accessJwt.accessToken.value,
        accessTokenExpiresInSeconds = accessJwt.expiresIn.toSeconds,
        refreshToken = refreshJwt.refreshToken.value,
      )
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

      /** HTTP PUT /user-management/user/archive */
      override def userManagementUserArchivePut(): Task[smithy.UserManagementUserArchivePutResponse] =
        HttpErrorHandler.errorResponseHandler(
          userManagementService.userManagementUserArchivePut()
        )

      /** HTTP PUT /user-management/user/archive/verify */
      override def userManagementUserArchiveVerifyPut(
          userManagementUserArchiveVerifyPutRequestSmithy: smithy.UserManagementUserArchiveVerifyPutRequest
      ): Task[Unit] =
        HttpErrorHandler.errorResponseHandler(
          userManagementService.userManagementUserArchiveVerifyPut(
            userManagementUserArchiveVerifyPutRequestSmithy
          )
        )

      /** HTTP PUT /user-management/user/sign-out */
      override def userManagementUserSignOutPut(): Task[Unit] =
        HttpErrorHandler.errorResponseHandler(
          userManagementService.userManagementUserSignOutPut()
        )

      /** HTTP PUT /user-management/user/password */
      override def userManagementUserPasswordPut(
          userManagementUserPasswordPutRequestSmithy: smithy.UserManagementUserPasswordPutRequest
      ): Task[smithy.UserManagementUserPasswordPutResponse] =
        HttpErrorHandler.errorResponseHandler(
          userManagementService.userManagementUserPasswordPut(userManagementUserPasswordPutRequestSmithy)
        )
    }

  val local = ZLayer.derive[UserManagementServiceImpl].project[smithy.UserManagementService[ServiceTask]](identity)

  val live = local >>> ZLayer.fromFunction(observed)
}
