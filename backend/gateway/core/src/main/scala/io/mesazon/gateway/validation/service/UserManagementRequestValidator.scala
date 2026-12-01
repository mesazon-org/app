package io.mesazon.gateway.validation.service

import io.mesazon.domain.gateway.*
import io.mesazon.gateway.smithy
import io.mesazon.gateway.validation.domain.*
import zio.*

import scala.annotation.unused

final class UserManagementRequestValidator(@unused phoneNumberDomainValidator: PhoneNumberDomainValidator) {

  def validatedUserManagementUserPutRequest(
      request: smithy.UserManagementUserPutRequest
  ): IO[ServiceError.BadRequestError.ValidationError, UserManagementUserPutRequest] =
    ZIO.die(new NotImplementedError(s"validatedUserManagementUserPutRequest is not implemented: [$request]"))

  def validatedUserManagementUserPhoneNumberChangePutRequest(
      request: smithy.UserManagementUserPhoneNumberChangePutRequest
  ): IO[ServiceError.BadRequestError.ValidationError, UserManagementUserPhoneNumberChangePutRequest] =
    ZIO.die(
      new NotImplementedError(s"validatedUserManagementUserPhoneNumberChangePutRequest is not implemented: [$request]")
    )

  def validatedUserManagementUserPhoneNumberChangeConfirmPutRequest(
      request: smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest
  ): IO[ServiceError.BadRequestError.ValidationError, UserManagementUserPhoneNumberChangeConfirmPutRequest] =
    ZIO.die(
      new NotImplementedError(
        s"validatedUserManagementUserPhoneNumberChangeConfirmPutRequest is not implemented: [$request]"
      )
    )
}

object UserManagementRequestValidator {

  val live = ZLayer.derive[UserManagementRequestValidator]
}
