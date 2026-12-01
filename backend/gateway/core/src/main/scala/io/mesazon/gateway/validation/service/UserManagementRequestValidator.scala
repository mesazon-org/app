package io.mesazon.gateway.validation.service

import cats.data.ValidatedNec
import cats.syntax.all.*
import io.mesazon.domain.gateway.*
import io.mesazon.domain.gateway.ServiceError.BadRequestError.InvalidFieldError
import io.mesazon.gateway.smithy
import io.mesazon.gateway.validation.domain.*
import zio.*

final class UserManagementRequestValidator(phoneNumberDomainValidator: PhoneNumberDomainValidator) {

  def validatedUserManagementUserPutRequest(
      request: smithy.UserManagementUserPutRequest
  ): IO[ServiceError.BadRequestError.ValidationError, UserManagementUserPutRequest] =
    toValidatedRequestIO(validateUserManagementUserPut(request))

  def validatedUserManagementUserPhoneNumberChangePutRequest(
      request: smithy.UserManagementUserPhoneNumberChangePutRequest
  ): IO[ServiceError.BadRequestError.ValidationError, UserManagementUserPhoneNumberChangePutRequest] =
    toValidatedRequestIO(validateUserManagementUserPhoneNumberChangePut(request))

  def validatedUserManagementUserPhoneNumberChangeConfirmPutRequest(
      request: smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest
  ): IO[ServiceError.BadRequestError.ValidationError, UserManagementUserPhoneNumberChangeConfirmPutRequest] =
    toValidatedRequestIO(validateUserManagementUserPhoneNumberChangeConfirmPut(request))

  private def validateUserManagementUserPut(
      request: smithy.UserManagementUserPutRequest
  ): UIO[ValidatedNec[InvalidFieldError, UserManagementUserPutRequest]] =
    ZIO.succeed(
      validateRequiredField("fullName", request.fullName, FullName.either).map(UserManagementUserPutRequest.apply)
    )

  private def validateUserManagementUserPhoneNumberChangePut(
      request: smithy.UserManagementUserPhoneNumberChangePutRequest
  ): UIO[ValidatedNec[InvalidFieldError, UserManagementUserPhoneNumberChangePutRequest]] =
    phoneNumberDomainValidator
      .validate(request.phoneNumber.phoneCountryCode, request.phoneNumber.phoneNationalNumber)
      .map(_.map(UserManagementUserPhoneNumberChangePutRequest.apply))

  private def validateUserManagementUserPhoneNumberChangeConfirmPut(
      request: smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest
  ): UIO[ValidatedNec[InvalidFieldError, UserManagementUserPhoneNumberChangeConfirmPutRequest]] =
    ZIO.succeed(
      (
        validateRequiredField("otpID", request.otpID, OtpID.either),
        validateRequiredField("otp", request.otp, Otp.either),
      ).mapN(UserManagementUserPhoneNumberChangeConfirmPutRequest.apply)
    )
}

object UserManagementRequestValidator {

  val live = ZLayer.derive[UserManagementRequestValidator]
}
