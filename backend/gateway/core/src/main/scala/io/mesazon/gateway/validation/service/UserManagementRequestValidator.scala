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

  def validatedUserManagementUserPhoneNumberVerifyPutRequest(
      request: smithy.UserManagementUserPhoneNumberVerifyPutRequest
  ): IO[ServiceError.BadRequestError.ValidationError, UserManagementUserPhoneNumberVerifyPutRequest] =
    toValidatedRequestIO(validateUserManagementUserPhoneNumberVerifyPut(request))

  def validatedUserManagementUserArchiveVerifyPutRequest(
      request: smithy.UserManagementUserArchiveVerifyPutRequest
  ): IO[ServiceError.BadRequestError.ValidationError, UserManagementUserArchiveVerifyPutRequest] =
    toValidatedRequestIO(validateUserManagementUserArchiveVerifyPut(request))

  def validatedUserManagementUserPasswordPutRequest(
      request: smithy.UserManagementUserPasswordPutRequest
  ): IO[ServiceError.BadRequestError.ValidationError, UserManagementUserPasswordPutRequest] =
    toValidatedRequestIO(validateUserManagementUserPasswordPut(request))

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
      .map(prependPathSegments("phoneNumber")(_).map(UserManagementUserPhoneNumberPutRequest.apply))

  private def validateUserManagementUserPhoneNumberVerifyPut(
      request: smithy.UserManagementUserPhoneNumberVerifyPutRequest
  ): UIO[ValidatedNec[InvalidFieldError, UserManagementUserPhoneNumberVerifyPutRequest]] =
    ZIO.succeed(
      (
        validateRequiredField("otpID", request.otpID, OtpID.either),
        validateRequiredFieldSensitive("otp", request.otp, Otp.either),
      ).mapN(UserManagementUserPhoneNumberVerifyPutRequest.apply)
    )

  private def validateUserManagementUserArchiveVerifyPut(
      request: smithy.UserManagementUserArchiveVerifyPutRequest
  ): UIO[ValidatedNec[InvalidFieldError, UserManagementUserArchiveVerifyPutRequest]] =
    ZIO.succeed(
      (
        validateRequiredField("otpID", request.otpID, OtpID.either),
        validateRequiredFieldSensitive("otp", request.otp, Otp.either),
      ).mapN(UserManagementUserArchiveVerifyPutRequest.apply)
    )

  private def validateUserManagementUserPasswordPut(
      request: smithy.UserManagementUserPasswordPutRequest
  ): UIO[ValidatedNec[InvalidFieldError, UserManagementUserPasswordPutRequest]] =
    ZIO.succeed(
      (
        validateRequiredFieldSensitive("passwordOld", request.passwordOld, Password.either),
        validateRequiredFieldSensitive("passwordNew", request.passwordNew, Password.either),
      ).mapN(UserManagementUserPasswordPutRequest.apply)
    )
}

object UserManagementRequestValidator {

  val live = ZLayer.derive[UserManagementRequestValidator]
}
