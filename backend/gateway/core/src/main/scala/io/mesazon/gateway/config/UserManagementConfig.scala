package io.mesazon.gateway.config

import zio.*

case class UserManagementConfig(
    isDev: Boolean,
    otpPhoneNumberChangeExpiresAtOffset: Duration,
    otpPhoneNumberChangeResendAtOffset: Duration,
    sendPhoneNumberChangeOtpMaxRetries: Int,
    sendPhoneNumberChangeOtpRetryDelay: Duration,
    otpVerifyAttemptsMaxRetries: Int,
    phoneNumberChangeRequestMaxAttempts: Int,
    phoneNumberChangeRequestAttemptsWindow: Duration,
)

object UserManagementConfig {
  val live = deriveConfigLayer[UserManagementConfig]("user-management")
}
