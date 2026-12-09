package io.mesazon.domain.gateway

import java.time.Instant

sealed abstract class ServiceError(
    val errorType: String,
    val message: String,
    val underlying: Option[Throwable] = None,
) extends Exception(s"($errorType) $message", underlying.orNull)

object ServiceError {

  // 400
  sealed abstract class BadRequestError(
      override val message: String,
      override val underlying: Option[Throwable] = None,
  ) extends ServiceError("BadRequestError", message, underlying)

  // 401
  sealed abstract class UnauthorizedError(
      override val message: String,
      override val underlying: Option[Throwable] = None,
  ) extends ServiceError("UnauthorizedError", message, underlying)

  // 403
  sealed abstract class ForbiddenError(
      override val message: String,
      override val underlying: Option[Throwable] = None,
  ) extends ServiceError("ForbiddenError", message, underlying)

  // 409
  sealed abstract class ConflictError(
      override val message: String,
      override val underlying: Option[Throwable] = None,
  ) extends ServiceError("ConflictError", message, underlying)

  // 429
  sealed abstract class TooManyRequestsError(
      override val message: String,
      override val underlying: Option[Throwable] = None,
  ) extends ServiceError("TooManyRequestsError", message, underlying)

  // 500
  sealed abstract class InternalServerError(
      override val message: String,
      override val underlying: Option[Throwable] = None,
  ) extends ServiceError("InternalServer", message, underlying)

  // 503
  sealed abstract class ServiceUnavailableError(
      override val message: String,
      override val underlying: Option[Throwable] = None,
  ) extends ServiceError("Unavailable", message, underlying)

  object BadRequestError {
    case class InvalidFieldError(
        fieldInfo: FieldInfo,
        errorMessage: String,
        invalidValues: Seq[String],
    )

    object InvalidFieldError {
      def apply(fieldInfo: FieldInfo, errorMessage: String, invalidValue: String): InvalidFieldError =
        InvalidFieldError(fieldInfo, errorMessage, Seq(invalidValue))
    }

    case class HeaderMissingError(headerName: String)
        extends BadRequestError(s"Required header [$headerName] is missing")

    case class ValidationError(invalidFields: Seq[InvalidFieldError])
        extends BadRequestError(s"request validation error ${invalidFields.mkString("[", ",", "]")}")

    case class OtpVerifyError(error: String) extends BadRequestError(error)

    case class PasswordChangeInvalidCredentialsError(userID: UserID)
        extends BadRequestError(s"Invalid current password for password change for userID: [$userID]")

    case class SalesOrderStatusUnchangedError(salesOrderID: SalesOrderID, salesOrderStatus: SalesOrderStatus)
        extends BadRequestError(s"Sales order [$salesOrderID] already has status [$salesOrderStatus]")
  }

  object UnauthorizedError {
    case class AuthHeaderMissingError(headerName: String)
        extends UnauthorizedError(s"Authorization header [$headerName] is missing")

    case class TokenFailedAuthorization(error: String, throwable: Option[Throwable] = None)
        extends UnauthorizedError(error, throwable)

    case object AuthenticationEmailNotFound extends UnauthorizedError("Authentication email not found")

    case object AuthenticationInvalidCredentials extends UnauthorizedError("invalid credentials")

    case class FailedToVerifyJwt(error: String, throwable: Option[Throwable] = None)
        extends UnauthorizedError(error, throwable)

    case class OtpVerificationFailedError(error: String) extends UnauthorizedError(error)

    case class AuthenticationTooManySignInAttempts(
        userID: UserID,
        actionAttemptType: ActionAttemptType,
        blockDurationSeconds: Long,
    ) extends UnauthorizedError(
          s"too many requests for user [$userID] and action attempt type [$actionAttemptType], block for [$blockDurationSeconds] seconds"
        )
  }

  object ForbiddenError {

    case class OrganizationArchived(organizationID: OrganizationID)
        extends ForbiddenError(s"Organization [$organizationID] is archived", None)

    case class InvalidOrganizationRole(
        organizationID: OrganizationID,
        userID: UserID,
        organizationUserRole: OrganizationUserRole,
        organizationRolesAllowed: List[OrganizationUserRole],
    ) extends ForbiddenError(
          s"Invalid organization role for organization id: [$organizationID] and user id: [$userID], user role: [$organizationUserRole], allowed roles: [$organizationRolesAllowed]",
          None,
        )

    case class InvalidOnboardStage(
        userID: UserID,
        onboardStageUser: OnboardStage,
        onboardStagesAllowed: List[OnboardStage],
    ) extends ForbiddenError(
          s"Invalid onboard stage user id: [$userID] with onboard stage: [$onboardStageUser], allowed: [$onboardStagesAllowed]",
          None,
        )

    case class InvalidAction(action: String, error: String)
        extends ForbiddenError(s"Invalid action: [$action], error: [$error]", None)
  }

  object ConflictError {
    case class UniqueConstraintViolation(error: String, throwable: Throwable)
        extends ConflictError(error, Some(throwable))
  }

  object TooManyRequestsError {
    case class OtpResendNotAllowedError(userID: UserID, otpType: OtpType, otpResendAllowedAt: Instant)
        extends TooManyRequestsError(
          s"OTP resend not allowed for userID: [$userID] and otpType: [$otpType] until [$otpResendAllowedAt]"
        )

    case class OtpRequestLimitReachedError(
        userID: UserID,
        otpType: OtpType,
        attemptsMax: Int,
        otpRequestAllowedAt: Instant,
    ) extends TooManyRequestsError(
          s"OTP request limit of [$attemptsMax] reached for userID: [$userID] and otpType: [$otpType] until [$otpRequestAllowedAt]"
        )

    case class EmailOtpRequestLimitReachedError(
        email: Email,
        otpType: OtpType,
        attemptsMax: Int,
        otpRequestAllowedAt: Instant,
    ) extends TooManyRequestsError(
          s"OTP request limit of [$attemptsMax] reached for email: [$email] and otpType: [$otpType] until [$otpRequestAllowedAt]"
        )

    case class PasswordChangeTooManyAttemptsError(
        userID: UserID,
        actionAttemptType: ActionAttemptType,
        blockDurationSeconds: Long,
    ) extends TooManyRequestsError(
          s"too many password change attempts for userID: [$userID] and action attempt type [$actionAttemptType], block for [$blockDurationSeconds] seconds"
        )
  }

  object InternalServerError {
    case class RepositoryError(error: String, throwable: Throwable) extends InternalServerError(error, Some(throwable))

    case class PasswordServiceError(error: String, throwable: Option[Throwable] = None)
        extends InternalServerError(error, throwable)

    case class JwtServiceError(error: String, throwable: Option[Throwable] = None)
        extends InternalServerError(error, throwable)

    case class AuthenticationError(error: String, throwable: Option[Throwable] = None)
        extends InternalServerError(error, throwable)

    case class UnexpectedError(error: String, throwable: Option[Throwable] = None)
        extends InternalServerError(error, throwable)
  }

  object ServiceUnavailableError {
    case class DatabaseUnavailableError(throwable: Throwable)
        extends ServiceUnavailableError("database is currently unavailable", Some(throwable))

    case class S3UnavailableError(bucket: String, throwable: Throwable)
        extends ServiceUnavailableError(s"S3 bucket connection [$bucket] is not available", Some(throwable))
  }
}
