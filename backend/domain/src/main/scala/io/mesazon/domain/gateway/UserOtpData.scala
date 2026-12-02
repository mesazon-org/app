package io.mesazon.domain.gateway

enum UserOtpData {
  case EmailVerification(email: Email)
  case ForgotPassword(email: Email)
  case PhoneNumberChange(phoneNumber: PhoneNumber)
  case PhoneNumberOnboard(phoneNumber: PhoneNumber)
}
