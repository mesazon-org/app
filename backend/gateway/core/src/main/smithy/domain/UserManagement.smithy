$version: "2.0"

namespace io.mesazon.gateway.smithy

use alloy#UUID

structure UserManagementUserGetResponse {
    @required
    fullName: String
    @required
    email: String
    @required
    phoneNumber: PhoneNumberRequest
}

structure UserManagementUserPutRequest {
    @required
    fullName: String
}

structure UserManagementUserPhoneNumberPutRequest {
    @required
    phoneNumber: PhoneNumberRequest
}

structure UserManagementUserPhoneNumberPutResponse {
    @required
    otpID: UUID
    @required
    otpExpiresInSeconds: Long
    @required
    otpResendInSeconds: Long
}

structure UserManagementUserPhoneNumberVerifyPutRequest {
    @required
    otpID: UUID
    @required
    otp: String
}

structure UserManagementUserArchivePutResponse {
    @required
    otpID: UUID
    @required
    otpExpiresInSeconds: Long
    @required
    otpResendInSeconds: Long
}

structure UserManagementUserArchiveVerifyPutRequest {
    @required
    otpID: UUID
    @required
    otp: String
}

structure UserManagementUserPasswordPutRequest {
    @required
    passwordOld: String
    @required
    passwordNew: String
}

structure UserManagementUserPasswordPutResponse {
    @required
    accessToken: String
    @required
    accessTokenExpiresInSeconds: Long
    @required
    refreshToken: String
}
