package io.mesazon.gateway.repository.domain

import io.mesazon.domain.gateway.*
import io.mesazon.gateway.repository.CustomerBookRepository.{CustomerEmailEntryInput, CustomerPhoneNumberEntryInput}

case class CustomerBusinessDetailsRow(
    organizationID: OrganizationID,
    customerID: CustomerID,
    businessName: CustomerBusinessName,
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
