package io.mesazon.gateway.repository.domain

import io.mesazon.domain.gateway.*
import io.mesazon.gateway.repository.CustomerBookRepository.{CustomerEmailEntryInput, CustomerPhoneNumberEntryInput}

case class CustomerIndividualDetailsRow(
    organizationID: OrganizationID,
    customerID: CustomerID,
    fullName: CustomerFullName,
    taxID: Option[CustomerTaxID],
    vatID: Option[CustomerVatID],
    emails: List[CustomerEmailEntryInput],
    phoneNumbers: List[CustomerPhoneNumberEntryInput],
    addresses: List[CustomerAddressEntry],
    language: Language,
    isArchived: Boolean,
    createdAt: CreatedAt,
    updatedAt: UpdatedAt,
)
