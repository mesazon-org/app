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

        UserManagementUserPhoneNumberConfirmPut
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
    errors: [ValidationError, Unauthorized, Forbidden, Conflict, TooManyRequests, InternalServerError]
}

@http(method: "PUT", uri: "/user-management/user/phone-number/confirm", code: 204)
operation UserManagementUserPhoneNumberConfirmPut {
    input := {
        @required
        @httpPayload
        request: UserManagementUserPhoneNumberConfirmPutRequest
    }
    errors: [BadRequest, ValidationError, Unauthorized, UnauthorizedOtp, Forbidden, Conflict, InternalServerError]
}
