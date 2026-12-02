package io.mesazon.domain.gateway

enum OtpType {
  case EmailVerification
  case PhoneVerification
  case ForgotPassword
  case PhoneNumberChange
  case UserArchive
}
