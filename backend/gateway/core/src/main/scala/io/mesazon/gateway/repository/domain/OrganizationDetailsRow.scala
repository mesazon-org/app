package io.mesazon.gateway.repository.domain

import io.mesazon.domain.gateway.*

case class OrganizationDetailsRow(
    organizationID: OrganizationID,
    name: OrganizationName,
    slug: OrganizationSlug,
    tagline: Option[OrganizationTagline],
    emails: List[OrganizationEmailEntry],
    phoneNumbers: List[OrganizationPhoneNumberEntry],
    organizationStage: OrganizationStage,
    addresses: List[OrganizationAddressEntry],
    registrationNumber: Option[OrganizationRegistrationNumber],
    taxID: Option[OrganizationTaxID],
    vatID: Option[OrganizationVatID],
    logoImageAsset: Option[OrganizationLogoImageAsset],
    isArchived: Boolean,
    createdAt: CreatedAt,
    updatedAt: UpdatedAt,
)
