package io.mesazon.domain.gateway

case class UserManagementUserPutRequest(
    fullName: FullName
)

case class UserManagementUserPhoneNumberPutRequest(
    phoneNumber: PhoneNumber
)

case class UserManagementUserPhoneNumberConfirmPutRequest(
    otpID: OtpID,
    otp: Otp,
)
