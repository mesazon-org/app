$version: "2.0"

namespace io.mesazon.gateway.smithy

use alloy#UUID

enum OnboardStage {
    EmailVerified
    PasswordProvided
    PhoneVerification
    PhoneVerified
}

enum CustomerType {
    Individual
    Business
}

enum AddressType {
    Shipping
    Billing
    ShippingAndBilling
}

structure PhoneNumberRequest {
    @required
    phoneNationalNumber: String
    @required
    phoneCountryCode: String
}

structure AddressRequest {
    addressLine1: String
    addressLine2: String
    city: String
    postalCode: String
    country: String
}

enum Weekday {
    Monday
    Tuesday
    Wednesday
    Thursday
    Friday
    Saturday
    Sunday
}

@uniqueItems
list Weekdays {
    member: Weekday
}

enum SortDirection {
    Ascending
    Descending
}

structure AddressEntryRequest {
    @required
    address: AddressRequest
    @required
    addressType: AddressType
}

@trait(selector: "service")
structure completedOnboardStage {}

enum OrganizationUserRole {
    Owner
    Admin
    User
}

list OrganizationUserRoles {
    member: OrganizationUserRole
}

/// Restricts the operation to users that are assigned to the organization
/// identified by the required `X-Organization-ID` header with one of the
/// given roles.
@trait(selector: "operation")
structure organizationUserRolesAllowed {
    @required
    roles: OrganizationUserRoles
}

/// Mixin carrying the required `X-Organization-ID` header that scopes an
/// operation to a single organization. Every org-scoped operation input mixes
/// this in instead of redeclaring the header, so the header is defined once and
/// still renders as a required parameter on each operation in swagger.
@mixin
structure OrganizationScopedInput {
    @required
    @httpHeader("X-Organization-ID")
    organizationID: UUID
}
