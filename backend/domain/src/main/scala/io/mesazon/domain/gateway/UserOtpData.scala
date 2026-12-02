package io.mesazon.domain.gateway

enum UserOtpData {
  case PhoneNumberChange(phoneNumber: PhoneNumber)
}
