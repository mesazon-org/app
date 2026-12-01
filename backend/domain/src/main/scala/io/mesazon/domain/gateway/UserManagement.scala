package io.mesazon.domain.gateway

case class UserManagementUserPutRequest(
    fullName: FullName
)

case class UserManagementUserPhoneNumberChangePutRequest(
    phoneNumber: PhoneNumber
)

case class UserManagementUserPhoneNumberChangeConfirmPutRequest(
    otpID: OtpID,
    otp: Otp,
)
