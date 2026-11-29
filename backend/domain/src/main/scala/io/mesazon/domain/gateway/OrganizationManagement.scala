package io.mesazon.domain.gateway

// Contact points (each carries an isDefault flag)

case class OrganizationEmailEntry(
    email: OrganizationEmail,
    isDefault: Boolean,
)

case class OrganizationPhoneNumberEntry(
    phoneNumber: OrganizationPhoneNumber,
    isDefault: Boolean,
)

case class OrganizationUserUpdate(
    userID: UserID,
    userRole: OrganizationUserRole,
)

// Requests

case class OrganizationManagementOrganizationPostRequest(
    name: OrganizationName,
    slug: OrganizationSlug,
    tagline: Option[OrganizationTagline],
    emails: List[OrganizationEmailEntry],
    phoneNumbers: List[OrganizationPhoneNumberEntry],
    addresses: List[OrganizationAddressEntry],
    registrationNumber: Option[OrganizationRegistrationNumber],
    taxID: Option[OrganizationTaxID],
)

case class OrganizationManagementOrganizationPutRequest(
    name: Option[OrganizationName],
    slug: Option[OrganizationSlug],
    tagline: Option[Option[OrganizationTagline]],
    emails: Option[List[OrganizationEmailEntry]],
    phoneNumbers: Option[List[OrganizationPhoneNumberEntry]],
    addresses: Option[List[OrganizationAddressEntry]],
    registrationNumber: Option[Option[OrganizationRegistrationNumber]],
    taxID: Option[Option[OrganizationTaxID]],
    usersUpdate: List[OrganizationUserUpdate],
    usersArchive: List[UserID],
)

case class OrganizationManagementOrganizationUniquenessGetRequest(
    slug: OrganizationSlug
)

case class OrganizationManagementPublicOrganizationUniquenessGetRequest(
    slug: OrganizationSlug
)
