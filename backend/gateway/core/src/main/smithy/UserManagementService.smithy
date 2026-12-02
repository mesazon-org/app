$version: "2"

namespace io.mesazon.gateway.smithy

use alloy#simpleRestJson

/// **Required Onboard Stage:** COMPLETED
@simpleRestJson
@completedOnboardStage
@httpBearerAuth
service UserManagementService {
    version: "1.0.0",
    operations: [
        UserManagementUserGet

        UserManagementUserPut

        UserManagementUserPhoneNumberPut

        UserManagementUserPhoneNumberVerifyPut

        UserManagementUserArchivePut

        UserManagementUserArchiveVerifyPut
    ]
}

@http(method: "GET", uri: "/user-management/user", code: 200)
operation UserManagementUserGet {
    output: UserManagementUserGetResponse
    errors: [Unauthorized, Forbidden, InternalServerError]
}

@http(method: "PUT", uri: "/user-management/user", code: 204)
operation UserManagementUserPut {
    input := {
        @required
        @httpPayload
        request: UserManagementUserPutRequest
    }
    errors: [ValidationError, Unauthorized, Forbidden, InternalServerError]
}

@http(method: "PUT", uri: "/user-management/user/phone-number", code: 200)
operation UserManagementUserPhoneNumberPut {
    input := {
        @required
        @httpPayload
        request: UserManagementUserPhoneNumberPutRequest
    }
    output: UserManagementUserPhoneNumberPutResponse
    errors: [ValidationError, Unauthorized, Forbidden, TooManyRequests, InternalServerError]
}

@http(method: "PUT", uri: "/user-management/user/phone-number/verify", code: 204)
operation UserManagementUserPhoneNumberVerifyPut {
    input := {
        @required
        @httpPayload
        request: UserManagementUserPhoneNumberVerifyPutRequest
    }
    errors: [BadRequest, ValidationError, Unauthorized, UnauthorizedOtp, Forbidden, Conflict, InternalServerError]
}

@http(method: "PUT", uri: "/user-management/user/archive", code: 200)
operation UserManagementUserArchivePut {
    output: UserManagementUserArchivePutResponse
    errors: [Unauthorized, Forbidden, TooManyRequests, InternalServerError]
}

@http(method: "PUT", uri: "/user-management/user/archive/verify", code: 204)
operation UserManagementUserArchiveVerifyPut {
    input := {
        @required
        @httpPayload
        request: UserManagementUserArchiveVerifyPutRequest
    }
    errors: [BadRequest, ValidationError, Unauthorized, UnauthorizedOtp, Forbidden, InternalServerError]
}
