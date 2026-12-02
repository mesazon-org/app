package io.mesazon.gateway.config

import zio.Duration

case class UserOnboardConfig(
    isDev: Boolean,
    otpPhoneNumberOnboardExpiresAtOffset: Duration,
    otpPhoneNumberOnboardResendAtOffset: Duration,
    otpPhoneNumberOnboardExpiryMargin: Duration,
    sendWelcomeEmailMaxRetries: Int,
    sendWelcomeEmailRetryDelay: Duration,
    sendPhoneNumberOnboardOtpMaxRetries: Int,
    sendPhoneNumberOnboardOtpRetryDelay: Duration,
    otpVerifyAttemptsMaxRetries: Int,
    phoneNumberOnboardRequestMaxAttempts: Int,
    phoneNumberOnboardRequestAttemptsWindow: Duration,
)

object UserOnboardConfig {
  val live = deriveConfigLayer[UserOnboardConfig]("user-onboard")
}
