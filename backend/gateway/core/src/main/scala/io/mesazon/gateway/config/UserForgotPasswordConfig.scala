package io.mesazon.gateway.config

import zio.*

case class UserForgotPasswordConfig(
    isDev: Boolean,
    otpForgotPasswordExpiresAtOffset: Duration,
    otpForgotPasswordResendAtOffset: Duration,
    forgotPasswordRequestMaxAttempts: Int,
    forgotPasswordRequestAttemptsWindow: Duration,
    forgotPasswordRequestMinResponseTime: Duration,
    sendForgotPasswordEmailMaxRetries: Int,
    sendForgotPasswordEmailRetryDelay: Duration,
    otpVerifyAttemptsMaxRetries: Int,
    sendPasswordChangeConfirmationEmailMaxRetries: Int,
    sendPasswordChangeConfirmationEmailRetryDelay: Duration,
)

object UserForgotPasswordConfig {
  val live = deriveConfigLayer[UserForgotPasswordConfig]("user-forgot-password")
}
