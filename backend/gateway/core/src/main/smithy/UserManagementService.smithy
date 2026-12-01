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

        UserManagementUserPhoneNumberChangePut

        UserManagementUserPhoneNumberChangeConfirmPut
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

@http(method: "PUT", uri: "/user-management/user/phone-number-change", code: 200)
operation UserManagementUserPhoneNumberChangePut {
    input := {
        @required
        @httpPayload
        request: UserManagementUserPhoneNumberChangePutRequest
    }
    output: UserManagementUserPhoneNumberChangePutResponse
    errors: [ValidationError, Unauthorized, Forbidden, Conflict, InternalServerError]
}

@http(method: "PUT", uri: "/user-management/user/phone-number-change/confirm", code: 204)
operation UserManagementUserPhoneNumberChangeConfirmPut {
    input := {
        @required
        @httpPayload
        request: UserManagementUserPhoneNumberChangeConfirmPutRequest
    }
    errors: [BadRequest, ValidationError, Unauthorized, UnauthorizedOtp, Forbidden, Conflict, InternalServerError]
}
