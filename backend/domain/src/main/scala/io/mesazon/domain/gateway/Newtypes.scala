package io.mesazon.domain.gateway

import io.github.iltotore.iron.*
import io.github.iltotore.iron.constraint.all.*
import io.mesazon.domain.*

import java.time.{Instant, ZoneId}

object AppName extends RefinedType[String, Pure]
type AppName = AppName.T

object UserID extends RefinedTypeUUID
type UserID = UserID.T

object ActionAttemptID extends RefinedTypeUUID
type ActionAttemptID = ActionAttemptID.T

object TokenID extends RefinedTypeUUID
type TokenID = TokenID.T

object Email extends RefinedType[String, EmailPredicate]
type Email = Email.T

object FullName extends RefinedType[String, NonEmptyTrimmed]
type FullName = FullName.T

object PriceAmount extends RefinedType[BigDecimal, Pure]
type PriceAmount = PriceAmount.T

object ImageOriginalS3BucketKey extends RefinedType[String, NonEmptyTrimmedUnsafe]
type ImageOriginalS3BucketKey = ImageOriginalS3BucketKey.T

object ImageNormalizedS3BucketKey extends RefinedType[String, NonEmptyTrimmedUnsafe]
type ImageNormalizedS3BucketKey = ImageNormalizedS3BucketKey.T

object S3BucketKey extends RefinedType[String, NonEmptyTrimmedUnsafe]
type S3BucketKey = S3BucketKey.T

object S3MediaUrl extends RefinedType[String, NonEmptyTrimmedUnsafe]
type S3MediaUrl = S3MediaUrl.T

object ImageOriginalFileName extends RefinedType[String, NonEmptyTrimmed]
type ImageOriginalFileName = ImageOriginalFileName.T

object Password extends RefinedType[String, PasswordPredicate]
type Password = Password.T

object PasswordHash extends RefinedType[String, NonEmptyTrimmed]
type PasswordHash = PasswordHash.T

object PhoneRegion extends RefinedType[String, NonEmptyTrimmed]
type PhoneRegion = PhoneRegion.T

object PhoneCountryCode extends RefinedType[String, NonEmptyTrimmed]
type PhoneCountryCode = PhoneCountryCode.T

object PhoneNationalNumber extends RefinedType[String, NonEmptyTrimmed]
type PhoneNationalNumber = PhoneNationalNumber.T

object PhoneNumberE164 extends RefinedType[String, NonEmptyTrimmed]
type PhoneNumberE164 = PhoneNumberE164.T

object AddressLine1 extends RefinedType[String, NonEmptyTrimmed]
type AddressLine1 = AddressLine1.T

object AddressLine2 extends RefinedType[String, NonEmptyTrimmed]
type AddressLine2 = AddressLine2.T

object City extends RefinedType[String, NonEmptyTrimmed]
type City = City.T

object PostalCode extends RefinedType[String, NonEmptyTrimmed]
type PostalCode = PostalCode.T

object Country extends RefinedType[String, NonEmptyTrimmed]
type Country = Country.T

object Message extends RefinedType[String, NonEmpty]
type Message = Message.T

object Otp extends RefinedType[String, OtpPredicate]
type Otp = Otp.T

object OtpID extends RefinedTypeUUID
type OtpID = OtpID.T

object CreatedAt extends RefinedType[Instant, Pure]
type CreatedAt = CreatedAt.T

object UpdatedAt extends RefinedType[Instant, Pure]
type UpdatedAt = UpdatedAt.T

object ExpiresAt extends RefinedType[Instant, Pure]
type ExpiresAt = ExpiresAt.T

object RefreshToken extends RefinedType[String, NonEmptyTrimmedUnsafe]
type RefreshToken = RefreshToken.T

object ResetPasswordToken extends RefinedType[String, NonEmptyTrimmedUnsafe]
type ResetPasswordToken = ResetPasswordToken.T

object AccessToken extends RefinedType[String, NonEmptyTrimmedUnsafe]
type AccessToken = AccessToken.T

object Attempts extends RefinedType[Int, Positive]
type Attempts = Attempts.T

object FileBytesSize extends RefinedType[Long, Positive]
type FileBytesSize = FileBytesSize.T

object Page extends RefinedType[Int, Positive]
type Page = Page.T

object PageSize extends RefinedType[Int, Positive]
type PageSize = PageSize.T

// Organization Management

object OrganizationID extends RefinedTypeUUID
type OrganizationID = OrganizationID.T

object OrganizationUserID extends RefinedTypeUUID
type OrganizationUserID = OrganizationUserID.T

object OrganizationName extends RefinedType[String, NonEmptyTrimmed]
type OrganizationName = OrganizationName.T

object OrganizationSlug extends RefinedType[String, SlugPredicate]
type OrganizationSlug = OrganizationSlug.T

object OrganizationTagline extends RefinedType[String, NonEmptyTrimmed]
type OrganizationTagline = OrganizationTagline.T

object OrganizationEmail extends RefinedType[String, EmailPredicate]
type OrganizationEmail = OrganizationEmail.T

object OrganizationPhoneNumber extends RefinedType[PhoneNumber, Pure]
type OrganizationPhoneNumber = OrganizationPhoneNumber.T

object OrganizationAddressEntry extends RefinedType[AddressEntry, Pure]
type OrganizationAddressEntry = OrganizationAddressEntry.T

object OrganizationRegistrationNumber extends RefinedType[String, NonEmptyTrimmed]
type OrganizationRegistrationNumber = OrganizationRegistrationNumber.T

object OrganizationTaxID extends RefinedType[String, NonEmptyTrimmed]
type OrganizationTaxID = OrganizationTaxID.T

object OrganizationVatID extends RefinedType[String, NonEmptyTrimmed]
type OrganizationVatID = OrganizationVatID.T

object OrganizationLogoImageAsset extends RefinedType[ImageAsset, Pure]
type OrganizationLogoImageAsset = OrganizationLogoImageAsset.T

// Customer Book

object CustomerBookFileExtractFileName extends RefinedType[String, NonEmptyTrimmed]
type CustomerBookFileExtractFileName = CustomerBookFileExtractFileName.T

object CustomerBookFileProcessingMessage extends RefinedType[String, NonEmptyTrimmedMessage]
type CustomerBookFileProcessingMessage = CustomerBookFileProcessingMessage.T

object CustomerID extends RefinedTypeUUID
type CustomerID = CustomerID.T

object CustomerBusinessContactID extends RefinedTypeUUID
type CustomerBusinessContactID = CustomerBusinessContactID.T

object CustomerName extends RefinedType[String, NonEmptyTrimmed]
type CustomerName = CustomerName.T

object CustomerFullName extends RefinedType[String, NonEmptyTrimmed]
type CustomerFullName = CustomerFullName.T

object CustomerBusinessName extends RefinedType[String, NonEmptyTrimmed]
type CustomerBusinessName = CustomerBusinessName.T

object CustomerTaxID extends RefinedType[String, NonEmptyTrimmed]
type CustomerTaxID = CustomerTaxID.T

object CustomerVatID extends RefinedType[String, NonEmptyTrimmed]
type CustomerVatID = CustomerVatID.T

object CustomerBusinessContactFullName extends RefinedType[String, NonEmptyTrimmed]
type CustomerBusinessContactFullName = CustomerBusinessContactFullName.T

object CustomerBusinessContactRole extends RefinedType[String, NonEmptyTrimmed]
type CustomerBusinessContactRole = CustomerBusinessContactRole.T

object CustomerEmail extends RefinedType[String, EmailPredicate]
type CustomerEmail = CustomerEmail.T

object CustomerPhoneNumber extends RefinedType[PhoneNumber, Pure]
type CustomerPhoneNumber = CustomerPhoneNumber.T

object CustomerAddressEntry extends RefinedType[AddressEntry, Pure]
type CustomerAddressEntry = CustomerAddressEntry.T

// Catalogue

object CatalogueFileExtractFileName extends RefinedType[String, NonEmptyTrimmed]
type CatalogueFileExtractFileName = CatalogueFileExtractFileName.T

object CatalogueFileProcessingMessage extends RefinedType[String, NonEmptyTrimmedMessage]
type CatalogueFileProcessingMessage = CatalogueFileProcessingMessage.T

object CatalogueItemID extends RefinedTypeUUID
type CatalogueItemID = CatalogueItemID.T

object CatalogueItemName extends RefinedType[String, NonEmptyTrimmed]
type CatalogueItemName = CatalogueItemName.T

object CatalogueItemDescription extends RefinedType[String, NonEmptyTrimmed]
type CatalogueItemDescription = CatalogueItemDescription.T

object CatalogueItemImageAsset extends RefinedType[ImageAsset, Pure]
type CatalogueItemImageAsset = CatalogueItemImageAsset.T

object CatalogueItemVariantID extends RefinedTypeUUID
type CatalogueItemVariantID = CatalogueItemVariantID.T

object CatalogueItemVariantSku extends RefinedType[String, NonEmptyTrimmed]
type CatalogueItemVariantSku = CatalogueItemVariantSku.T

object CatalogueItemVariantLabel extends RefinedType[String, NonEmptyTrimmed]
type CatalogueItemVariantLabel = CatalogueItemVariantLabel.T

object CatalogueItemVariantDescription extends RefinedType[String, NonEmptyTrimmed]
type CatalogueItemVariantDescription = CatalogueItemVariantDescription.T

object CatalogueItemVariantAttributeName extends RefinedType[String, NonEmptyTrimmed]
type CatalogueItemVariantAttributeName = CatalogueItemVariantAttributeName.T

object CatalogueItemVariantAttributeValue extends RefinedType[String, NonEmptyTrimmed]
type CatalogueItemVariantAttributeValue = CatalogueItemVariantAttributeValue.T

object CatalogueItemVariantPrice extends RefinedType[Price, Pure]
type CatalogueItemVariantPrice = CatalogueItemVariantPrice.T

object CatalogueItemVariantQuantityValue extends RefinedType[BigDecimal, Positive & LessEqual[99999]]
type CatalogueItemVariantQuantityValue = CatalogueItemVariantQuantityValue.T

object CatalogueItemVariantPerUnitValue extends RefinedType[BigDecimal, Positive & LessEqual[99999]]
type CatalogueItemVariantPerUnitValue = CatalogueItemVariantPerUnitValue.T

object CatalogueItemVariantUnitSizeValue extends RefinedType[BigDecimal, Positive & LessEqual[99999]]
type CatalogueItemVariantUnitSizeValue = CatalogueItemVariantUnitSizeValue.T

// Sales Order Management

object SalesOrderID extends RefinedTypeUUID
type SalesOrderID = SalesOrderID.T

object SalesOrderLineID extends RefinedTypeUUID
type SalesOrderLineID = SalesOrderLineID.T

object SalesOrderSettingsTimeZone extends RefinedType[ZoneId, Pure]
type SalesOrderSettingsTimeZone = SalesOrderSettingsTimeZone.T

object SalesOrderSettingsOrderNumberPrefix extends RefinedType[String, SalesOrderNumberPrefixPredicate]
type SalesOrderSettingsOrderNumberPrefix = SalesOrderSettingsOrderNumberPrefix.T

object SalesOrderSettingsDefaultScheduledDeliveryDays extends RefinedType[Int, GreaterEqual[0] & LessEqual[30]]
type SalesOrderSettingsDefaultScheduledDeliveryDays = SalesOrderSettingsDefaultScheduledDeliveryDays.T

object SalesOrderNumberPrefix extends RefinedType[String, SalesOrderNumberPrefixPredicate]
type SalesOrderNumberPrefix = SalesOrderNumberPrefix.T

object SalesOrderNumber extends RefinedType[String, SalesOrderNumberPredicate]
type SalesOrderNumber = SalesOrderNumber.T

object SalesOrderDate extends RefinedType[Instant, Pure]
type SalesOrderDate = SalesOrderDate.T

object SalesOrderScheduledDeliveryDate extends RefinedType[Instant, Pure]
type SalesOrderScheduledDeliveryDate = SalesOrderScheduledDeliveryDate.T

object SalesOrderStatusChangedAt extends RefinedType[Instant, Pure]
type SalesOrderStatusChangedAt = SalesOrderStatusChangedAt.T

object SalesOrderCustomerName extends RefinedType[String, NonEmptyTrimmed]
type SalesOrderCustomerName = SalesOrderCustomerName.T

object SalesOrderCustomerVatID extends RefinedType[String, NonEmptyTrimmed]
type SalesOrderCustomerVatID = SalesOrderCustomerVatID.T

object SalesOrderCustomerEmail extends RefinedType[String, EmailPredicate]
type SalesOrderCustomerEmail = SalesOrderCustomerEmail.T

object SalesOrderCustomerPhoneNumber extends RefinedType[PhoneNumber, Pure]
type SalesOrderCustomerPhoneNumber = SalesOrderCustomerPhoneNumber.T

object SalesOrderContactFullName extends RefinedType[String, NonEmptyTrimmed]
type SalesOrderContactFullName = SalesOrderContactFullName.T

object SalesOrderContactEmail extends RefinedType[String, EmailPredicate]
type SalesOrderContactEmail = SalesOrderContactEmail.T

object SalesOrderContactPhoneNumber extends RefinedType[PhoneNumber, Pure]
type SalesOrderContactPhoneNumber = SalesOrderContactPhoneNumber.T

object SalesOrderDeliveryAddress extends RefinedType[Address, Pure]
type SalesOrderDeliveryAddress = SalesOrderDeliveryAddress.T

object SalesOrderBillingAddress extends RefinedType[Address, Pure]
type SalesOrderBillingAddress = SalesOrderBillingAddress.T

object SalesOrderCustomerReference extends RefinedType[String, NonEmptyTrimmed]
type SalesOrderCustomerReference = SalesOrderCustomerReference.T

object SalesOrderNotes extends RefinedType[String, NonEmptyTrimmedMessage]
type SalesOrderNotes = SalesOrderNotes.T

object SalesOrderTotal extends RefinedType[BigDecimal, Pure]
type SalesOrderTotal = SalesOrderTotal.T

object SalesOrderLineItemName extends RefinedType[String, NonEmptyTrimmed]
type SalesOrderLineItemName = SalesOrderLineItemName.T

object SalesOrderLineVariantLabel extends RefinedType[String, NonEmptyTrimmed]
type SalesOrderLineVariantLabel = SalesOrderLineVariantLabel.T

object SalesOrderLineSku extends RefinedType[String, NonEmptyTrimmed]
type SalesOrderLineSku = SalesOrderLineSku.T

object SalesOrderLineSellingUnit extends RefinedType[CatalogueItemVariantSaleUnit, Pure]
type SalesOrderLineSellingUnit = SalesOrderLineSellingUnit.T

object SalesOrderLineQuantity extends RefinedType[BigDecimal, Positive & LessEqual[99999]]
type SalesOrderLineQuantity = SalesOrderLineQuantity.T

object SalesOrderLineUnitPrice extends RefinedType[BigDecimal, Pure]
type SalesOrderLineUnitPrice = SalesOrderLineUnitPrice.T

object SalesOrderLineValue extends RefinedType[BigDecimal, Pure]
type SalesOrderLineValue = SalesOrderLineValue.T

object SalesOrderLinePosition extends RefinedType[Int, Positive]
type SalesOrderLinePosition = SalesOrderLinePosition.T

object SalesOrderSearchKeyword extends RefinedType[String, NonEmptyTrimmed]
type SalesOrderSearchKeyword = SalesOrderSearchKeyword.T
