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

  def validatedUserManagementUserPhoneNumberPutRequest(
      request: smithy.UserManagementUserPhoneNumberPutRequest
  ): IO[ServiceError.BadRequestError.ValidationError, UserManagementUserPhoneNumberPutRequest] =
    toValidatedRequestIO(validateUserManagementUserPhoneNumberPut(request))

  def validatedUserManagementUserPhoneNumberConfirmPutRequest(
      request: smithy.UserManagementUserPhoneNumberConfirmPutRequest
  ): IO[ServiceError.BadRequestError.ValidationError, UserManagementUserPhoneNumberConfirmPutRequest] =
    toValidatedRequestIO(validateUserManagementUserPhoneNumberConfirmPut(request))

  private def validateUserManagementUserPut(
      request: smithy.UserManagementUserPutRequest
  ): UIO[ValidatedNec[InvalidFieldError, UserManagementUserPutRequest]] =
    ZIO.succeed(
      validateRequiredField("fullName", request.fullName, FullName.either).map(UserManagementUserPutRequest.apply)
    )

  private def validateUserManagementUserPhoneNumberPut(
      request: smithy.UserManagementUserPhoneNumberPutRequest
  ): UIO[ValidatedNec[InvalidFieldError, UserManagementUserPhoneNumberPutRequest]] =
    phoneNumberDomainValidator
      .validate(request.phoneNumber.phoneCountryCode, request.phoneNumber.phoneNationalNumber)
      .map(_.map(UserManagementUserPhoneNumberPutRequest.apply))

  private def validateUserManagementUserPhoneNumberConfirmPut(
      request: smithy.UserManagementUserPhoneNumberConfirmPutRequest
  ): UIO[ValidatedNec[InvalidFieldError, UserManagementUserPhoneNumberConfirmPutRequest]] =
    ZIO.succeed(
      (
        validateRequiredField("otpID", request.otpID, OtpID.either),
        validateRequiredField("otp", request.otp, Otp.either),
      ).mapN(UserManagementUserPhoneNumberConfirmPutRequest.apply)
    )
}

object UserManagementRequestValidator {

  val live = ZLayer.derive[UserManagementRequestValidator]
}
