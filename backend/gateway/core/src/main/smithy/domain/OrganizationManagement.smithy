$version: "2.0"

namespace io.mesazon.gateway.smithy

use alloy#UUID
use alloy#nullable

structure OrganizationEmailEntry {
    @required
    email: String
    @required
    isDefault: Boolean
}

list OrganizationEmailEntries {
    member: OrganizationEmailEntry
}

structure OrganizationPhoneNumberEntry {
    @required
    phoneNumber: PhoneNumberRequest
    @required
    isDefault: Boolean
}

list OrganizationPhoneNumberEntries {
    member: OrganizationPhoneNumberEntry
}

structure OrganizationAddressEntry {
    @required
    address: AddressRequest
    @required
    addressType: AddressType
}

list OrganizationAddressEntries {
    member: OrganizationAddressEntry
}

structure OrganizationManagementOrganizationPostRequest {
    @required
    name: String
    @required
    slug: String
    tagline: String
    @default([])
    emails: OrganizationEmailEntries
    @default([])
    phoneNumbers: OrganizationPhoneNumberEntries
    @default([])
    addresses: OrganizationAddressEntries
    registrationNumber: String
    taxID: String
    vatID: String
}

structure OrganizationManagementOrganizationPostResponse {
    @required
    organizationID: UUID
}

enum OrganizationStage {
    DetailsProvided
    LogoProvided
}

structure OrganizationUser {
    @required
    userID: UUID
    @required
    fullName: String
    @required
    email: String
    @required
    userRole: OrganizationUserRole
}

list OrganizationUsers {
    member: OrganizationUser
}

structure OrganizationManagementOrganizationGetResponse {
    @required
    organizationID: UUID
    @required
    name: String
    @required
    slug: String
    tagline: String
    @required
    emails: OrganizationEmailEntries
    @required
    phoneNumbers: OrganizationPhoneNumberEntries
    @required
    addresses: OrganizationAddressEntries
    registrationNumber: String
    taxID: String
    vatID: String
    @required
    organizationStage: OrganizationStage
    logoUrl: String
    @required
    users: OrganizationUsers
}

structure OrganizationUserUpdate {
    @required
    userID: UUID
    @required
    userRole: OrganizationUserRole
}

list OrganizationUsersUpdate {
    member: OrganizationUserUpdate
}

structure OrganizationManagementOrganizationPutRequest {
    name: String
    slug: String
    @nullable
    tagline: String
    emails: OrganizationEmailEntries
    phoneNumbers: OrganizationPhoneNumberEntries
    addresses: OrganizationAddressEntries
    @nullable
    registrationNumber: String
    @nullable
    taxID: String
    @nullable
    vatID: String
    @default([])
    usersUpdate: OrganizationUsersUpdate
    @default([])
    usersArchive: UserIDs
}

structure OrganizationManagementOrganizationUniquenessGetResponse {
    @required
    isSlugUnique: Boolean
}

structure OrganizationManagementPublicOrganizationUniquenessGetResponse {
    @required
    isSlugUnique: Boolean
}

structure OrganizationManagementOrganizationOwnerPutRequest {
    @required
    userID: UUID
}

list UserIDs {
    member: UUID
}
