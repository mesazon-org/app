package io.mesazon.gateway.config

import zio.*

case class UserSignUpConfig(
    isDev: Boolean,
    otpEmailVerificationExpiresAtOffset: Duration,
    otpEmailVerificationResendAtOffset: Duration,
    emailVerificationRequestMaxAttempts: Int,
    emailVerificationRequestAttemptsWindow: Duration,
    emailVerificationRequestMinResponseTime: Duration,
    sendEmailVerificationEmailMaxRetries: Int,
    sendEmailVerificationEmailRetryDelay: Duration,
    otpVerifyAttemptsMaxRetries: Int,
)

object UserSignUpConfig {

  val live = deriveConfigLayer[UserSignUpConfig]("user-sign-up")
}
