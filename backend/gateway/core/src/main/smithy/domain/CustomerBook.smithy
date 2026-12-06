$version: "2.0"

namespace io.mesazon.gateway.smithy

use alloy#UUID
use alloy#nullable

enum Language {
    en
    el
    ru
}

structure CustomerEmailEntry {
    @required
    email: String
    @required
    isDefault: Boolean
}

list CustomerEmailEntries {
    member: CustomerEmailEntry
}

structure CustomerPhoneNumberEntry {
    @required
    phoneNumber: PhoneNumberRequest
    @required
    isDefault: Boolean
}

list CustomerPhoneNumberEntries {
    member: CustomerPhoneNumberEntry
}

structure CustomerAddressEntry {
    @required
    address: AddressRequest
    @required
    addressType: AddressType
}

list CustomerAddressEntries {
    member: CustomerAddressEntry
}

structure CustomerBookIndividualPostRequest {
    @required
    fullName: String
    @default([])
    emails: CustomerEmailEntries
    @default([])
    phoneNumbers: CustomerPhoneNumberEntries
    @default([])
    addresses: CustomerAddressEntries
    @default("en")
    language: Language
    taxID: String
    vatID: String
}

structure CustomerBookIndividualPostResponse {
    @required
    customerID: UUID
}

structure CustomerBookIndividualPutRequest {
    fullName: String
    emails: CustomerEmailEntries
    phoneNumbers: CustomerPhoneNumberEntries
    addresses: CustomerAddressEntries
    language: Language
    @nullable
    taxID: String
    @nullable
    vatID: String
}

structure CustomerBusinessContactInsert {
    @required
    fullName: String
    role: String
    email: String
    phoneNumber: PhoneNumberRequest
}

list CustomerBusinessContactsInsert {
    member: CustomerBusinessContactInsert
}

structure CustomerBusinessContact {
    @required
    customerBusinessContactID: UUID
    @required
    fullName: String
    role: String
    email: String
    phoneNumber: PhoneNumberRequest
}

list CustomerBusinessContacts {
    member: CustomerBusinessContact
}

structure CustomerBookBusinessPostRequest {
    @required
    businessName: String
    @default([])
    emails: CustomerEmailEntries
    taxID: String
    vatID: String
    @default([])
    phoneNumbers: CustomerPhoneNumberEntries
    @default([])
    addresses: CustomerAddressEntries
    @default("en")
    language: Language
    @default([])
    customerBusinessContacts: CustomerBusinessContactsInsert
}

structure CustomerBusinessContactUpdate {
    @required
    customerBusinessContactID: UUID
    fullName: String
    @nullable
    role: String
    @nullable
    email: String
    @nullable
    phoneNumber: PhoneNumberRequest
}

list CustomerBusinessContactsUpdate {
    member: CustomerBusinessContactUpdate
}

structure CustomerBusinessContactArchive {
    @required
    customerBusinessContactID: UUID
}

list CustomerBusinessContactsArchive {
    member: CustomerBusinessContactArchive
}

structure CustomerBookBusinessPutRequest {
    businessName: String
    emails: CustomerEmailEntries
    @nullable
    taxID: String
    @nullable
    vatID: String
    phoneNumbers: CustomerPhoneNumberEntries
    addresses: CustomerAddressEntries
    language: Language
    @default([])
    customerBusinessContactsInsert: CustomerBusinessContactsInsert
    @default([])
    customerBusinessContactsUpdate: CustomerBusinessContactsUpdate
    @default([])
    customerBusinessContactsArchive: CustomerBusinessContactsArchive
}

structure CustomerBookBusinessPostResponse {
    @required
    customerID: UUID
}

list CustomerIndividualsInsert {
    member: CustomerBookIndividualPostRequest
}

list CustomerBusinessesInsert {
    member: CustomerBookBusinessPostRequest
}

structure CustomerBookBatchPostRequest {
    @default([])
    customerBusinesses: CustomerBusinessesInsert
    @default([])
    customerIndividuals: CustomerIndividualsInsert
}

structure CustomerBookBatchPostResponse {
    @required
    customerIDs: CustomerIDs
}

structure CustomerBookIndividualGetResponse {
    @required
    customerID: UUID
    @required
    fullName: String
    @required
    emails: CustomerEmailEntries
    @required
    phoneNumbers: CustomerPhoneNumberEntries
    @required
    addresses: CustomerAddressEntries
    @required
    language: Language
    taxID: String
    vatID: String
}

structure CustomerBookBusinessGetResponse {
    @required
    customerID: UUID
    @required
    businessName: String
    @required
    emails: CustomerEmailEntries
    taxID: String
    vatID: String
    @required
    phoneNumbers: CustomerPhoneNumberEntries
    @required
    addresses: CustomerAddressEntries
    @required
    language: Language
    @required
    customerBusinessContacts: CustomerBusinessContacts
}

list CustomerIDs {
    member: UUID
}

structure CustomerSummary {
    @required
    customerID: UUID
    @required
    name: String
    @required
    customerType: CustomerType
}

list CustomerSummaries {
    member: CustomerSummary
}

structure CustomerBookSummaryGetResponse {
    @required
    customers: CustomerSummaries
}

structure CustomerBookUniquenessGetResponse {
    isNameUnique: Boolean
    isBusinessContactFullNameUnique: Boolean
}
