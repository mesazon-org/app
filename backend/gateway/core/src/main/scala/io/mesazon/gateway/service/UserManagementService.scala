package io.mesazon.gateway.service

import io.mesazon.clock.TimeProvider
import io.mesazon.gateway.clients.TwilioClient
import io.mesazon.gateway.config.UserManagementConfig
import io.mesazon.gateway.repository.*
import io.mesazon.gateway.state.AuthState
import io.mesazon.gateway.utils.OtpGenerator
import io.mesazon.gateway.validation.service.UserManagementRequestValidator
import io.mesazon.gateway.{smithy, HttpErrorHandler}
import zio.*

import scala.annotation.unused

object UserManagementService {

  private final class UserManagementServiceImpl(
      @unused userManagementConfig: UserManagementConfig,
      @unused authState: AuthState,
      @unused userDetailsRepository: UserDetailsRepository,
      @unused userManagementRepository: UserManagementRepository,
      @unused userActionAttemptRepository: UserActionAttemptRepository,
      @unused twilioClient: TwilioClient,
      @unused timeProvider: TimeProvider,
      @unused otpGenerator: OtpGenerator,
      @unused userManagementRequestValidator: UserManagementRequestValidator,
  ) extends smithy.UserManagementService[ServiceTask] {

    /** HTTP GET /user-management/user */
    override def userManagementUserGet(): ServiceTask[smithy.UserManagementUserGetResponse] =
      ZIO.die(new NotImplementedError("userManagementUserGet is not implemented"))

    /** HTTP PUT /user-management/user */
    override def userManagementUserPut(
        userManagementUserPutRequestSmithy: smithy.UserManagementUserPutRequest
    ): ServiceTask[Unit] =
      ZIO.die(
        new NotImplementedError(s"userManagementUserPut is not implemented: [$userManagementUserPutRequestSmithy]")
      )

    /** HTTP PUT /user-management/user/phone-number-change */
    override def userManagementUserPhoneNumberChangePut(
        userManagementUserPhoneNumberChangePutRequestSmithy: smithy.UserManagementUserPhoneNumberChangePutRequest
    ): ServiceTask[smithy.UserManagementUserPhoneNumberChangePutResponse] =
      ZIO.die(
        new NotImplementedError(
          s"userManagementUserPhoneNumberChangePut is not implemented: [$userManagementUserPhoneNumberChangePutRequestSmithy]"
        )
      )

    /** HTTP PUT /user-management/user/phone-number-change/confirm */
    override def userManagementUserPhoneNumberChangeConfirmPut(
        userManagementUserPhoneNumberChangeConfirmPutRequestSmithy: smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest
    ): ServiceTask[Unit] =
      ZIO.die(
        new NotImplementedError(
          s"userManagementUserPhoneNumberChangeConfirmPut is not implemented: [$userManagementUserPhoneNumberChangeConfirmPutRequestSmithy]"
        )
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

      /** HTTP PUT /user-management/user/phone-number-change */
      override def userManagementUserPhoneNumberChangePut(
          userManagementUserPhoneNumberChangePutRequestSmithy: smithy.UserManagementUserPhoneNumberChangePutRequest
      ): Task[smithy.UserManagementUserPhoneNumberChangePutResponse] =
        HttpErrorHandler.errorResponseHandler(
          userManagementService.userManagementUserPhoneNumberChangePut(
            userManagementUserPhoneNumberChangePutRequestSmithy
          )
        )

      /** HTTP PUT /user-management/user/phone-number-change/confirm */
      override def userManagementUserPhoneNumberChangeConfirmPut(
          userManagementUserPhoneNumberChangeConfirmPutRequestSmithy: smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest
      ): Task[Unit] =
        HttpErrorHandler.errorResponseHandler(
          userManagementService.userManagementUserPhoneNumberChangeConfirmPut(
            userManagementUserPhoneNumberChangeConfirmPutRequestSmithy
          )
        )
    }

  val local = ZLayer.derive[UserManagementServiceImpl].project[smithy.UserManagementService[ServiceTask]](identity)

  val live = local >>> ZLayer.fromFunction(observed)
}
