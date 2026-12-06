package io.mesazon.domain.gateway

case class UserManagementUserPutRequest(
    fullName: FullName
)

case class UserManagementUserPhoneNumberPutRequest(
    phoneNumber: PhoneNumber
)

case class UserManagementUserPhoneNumberVerifyPutRequest(
    otpID: OtpID,
    otp: Otp,
)

case class UserManagementUserArchiveVerifyPutRequest(
    otpID: OtpID,
    otp: Otp,
)

case class UserManagementUserPasswordPutRequest(
    passwordOld: Password,
    passwordNew: Password,
)
