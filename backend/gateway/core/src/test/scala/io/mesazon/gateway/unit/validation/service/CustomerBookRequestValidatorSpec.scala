package io.mesazon.gateway.unit.validation.service

import io.github.iltotore.iron.chimney.given
import io.mesazon.domain.gateway.*
import io.mesazon.domain.gateway.ServiceError.BadRequestError.InvalidFieldError
import io.mesazon.gateway.config.PhoneNumberValidatorConfig
import io.mesazon.gateway.smithy
import io.mesazon.gateway.transform.given
import io.mesazon.gateway.utils.*
import io.mesazon.gateway.validation.domain.*
import io.mesazon.gateway.validation.service.*
import io.mesazon.testkit.base.*
import io.scalaland.chimney.dsl.*
import smithy4s.Nullable
import zio.*

class CustomerBookRequestValidatorSpec extends ZWordSpecBase, CustomerBookSmithyArbitraries {

  private inline val NonEmptyTrimmedError =
    "Should not have leading or trailing whitespaces & Should have a minimum length of 1 & Should have a maximum length of 255"

  private val customerBookRequestValidator: CustomerBookRequestValidator = ZIO
    .service[CustomerBookRequestValidator]
    .provide(
      CustomerBookRequestValidator.live,
      EmailValidator.live,
      AddressValidator.live,
      PhoneNumberDomainValidator.live,
      PhoneNumberUtil.live,
      ZLayer.succeed(PhoneNumberValidatorConfig(supportedPhoneRegions = Set("CY", "GB"))),
    )
    .zioValue

  private def emailFormatError(fieldInfo: FieldInfo, emailRaw: String) =
    InvalidFieldError(fieldInfo, s"Invalid email format: [$emailRaw], error: [null]", List(emailRaw))

  private def validCustomerEmailEntrySmithy(index: Int, isDefault: Boolean) =
    smithy.CustomerEmailEntry(email = s"user$index@example.com", isDefault = isDefault)

  "CustomerBookRequestValidator" should {

    "validatedCustomerBookIndividualPostRequest" should {
      "successfully validate a valid individual" in {
        val customerBookIndividualPostRequest =
          arbitrarySample[CustomerBookIndividualPostRequest]

        customerBookRequestValidator
          .validatedCustomerBookIndividualPostRequest(
            customerBookIndividualPostRequest.transformInto[smithy.CustomerBookIndividualPostRequest]
          )
          .zioValue shouldBe customerBookIndividualPostRequest
      }

      "fail with a ValidationError accumulating every field error in request order" in {
        val customerBookIndividualPostRequestSmithy = arbitrarySample[CustomerBookIndividualPostRequest]
          .transformInto[smithy.CustomerBookIndividualPostRequest]
          .copy(
            fullName = "",
            emails = List(smithy.CustomerEmailEntry(email = "invalid-email", isDefault = true)),
            phoneNumbers = List(
              smithy.CustomerPhoneNumberEntry(
                phoneNumber = smithy.PhoneNumberRequest(
                  phoneNationalNumber = "77 347 7752 ",
                  phoneCountryCode = " +4 4 ",
                ),
                isDefault = true,
              )
            ),
            addresses = List(
              smithy.CustomerAddressEntry(
                address = smithy.AddressRequest(
                  addressLine1 = Some("1 Main Street"),
                  city = Some(""),
                  postalCode = Some("1010"),
                  country = Some("Cyprus"),
                ),
                addressType = smithy.AddressType.ShippingAndBilling,
              )
            ),
            taxID = Some(""),
            vatID = Some(" CY10000001X"),
          )

        customerBookRequestValidator
          .validatedCustomerBookIndividualPostRequest(customerBookIndividualPostRequestSmithy)
          .zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError(FieldInfo("/fullName"), NonEmptyTrimmedError, List("")),
              emailFormatError(FieldInfo("/emails/0/email"), "invalid-email"),
              InvalidFieldError(
                FieldInfo("/phoneNumbers/0/phoneNumber/phoneNationalNumber"),
                "PhoneNationalNumber could not be validated using phoneNumberUtil, phoneCountryCode: [ +4 4 ], phoneNationalNumber: [77 347 7752 ], supportedPhoneRegions: [CY,GB], error: [None]",
                List("77 347 7752 "),
              ),
              InvalidFieldError(FieldInfo("/addresses/0/address/city"), NonEmptyTrimmedError, List("")),
              InvalidFieldError(FieldInfo("/taxID"), NonEmptyTrimmedError, List("")),
              InvalidFieldError(FieldInfo("/vatID"), NonEmptyTrimmedError, List(" CY10000001X")),
            )
          )
      }

      "fail with a ValidationError when contact point lists do not have exactly one default" in {
        val customerBookIndividualPostRequestSmithy = arbitrarySample[CustomerBookIndividualPostRequest]
          .transformInto[smithy.CustomerBookIndividualPostRequest]
          .copy(
            emails = List(
              validCustomerEmailEntrySmithy(0, isDefault = true),
              validCustomerEmailEntrySmithy(1, isDefault = true),
            ),
            phoneNumbers = List(
              smithy.CustomerPhoneNumberEntry(
                phoneNumber = smithy.PhoneNumberRequest(
                  phoneNationalNumber = "99135215",
                  phoneCountryCode = "+357",
                ),
                isDefault = false,
              )
            ),
          )

        customerBookRequestValidator
          .validatedCustomerBookIndividualPostRequest(customerBookIndividualPostRequestSmithy)
          .zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError(FieldInfo("/emails"), "Exactly one entry must be marked as default", List()),
              InvalidFieldError(FieldInfo("/phoneNumbers"), "Exactly one entry must be marked as default", List()),
            )
          )
      }
      "report /emails/1/email when adding a customer whose second email is invalid" in {
        val customerBookIndividualPostRequestSmithy = arbitrarySample[CustomerBookIndividualPostRequest]
          .transformInto[smithy.CustomerBookIndividualPostRequest]
          .copy(
            emails = List(
              validCustomerEmailEntrySmithy(0, isDefault = true),
              smithy.CustomerEmailEntry(email = "invalid-email", isDefault = false),
            )
          )

        customerBookRequestValidator
          .validatedCustomerBookIndividualPostRequest(customerBookIndividualPostRequestSmithy)
          .zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            invalidFields = List(emailFormatError(FieldInfo("/emails/1/email"), "invalid-email"))
          )
      }

      "report /phoneNumbers/0/phoneNumber/phoneNationalNumber when adding a customer whose first phone number is not a real number for its country" in {
        val customerBookIndividualPostRequestSmithy = arbitrarySample[CustomerBookIndividualPostRequest]
          .transformInto[smithy.CustomerBookIndividualPostRequest]
          .copy(
            phoneNumbers = List(
              smithy.CustomerPhoneNumberEntry(
                phoneNumber = smithy.PhoneNumberRequest(phoneNationalNumber = "12345", phoneCountryCode = "+357"),
                isDefault = true,
              )
            )
          )

        customerBookRequestValidator
          .validatedCustomerBookIndividualPostRequest(customerBookIndividualPostRequestSmithy)
          .zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError(
                FieldInfo("/phoneNumbers/0/phoneNumber/phoneNationalNumber"),
                "PhoneNationalNumber could not be validated using phoneNumberUtil, phoneCountryCode: [+357], phoneNationalNumber: [12345], supportedPhoneRegions: [CY,GB], error: [None]",
                List("12345"),
              )
            )
          )
      }

      "report /phoneNumbers/1/phoneNumber/phoneNationalNumber when adding a customer whose second phone number is not a real number for its country" in {
        val customerBookIndividualPostRequestSmithy = arbitrarySample[CustomerBookIndividualPostRequest]
          .transformInto[smithy.CustomerBookIndividualPostRequest]
          .copy(
            phoneNumbers = List(
              smithy.CustomerPhoneNumberEntry(
                phoneNumber = smithy.PhoneNumberRequest(phoneNationalNumber = "99135215", phoneCountryCode = "+357"),
                isDefault = true,
              ),
              smithy.CustomerPhoneNumberEntry(
                phoneNumber = smithy.PhoneNumberRequest(phoneNationalNumber = "12345", phoneCountryCode = "+357"),
                isDefault = false,
              ),
            )
          )

        customerBookRequestValidator
          .validatedCustomerBookIndividualPostRequest(customerBookIndividualPostRequestSmithy)
          .zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError(
                FieldInfo("/phoneNumbers/1/phoneNumber/phoneNationalNumber"),
                "PhoneNationalNumber could not be validated using phoneNumberUtil, phoneCountryCode: [+357], phoneNationalNumber: [12345], supportedPhoneRegions: [CY,GB], error: [None]",
                List("12345"),
              )
            )
          )
      }

      "report /emails when adding a customer with two emails marked as default" in {
        val customerBookIndividualPostRequestSmithy = arbitrarySample[CustomerBookIndividualPostRequest]
          .transformInto[smithy.CustomerBookIndividualPostRequest]
          .copy(
            emails = List(
              validCustomerEmailEntrySmithy(0, isDefault = true),
              validCustomerEmailEntrySmithy(1, isDefault = true),
            )
          )

        customerBookRequestValidator
          .validatedCustomerBookIndividualPostRequest(customerBookIndividualPostRequestSmithy)
          .zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError(FieldInfo("/emails"), "Exactly one entry must be marked as default", List())
            )
          )
      }
    }

    "validatedCustomerBookBusinessPostRequest" should {
      "successfully validate a valid business" in {
        val customerBookBusinessPostRequest =
          arbitrarySample[CustomerBookBusinessPostRequest]

        customerBookRequestValidator
          .validatedCustomerBookBusinessPostRequest(
            customerBookBusinessPostRequest.transformInto[smithy.CustomerBookBusinessPostRequest]
          )
          .zioValue shouldBe customerBookBusinessPostRequest
      }

      "fail with a ValidationError accumulating every field and contact error in request order" in {
        val validCustomerBusinessContactInsertSmithy = arbitrarySample[CustomerBusinessContactInsert]
          .transformInto[smithy.CustomerBusinessContactInsert]
        val invalidPhoneNumber = smithy.PhoneNumberRequest(
          phoneNationalNumber = "77 347 7752 ",
          phoneCountryCode = " +4 4 ",
        )
        val customerBookBusinessPostRequestSmithy = arbitrarySample[CustomerBookBusinessPostRequest]
          .transformInto[smithy.CustomerBookBusinessPostRequest]
          .copy(
            businessName = "",
            emails = List(smithy.CustomerEmailEntry(email = "invalid-email", isDefault = true)),
            taxID = Some(""),
            vatID = Some(""),
            phoneNumbers = List(
              smithy.CustomerPhoneNumberEntry(
                phoneNumber = invalidPhoneNumber,
                isDefault = true,
              )
            ),
            addresses = List(
              smithy.CustomerAddressEntry(
                address = smithy.AddressRequest(
                  addressLine1 = Some("1 Main Street"),
                  city = Some(""),
                  postalCode = Some("1010"),
                  country = Some("Cyprus"),
                ),
                addressType = smithy.AddressType.ShippingAndBilling,
              )
            ),
            customerBusinessContacts = List(
              validCustomerBusinessContactInsertSmithy,
              smithy.CustomerBusinessContactInsert(
                fullName = "",
                role = Some(""),
                email = Some("invalid-contact-email"),
                phoneNumber = Some(invalidPhoneNumber),
              ),
            ),
          )

        customerBookRequestValidator
          .validatedCustomerBookBusinessPostRequest(customerBookBusinessPostRequestSmithy)
          .zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError(FieldInfo("/businessName"), NonEmptyTrimmedError, List("")),
              emailFormatError(FieldInfo("/emails/0/email"), "invalid-email"),
              InvalidFieldError(FieldInfo("/taxID"), NonEmptyTrimmedError, List("")),
              InvalidFieldError(FieldInfo("/vatID"), NonEmptyTrimmedError, List("")),
              InvalidFieldError(
                FieldInfo("/phoneNumbers/0/phoneNumber/phoneNationalNumber"),
                "PhoneNationalNumber could not be validated using phoneNumberUtil, phoneCountryCode: [ +4 4 ], phoneNationalNumber: [77 347 7752 ], supportedPhoneRegions: [CY,GB], error: [None]",
                List("77 347 7752 "),
              ),
              InvalidFieldError(FieldInfo("/addresses/0/address/city"), NonEmptyTrimmedError, List("")),
              InvalidFieldError(FieldInfo("/customerBusinessContacts/1/fullName"), NonEmptyTrimmedError, List("")),
              InvalidFieldError(FieldInfo("/customerBusinessContacts/1/role"), NonEmptyTrimmedError, List("")),
              emailFormatError(FieldInfo("/customerBusinessContacts/1/email"), "invalid-contact-email"),
              InvalidFieldError(
                FieldInfo("/customerBusinessContacts/1/phoneNumber/phoneNationalNumber"),
                "PhoneNationalNumber could not be validated using phoneNumberUtil, phoneCountryCode: [ +4 4 ], phoneNationalNumber: [77 347 7752 ], supportedPhoneRegions: [CY,GB], error: [None]",
                List("77 347 7752 "),
              ),
            )
          )
      }

      "fail with a ValidationError when contact point lists do not have exactly one default" in {
        val customerBookBusinessPostRequestSmithy = arbitrarySample[CustomerBookBusinessPostRequest]
          .transformInto[smithy.CustomerBookBusinessPostRequest]
          .copy(
            emails = List(
              validCustomerEmailEntrySmithy(0, isDefault = true),
              validCustomerEmailEntrySmithy(1, isDefault = true),
            ),
            phoneNumbers = List(
              smithy.CustomerPhoneNumberEntry(
                phoneNumber = smithy.PhoneNumberRequest(
                  phoneNationalNumber = "99135215",
                  phoneCountryCode = "+357",
                ),
                isDefault = false,
              )
            ),
          )

        customerBookRequestValidator
          .validatedCustomerBookBusinessPostRequest(customerBookBusinessPostRequestSmithy)
          .zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError(FieldInfo("/emails"), "Exactly one entry must be marked as default", List()),
              InvalidFieldError(FieldInfo("/phoneNumbers"), "Exactly one entry must be marked as default", List()),
            )
          )
      }
    }

    "validatedCustomerBookBatchPostRequest" should {
      "successfully validate a mixed batch" in {
        val customerBookBatchPostRequest =
          arbitrarySample[CustomerBookBatchPostRequest]

        customerBookRequestValidator
          .validatedCustomerBookBatchPostRequest(
            customerBookBatchPostRequest.transformInto[smithy.CustomerBookBatchPostRequest]
          )
          .zioValue shouldBe customerBookBatchPostRequest
      }

      "report the second business's second address and third contact's email under /customerBusinesses/1" in {
        val customerBookBusinessPostRequestSmithy = arbitrarySample[CustomerBookBusinessPostRequest]
          .transformInto[smithy.CustomerBookBusinessPostRequest]
        val customerBusinessContactInsertSmithy = arbitrarySample[CustomerBusinessContactInsert]
          .transformInto[smithy.CustomerBusinessContactInsert]
        val customerBookBatchPostRequestSmithy = smithy.CustomerBookBatchPostRequest(
          customerBusinesses = List(
            customerBookBusinessPostRequestSmithy,
            customerBookBusinessPostRequestSmithy.copy(
              addresses = List(
                smithy.CustomerAddressEntry(
                  address = arbitrarySample[Address].transformInto[smithy.AddressRequest],
                  addressType = smithy.AddressType.Shipping,
                ),
                smithy.CustomerAddressEntry(
                  address = smithy.AddressRequest(),
                  addressType = smithy.AddressType.Billing,
                ),
              ),
              customerBusinessContacts = List(
                customerBusinessContactInsertSmithy,
                customerBusinessContactInsertSmithy,
                customerBusinessContactInsertSmithy.copy(email = Some("invalid-contact-email")),
              ),
            ),
          ),
          customerIndividuals = Nil,
        )

        customerBookRequestValidator
          .validatedCustomerBookBatchPostRequest(customerBookBatchPostRequestSmithy)
          .zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError(
                FieldInfo("/customerBusinesses/1/addresses/1/address"),
                "At least one address field must be provided",
                Seq.empty,
              ),
              emailFormatError(
                FieldInfo("/customerBusinesses/1/customerBusinessContacts/2/email"),
                "invalid-contact-email",
              ),
            )
          )
      }

      "fail with a ValidationError preserving business and individual indexes around valid entries" in {
        val customerBookBusinessPostRequestSmithy = arbitrarySample[CustomerBookBusinessPostRequest]
          .transformInto[smithy.CustomerBookBusinessPostRequest]
        val customerBookIndividualPostRequestSmithy = arbitrarySample[CustomerBookIndividualPostRequest]
          .transformInto[smithy.CustomerBookIndividualPostRequest]
        val customerBookBatchPostRequestSmithy = smithy.CustomerBookBatchPostRequest(
          customerBusinesses = List(
            customerBookBusinessPostRequestSmithy.copy(businessName = ""),
            customerBookBusinessPostRequestSmithy,
            customerBookBusinessPostRequestSmithy.copy(emails =
              List(
                validCustomerEmailEntrySmithy(0, isDefault = true),
                smithy.CustomerEmailEntry(email = "bad-business-email", isDefault = false),
              )
            ),
          ),
          customerIndividuals = List(
            customerBookIndividualPostRequestSmithy.copy(fullName = ""),
            customerBookIndividualPostRequestSmithy,
            customerBookIndividualPostRequestSmithy.copy(emails =
              List(
                validCustomerEmailEntrySmithy(0, isDefault = true),
                smithy.CustomerEmailEntry(email = "bad-individual-email", isDefault = false),
              )
            ),
          ),
        )

        customerBookRequestValidator
          .validatedCustomerBookBatchPostRequest(customerBookBatchPostRequestSmithy)
          .zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError(FieldInfo("/customerBusinesses/0/businessName"), NonEmptyTrimmedError, List("")),
              emailFormatError(FieldInfo("/customerBusinesses/2/emails/1/email"), "bad-business-email"),
              InvalidFieldError(FieldInfo("/customerIndividuals/0/fullName"), NonEmptyTrimmedError, List("")),
              emailFormatError(FieldInfo("/customerIndividuals/2/emails/1/email"), "bad-individual-email"),
            )
          )
      }
    }

    "validatedCustomerBookIndividualPutRequest" should {
      "preserve omitted fields as keep operations" in {
        customerBookRequestValidator
          .validatedCustomerBookIndividualPutRequest(smithy.CustomerBookIndividualPutRequest())
          .zioValue shouldBe CustomerBookIndividualPutRequest(
          fullName = None,
          emails = None,
          phoneNumbers = None,
          addresses = None,
          language = None,
          taxID = None,
          vatID = None,
        )
      }

      "preserve present empty contact point arrays as clear operations" in {
        val customerBookIndividualPutRequest = smithy.CustomerBookIndividualPutRequest(
          emails = Some(List.empty),
          phoneNumbers = Some(List.empty),
          addresses = Some(List.empty),
        )

        customerBookRequestValidator
          .validatedCustomerBookIndividualPutRequest(customerBookIndividualPutRequest)
          .zioValue shouldBe
          CustomerBookIndividualPutRequest(
            fullName = None,
            emails = Some(List.empty),
            phoneNumbers = Some(List.empty),
            addresses = Some(List.empty),
            language = None,
            taxID = None,
            vatID = None,
          )
      }

      "preserve a tax ID and a VAT ID sent as null as clear operations" in {
        val customerBookIndividualPutRequest = smithy.CustomerBookIndividualPutRequest(
          taxID = Some(Nullable.Null),
          vatID = Some(Nullable.Null),
        )

        customerBookRequestValidator
          .validatedCustomerBookIndividualPutRequest(customerBookIndividualPutRequest)
          .zioValue shouldBe
          CustomerBookIndividualPutRequest(
            fullName = None,
            emails = None,
            phoneNumbers = None,
            addresses = None,
            language = None,
            taxID = Some(None),
            vatID = Some(None),
          )
      }

      "validate present populated contact point arrays as replacement values" in {
        val customerBookIndividualPutRequest = arbitrarySample[CustomerBookIndividualPutRequest].copy(
          emails = Some(List(arbitrarySample[CustomerEmailEntry].copy(isDefault = true))),
          phoneNumbers = Some(List(arbitrarySample[CustomerPhoneNumberEntry].copy(isDefault = true))),
          addresses = Some(
            List(
              CustomerAddressEntry(
                AddressEntry(
                  address = Address(Some(AddressLine1.assume("1 Main Street")), None, None, None, None),
                  addressType = AddressType.ShippingAndBilling,
                )
              )
            )
          ),
          language = Some(arbitrarySample[Language]),
        )

        customerBookRequestValidator
          .validatedCustomerBookIndividualPutRequest(
            customerBookIndividualPutRequest.transformInto[smithy.CustomerBookIndividualPutRequest]
          )
          .zioValue shouldBe customerBookIndividualPutRequest
      }

      "validate a present tax ID and VAT ID as replacement values" in {
        val customerBookIndividualPutRequest = CustomerBookIndividualPutRequest(
          fullName = None,
          emails = None,
          phoneNumbers = None,
          addresses = None,
          language = None,
          taxID = Some(Some(arbitrarySample[CustomerTaxID])),
          vatID = Some(Some(arbitrarySample[CustomerVatID])),
        )

        customerBookRequestValidator
          .validatedCustomerBookIndividualPutRequest(
            customerBookIndividualPutRequest.transformInto[smithy.CustomerBookIndividualPutRequest]
          )
          .zioValue shouldBe customerBookIndividualPutRequest
      }

      "fail with a ValidationError accumulating every field error in request order" in {
        val customerBookIndividualPutRequestSmithy = smithy.CustomerBookIndividualPutRequest(
          fullName = Some(""),
          emails = Some(List(smithy.CustomerEmailEntry(email = "invalid-email", isDefault = true))),
          phoneNumbers = Some(
            List(
              smithy.CustomerPhoneNumberEntry(
                phoneNumber = smithy.PhoneNumberRequest(
                  phoneNationalNumber = "77 347 7752 ",
                  phoneCountryCode = " +4 4 ",
                ),
                isDefault = true,
              )
            )
          ),
          addresses = Some(
            List(
              smithy.CustomerAddressEntry(
                address = smithy.AddressRequest(
                  addressLine1 = Some("1 Main Street"),
                  city = Some(""),
                  postalCode = Some("1010"),
                  country = Some("Cyprus"),
                ),
                addressType = smithy.AddressType.ShippingAndBilling,
              )
            )
          ),
          taxID = Some(Nullable.Value("")),
          vatID = Some(Nullable.Value(" CY10000001X")),
        )

        customerBookRequestValidator
          .validatedCustomerBookIndividualPutRequest(customerBookIndividualPutRequestSmithy)
          .zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              InvalidFieldError(FieldInfo("/fullName"), NonEmptyTrimmedError, List("")),
              emailFormatError(FieldInfo("/emails/0/email"), "invalid-email"),
              InvalidFieldError(
                FieldInfo("/phoneNumbers/0/phoneNumber/phoneNationalNumber"),
                "PhoneNationalNumber could not be validated using phoneNumberUtil, phoneCountryCode: [ +4 4 ], phoneNationalNumber: [77 347 7752 ], supportedPhoneRegions: [CY,GB], error: [None]",
                List("77 347 7752 "),
              ),
              InvalidFieldError(FieldInfo("/addresses/0/address/city"), NonEmptyTrimmedError, List("")),
              InvalidFieldError(FieldInfo("/taxID"), NonEmptyTrimmedError, List("")),
              InvalidFieldError(FieldInfo("/vatID"), NonEmptyTrimmedError, List(" CY10000001X")),
            )
          )
      }
    }

    "validatedCustomerBookBusinessPutRequest" should {
      "preserve omitted business fields and default contact action lists" in {
        customerBookRequestValidator
          .validatedCustomerBookBusinessPutRequest(smithy.CustomerBookBusinessPutRequest())
          .zioValue shouldBe CustomerBookBusinessPutRequest(None, None, None, None, None, None, None, Nil, Nil, Nil)
      }

      "preserve omitted contact fields as keep operations" in {
        val customerBusinessContactID            = arbitrarySample[CustomerBusinessContactID]
        val customerBookBusinessPutRequestSmithy = smithy.CustomerBookBusinessPutRequest(
          customerBusinessContactsUpdate = List(smithy.CustomerBusinessContactUpdate(customerBusinessContactID.value))
        )

        customerBookRequestValidator
          .validatedCustomerBookBusinessPutRequest(customerBookBusinessPutRequestSmithy)
          .zioValue shouldBe
          CustomerBookBusinessPutRequest(
            None,
            None,
            None,
            None,
            None,
            None,
            None,
            Nil,
            List(CustomerBusinessContactUpdate(customerBusinessContactID, None, None, None, None)),
            Nil,
          )
      }

      "preserve empty customer lists and nullable nulls as clear operations" in {
        val customerBusinessContactID            = arbitrarySample[CustomerBusinessContactID]
        val customerBookBusinessPutRequestSmithy = smithy.CustomerBookBusinessPutRequest(
          emails = Some(Nil),
          taxID = Some(Nullable.Null),
          vatID = Some(Nullable.Null),
          phoneNumbers = Some(Nil),
          addresses = Some(Nil),
          customerBusinessContactsUpdate = List(
            smithy.CustomerBusinessContactUpdate(
              customerBusinessContactID.value,
              role = Some(Nullable.Null),
              email = Some(Nullable.Null),
              phoneNumber = Some(Nullable.Null),
            )
          ),
        )

        customerBookRequestValidator
          .validatedCustomerBookBusinessPutRequest(customerBookBusinessPutRequestSmithy)
          .zioValue shouldBe
          CustomerBookBusinessPutRequest(
            None,
            Some(Nil),
            Some(None),
            Some(None),
            Some(Nil),
            Some(Nil),
            None,
            Nil,
            List(CustomerBusinessContactUpdate(customerBusinessContactID, None, Some(None), Some(None), Some(None))),
            Nil,
          )
      }

      "successfully validate a valid business update" in {
        val customerBookBusinessPutRequest = arbitrarySample[CustomerBookBusinessPutRequest]

        customerBookRequestValidator
          .validatedCustomerBookBusinessPutRequest(
            customerBookBusinessPutRequest.transformInto[smithy.CustomerBookBusinessPutRequest]
          )
          .zioValue shouldBe customerBookBusinessPutRequest
      }

      "validate populated customer lists and nullable replacements with contact actions" in {
        val customerBusinessContactInsert = arbitrarySample[CustomerBusinessContactInsert]

        val customerBusinessContactUpdate = CustomerBusinessContactUpdate(
          arbitrarySample[CustomerBusinessContactID],
          Some(arbitrarySample[CustomerBusinessContactFullName]),
          Some(Some(arbitrarySample[CustomerBusinessContactRole])),
          Some(Some(arbitrarySample[CustomerEmail])),
          Some(Some(arbitrarySample[CustomerPhoneNumber])),
        )
        val customerBusinessContactArchive = CustomerBusinessContactArchive(arbitrarySample[CustomerBusinessContactID])
        val customerBookBusinessPutRequest = CustomerBookBusinessPutRequest(
          Some(arbitrarySample[CustomerBusinessName]),
          Some(
            List(arbitrarySample[CustomerEmailEntry].copy(isDefault = true))
          ),
          Some(Some(arbitrarySample[CustomerTaxID])),
          Some(Some(arbitrarySample[CustomerVatID])),
          Some(
            List(
              arbitrarySample[CustomerPhoneNumberEntry]
                .copy(isDefault = true)
            )
          ),
          Some(
            List(CustomerAddressEntry(arbitrarySample[AddressEntry].copy(addressType = AddressType.ShippingAndBilling)))
          ),
          Some(arbitrarySample[Language]),
          List(customerBusinessContactInsert),
          List(customerBusinessContactUpdate),
          List(customerBusinessContactArchive),
        )

        customerBusinessContactUpdate.customerBusinessContactID shouldNot equal(
          customerBusinessContactArchive.customerBusinessContactID
        )

        customerBookRequestValidator
          .validatedCustomerBookBusinessPutRequest(
            customerBookBusinessPutRequest.transformInto[smithy.CustomerBookBusinessPutRequest]
          )
          .zioValue shouldBe customerBookBusinessPutRequest
      }

      "allow contacts to share email and phone values" in {
        val customerBusinessContactInsert = arbitrarySample[CustomerBusinessContactInsert]
          .copy(email = Some(arbitrarySample[CustomerEmail]), phoneNumber = Some(arbitrarySample[CustomerPhoneNumber]))
        val customerBookBusinessPutRequest = CustomerBookBusinessPutRequest(
          None,
          None,
          None,
          None,
          None,
          None,
          None,
          List(customerBusinessContactInsert, customerBusinessContactInsert),
          Nil,
          Nil,
        )

        customerBookRequestValidator
          .validatedCustomerBookBusinessPutRequest(
            customerBookBusinessPutRequest.transformInto[smithy.CustomerBookBusinessPutRequest]
          )
          .zioValue shouldBe customerBookBusinessPutRequest
      }

      "fail with a ValidationError accumulating parent and indexed contact errors in request order" in {
        val customerBusinessContactID           = arbitrarySample[CustomerBusinessContactID]
        val phoneNumberRequestSmithy            = smithy.PhoneNumberRequest("77 347 7752 ", " +4 4 ")
        val customerBusinessContactInsertSmithy = arbitrarySample[CustomerBusinessContactInsert]
          .transformInto[smithy.CustomerBusinessContactInsert]
        val customerBookBusinessPutRequestSmithy = smithy.CustomerBookBusinessPutRequest(
          businessName = Some(""),
          emails = Some(List(smithy.CustomerEmailEntry("invalid-email", isDefault = true))),
          taxID = Some(Nullable.Value("")),
          vatID = Some(Nullable.Value("")),
          phoneNumbers = Some(List(smithy.CustomerPhoneNumberEntry(phoneNumberRequestSmithy, isDefault = true))),
          addresses = Some(
            List(
              smithy.CustomerAddressEntry(
                smithy.AddressRequest(addressLine1 = Some("1 Main Street"), city = Some("")),
                smithy.AddressType.ShippingAndBilling,
              )
            )
          ),
          customerBusinessContactsInsert = List(
            customerBusinessContactInsertSmithy,
            smithy.CustomerBusinessContactInsert(
              "",
              role = Some(""),
              email = Some("invalid-email"),
              phoneNumber = Some(phoneNumberRequestSmithy),
            ),
          ),
          customerBusinessContactsUpdate = List(
            smithy.CustomerBusinessContactUpdate(arbitrarySample[CustomerBusinessContactID].value),
            smithy.CustomerBusinessContactUpdate(
              customerBusinessContactID.value,
              fullName = Some(""),
              role = Some(Nullable.Value("")),
              email = Some(Nullable.Value("invalid-email")),
              phoneNumber = Some(Nullable.Value(phoneNumberRequestSmithy)),
            ),
          ),
        )
        val phoneNumberErrorMessage =
          "PhoneNationalNumber could not be validated using phoneNumberUtil, phoneCountryCode: [ +4 4 ], phoneNationalNumber: [77 347 7752 ], supportedPhoneRegions: [CY,GB], error: [None]"

        customerBookRequestValidator
          .validatedCustomerBookBusinessPutRequest(customerBookBusinessPutRequestSmithy)
          .zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            List(
              InvalidFieldError(FieldInfo("/businessName"), NonEmptyTrimmedError, List("")),
              emailFormatError(FieldInfo("/emails/0/email"), "invalid-email"),
              InvalidFieldError(FieldInfo("/taxID"), NonEmptyTrimmedError, List("")),
              InvalidFieldError(FieldInfo("/vatID"), NonEmptyTrimmedError, List("")),
              InvalidFieldError(
                FieldInfo("/phoneNumbers/0/phoneNumber/phoneNationalNumber"),
                phoneNumberErrorMessage,
                List("77 347 7752 "),
              ),
              InvalidFieldError(FieldInfo("/addresses/0/address/city"), NonEmptyTrimmedError, List("")),
              InvalidFieldError(
                FieldInfo("/customerBusinessContactsInsert/1/fullName"),
                NonEmptyTrimmedError,
                List(""),
              ),
              InvalidFieldError(FieldInfo("/customerBusinessContactsInsert/1/role"), NonEmptyTrimmedError, List("")),
              emailFormatError(FieldInfo("/customerBusinessContactsInsert/1/email"), "invalid-email"),
              InvalidFieldError(
                FieldInfo("/customerBusinessContactsInsert/1/phoneNumber/phoneNationalNumber"),
                phoneNumberErrorMessage,
                List("77 347 7752 "),
              ),
              InvalidFieldError(
                FieldInfo("/customerBusinessContactsUpdate/1/fullName"),
                NonEmptyTrimmedError,
                List(""),
              ),
              InvalidFieldError(FieldInfo("/customerBusinessContactsUpdate/1/role"), NonEmptyTrimmedError, List("")),
              emailFormatError(FieldInfo("/customerBusinessContactsUpdate/1/email"), "invalid-email"),
              InvalidFieldError(
                FieldInfo("/customerBusinessContactsUpdate/1/phoneNumber/phoneNationalNumber"),
                phoneNumberErrorMessage,
                List("77 347 7752 "),
              ),
            )
          )
      }

      "fail with a ValidationError for duplicate and overlapping contact IDs in stable action order" in {
        val customerBusinessContactID            = arbitrarySample[CustomerBusinessContactID]
        val customerBusinessContactUpdateSmithy  = smithy.CustomerBusinessContactUpdate(customerBusinessContactID.value)
        val customerBusinessContactArchiveSmithy =
          smithy.CustomerBusinessContactArchive(customerBusinessContactID.value)
        val customerBookBusinessPutRequestSmithy = smithy.CustomerBookBusinessPutRequest(
          customerBusinessContactsUpdate =
            List(customerBusinessContactUpdateSmithy, customerBusinessContactUpdateSmithy),
          customerBusinessContactsArchive =
            List(customerBusinessContactArchiveSmithy, customerBusinessContactArchiveSmithy),
        )
        val submittedValues = List(customerBusinessContactID.value.toString)

        customerBookRequestValidator
          .validatedCustomerBookBusinessPutRequest(customerBookBusinessPutRequestSmithy)
          .zioError shouldBe
          ServiceError.BadRequestError.ValidationError(
            List(
              InvalidFieldError(
                FieldInfo("/customerBusinessContactsUpdate/1/customerBusinessContactID"),
                "Contact ID must be unique within this list",
                submittedValues,
              ),
              InvalidFieldError(
                FieldInfo("/customerBusinessContactsArchive/1/customerBusinessContactID"),
                "Contact ID must be unique within this list",
                submittedValues,
              ),
              InvalidFieldError(
                FieldInfo("/customerBusinessContactsArchive/0/customerBusinessContactID"),
                "Contact ID must not also appear in customerBusinessContactsUpdate",
                submittedValues,
              ),
              InvalidFieldError(
                FieldInfo("/customerBusinessContactsArchive/1/customerBusinessContactID"),
                "Contact ID must not also appear in customerBusinessContactsUpdate",
                submittedValues,
              ),
            )
          )
      }
    }

    "validatedCustomerBookUniquenessGetRequest" should {
      "successfully validate a name check, a business contact full name check or both" in {
        val customerBookUniquenessGetRequest = arbitrarySample[CustomerBookUniquenessGetRequest]
        val customerNameUniquenessCheckOpt   = customerBookUniquenessGetRequest.customerNameUniquenessCheck
        val customerBusinessContactFullNameUniquenessCheckOpt =
          customerBookUniquenessGetRequest.customerBusinessContactFullNameUniquenessCheck
        val customerBookUniquenessGetInputSmithy = smithy.CustomerBookUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          name = customerNameUniquenessCheckOpt.map(_.name.value),
          customerType = customerNameUniquenessCheckOpt.map(_.customerType.transformInto[smithy.CustomerType]),
          customerID = customerNameUniquenessCheckOpt
            .flatMap(_.customerID)
            .orElse(customerBusinessContactFullNameUniquenessCheckOpt.map(_.customerID))
            .map(_.value),
          businessContactFullName =
            customerBusinessContactFullNameUniquenessCheckOpt.map(_.businessContactFullName.value),
          customerBusinessContactID =
            customerBusinessContactFullNameUniquenessCheckOpt.flatMap(_.customerBusinessContactID).map(_.value),
        )

        customerBookRequestValidator
          .validatedCustomerBookUniquenessGetRequest(customerBookUniquenessGetInputSmithy)
          .zioValue shouldBe customerBookUniquenessGetRequest
      }

      "successfully validate a name check with a self-exclusion ID" in {
        val customerName                         = arbitrarySample[CustomerName]
        val customerID                           = arbitrarySample[CustomerID]
        val customerBookUniquenessGetInputSmithy = smithy.CustomerBookUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          name = Some(customerName.value),
          customerType = Some(smithy.CustomerType.Individual),
          customerID = Some(customerID.value),
        )

        customerBookRequestValidator
          .validatedCustomerBookUniquenessGetRequest(customerBookUniquenessGetInputSmithy)
          .zioValue shouldBe CustomerBookUniquenessGetRequest(
          customerNameUniquenessCheck =
            Some(CustomerNameUniquenessCheck(customerName, CustomerType.Individual, Some(customerID))),
          customerBusinessContactFullNameUniquenessCheck = None,
        )
      }

      "successfully validate a name check without a self-exclusion ID" in {
        val customerName                         = arbitrarySample[CustomerName]
        val customerBookUniquenessGetInputSmithy = smithy.CustomerBookUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          name = Some(customerName.value),
          customerType = Some(smithy.CustomerType.Business),
        )

        customerBookRequestValidator
          .validatedCustomerBookUniquenessGetRequest(customerBookUniquenessGetInputSmithy)
          .zioValue shouldBe CustomerBookUniquenessGetRequest(
          customerNameUniquenessCheck = Some(CustomerNameUniquenessCheck(customerName, CustomerType.Business, None)),
          customerBusinessContactFullNameUniquenessCheck = None,
        )
      }

      "successfully validate a business contact full name check with its business and an excluded contact" in {
        val customerID                           = arbitrarySample[CustomerID]
        val customerBusinessContactFullName      = arbitrarySample[CustomerBusinessContactFullName]
        val customerBusinessContactID            = arbitrarySample[CustomerBusinessContactID]
        val customerBookUniquenessGetInputSmithy = smithy.CustomerBookUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          customerID = Some(customerID.value),
          businessContactFullName = Some(customerBusinessContactFullName.value),
          customerBusinessContactID = Some(customerBusinessContactID.value),
        )

        customerBookRequestValidator
          .validatedCustomerBookUniquenessGetRequest(customerBookUniquenessGetInputSmithy)
          .zioValue shouldBe CustomerBookUniquenessGetRequest(
          customerNameUniquenessCheck = None,
          customerBusinessContactFullNameUniquenessCheck = Some(
            CustomerBusinessContactFullNameUniquenessCheck(
              customerID,
              customerBusinessContactFullName,
              Some(customerBusinessContactID),
            )
          ),
        )
      }

      "successfully validate a name check and a business contact full name check sharing the customer ID" in {
        val customerName                         = arbitrarySample[CustomerName]
        val customerID                           = arbitrarySample[CustomerID]
        val customerBusinessContactFullName      = arbitrarySample[CustomerBusinessContactFullName]
        val customerBookUniquenessGetInputSmithy = smithy.CustomerBookUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          name = Some(customerName.value),
          customerType = Some(smithy.CustomerType.Business),
          customerID = Some(customerID.value),
          businessContactFullName = Some(customerBusinessContactFullName.value),
        )

        customerBookRequestValidator
          .validatedCustomerBookUniquenessGetRequest(customerBookUniquenessGetInputSmithy)
          .zioValue shouldBe CustomerBookUniquenessGetRequest(
          customerNameUniquenessCheck =
            Some(CustomerNameUniquenessCheck(customerName, CustomerType.Business, Some(customerID))),
          customerBusinessContactFullNameUniquenessCheck =
            Some(CustomerBusinessContactFullNameUniquenessCheck(customerID, customerBusinessContactFullName, None)),
        )
      }

      "successfully validate a name at the minimum length" in {
        val nameLengthBoundary                   = 1
        val nameCharacter                        = "n"
        val nameBoundary                         = nameCharacter * nameLengthBoundary
        val customerBookUniquenessGetInputSmithy = smithy.CustomerBookUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          name = Some(nameBoundary),
          customerType = Some(smithy.CustomerType.Individual),
        )

        customerBookRequestValidator
          .validatedCustomerBookUniquenessGetRequest(customerBookUniquenessGetInputSmithy)
          .zioValue shouldBe CustomerBookUniquenessGetRequest(
          customerNameUniquenessCheck = Some(
            CustomerNameUniquenessCheck(CustomerName.either(nameBoundary).toOption.value, CustomerType.Individual, None)
          ),
          customerBusinessContactFullNameUniquenessCheck = None,
        )
      }

      "successfully validate a name at the maximum length" in {
        val nameLengthBoundary                   = 255
        val nameCharacter                        = "n"
        val nameBoundary                         = nameCharacter * nameLengthBoundary
        val customerBookUniquenessGetInputSmithy = smithy.CustomerBookUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          name = Some(nameBoundary),
          customerType = Some(smithy.CustomerType.Individual),
        )

        customerBookRequestValidator
          .validatedCustomerBookUniquenessGetRequest(customerBookUniquenessGetInputSmithy)
          .zioValue shouldBe CustomerBookUniquenessGetRequest(
          customerNameUniquenessCheck = Some(
            CustomerNameUniquenessCheck(CustomerName.either(nameBoundary).toOption.value, CustomerType.Individual, None)
          ),
          customerBusinessContactFullNameUniquenessCheck = None,
        )
      }

      "fail with a ValidationError when a name is sent without a customer type" in {
        val customerBookUniquenessGetInputSmithy = smithy.CustomerBookUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          name = Some(arbitrarySample[CustomerName].value),
        )

        customerBookRequestValidator
          .validatedCustomerBookUniquenessGetRequest(customerBookUniquenessGetInputSmithy)
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          List(
            InvalidFieldError(FieldInfo("/customerType"), "Customer type must be provided", Seq.empty)
          )
        )
      }

      "fail with a ValidationError when a customer type is sent without a name" in {
        val customerBookUniquenessGetInputSmithy = smithy.CustomerBookUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          customerType = Some(smithy.CustomerType.Individual),
        )

        customerBookRequestValidator
          .validatedCustomerBookUniquenessGetRequest(customerBookUniquenessGetInputSmithy)
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          List(
            InvalidFieldError(
              FieldInfo("/customerType"),
              "Customer type must not be provided without a name",
              Seq.empty,
            )
          )
        )
      }

      "fail with a ValidationError when a business contact full name is sent without a customer ID" in {
        val customerBookUniquenessGetInputSmithy = smithy.CustomerBookUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          businessContactFullName = Some(arbitrarySample[CustomerBusinessContactFullName].value),
        )

        customerBookRequestValidator
          .validatedCustomerBookUniquenessGetRequest(customerBookUniquenessGetInputSmithy)
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          List(
            InvalidFieldError(
              FieldInfo("/customerID"),
              "Customer ID must be provided when a business contact full name is provided",
              Seq.empty,
            )
          )
        )
      }

      "fail with a ValidationError when a customer business contact ID is sent without a business contact full name" in {
        val customerBookUniquenessGetInputSmithy = smithy.CustomerBookUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          name = Some(arbitrarySample[CustomerName].value),
          customerType = Some(smithy.CustomerType.Business),
          customerBusinessContactID = Some(arbitrarySample[CustomerBusinessContactID].value),
        )

        customerBookRequestValidator
          .validatedCustomerBookUniquenessGetRequest(customerBookUniquenessGetInputSmithy)
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          List(
            InvalidFieldError(
              FieldInfo("/customerBusinessContactID"),
              "Customer business contact ID must not be provided without a business contact full name",
              Seq.empty,
            )
          )
        )
      }

      "fail with a ValidationError preserving an untrimmed name" in {
        val nameInvalid                          = " untrimmed name "
        val customerBookUniquenessGetInputSmithy = smithy.CustomerBookUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          name = Some(nameInvalid),
          customerType = Some(smithy.CustomerType.Individual),
        )

        customerBookRequestValidator
          .validatedCustomerBookUniquenessGetRequest(customerBookUniquenessGetInputSmithy)
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          List(
            InvalidFieldError(FieldInfo("/name"), NonEmptyTrimmedError, List(nameInvalid))
          )
        )
      }

      "fail with a ValidationError preserving an overlong name" in {
        val nameLengthInvalid                    = 256
        val nameCharacter                        = "n"
        val nameInvalid                          = nameCharacter * nameLengthInvalid
        val customerBookUniquenessGetInputSmithy = smithy.CustomerBookUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          name = Some(nameInvalid),
          customerType = Some(smithy.CustomerType.Business),
        )

        customerBookRequestValidator
          .validatedCustomerBookUniquenessGetRequest(customerBookUniquenessGetInputSmithy)
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          List(
            InvalidFieldError(FieldInfo("/name"), NonEmptyTrimmedError, List(nameInvalid))
          )
        )
      }

      "fail with a ValidationError preserving an invalid business contact full name" in {
        val businessContactFullNameInvalid       = " untrimmed contact "
        val customerBookUniquenessGetInputSmithy = smithy.CustomerBookUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          customerID = Some(arbitrarySample[CustomerID].value),
          businessContactFullName = Some(businessContactFullNameInvalid),
        )

        customerBookRequestValidator
          .validatedCustomerBookUniquenessGetRequest(customerBookUniquenessGetInputSmithy)
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          List(
            InvalidFieldError(
              FieldInfo("/businessContactFullName"),
              NonEmptyTrimmedError,
              List(businessContactFullNameInvalid),
            )
          )
        )
      }

      "fail with a ValidationError accumulating every name and business contact field error in query order" in {
        val nameInvalid                          = ""
        val businessContactFullNameInvalid       = ""
        val customerBookUniquenessGetInputSmithy = smithy.CustomerBookUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          name = Some(nameInvalid),
          businessContactFullName = Some(businessContactFullNameInvalid),
        )

        customerBookRequestValidator
          .validatedCustomerBookUniquenessGetRequest(customerBookUniquenessGetInputSmithy)
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          List(
            InvalidFieldError(FieldInfo("/name"), NonEmptyTrimmedError, List(nameInvalid)),
            InvalidFieldError(FieldInfo("/customerType"), "Customer type must be provided", Seq.empty),
            InvalidFieldError(
              FieldInfo("/customerID"),
              "Customer ID must be provided when a business contact full name is provided",
              Seq.empty,
            ),
            InvalidFieldError(
              FieldInfo("/businessContactFullName"),
              NonEmptyTrimmedError,
              List(businessContactFullNameInvalid),
            ),
          )
        )
      }

      "fail with a ValidationError naming only the members sent on their own, without the at-least-one fields" in {
        val customerBookUniquenessGetInputSmithy = smithy.CustomerBookUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          customerType = Some(smithy.CustomerType.Business),
          customerBusinessContactID = Some(arbitrarySample[CustomerBusinessContactID].value),
        )

        customerBookRequestValidator
          .validatedCustomerBookUniquenessGetRequest(customerBookUniquenessGetInputSmithy)
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          List(
            InvalidFieldError(
              FieldInfo("/customerType"),
              "Customer type must not be provided without a name",
              Seq.empty,
            ),
            InvalidFieldError(
              FieldInfo("/customerBusinessContactID"),
              "Customer business contact ID must not be provided without a business contact full name",
              Seq.empty,
            ),
          )
        )
      }

      "fail with a ValidationError naming name and businessContactFullName when neither is sent" in {
        val customerBookUniquenessGetInputSmithy =
          smithy.CustomerBookUniquenessGetInput(organizationID = arbitrarySample[OrganizationID].value)

        customerBookRequestValidator
          .validatedCustomerBookUniquenessGetRequest(customerBookUniquenessGetInputSmithy)
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          List(
            InvalidFieldError(
              FieldInfo("/name"),
              "At least one of name or businessContactFullName must be provided",
              Seq.empty,
            ),
            InvalidFieldError(
              FieldInfo("/businessContactFullName"),
              "At least one of name or businessContactFullName must be provided",
              Seq.empty,
            ),
          )
        )
      }

      "fail with a ValidationError naming name and businessContactFullName when only a customer ID is sent" in {
        val customerBookUniquenessGetInputSmithy = smithy.CustomerBookUniquenessGetInput(
          organizationID = arbitrarySample[OrganizationID].value,
          customerID = Some(arbitrarySample[CustomerID].value),
        )

        customerBookRequestValidator
          .validatedCustomerBookUniquenessGetRequest(customerBookUniquenessGetInputSmithy)
          .zioError shouldBe ServiceError.BadRequestError.ValidationError(
          List(
            InvalidFieldError(
              FieldInfo("/name"),
              "At least one of name or businessContactFullName must be provided",
              Seq.empty,
            ),
            InvalidFieldError(
              FieldInfo("/businessContactFullName"),
              "At least one of name or businessContactFullName must be provided",
              Seq.empty,
            ),
          )
        )
      }
    }

  }
}
