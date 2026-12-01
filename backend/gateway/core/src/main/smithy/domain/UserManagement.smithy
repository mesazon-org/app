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

structure UserManagementUserPhoneNumberChangePutRequest {
    @required
    phoneNumber: PhoneNumberRequest
}

structure UserManagementUserPhoneNumberChangePutResponse {
    @required
    otpID: UUID
    @required
    otpExpiresInSeconds: Long
    @required
    otpResendInSeconds: Long
}

structure UserManagementUserPhoneNumberChangeConfirmPutRequest {
    @required
    otpID: UUID
    @required
    otp: String
}
