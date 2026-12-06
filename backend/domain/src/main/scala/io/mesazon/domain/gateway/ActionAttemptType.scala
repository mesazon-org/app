package io.mesazon.domain.gateway

enum ActionAttemptType {
  case SignIn
  case ForgotPasswordRequest
  case ForgotPasswordVerifyOTP
  case EmailVerificationRequest
  case EmailVerificationVerifyOTP
  case PhoneNumberOnboardVerifyOTP
  case PhoneNumberOnboardRequest
  case PhoneNumberChangeVerifyOTP
  case PhoneNumberChangeRequest
  case UserArchiveVerifyOTP
  case PasswordChange
}
