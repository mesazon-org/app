package io.mesazon.gateway.config

import zio.*

case class UserManagementConfig(
    isDev: Boolean,
    otpPhoneNumberChangeExpiresAtOffset: Duration,
    otpPhoneNumberChangeResendAtOffset: Duration,
    otpPhoneNumberChangeExpiryMargin: Duration,
    sendPhoneNumberChangeOtpMaxRetries: Int,
    sendPhoneNumberChangeOtpRetryDelay: Duration,
    otpVerifyAttemptsMaxRetries: Int,
    phoneNumberChangeRequestMaxAttempts: Int,
    phoneNumberChangeRequestAttemptsWindow: Duration,
    otpUserArchiveExpiresAtOffset: Duration,
    otpUserArchiveResendAtOffset: Duration,
    sendUserArchiveOtpEmailMaxRetries: Int,
    sendUserArchiveOtpEmailRetryDelay: Duration,
    sendUserArchivedEmailMaxRetries: Int,
    sendUserArchivedEmailRetryDelay: Duration,
    passwordChangeAttemptsMax: Int,
    passwordChangeAttemptsBlockDuration: Duration,
    sendPasswordChangeConfirmationEmailMaxRetries: Int,
    sendPasswordChangeConfirmationEmailRetryDelay: Duration,
)

object UserManagementConfig {
  val live = deriveConfigLayer[UserManagementConfig]("user-management")
}
