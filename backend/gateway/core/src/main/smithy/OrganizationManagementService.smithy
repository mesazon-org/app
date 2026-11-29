$version: "2"

namespace io.mesazon.gateway.smithy

use alloy#simpleRestJson

/// **Required Onboard Stage:** COMPLETED
@simpleRestJson
@completedOnboardStage
@httpBearerAuth
service OrganizationManagementService {
    version: "1.0.0",
    operations: [
        OrganizationManagementOrganizationPost

        OrganizationManagementOrganizationGet

        OrganizationManagementOrganizationPut

        OrganizationManagementOrganizationUniquenessGet
        OrganizationManagementPublicOrganizationUniquenessGet

        OrganizationManagementOrganizationOwnerPut

        OrganizationManagementOrganizationUserLeavePut

        OrganizationManagementOrganizationArchivePut
    ]
}

@http(method: "POST", uri: "/organization-management/organization", code: 200)
operation OrganizationManagementOrganizationPost {
    input := {
        @required
        @httpPayload
        request: OrganizationManagementOrganizationPostRequest
    }
    output: OrganizationManagementOrganizationPostResponse
    errors: [BadRequest, ValidationError, Unauthorized, Forbidden, Conflict, InternalServerError]
}

/// **Required Organization User Roles:** [`Owner`, `Admin`, `User`]
@organizationUserRolesAllowed(roles: ["Owner", "Admin", "User"])
@http(method: "GET", uri: "/organization-management/organization", code: 200)
operation OrganizationManagementOrganizationGet {
    input := with [OrganizationScopedInput] {}
    output: OrganizationManagementOrganizationGetResponse
    errors: [BadRequest, Unauthorized, Forbidden, InternalServerError]
}

/// **Required Organization User Roles:** [`Owner`, `Admin`]
@organizationUserRolesAllowed(roles: ["Owner", "Admin"])
@http(method: "PUT", uri: "/organization-management/organization", code: 204)
operation OrganizationManagementOrganizationPut {
    input := with [OrganizationScopedInput] {
        @required
        @httpPayload
        request: OrganizationManagementOrganizationPutRequest
    }
    errors: [BadRequest, ValidationError, Unauthorized, Forbidden, Conflict, InternalServerError]
}

/// **Required Organization User Roles:** [`Owner`, `Admin`, `User`]
@organizationUserRolesAllowed(roles: ["Owner", "Admin", "User"])
@http(method: "GET", uri: "/organization-management/organization/uniqueness", code: 200)
operation OrganizationManagementOrganizationUniquenessGet {
    input := with [OrganizationScopedInput] {
        @httpQuery("slug")
        slug: String
    }
    output: OrganizationManagementOrganizationUniquenessGetResponse
    errors: [BadRequest, ValidationError, Unauthorized, Forbidden, InternalServerError]
}

@http(method: "GET", uri: "/organization-management/public/organization/uniqueness", code: 200)
operation OrganizationManagementPublicOrganizationUniquenessGet {
    input := {
        @httpQuery("slug")
        slug: String
    }
    output: OrganizationManagementPublicOrganizationUniquenessGetResponse
    errors: [BadRequest, ValidationError, Unauthorized, Forbidden, InternalServerError]
}

/// **Required Organization User Roles:** [`Owner`]
@organizationUserRolesAllowed(roles: ["Owner"])
@http(method: "PUT", uri: "/organization-management/organization/owner", code: 204)
operation OrganizationManagementOrganizationOwnerPut {
    input := with [OrganizationScopedInput] {
        @required
        @httpPayload
        request: OrganizationManagementOrganizationOwnerPutRequest
    }
    errors: [BadRequest, ValidationError, Unauthorized, Forbidden, InternalServerError]
}

/// **Required Organization User Roles:** [`Admin`, `User`]
@organizationUserRolesAllowed(roles: ["Admin", "User"])
@http(method: "PUT", uri: "/organization-management/organization/user/leave", code: 204)
operation OrganizationManagementOrganizationUserLeavePut {
    input := with [OrganizationScopedInput] {}
    errors: [BadRequest, Unauthorized, Forbidden, InternalServerError]
}

/// **Required Organization User Roles:** [`Owner`]
@organizationUserRolesAllowed(roles: ["Owner"])
@http(method: "PUT", uri: "/organization-management/organization/archive", code: 204)
operation OrganizationManagementOrganizationArchivePut {
    input := with [OrganizationScopedInput] {}
    errors: [BadRequest, Unauthorized, Forbidden, InternalServerError]
}
